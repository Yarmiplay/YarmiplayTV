package com.yarmiplaytv.player

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceHolder
import dev.jdtech.mpv.MPVLib
import dev.jdtech.mpv.MPVLib.MpvEvent
import dev.jdtech.mpv.MPVLib.MpvFormat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class MpvOptions(
    /** mpv --hwdec value; "no" forces software decoding. The list falls back left to right. */
    val hwdec: String = "mediacodec,mediacodec-copy",
    val audioLanguages: String = "",
    val subtitleLanguages: String = "eng,en",
    val cacheMegabytes: Int = 128,
    /** Send AC-3/E-AC-3/DTS/TrueHD/DTS-HD bitstreams to HDMI receivers when supported; false decodes to PCM. */
    val hdmiPassthrough: Boolean = true,
)

/**
 * libmpv-backed [Player]. One instance per process; libmpv calls are thread-safe and the
 * property caches below are updated both from mpv's event thread and immediately when a
 * command is issued, so reads always reflect the last requested state.
 */
class MpvPlayer(context: Context, private val options: MpvOptions = MpvOptions()) : SurfacePlayer, MPVLib.EventObserver, MPVLib.LogObserver {
    private val appContext = context.applicationContext
    private val mpv: MPVLib = MPVLib.create(appContext) ?: error("libmpv failed to initialise")

    private val _state = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()
    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    override val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()
    private val _events = MutableSharedFlow<PlayerEvent>(extraBufferCapacity = 64)
    override val events: SharedFlow<PlayerEvent> = _events.asSharedFlow()
    private val _cover = MutableStateFlow<ByteArray?>(null)
    override val coverArt: StateFlow<ByteArray?> = _cover.asStateFlow()
    @Volatile private var coverGeneration = 0
    private var coverFor: String? = null
    private val visualizer = AudioVisualizerController()
    private val signals = PlaybackSignals()
    private val vizLock = Any()
    private var latestTracks: List<Track> = emptyList()
    /** False from load/stop until FILE_LOADED, so a stale track list cannot install the spectrum on the next file. */
    @Volatile private var acceptVisualizer = false
    /** Bytes of the loaded libavfilter, or null when the file cannot be read. */
    private val filterLibrary: ByteArray? by lazy { readFilterLibrary() }
    private val mainHandler = Handler(Looper.getMainLooper())

    // The surface size is set off the main thread: see surfaceChanged.
    private val surfaceSizeThread = Executors.newSingleThreadExecutor { Thread(it, "mpv-surface-size").apply { isDaemon = true } }
    private val pendingSurfaceSize = AtomicReference<String?>(null)
    private val surfaceSizeLock = Any()
    @Volatile private var destroyed = false
    /** What mpv was last told to play, so an AC-4 decision does not set `aid` again on every track update. */
    private var appliedAid: String? = null
    /** Main thread only: playback that should run but doesn't, and what has been given up for it this session. */
    private val stall = PlaybackStall()
    private val fallbacks = mutableSetOf<PlaybackFallback>()
    /** [fallbacks] as the debug panel shows them; written on the main thread, read on the debug thread. */
    @Volatile private var fallbackNames = "none"
    private val stallCheck = object : Runnable {
        override fun run() {
            checkStall()
            mainHandler.postDelayed(this, STALL_POLL_MS)
        }
    }

    @Volatile private var cachedPosition = 0.0
    @Volatile private var cachedPositionAt = 0L
    @Volatile private var cachedPaused = true
    private val controlGeneration = AtomicLong()
    private val controlLock = Any()
    override val controlRevision: Long get() = controlGeneration.get()

    private fun bumpControl() {
        controlGeneration.incrementAndGet()
    }

    override fun applyIfRevision(expected: Long, block: () -> Unit): Boolean = synchronized(controlLock) {
        if (controlGeneration.get() != expected) false
        else {
            block()
            true
        }
    }
    @Volatile private var cachedSpeed = 1.0
    @Volatile private var userSeekedFlag = false
    /** Set by [markUserSeek] so the next demuxer jump counts as this user's seek. */
    @Volatile private var acceptJump = false
    @Volatile private var undoPosition: Double? = null
    @Volatile private var audioDelay = 0.0
    @Volatile private var lastSeekAt = 0L
    @Volatile private var lastSeekTarget = 0.0
    @Volatile private var surfaceAttached = false
    @Volatile private var surface: Surface? = null
    @Volatile private var surfaceWidth = 0
    @Volatile private var surfaceHeight = 0
    /** Until when a [showText] message is on the video. */
    @Volatile private var osdUntil = 0L
    @Volatile private var currentUrl: String? = null
    /**
     * Each loadfile yields exactly one START_FILE, so counting both tells whether the file mpv is opening is
     * the latest load. Querying "path" on START_FILE instead races: a bad URI has already ended by then.
     */
    @Volatile private var loadsIssued = 0
    @Volatile private var latestLoad = 0
    private var filesStarted = 0
    private var openingLatest = false
    @Volatile private var openError: String? = null
    @Volatile private var pendingStartPaused = true
    /**
     * The system's trusted certificates for FFmpeg's mbedTLS, which has none of its own; written at start, and
     * until then (or if that fails) streams aren't checked, as before.
     */
    @Volatile private var trustedCertificates: File? = null
    /** Whether the file being opened checks its HTTPS certificate, and whether that check is why it didn't open. */
    private val tls = TlsCheck(supported = { trustedCertificates != null })
    /** The last [load]'s arguments, to open the file again unchecked when the trust store itself failed. */
    @Volatile private var lastLoad: LoadRequest? = null
    private val ac4 = Ac4Bridge(
        context = appContext,
        clock = { currentPosition() },
        transport = {
            val playing = _state.value
            Ac4Transport(
                playing = playing.fileLoaded && !cachedPaused && !playing.seeking && !playing.buffering,
                speed = cachedSpeed.toFloat(),
            )
        },
        post = { mainHandler.post(it) },
        publish = { showTracks(it) },
        setAid = { applyAid(it) },
    )

