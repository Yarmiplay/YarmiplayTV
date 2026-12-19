package com.yarmiplaytv.player.desktop

import com.yarmiplaytv.player.MediaUrls
import com.yarmiplaytv.player.StreamRoutes
import com.yarmiplaytv.player.Waveform
import java.io.File
import java.io.RandomAccessFile
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Paths
import kotlin.concurrent.thread

/**
 * A second, silent mpv instance that writes PCM for the on-screen wave. The playback core is
 * never given a visualizer filter, so showing or hiding the player cannot restart audio.
 */
internal class DesktopWaveformTap(
    private val clock: () -> Double,
    private val paused: () -> Boolean,
) {
    private val lock = Any()
    private val latest = FloatArray(Waveform.POINTS)
    @Volatile private var hasSamples = false
    @Volatile private var wantedUrl: String? = null
    @Volatile private var running = false
    @Volatile private var lastReadAt = 0L
    private var worker: Thread? = null

    fun copy(out: FloatArray): Boolean {
        lastReadAt = System.nanoTime() / 1_000_000L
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
        if (url == null) hasSamples = false else ensureWorker()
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
        var session: Session? = null
        try {
            while (running) {
                val url = wantedUrl
                val now = System.nanoTime() / 1_000_000L
                val idle = now - lastReadAt > IDLE_STOP_MS
                if (url == null || idle) {
                    session?.close()
                    session = null
                    hasSamples = false
                    if (url == null && idle) {
                        running = false
                        return
                    }
                    Thread.sleep(40)
                    continue
                }
                if (session?.url != url) {
                    session?.close()
                    session = Session.open(url, clock())
                }
                val current = session
                if (current == null) {
                    Thread.sleep(250)
                    continue
                }
                if (paused()) {
                    current.setPaused(true)
                    Thread.sleep(40)
                    continue
                }
                current.setPaused(false)
                current.follow(clock())
                val pcm = current.readWindow()
                if (pcm != null) {
                    synchronized(lock) {
                        Waveform.fromPcm(pcm, pcm.size, channels = 1, latest)
                        hasSamples = true
                    }
                }
                Thread.sleep(30)
            }
        } catch (e: Exception) {
            System.err.println("waveform tap stopped: ${e.message}")
        } finally {
            session?.close()
            running = false
        }
    }

    private class Session(
        val url: String,
        private val core: MpvCore,
        private val file: File,
    ) {
        private var readAt = 0L

        fun setPaused(paused: Boolean) {
            core.setFlag("pause", paused)
        }

        fun follow(position: Double) {
            val tapPos = core.getDouble("time-pos") ?: return
            if (kotlin.math.abs(tapPos - position) > 0.35) {
                core.command("seek", position.coerceAtLeast(0.0).toString(), "absolute")
                readAt = file.length()
            }
        }

        fun readWindow(): ShortArray? {
            val length = file.length()
            if (length - readAt < 512) return null
            val bytes = ByteArray(WINDOW_BYTES)
            val n = RandomAccessFile(file, "r").use { raf ->
                raf.seek(readAt)
                raf.read(bytes)
            }
            if (n < 2) return null
            readAt += n - (n % 2)
            val samples = ShortArray(n / 2)
            ByteBuffer.wrap(bytes, 0, n - (n % 2)).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
            // Keep the file from growing without bound while the player UI stays open.
            if (readAt > 1_000_000L && readAt > length / 2) {
                readAt = length
            }
            return samples
        }

        fun close() {
            runCatching { core.close() }
            file.delete()
        }

        companion object {
            fun open(url: String, start: Double): Session? = runCatching {
                val target = targetOf(url) ?: return null
                val file = File.createTempFile("yarmiplaytv-wave", ".pcm")
                val core = MpvCore(
                    mapOf(
                        "vid" to "no",
                        "sid" to "no",
                        "ao" to "pcm",
                        "ao-pcm-file" to file.absolutePath,
                        "ao-pcm-waveheader" to "no",
                        "audio-channels" to "mono",
                        "audio-samplerate" to "22050",
                        "audio-format" to "s16",
                        "start" to start.coerceAtLeast(0.0).toString(),
                        "keep-open" to "yes",
                        "load-scripts" to "no",
                        "ytdl" to "no",
                        "audio-display" to "no",
                        "replaygain" to "no",
                        "pause" to "no",
                    ),
                    logLevel = "no",
                )
                if (core.command("loadfile", target) < 0) {
                    core.close()
                    file.delete()
                    return null
                }
                Session(url, core, file)
            }.getOrElse {
                System.err.println(MediaUrls.redact("Can't open a waveform tap for $url: ${it.message}"))
                null
            }

            private fun targetOf(url: String): String? {
                if (MediaUrls.isInternalProtocol(url)) return null
                if (!url.startsWith("file:")) return StreamRoutes.route(url)
                return runCatching { Paths.get(URI(url)).toString() }.getOrNull()
            }
        }
    }

    companion object {
        private const val WINDOW_BYTES = 2_048
        private const val IDLE_STOP_MS = 1_200L
    }
}
