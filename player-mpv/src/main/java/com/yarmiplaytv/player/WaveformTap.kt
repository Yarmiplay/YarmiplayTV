package com.yarmiplaytv.player

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * Reads a short window of the playing file on a side decoder and turns it into a wave.
 * The playback mpv instance is never opened, filtered or restarted for this.
 */
internal class WaveformTap(
    context: Context,
    private val clock: () -> Double,
    private val paused: () -> Boolean,
) {
    private val appContext = context.applicationContext
    private val lock = Any()
    private val latest = FloatArray(Waveform.POINTS)
    @Volatile private var hasSamples = false
    @Volatile private var wantedUrl: String? = null
    @Volatile private var running = false
    @Volatile private var lastReadAt = 0L
    private var worker: Thread? = null

    fun copy(out: FloatArray): Boolean {
        lastReadAt = SystemClock.elapsedRealtime()
        ensureWorker()
        synchronized(lock) {
            if (!hasSamples) return false
            val n = minOf(out.size, latest.size)
            for (i in 0 until n) out[i] = latest[i]
            for (i in n until out.size) out[i] = 0f
            return true
        }
    }

    fun setUrl(url: String?) {
        wantedUrl = url
        if (url == null) {
            hasSamples = false
        } else {
            ensureWorker()
        }
    }

    fun release() {
        running = false
        wantedUrl = null
        worker = null
        hasSamples = false
    }

    private fun ensureWorker() {
        if (running) return
        running = true
        worker = thread(isDaemon = true, name = "waveform-tap") { loop() }
    }

    private fun loop() {
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        var openUrl: String? = null
        var channels = 1
        var rawPcm = false
        var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
        try {
            while (running) {
                val url = wantedUrl
                val idle = SystemClock.elapsedRealtime() - lastReadAt > IDLE_STOP_MS
                if (url == null || idle) {
                    releaseDecoder(codec, extractor)
                    codec = null
                    extractor = null
                    openUrl = null
                    hasSamples = false
                    if (url == null && idle) {
                        running = false
                        return
                    }
                    Thread.sleep(40)
                    continue
                }
                if (openUrl != url) {
                    releaseDecoder(codec, extractor)
                    val opened = open(url)
                    extractor = opened?.extractor
                    codec = opened?.codec
                    channels = opened?.channels ?: 1
                    rawPcm = opened?.rawPcm == true
                    pcmEncoding = opened?.pcmEncoding ?: AudioFormat.ENCODING_PCM_16BIT
                    openUrl = if (opened != null) url else null
                    if (opened == null) {
                        Thread.sleep(250)
                        continue
                    }
                }
                if (paused()) {
                    Thread.sleep(40)
                    continue
                }
                val decoded = if (rawPcm) {
                    readRawWindow(extractor!!, clock(), channels, pcmEncoding)
                } else {
                    decodeWindow(extractor!!, codec!!, clock(), channels)
                }
                if (decoded != null) {
                    synchronized(lock) {
                        Waveform.fromPcm(decoded.first, decoded.second, channels, latest)
                        hasSamples = true
                    }
                }
                Thread.sleep(30)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Waveform tap stopped: ${e.message}")
        } finally {
            releaseDecoder(codec, extractor)
            running = false
        }
    }

    private fun open(url: String): Opened? = runCatching {
        val extractor = MediaExtractor()
        when {
            url.startsWith("http://") || url.startsWith("https://") -> extractor.setDataSource(url, emptyMap())
            url.startsWith("/") -> extractor.setDataSource(url)
            else -> extractor.setDataSource(appContext, Uri.parse(url), null)
        }
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: run {
            extractor.release()
            return null
        }
        val format = extractor.getTrackFormat(track)
        extractor.selectTrack(track)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
        val channels = format.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, 1).coerceAtLeast(1)
        val pcmEncoding = format.getIntegerOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        if (mime == MediaFormat.MIMETYPE_AUDIO_RAW || mime == "audio/raw") {
            return Opened(extractor, codec = null, channels, rawPcm = true, pcmEncoding)
        }
        format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()
        Opened(extractor, codec, channels, rawPcm = false, AudioFormat.ENCODING_PCM_16BIT)
    }.getOrElse {
        Log.w(TAG, MediaUrls.redact("Can't open a waveform tap for $url: ${it.message}"))
        null
    }

    private fun readRawWindow(
        extractor: MediaExtractor,
        position: Double,
        channels: Int,
        pcmEncoding: Int,
    ): Pair<ShortArray, Int>? {
        val startUs = (position.coerceAtLeast(0.0) * 1_000_000.0).toLong()
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        val collected = ShortArray(WINDOW_SAMPLES * channels)
        var filled = 0
        val bytes = ByteBuffer.allocate(WINDOW_SAMPLES * channels * 4).order(ByteOrder.nativeOrder())
        val endUs = startUs + WINDOW_US
        while (filled < collected.size) {
            bytes.clear()
            val size = extractor.readSampleData(bytes, 0)
            if (size < 0) break
            if (extractor.sampleTime > endUs && filled > 0) break
            filled += appendPcm(bytes, size, pcmEncoding, collected, filled)
            if (!extractor.advance()) break
        }
        return if (filled > 0) collected to filled else null
    }

    private fun decodeWindow(
        extractor: MediaExtractor,
        codec: MediaCodec,
        position: Double,
        channels: Int,
    ): Pair<ShortArray, Int>? {
        val startUs = (position.coerceAtLeast(0.0) * 1_000_000.0).toLong()
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        codec.flush()
        val endUs = startUs + WINDOW_US
        val info = MediaCodec.BufferInfo()
        val collected = ShortArray(WINDOW_SAMPLES * channels)
        var filled = 0
        var inputDone = false
        var encoding = AudioFormat.ENCODING_PCM_16BIT
        val deadline = SystemClock.elapsedRealtime() + 120
        while (filled < collected.size && SystemClock.elapsedRealtime() < deadline) {
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(2_000)
                if (inIndex >= 0) {
                    val buffer = codec.getInputBuffer(inIndex)!!
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0 || extractor.sampleTime > endUs) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIndex = codec.dequeueOutputBuffer(info, 2_000)
            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    encoding = codec.outputFormat.getIntegerOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                }
                outIndex >= 0 -> {
                    val out = codec.getOutputBuffer(outIndex)
                    if (out != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        out.position(info.offset)
                        out.limit(info.offset + info.size)
                        filled += appendPcm(out, info.size, encoding, collected, filled)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        }
        return if (filled > 0) collected to filled else null
    }

    private fun appendPcm(
        buffer: ByteBuffer,
        size: Int,
        encoding: Int,
        into: ShortArray,
        offset: Int,
    ): Int {
        val room = into.size - offset
        if (room <= 0 || size <= 0) return 0
        buffer.order(ByteOrder.nativeOrder())
        return when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val floats = buffer.asFloatBuffer()
                val take = minOf(floats.remaining(), room)
                for (i in 0 until take) {
                    into[offset + i] = (floats.get().coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                }
                take
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                val take = minOf(size, room, buffer.remaining())
                for (i in 0 until take) {
                    into[offset + i] = (((buffer.get().toInt() and 0xff) - 128) shl 8).toShort()
                }
                take
            }
            else -> {
                val shorts = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val take = minOf(shorts.remaining(), room)
                shorts.get(into, offset, take)
                take
            }
        }
    }

    private fun releaseDecoder(codec: MediaCodec?, extractor: MediaExtractor?) {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        runCatching { extractor?.release() }
    }

    private fun MediaFormat.getIntegerOr(key: String, fallback: Int): Int =
        if (containsKey(key)) getInteger(key) else fallback

    private data class Opened(
        val extractor: MediaExtractor,
        val codec: MediaCodec?,
        val channels: Int,
        val rawPcm: Boolean,
        val pcmEncoding: Int,
    )

    companion object {
        private const val TAG = "WaveformTap"
        private const val WINDOW_US = 45_000L
        private const val WINDOW_SAMPLES = 2_048
        private const val IDLE_STOP_MS = 1_200L
    }
}