    /**
     * Debug mode ([setDebugMode]): the kept log, the logcat follower that fills it, and the device facts read once
     * when it starts. [debugGeneration] ends the refresh thread of an earlier start.
     */
    @Volatile private var debugMode = false
    private val debugLock = Any()
    @Volatile private var debugGeneration = 0
    private val debugLog = DebugLog()
    /**
     * What the logcat follower keeps. libmpv's JNI layer logs every property read that fails ("mpv_get_property(...)
     * returned error"), and the panel reads some each second that don't exist yet; those say nothing about playback.
     * The JNI layer also writes each mpv line itself, as "[prefix:level]", so this player's own copy of a warning
     * ("[prefix]", from [logMessage]) is left out too.
     */
    private val logcat = LogcatTail { line ->
        if ("mpv_get_property(" !in line && !OWN_MPV_COPY.containsMatchIn(line)) debugLog.add(line)
    }
    @Volatile private var deviceFacts: List<Pair<String, String>> = emptyList()
    private val _debugInfo = MutableStateFlow<PlayerDebugInfo?>(null)
    override val debugInfo: StateFlow<PlayerDebugInfo?> = _debugInfo.asStateFlow()
    /** Debug thread only: the last position it saw and since when it hasn't moved. */
    private var debugPosition: Double? = null
    private var debugPositionSince = 0L

    private data class LoadRequest(val url: String, val mediaTitle: String?, val startPaused: Boolean, val startPosition: Double)

    init {
        val configDir = File(appContext.filesDir, "mpv").apply { mkdirs() }
        val fontsDir = prepareFonts(configDir)
        thread(isDaemon = true, name = "mpv-certificates") { trustedCertificates = writeTrustedCertificates(configDir) }
        with(mpv) {
            setOptionString("config", "yes")
            setOptionString("config-dir", configDir.path)
            setOptionString("gpu-shader-cache-dir", appContext.cacheDir.path)
            setOptionString("icc-cache-dir", appContext.cacheDir.path)
            setOptionString("vo", "gpu")
            setOptionString("gpu-context", "android")
            setOptionString("opengl-es", "yes")
            setOptionString("hwdec", options.hwdec)
            setOptionString("hwdec-codecs", "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1")
            setOptionString("ao", "audiotrack,opensles")
            setOptionString("audio-channels", "auto")
            val reportedEncodings = HdmiAudio.reportedEncodings(appContext)
            val passthrough = if (options.hdmiPassthrough) HdmiAudio.codecsFor(reportedEncodings) else emptyList()
            if (passthrough.isNotEmpty()) {
                setOptionString("audio-spdif", passthrough.joinToString(","))
                setOptionString("audiotrack-raw-passthrough", "yes")
                setOptionString("audiotrack-route-reload", "yes")
            }
            Log.i(
                TAG,
                "HDMI audio passthrough=${options.hdmiPassthrough}; encodings=${HdmiAudio.describe(reportedEncodings)}; " +
                    "audio-spdif=${passthrough.ifEmpty { listOf("off") }.joinToString(",")}",
            )
            setOptionString("audio-set-media-role", "yes")
            // load() turns it on per file, with the system's certificates (see trustedCertificates).
            setOptionString("tls-verify", "no")
            setOptionString("cache", "yes")
            setOptionString("demuxer-max-bytes", "${options.cacheMegabytes}MiB")
            setOptionString("demuxer-max-back-bytes", "${options.cacheMegabytes / 2}MiB")
            setOptionString("keep-open", "yes")
            setOptionString("input-default-bindings", "no")
            setOptionString("save-position-on-quit", "no")
            setOptionString("sub-fonts-dir", fontsDir.path)
            setOptionString("osd-fonts-dir", fontsDir.path)
            setOptionString("sub-font", "Roboto")
            setOptionString("osd-font", "Roboto")
            setOptionString("embeddedfonts", "yes")
            setOptionString("sub-scale-with-window", "yes")
            setOptionString("osd-duration", "2500")
            setOptionString("user-agent", "YarmiplayTV")
            // libmpv 0.42 paints uncovered pixels as a checkerboard (`background=tiles`). The
            // spectrum filter's frames are transparent, so the window behind them is solid black.
            setOptionString("background", "color")
            setOptionString("background-color", "#000000")
            // Android has no youtube-dl, so mpv's ytdl hook only starts a process that fails. That start-and-fail
            // came just before an fdsan abort on a binder thread in PlayerSkipTest, so it isn't tried at all.
            setOptionString("ytdl", "no")
            if (options.audioLanguages.isNotBlank()) setOptionString("alang", options.audioLanguages)
            if (options.subtitleLanguages.isNotBlank()) setOptionString("slang", options.subtitleLanguages)
            init()
            setOptionString("force-window", "no")
            setOptionString("idle", "yes")
            addObserver(this@MpvPlayer)
            addLogObserver(this@MpvPlayer)
            observeProperty("time-pos", MpvFormat.MPV_FORMAT_DOUBLE)
            observeProperty("duration", MpvFormat.MPV_FORMAT_DOUBLE)
            observeProperty("pause", MpvFormat.MPV_FORMAT_FLAG)
            observeProperty("paused-for-cache", MpvFormat.MPV_FORMAT_FLAG)
            observeProperty("seeking", MpvFormat.MPV_FORMAT_FLAG)
            observeProperty("eof-reached", MpvFormat.MPV_FORMAT_FLAG)
            observeProperty("speed", MpvFormat.MPV_FORMAT_DOUBLE)
            observeProperty("demuxer-cache-duration", MpvFormat.MPV_FORMAT_DOUBLE)
            observeProperty("track-list", MpvFormat.MPV_FORMAT_NONE)
            observeProperty("chapter-list", MpvFormat.MPV_FORMAT_NONE)
            observeProperty("video-codec", MpvFormat.MPV_FORMAT_STRING)
            observeProperty("hwdec-current", MpvFormat.MPV_FORMAT_STRING)
            observeProperty("width", MpvFormat.MPV_FORMAT_INT64)
            observeProperty("height", MpvFormat.MPV_FORMAT_INT64)
            observeProperty("video-params/aspect", MpvFormat.MPV_FORMAT_DOUBLE)
        }
        mainHandler.postDelayed(stallCheck, STALL_POLL_MS)
    }

    /**
     * When playback that should be running has not moved for a while, gives up the next thing that can hold it (see
     * [PlaybackStall]): HDMI passthrough first, then surround PCM, then direct hardware decoding. What is given up
     * stays off until the app restarts, and the reason is shown on the video.
     */
    private fun checkStall() {
        val s = _state.value
        val running = s.fileLoaded && !openingLatest && !cachedPaused && !s.buffering && !s.eofReached
        if (!stall.check(SystemClock.elapsedRealtime(), cachedPosition, running, seeking = s.seeking)) return
        val audioFormat = mpv.getPropertyString("audio-out-params/format")
        val audioChannels = mpv.getPropertyInt("audio-out-params/channel-count")
        val audioOutput = mpv.getPropertyString("current-ao")
        val hwdec = mpv.getPropertyString("hwdec-current")
        val passthrough = !mpv.getPropertyString("audio-spdif").isNullOrEmpty()
        val fallback = PlaybackFallback.next(
            audioFormat, audioChannels, audioOutput, hwdec, fallbacks, debug = debugMode, passthrough = passthrough,
        )
        warn(
            "Playback stalled at ${"%.2f".format(cachedPosition)}s (audio=$audioFormat/${audioChannels}ch via $audioOutput, hwdec=$hwdec); " +
                (fallback?.let { "falling back: ${it.name}" } ?: "nothing left to fall back on"),
        )
        fallback ?: return
        fallbacks += fallback
        fallbackNames = fallbacks.joinToString(", ") { it.name }
        when (fallback) {
            PlaybackFallback.DECODE_AUDIO -> {
                mpv.setPropertyString("audio-spdif", "")
                reopenAudio()
            }
            PlaybackFallback.STEREO_AUDIO -> {
                mpv.setPropertyString("audio-channels", "stereo")
                reopenAudio()
            }
            PlaybackFallback.INT16_AUDIO -> {
                mpv.setPropertyString("audiotrack-pcm-float", "no")
                reloadAudioOutput()
            }
            PlaybackFallback.OPENSL_AUDIO -> {
                mpv.setPropertyString("ao", "opensles")
                reloadAudioOutput()
            }
            PlaybackFallback.COPY_VIDEO -> mpv.setPropertyString("hwdec", "mediacodec-copy")
            PlaybackFallback.SOFTWARE_VIDEO -> mpv.setPropertyString("hwdec", "no")
            PlaybackFallback.NO_AUDIO -> {
                mpv.setPropertyString("ao", "null")
                reloadAudioOutput()
            }
        }
        showText(fallback.message, FALLBACK_MESSAGE_MS)
    }

    /** Opens the selected audio track again, so its decoder and output are rebuilt with the current options. */
    private fun reopenAudio() {
        val aid = mpv.getPropertyString("aid")?.takeIf { it.isNotEmpty() && it != "no" } ?: return
        mpv.setPropertyString("aid", "no")
        mpv.setPropertyString("aid", aid)
    }

    /**
     * Opens the audio output again with the current options. Re-selecting the track alone can keep an output whose
     * format didn't change (float stays float), so the AO is reloaded explicitly.
     */
    private fun reloadAudioOutput() {
        reopenAudio()
        mpv.command(arrayOf("ao-reload"))
    }

    /** Logs a warning; in debug mode without logcat it also goes to the kept log directly. */
    private fun warn(message: String) {
        Log.w(TAG, message)
        if (debugMode && !logcat.running) debugLog.add("${logStamp()} W/$TAG: $message")
    }

    // --- Debug mode ------------------------------------------------------------------

    override fun setDebugMode(on: Boolean) {
        synchronized(debugLock) {
            if (on == debugMode) return
            debugMode = on
            val generation = ++debugGeneration
            if (!on) {
                logcat.stop()
                debugLog.clear()
                _debugInfo.value = null
                return
            }
            if (!logcat.start()) debugLog.add("${logStamp()} logcat couldn't be started here; the log below is mpv's own")
            thread(isDaemon = true, name = "debug-info") { refreshDebugInfo(generation) }
        }
    }

    private fun refreshDebugInfo(generation: Int) {
        deviceFacts = runCatching { DeviceDebugFacts.read(appContext) }.getOrElse { listOf("Device" to "? (${it.message})") }
        Log.i(TAG, "Debug mode on; " + deviceFacts.joinToString("; ") { (label, value) -> "$label: $value" })
        while (debugMode && debugGeneration == generation) {
            val facts = runCatching { playerFacts() }.getOrElse { listOf("Player" to "? (${it.message})") }
            if (debugGeneration != generation) return
            _debugInfo.value = PlayerDebugInfo(facts + deviceFacts, debugLog.tail(DEBUG_PANEL_LINES), logSource())
            Thread.sleep(DEBUG_REFRESH_MS)
        }
    }

    private fun logSource(): String = if (logcat.running) "logcat, this app" else "mpv's log"

    /** What mpv is doing right now, as the debug panel shows it. Read off the main thread. */
    private fun playerFacts(): List<Pair<String, String>> {
        fun text(name: String) = mpv.getPropertyString(name)?.takeIf { it.isNotEmpty() } ?: "-"
        fun number(name: String) = mpv.getPropertyDouble(name)?.let { "%.3f".format(Locale.US, it) } ?: "-"
        val now = SystemClock.elapsedRealtime()
        val position = mpv.getPropertyDouble("time-pos")
        val last = debugPosition
        if (position == null || last == null || kotlin.math.abs(position - last) >= 0.05) {
            debugPosition = position
            debugPositionSince = now
        }
        val unchanged = (now - debugPositionSince) / 1000
        val options = "ao=${text("ao")} audio-spdif=${text("audio-spdif")} audio-channels=${text("audio-channels")} " +
            "pcm-float=${text("audiotrack-pcm-float")} raw-passthrough=${text("audiotrack-raw-passthrough")}"
        // Most properties exist only while a file is open; reading them anyway fills the log with read errors.
        if (!_state.value.fileLoaded) {
            return listOf(
                "Position" to "no file open",
                "State" to "pause=${text("pause")} core-idle=${text("core-idle")} idle=${text("idle-active")}",
                "Audio options" to options,
                "Fallbacks" to fallbackNames,
            )
        }
        return listOf(
            "Position" to "${number("time-pos")} / ${number("duration")} s, audio-pts ${number("audio-pts")}, unchanged ${unchanged}s",
            "State" to "pause=${text("pause")} core-idle=${text("core-idle")} buffering=${text("paused-for-cache")} " +
                "seeking=${text("seeking")} eof=${text("eof-reached")} idle=${text("idle-active")}",
            "Audio out" to "${text("current-ao")} ${text("audio-out-params/format")} ${text("audio-out-params/samplerate")} Hz " +
                text("audio-out-params/hr-channels"),
            "Audio in" to "${text("audio-codec-name")} ${text("audio-params/format")} ${text("audio-params/samplerate")} Hz " +
                "${text("audio-params/hr-channels")} (aid ${text("aid")})",
            "Audio options" to options,
            "Video" to "${text("video-codec")} ${text("video-params/w")}x${text("video-params/h")} ${text("video-params/pixelformat")} " +
                "hwdec=${text("hwdec-current")} vo=${text("current-vo")} surface=" +
                if (surfaceAttached) "${surfaceWidth}x$surfaceHeight" else "none",
            // display-fps is left out: Android's mpv never knows it, and each read would log an error.
            "Frames" to "fps ${number("container-fps")} est ${number("estimated-vf-fps")}, sync ${text("video-sync")} " +
                "avsync ${number("avsync")}, drops ${text("frame-drop-count")}/${text("decoder-frame-drop-count")} " +
                "delayed ${text("vo-delayed-frame-count")}",
            "Cache" to "${number("demuxer-cache-duration")} s, ${text("file-format")}, network=${text("demuxer-via-network")}",
            "Fallbacks" to fallbackNames,
        )
    }

    override fun saveDebugReport(header: List<String>): String? {
        if (!debugMode) return null
        val facts = runCatching { playerFacts() }.getOrElse { listOf("Player" to "? (${it.message})") } + deviceFacts
        val text = DebugLog.report(header, facts, logSource(), debugLog.all())
        val name = "yarmiplaytv-debug-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.txt"
        return DebugReportFile.save(appContext, name, text)
    }

    /** The time as logcat's `-v time` prints it, for lines that don't come from logcat. */
    private fun logStamp(): String = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())

    /**
     * The certificates Android trusts (the system's and any the user added) as a PEM file for mpv's tls-ca-file;
     * null when there are none or they can't be read.
     */
    private fun writeTrustedCertificates(configDir: File): File? = runCatching {
        val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val certificates = store.aliases().toList().mapNotNull { store.getCertificate(it) as? X509Certificate }
        val pem = TrustedCertificates.pem(certificates)
        if (pem.isEmpty()) return@runCatching null
        val target = File(configDir, "trusted-certificates.pem")
        val temp = File(configDir, "trusted-certificates.pem.tmp")
        temp.writeText(pem)
        if (!temp.renameTo(target)) error("couldn't replace ${target.path}")
        target
    }.onFailure { Log.w(TAG, "Streams play without certificate checks: ${it.message}") }.getOrNull()

    /**
     * libass needs the real italic and bold faces. The bundled Roboto family is copied next to the config;
     * a system font is only a fallback when those files are missing.
     */
    private fun prepareFonts(configDir: File): File {
        val dir = File(configDir, "fonts")
        val installed = runCatching { RobotoFonts.install(dir) }.getOrNull()
        if (installed != null && File(dir, "Roboto-Italic.ttf").isFile) return dir
        dir.mkdirs()
        val target = File(dir, "Roboto-Regular.ttf")
        if (!target.exists()) {
            val candidates = listOf("/system/fonts/Roboto-Regular.ttf", "/system/fonts/RobotoStatic-Regular.ttf", "/system/fonts/DroidSans.ttf")
            candidates.map(::File).firstOrNull { it.exists() }?.let { src -> runCatching { src.copyTo(target) } }
        }
        return dir
    }

    // --- Surface ---------------------------------------------------------------

    override val surfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            mpv.attachSurface(holder.surface)
            mpv.setOptionString("force-window", "yes")
            mpv.setPropertyString("vo", "gpu")
            mpv.setPropertyString("vid", "auto")
            surface = holder.surface
            surfaceAttached = true
            refreshVisualizer()
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            surfaceWidth = width
            surfaceHeight = height
            // mpv takes its core lock for this. A resize while the core starts a MediaCodec decoder (the portrait
            // strip grows when a portrait video's size arrives) left the main thread waiting on a core that waited
            // on the surface: the app froze. Set it on its own thread instead; only the latest size is applied.
            if (pendingSurfaceSize.getAndSet("${width}x$height") == null) {
                surfaceSizeThread.execute {
                    val size = pendingSurfaceSize.getAndSet(null) ?: return@execute
                    synchronized(surfaceSizeLock) { if (!destroyed) mpv.setPropertyString("android-surface-size", size) }
                }
            }
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            surfaceAttached = false
            surface = null
            // Drop the spectrum before the surface goes away, so its frames are not left unconsumed.
            refreshVisualizer()
            // Without a surface the MediaCodec decoder can't drain its output and mpv's core spins
            // in it holding the lock (the next main-thread mpv call then ANRs), so drop video until
            // a surface is back; audio keeps playing.
            mpv.setPropertyString("vid", "no")
            mpv.setPropertyString("vo", "null")
            mpv.setPropertyString("force-window", "no")
            mpv.detachSurface()
        }
    }

    // --- Commands ----------------------------------------------------------------

    override fun load(url: String, mediaTitle: String?, startPaused: Boolean, startPosition: Double) {
        val now = SystemClock.elapsedRealtime()
        currentUrl = url
        appliedAid = null
        ac4.reset()
        stall.reset()
        pendingStartPaused = startPaused
        cachedPaused = startPaused
        synchronized(controlLock) { bumpControl() }
        cachedPosition = startPosition
        cachedPositionAt = now
        userSeekedFlag = false
        lastSeekTarget = startPosition
        lastSeekAt = now
        signals.reset()
        resetPresentation()
        _state.update { PlaybackState(url = url, paused = startPaused, position = startPosition) }
        _tracks.value = emptyList()
        mpv.setPropertyBoolean("pause", startPaused)
        mpv.setPropertyString("vid", if (surfaceAttached) "auto" else "no")
        // Properties, not loadfile's option list: a comma in the title (or the option-argument
        // position, which moved in mpv 0.38) makes that list fail and the file never opens.
        mpv.setPropertyString("force-media-title", mediaTitle ?: "")
        mpv.setPropertyString("start", if (startPosition > 0) startPosition.toString() else "none")
        // Drop the capture flag before clearing the message, so a late line from the previous file
        // cannot refill openError after this load has started.
        captureOpenError = false
        openError = null
        val target = mpvTarget(url)
        // Checked unless mpvTarget put an address in place of the name (the certificate is for the name). The
        // certificate file is only given while checking, so a problem with it can't stop an unchecked stream.
        val verify = tls.begin(url, target)
        mpv.setPropertyString("tls-ca-file", if (verify) trustedCertificates?.path.orEmpty() else "")
        mpv.setPropertyString("tls-verify", if (verify) "yes" else "no")
        lastLoad = LoadRequest(url, mediaTitle, startPaused, startPosition)
        latestLoad = ++loadsIssued
        mpv.command(arrayOf("loadfile", target, "replace"))
    }

    /**
     * mpv can't open Android content:// URIs, so hand it a file descriptor instead; mpv closes it
     * when the file is unloaded (fdclose://). file:// URLs become plain paths. mpv's internal protocols
     * (fdclose:// and the like) are only ever built here, never taken from the caller: such an address
     * fails to open like any other unplayable one.
     */
    private fun mpvTarget(url: String): String = when {
        MediaUrls.isInternalProtocol(url) -> {
            Log.w(TAG, "Refusing mpv-internal address ${MediaUrls.redact(url)}")
            MediaUrls.REFUSED_TARGET
        }
        url.startsWith("content://") -> runCatching {
            val pfd = appContext.contentResolver.openFileDescriptor(Uri.parse(url), "r") ?: error("no descriptor")
            "fdclose://${pfd.detachFd()}"
        }.getOrElse {
            Log.w(TAG, MediaUrls.redact("Cannot open $url: ${it.message}"))
            openError = if (it is SecurityException) "No permission to read this file" else it.message
            url
        }
        url.startsWith("file://") -> Uri.parse(url).path ?: url
        else -> StreamRoutes.route(url)
    }

    override fun stop() {
        currentUrl = null
        appliedAid = null
        ac4.reset()
        latestLoad = -1
        userSeekedFlag = false
        synchronized(controlLock) { bumpControl() }
        resetPresentation()
        mpv.command(arrayOf("stop"))
        _state.value = PlaybackState()
        _tracks.value = emptyList()
    }

    override fun setPaused(paused: Boolean) = synchronized(controlLock) {
        snapshotPosition()
        cachedPaused = paused
        _state.update { it.copy(paused = paused) }
        mpv.setPropertyBoolean("pause", paused)
        bumpControl()
    }

    override fun seek(position: Double) = performSeek(position, userInitiated = true)

    override fun seekFromSync(position: Double) = performSeek(position, userInitiated = false)

    private fun performSeek(position: Double, userInitiated: Boolean) = synchronized(controlLock) {
        val target = position.coerceAtLeast(0.0)
        val now = SystemClock.elapsedRealtime()
        if (userInitiated) undoPosition = currentPosition()
        userSeekedFlag = userInitiated
        lastSeekTarget = target
        lastSeekAt = now
        cachedPosition = target
        cachedPositionAt = now
        signals.position(now, seeking = true)
        _state.update { it.copy(position = target, seeking = true) }
        ac4.seekTo(target)
        mpv.command(arrayOf("seek", target.toString(), "absolute+exact"))
        bumpControl()
    }

    override fun seekRelative(offset: Double) {
        val dur = _state.value.duration
        val target = (currentPosition() + offset).let { if (dur > 0) it.coerceAtMost(dur - 1) else it }
        seek(target)
    }

    override fun setSpeed(speed: Double) = synchronized(controlLock) {
        snapshotPosition()
        cachedSpeed = speed
        mpv.setPropertyDouble("speed", speed)
        bumpControl()
    }

    override fun add(property: String, delta: Double) {
        mpv.command(arrayOf("add", property, delta.toString()))
    }

    override fun cycle(property: String, down: Boolean) {
        mpv.command(if (down) arrayOf("cycle", property, "down") else arrayOf("cycle", property))
    }

    override fun command(vararg args: String): Boolean {
        val rewritten = if (args.firstOrNull() == "sub-add" && args.size > 1) {
            arrayOf("sub-add", mpvTarget(args[1]), *args.drop(2).toTypedArray())
        } else {
            arrayOf(*args)
        }
        mpv.command(rewritten)
        return true
    }

    override fun markUserSeek() {
        userSeekedFlag = true
        acceptJump = true
        lastSeekAt = SystemClock.elapsedRealtime()
    }

    override fun seekUndoPosition(): Double? = undoPosition

    override fun setUserAudioDelay(seconds: Double) {
        audioDelay = seconds
        mpv.setPropertyDouble("audio-delay", seconds)
    }

    override fun userAudioDelay(): Double = audioDelay

    override fun propertyDouble(name: String): Double? = mpv.getPropertyDouble(name)

    override fun propertyString(name: String): String? = mpv.getPropertyString(name)

    override fun setAudioVisualizerColor(rgb: Int) {
        synchronized(vizLock) { commitVisualizer(visualizer.onColor(rgb)) }
    }

    @Volatile private var appliedSubtitleScale = SubtitleScale.DEFAULT

    override fun subtitleScale(): Double = appliedSubtitleScale

    override fun setSubtitleScale(scale: Double) {
        appliedSubtitleScale = scale
        mpv.setPropertyDouble("sub-scale", scale)
    }

    override fun selectTrack(type: TrackType, id: Int?) {
        if (type == TrackType.AUDIO) {
            ac4.onAudioSelected(id)
            return
        }
        mpv.setPropertyString(type.property, id?.toString() ?: "no")
        loadTracks()
    }

    /** Tells mpv which audio track to decode. Null is `no`, used while Android plays AC-4 itself. */
    private fun applyAid(id: Int?) {
        val value = id?.toString() ?: "no"
        if (appliedAid == value) return
        appliedAid = value
        mpv.setPropertyString("aid", value)
    }

    override fun showText(text: String, durationMs: Int) {
        osdUntil = SystemClock.elapsedRealtime() + durationMs
        mpv.command(arrayOf("show-text", text, durationMs.toString()))
    }

    /**
     * This libmpv has no image encoders, so the picture is copied from the surface mpv draws on: the video with
     * its subtitles, without the black bars beside it (subtitles can sit in the ones above and below). [subtitles]
     * can't leave them out here: they are part of the picture on the surface.
     */
    override fun screenshot(path: String, subtitles: Boolean): Boolean {
        val source = surface?.takeIf { it.isValid } ?: return false
        val width = surfaceWidth
        val height = surfaceHeight
        if (width <= 0 || height <= 0) return false
        if (SystemClock.elapsedRealtime() < osdUntil) {
            showText("", 1)
            Thread.sleep(OSD_CLEAR_MS)
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val copied = CountDownLatch(1)
        var result = PixelCopy.ERROR_UNKNOWN
        PixelCopy.request(source, bitmap, { result = it; copied.countDown() }, Handler(Looper.getMainLooper()))
        if (!copied.await(2, TimeUnit.SECONDS) || result != PixelCopy.SUCCESS) return false
        val left = (mpv.getPropertyInt("osd-dimensions/ml") ?: 0).coerceIn(0, width / 2)
        val right = (mpv.getPropertyInt("osd-dimensions/mr") ?: 0).coerceIn(0, width / 2)
        val picture = if (left + right in 1 until width) Bitmap.createBitmap(bitmap, left, 0, width - left - right, height) else bitmap
        // The file name says the format: PNG (lossless) unless it asks for a JPEG.
        val jpeg = path.endsWith(".jpg", ignoreCase = true) || path.endsWith(".jpeg", ignoreCase = true)
        return FileOutputStream(path).use {
            if (jpeg) picture.compress(Bitmap.CompressFormat.JPEG, 92, it) else picture.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    // --- Fast reads for the sync engine -------------------------------------------

    override val isFileLoaded: Boolean get() = _state.value.fileLoaded
    override val isPaused: Boolean get() = cachedPaused
    override val duration: Double get() = _state.value.duration
    override val userSeeked: Boolean get() = userSeekedFlag

    override fun currentPosition(): Double {
        val base = cachedPosition
        val s = _state.value
        if (cachedPaused || s.buffering || s.seeking || !s.fileLoaded) return base
        val elapsed = (SystemClock.elapsedRealtime() - cachedPositionAt) / 1000.0
        return base + elapsed.coerceIn(0.0, 1.0) * cachedSpeed
    }

    private fun snapshotPosition() {
        cachedPosition = currentPosition()
        cachedPositionAt = SystemClock.elapsedRealtime()
    }

    /**
     * mpv can report a property on the UI thread while Compose is in the middle of a frame. Writing the state then
     * asks for another layout inside that one. Posting the write lets the frame finish first. A report from mpv's
     * own thread is applied immediately; Compose picks that up on the next frame.
     */
    private fun publishState(transform: (PlaybackState) -> PlaybackState) {
        val write = Runnable { _state.update(transform) }
        if (Looper.myLooper() == Looper.getMainLooper()) mainHandler.post(write) else write.run()
    }

    private fun publishTracks(list: List<Track>) {
        val write = Runnable { _tracks.value = list }
        if (Looper.myLooper() == Looper.getMainLooper()) mainHandler.post(write) else write.run()
    }

    // --- mpv callbacks -------------------------------------------------------------

    override fun eventProperty(property: String) {
        if (property == "track-list") loadTracks()
        if (property == "chapter-list") loadChapters()
    }

    override fun eventProperty(property: String, value: Long) {
        when (property) {
            "width" -> publishState { if (it.audioOnly) it else it.copy(videoWidth = value.toInt()) }
            "height" -> publishState { if (it.audioOnly) it else it.copy(videoHeight = value.toInt()) }
        }
    }

    override fun eventProperty(property: String, value: Double) {
        when (property) {
            "time-pos" -> onTimePos(value)
            "duration" -> publishState { it.copy(duration = value) }
            "video-params/aspect" -> publishState { if (it.audioOnly) it else it.copy(displayAspect = value) }
            "speed" -> {
                cachedSpeed = value
                publishState { it.copy(speed = value) }
            }
            "demuxer-cache-duration" -> if (signals.cache(value, _state.value.buffering)) {
                publishState { it.copy(cacheSeconds = value) }
            }
        }
    }

    private fun onTimePos(value: Double) {
        val now = SystemClock.elapsedRealtime()
        if (_state.value.seeking && now - lastSeekAt < SEEK_SETTLE_MS && kotlin.math.abs(value - lastSeekTarget) > UNINITIATED_JUMP_THRESHOLD) {
            return
        }
        if (_state.value.fileLoaded && !openingLatest && !_state.value.seeking) {
            val elapsed = ((now - cachedPositionAt) / 1000.0).coerceAtLeast(0.0)
            val expectedMax = cachedPosition + (if (cachedPaused) 0.0 else elapsed * cachedSpeed)
            val nearRecentSeek = now - lastSeekAt < SEEK_SETTLE_MS && kotlin.math.abs(value - lastSeekTarget) <= UNINITIATED_JUMP_THRESHOLD
            val jump = value < cachedPosition - UNINITIATED_JUMP_THRESHOLD || value > expectedMax + UNINITIATED_JUMP_THRESHOLD
            if (acceptJump && jump) {
                acceptJump = false
                userSeekedFlag = true
                lastSeekTarget = value
                lastSeekAt = now
            } else if (!nearRecentSeek && jump) {
                val from = currentPosition()
                userSeekedFlag = false
                _events.tryEmit(PlayerEvent.UninitiatedJump(currentUrl, from, value))
            }
        }
        cachedPosition = value
        cachedPositionAt = now
        if (signals.position(now)) publishState { it.copy(position = value) }
    }

    override fun eventProperty(property: String, value: Boolean) {
        when (property) {
            "pause" -> {
                if (value != cachedPaused) snapshotPosition()
                cachedPaused = value
                publishState { it.copy(paused = value) }
            }
            "paused-for-cache" -> {
                snapshotPosition()
                publishState { it.copy(buffering = value) }
            }
            "seeking" -> {
                if (!value) cachedPositionAt = SystemClock.elapsedRealtime()
                publishState { it.copy(seeking = value) }
            }
            "eof-reached" -> publishState { it.copy(eofReached = value) }
        }
    }

    override fun eventProperty(property: String, value: String) {
        when (property) {
            "video-codec" -> publishState { if (it.audioOnly) it else it.copy(videoCodec = value) }
            "hwdec-current" -> publishState { if (it.audioOnly) it else it.copy(hwdec = value) }
        }
    }

    override fun event(eventId: Int) {
        when (eventId) {
            MpvEvent.MPV_EVENT_START_FILE -> openingLatest = ++filesStarted == latestLoad
            MpvEvent.MPV_EVENT_FILE_LOADED -> {
                openingLatest = false
                val now = SystemClock.elapsedRealtime()
                val duration = mpv.getPropertyDouble("duration") ?: 0.0
                val position = mpv.getPropertyDouble("time-pos") ?: cachedPosition
                cachedPosition = position
                cachedPositionAt = now
                lastSeekTarget = position
                lastSeekAt = now
                acceptVisualizer = true
                signals.reset()
                publishState { it.copy(fileLoaded = true, duration = duration, position = position, eofReached = false) }
                loadTracks()
                currentUrl?.let { _events.tryEmit(PlayerEvent.FileLoaded(it, duration)) }
            }
            MpvEvent.MPV_EVENT_PLAYBACK_RESTART -> {
                // The position was frozen while seeking; extrapolate from now, not from when the seek was issued.
                if (_state.value.seeking) cachedPositionAt = SystemClock.elapsedRealtime()
                publishState { it.copy(seeking = false) }
            }
        }
    }

    /**
     * libmpv 1.1.0 delivers end-of-file here. [MPVLib.event] no longer sees [MpvEvent.MPV_EVENT_END_FILE], so
     * playlist advance, Syncplay and open errors all depend on this callback. [reason] is an
     * [MPVLib.MpvEndFileReason] and [error] is an mpv error code, negative when the open failed.
     */
    override fun eventEndFile(reason: Int, error: Int) {
        publishState { it.copy(fileLoaded = false) }
        val failedToOpen = openingLatest && filesStarted == latestLoad
        openingLatest = false
        // Ended before loading and not replaced or stopped since: opening failed. mpv often only
        // logs the reason at verbose level (stream/ffmpeg), so the error-log path below misses it.
        // A stop, quit or redirect is not an open error; EOF and ERROR of a file that never loaded are.
        val stopped = reason == MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_STOP ||
            reason == MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_QUIT ||
            reason == MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_REDIRECT
        if (failedToOpen && !stopped) {
            if (error < 0) Log.w(TAG, "Couldn't open the file (mpv error $error)")
            reportOpenFailure(currentUrl, openError ?: "Couldn't open the file")
        }
    }

    /**
     * mpv's log can say why a file didn't open a moment after END_FILE, so the reason is read a little later: a
     * certificate that couldn't be verified names its host for the app to ask about.
     */
    private fun reportOpenFailure(url: String?, reason: String) {
        val issued = loadsIssued
        // cplayer may log the real reason during this window. It is not an EndFile by itself.
        captureOpenError = true
        mainHandler.postDelayed({
            val request = lastLoad
            when {
                // Another file (or the same one again) was loaded meanwhile: this failure is no longer news.
                issued != loadsIssued -> Unit
                tls.retryUnchecked() && request != null && request.url == url -> {
                    captureOpenError = false
                    Log.w(TAG, "The trusted certificates couldn't be loaded; opening without checking certificates")
                    load(request.url, request.mediaTitle, request.startPaused, request.startPosition)
                }
                else -> {
                    val host = tls.rejectedHost()
                    val why = if (host != null) "$host's certificate can't be verified" else (openError ?: reason)
                    captureOpenError = false
                    _events.tryEmit(PlayerEvent.EndFile(url, why, untrustedHost = host))
                }
            }
        }, LOG_GRACE_MS)
    }

    /** True while a file is still opening, or the open-failure grace window is waiting for a cplayer line. */
    @Volatile private var captureOpenError = false

    private var lastLogLine = ""
    private var lastLogAt = 0L

    override fun logMessage(prefix: String, level: Int, text: String) {
        val line = text.trimEnd()
        tls.onLog(line)
        if (level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_WARN) {
            val now = SystemClock.elapsedRealtime()
            if (line == lastLogLine && now - lastLogAt < 1_000L) return
            lastLogLine = line
            lastLogAt = now
            Log.w(TAG, MediaUrls.redact("[$prefix] $line"))
            _events.tryEmit(PlayerEvent.Log(prefix, level, line))
            // A cplayer error is not the file ending. sub-add and other mid-playback failures log here too.
            // While the file is still opening, keep the line so reportOpenFailure can say why after the TLS grace.
            if (prefix == "cplayer" && level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_ERROR &&
                openError == null && (openingLatest || captureOpenError)
            ) {
                openError = line
            }
            if (level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_ERROR && _state.value.audioVisualizer && lavfiRejected(line)) {
                giveUpOnVisualizer()
            }
        } else if (level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_INFO) {
            Log.i(TAG, MediaUrls.redact("[$prefix] $line"))
        }
        // libmpv's JNI layer already writes every line, verbose ones too, to logcat (as "[prefix:level]"), so the
        // logcat follower has them. Without logcat the kept log is mpv's own lines.
        if (debugMode && !logcat.running && level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_V) {
            debugLog.add("${logStamp()} ${levelLetter(level)}/$TAG: [$prefix] $line")
        }
    }

    private fun levelLetter(level: Int): Char = when {
        level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_ERROR -> 'E'
        level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_WARN -> 'W'
        level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_INFO -> 'I'
        else -> 'D'
    }

    private fun loadChapters() {
        val count = mpv.getPropertyInt("chapter-list/count") ?: 0
        val chapters = (0 until count).mapNotNull { i ->
            Chapter(mpv.getPropertyString("chapter-list/$i/title"), mpv.getPropertyDouble("chapter-list/$i/time") ?: return@mapNotNull null)
        }
        publishState { it.copy(chapters = chapters) }
    }

    private fun loadTracks() {
        val count = mpv.getPropertyInt("track-list/count") ?: 0
        val list = (0 until count).mapNotNull { i ->
            val type = when (mpv.getPropertyString("track-list/$i/type")) {
                "video" -> TrackType.VIDEO
                "audio" -> TrackType.AUDIO
                "sub" -> TrackType.SUBTITLE
                else -> return@mapNotNull null
            }
            Track(
                id = mpv.getPropertyInt("track-list/$i/id") ?: return@mapNotNull null,
                type = type,
                title = mpv.getPropertyString("track-list/$i/title"),
                language = mpv.getPropertyString("track-list/$i/lang"),
                codec = mpv.getPropertyString("track-list/$i/codec"),
                selected = mpv.getPropertyBoolean("track-list/$i/selected") ?: false,
                isDefault = mpv.getPropertyBoolean("track-list/$i/default") ?: false,
                isExternal = mpv.getPropertyBoolean("track-list/$i/external") ?: false,
                image = (mpv.getPropertyBoolean("track-list/$i/albumart") ?: false) ||
                    (mpv.getPropertyBoolean("track-list/$i/image") ?: false),
            )
        }
        val url = currentUrl
        mainHandler.post { ac4.onMpvTracks(list, url) }
    }

    /** Publishes the track list after AC-4 rows and the fallback choice have been applied. */
    private fun showTracks(list: List<Track>) {
        val ordered = list.withExternalSubtitlesFirst()
        latestTracks = ordered
        publishTracks(ordered)
        val only = AudioOnly.isAudioOnly(list)
        val title = if (only) MediaTags.title { mpv.getPropertyString(it) } else null
        val artist = if (only) MediaTags.artist { mpv.getPropertyString(it) } else null
        publishState { it.withAudioPresentation(list, title, artist, visualizer = it.audioVisualizer && only) }
        refreshVisualizer()
        val url = currentUrl
        if (only && url != null && coverFor != url) scheduleCover(url) else if (!only) {
            coverGeneration++
            coverFor = null
            _cover.value = null
        }
    }

    /**
     * The same lavfi graph the desktop player uses. It is installed only when this process's
     * libavfilter contains the filters and mpv accepts the property. A rejected graph is cleared
     * immediately and the screen falls back to the idle bars, so playback is not left waiting on it.
     * Voice chat never goes through this player. Cover art is read beside playback, not through it.
     */
    private fun readFilterLibrary(): ByteArray? = runCatching {
        val file = File(appContext.applicationInfo.nativeLibraryDir, "libavfilter.so")
        if (!file.isFile || file.length() > 8_000_000L) null else file.readBytes()
    }.getOrNull()

    private fun commitVisualizer(command: VisualizerCommand) {
        val showing = visualizer.commit(command) { graph -> applyGraph(graph) }
        if (showing != null) publishState { it.copy(audioVisualizer = showing) }
    }

    private fun applyGraph(graph: String): Boolean {
        if (graph.isEmpty()) {
            clearLavfi()
            return true
        }
        if (!LavfiProbe.supports(filterLibrary, graph)) return false
        val before = mpv.getPropertyString("lavfi-complex").orEmpty()
        if (before == graph) return true
        mpv.setPropertyString("lavfi-complex", graph)
        val after = mpv.getPropertyString("lavfi-complex").orEmpty()
        // A rejected set leaves the previous value. A value mpv accepts may be rewritten.
        val accepted = after == graph || (after != before && after.isNotEmpty())
        if (!accepted) {
            if (after.isNotEmpty()) clearLavfi()
            return false
        }
        return after.isNotEmpty()
    }

    /**
     * Drops the spectrum graph and puts the audio track back.
     * The graph owns `[aidN]`. Clearing it leaves `aid` unset, so playback stays silent.
     */
    private fun clearLavfi() {
        if (mpv.getPropertyString("lavfi-complex").orEmpty().isNotEmpty()) {
            mpv.setPropertyString("lavfi-complex", "")
        }
        restoreAudioTrack()
    }

    /** Re-selects the audio track the graph had taken. Setting the same id again can be a no-op. */
    private fun restoreAudioTrack() {
        val value = aidAfterLavfiClear(appliedAid)
        if (value == "no") {
            mpv.setPropertyString("aid", "no")
            return
        }
        mpv.setPropertyString("aid", "no")
        mpv.setPropertyString("aid", value)
    }

    private fun refreshVisualizer() {
        val tracks = if (acceptVisualizer) latestTracks else emptyList()
        synchronized(vizLock) { commitVisualizer(visualizer.onTracks(tracks, canRender = acceptVisualizer && surfaceAttached)) }
    }

    /** Drops a graph from the previous file before the next one opens, and forgets its cover. */
    private fun resetPresentation() {
        acceptVisualizer = false
        latestTracks = emptyList()
        coverGeneration++
        coverFor = null
        _cover.value = null
        synchronized(vizLock) { commitVisualizer(visualizer.onNewFile()) }
    }

    /** A graph mpv accepted and then could not build. The idle animation takes over for this file. */
    private fun lavfiRejected(text: String): Boolean =
        text.contains("No such filter", ignoreCase = true) ||
            text.contains("Error initializing", ignoreCase = true) ||
            text.contains("parsing failed", ignoreCase = true) ||
            text.contains("failed to configure", ignoreCase = true)

    private fun giveUpOnVisualizer() {
        synchronized(vizLock) {
            visualizer.giveUp()
            clearLavfi()
        }
        publishState { it.copy(audioVisualizer = false) }
    }

    private fun scheduleCover(url: String?) {
        val generation = ++coverGeneration
        coverFor = url
        _cover.value = null
        if (url == null) return
        thread(isDaemon = true, name = "cover-art") {
            val bytes = coverPrefix(url) ?: return@thread
            if (generation != coverGeneration) return@thread
            val tags = EmbeddedMedia.read(bytes)
            if (generation != coverGeneration) return@thread
            if (tags.picture != null) _cover.value = tags.picture
            if (tags.title == null && tags.artist == null) return@thread
            publishState { current ->
                if (!current.audioOnly || generation != coverGeneration) current
                else current.copy(
                    mediaTitle = current.mediaTitle ?: tags.title?.takeIf { it.isNotBlank() },
                    mediaArtist = current.mediaArtist ?: tags.artist?.takeIf { it.isNotBlank() },
                )
            }
        }
    }

    private fun coverPrefix(url: String): ByteArray? {
        EmbeddedMedia.readPrefix(url)?.let { return it }
        if (!url.startsWith("content://")) return null
        return runCatching {
            appContext.contentResolver.openInputStream(Uri.parse(url))?.use {
                EmbeddedMedia.readPrefix(it, EmbeddedMedia.PREFIX_BYTES)
            }
        }.getOrNull()
    }

    fun destroy() {
        synchronized(surfaceSizeLock) { destroyed = true }
        surfaceSizeThread.shutdown()
        setDebugMode(false)
        mainHandler.removeCallbacksAndMessages(null)
        mpv.removeObserver(this)
        mpv.removeLogObserver(this)
        mpv.destroy()
    }

    companion object {
        private const val TAG = "mpv"
        /** Long enough for mpv to draw a frame without the message it was showing. */
        private const val OSD_CLEAR_MS = 150L
        private const val SEEK_SETTLE_MS = 1_500L
        private const val UNINITIATED_JUMP_THRESHOLD = 1.0
        private const val LOG_GRACE_MS = 250L
        private const val STALL_POLL_MS = 1_000L
        private const val FALLBACK_MESSAGE_MS = 5_000
        private const val DEBUG_REFRESH_MS = 1_000L
        private const val DEBUG_PANEL_LINES = 80
        /** A logcat line ([LogcatTail], `-v time`) that is this player's copy of an mpv line: tag mpv, "[prefix] ". */
        private val OWN_MPV_COPY = Regex("""^\S+ \S+ [VDIWEF]/$TAG\s*\(\s*\d+\): \[[^\]:]+\] """)
    }
}
