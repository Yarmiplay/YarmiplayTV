package com.yarmiplaytv.player.desktop

import com.yarmiplaytv.player.aidAfterLavfiClear
import com.yarmiplaytv.player.AudioOnly
import com.yarmiplaytv.player.AudioVisualizerController
import com.yarmiplaytv.player.PlaybackSignals
import com.yarmiplaytv.player.VisualizerProfile
import com.yarmiplaytv.player.commit
import com.yarmiplaytv.player.Chapter
import com.yarmiplaytv.player.EmbeddedMedia
import com.yarmiplaytv.player.MediaTags
import com.yarmiplaytv.player.MediaUrls
import com.yarmiplaytv.player.PlaybackState
import com.yarmiplaytv.player.Player
import com.yarmiplaytv.player.PlayerEvent
import com.yarmiplaytv.player.StreamRoutes
import com.yarmiplaytv.player.RobotoFonts
import com.yarmiplaytv.player.SubtitleScale
import com.yarmiplaytv.player.withExternalSubtitlesFirst
import com.yarmiplaytv.player.TlsCheck
import com.yarmiplaytv.player.Track
import com.yarmiplaytv.player.TrackType
import com.yarmiplaytv.player.VisualizerCommand
import com.yarmiplaytv.player.withAudioPresentation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.net.URI
import java.nio.file.Paths
import java.util.concurrent.atomic.AtomicLong

data class DesktopMpvOptions(
    /**
     * mpv --hwdec value. Prefer `auto-copy` with the GL→CPU readback path so NVDEC/D3D11
     * decode stays predictable on mid-range Windows GPUs; `no` forces software.
     */
    val hwdec: String = "auto-copy",
    val audioLanguages: String = "",
    val subtitleLanguages: String = "eng,en",
    val cacheMegabytes: Int = 128,
    /** "auto" (GPU, falling back to software), "gl" or "sw". */
    val render: String = System.getProperty("yarmiplaytv.render") ?: "auto",
    val logLevel: String = "warn",
    /**
     * Cap the longest edge of the GL FBO / PBO readback (pixels). 0 = uncapped.
     * Default 1920 keeps 4K windows from reading back 4K BGRA every frame.
     */
    val maxRenderEdge: Int = 1920,
    /** When true: smaller FBO (1280), lighter demux cache, software-leaning defaults. */
    val lowEnd: Boolean = false,
)

/**
 * libmpv-backed [Player] for the desktop app. Video goes through the render API into [renderer], which the UI
 * draws with [VideoSurface]. Like the Android player, the caches below are updated both from mpv's event
 * thread and immediately when a command is issued, so reads always reflect the last requested state.
 */
class DesktopMpvPlayer(
    options: DesktopMpvOptions = DesktopMpvOptions(),
    refreshRateHz: () -> Double = ::defaultRefreshRate,
) : Player, AutoCloseable {
    private val effectiveOptions = effective(options)

    private val core = MpvCore(
        mpvOptions(effectiveOptions, RobotoFonts.install(File(System.getProperty("java.io.tmpdir"), "yarmiplaytv-roboto"))),
        logLevel = effectiveOptions.logLevel,
    )

    val renderer: VideoRenderer = VideoRenderer.create(
        core.lib,
        core.handle,
        effectiveOptions.render,
        maxRenderEdge = effectiveOptions.maxRenderEdge,
    ) {
        System.err.println("mpv: GPU renderer unavailable, using software: ${it.message}")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val compensator = LatencyCompensator(core, renderer, refreshRateHz)

    private val _state = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()
    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    override val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()
    private val _events = MutableSharedFlow<PlayerEvent>(extraBufferCapacity = 64)
    override val events: SharedFlow<PlayerEvent> = _events.asSharedFlow()
    private val _volume = MutableStateFlow(100.0)
    /** mpv volume in percent (0-130). */
    val volume: StateFlow<Double> = _volume.asStateFlow()
    private val _muted = MutableStateFlow(false)
    /** mpv's mute, which keeps [volume] for when it's turned off again. */
    val muted: StateFlow<Boolean> = _muted.asStateFlow()
    private val _cover = MutableStateFlow<ByteArray?>(null)
    override val coverArt: StateFlow<ByteArray?> = _cover.asStateFlow()
    private val visualizer = AudioVisualizerController(
        if (effectiveOptions.lowEnd || renderer.isSoftwareRasterizer) VisualizerProfile.LIGHT else VisualizerProfile.STANDARD,
    )
    private val signals = PlaybackSignals()
    private val vizLock = Any()
    private var latestTracks: List<Track> = emptyList()
    /** False from load/stop until FILE_LOADED, so a stale track list cannot install the spectrum on the next file. */
    @Volatile private var acceptVisualizer = false
    @Volatile private var coverGeneration = 0
    private var coverFor: String? = null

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
    @Volatile private var lastSeekAt = 0L
    @Volatile private var lastSeekTarget = 0.0
    @Volatile private var currentUrl: String? = null
    /** See MpvPlayer: counting loadfiles and START_FILEs tells whether the file mpv is opening is the latest load. */
    @Volatile private var loadsIssued = 0
    @Volatile private var latestLoad = 0
    private var filesStarted = 0
    private var openingLatest = false
    @Volatile private var openError: String? = null
    /** Whether the file being opened checks its HTTPS certificate, and whether that check is why it didn't open. */
    private val tls = TlsCheck()
    /** The last [load]'s arguments, to open the file again unchecked when the trust store itself failed. */
    @Volatile private var lastLoad: LoadRequest? = null
    /** The audio track chosen with [selectTrack]. Null until one is, so a cleared graph falls back to `auto`. */
    @Volatile private var explicitAid: String? = null

    private data class LoadRequest(val url: String, val mediaTitle: String?, val startPaused: Boolean, val startPosition: Double)

    init {
        listOf(
            "time-pos" to LibMpv.FORMAT_DOUBLE,
            "duration" to LibMpv.FORMAT_DOUBLE,
            "pause" to LibMpv.FORMAT_FLAG,
            "paused-for-cache" to LibMpv.FORMAT_FLAG,
            "seeking" to LibMpv.FORMAT_FLAG,
            "eof-reached" to LibMpv.FORMAT_FLAG,
            "speed" to LibMpv.FORMAT_DOUBLE,
            "volume" to LibMpv.FORMAT_DOUBLE,
            "mute" to LibMpv.FORMAT_FLAG,
            "demuxer-cache-duration" to LibMpv.FORMAT_DOUBLE,
            "track-list" to LibMpv.FORMAT_NONE,
            "chapter-list" to LibMpv.FORMAT_NONE,
            "video-codec" to LibMpv.FORMAT_STRING,
            "hwdec-current" to LibMpv.FORMAT_STRING,
            "width" to LibMpv.FORMAT_INT64,
            "height" to LibMpv.FORMAT_INT64,
            "video-params/aspect" to LibMpv.FORMAT_DOUBLE,
            "frame-drop-count" to LibMpv.FORMAT_INT64,
            "decoder-frame-drop-count" to LibMpv.FORMAT_INT64,
            "avsync" to LibMpv.FORMAT_DOUBLE,
        ).forEach { (name, format) -> core.observe(name, format) }
        core.startEvents(::onEvent)
        compensator.start(scope)
    }

    // --- Commands ----------------------------------------------------------------

    override fun load(url: String, mediaTitle: String?, startPaused: Boolean, startPosition: Double) {
        val now = System.nanoTime()
        currentUrl = url
        explicitAid = null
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
        core.setFlag("pause", startPaused)
        // Per-file options as properties rather than loadfile's option argument, whose position changed in mpv 0.38.
        core.setString("force-media-title", mediaTitle ?: "")
        core.setString("start", if (startPosition > 0) startPosition.toString() else "none")
        // Drop the capture flag before clearing the message, so a late line from the previous file
        // cannot refill openError after this load has started.
        captureOpenError = false
        openError = null
        MpvBackgroundLoad.setPlayerActive(true)
        val target = mpvTarget(url)
        // Checked unless mpvTarget put an address in place of the name (the certificate is for the name).
        core.setString("tls-verify", if (tls.begin(url, target)) "yes" else "no")
        lastLoad = LoadRequest(url, mediaTitle, startPaused, startPosition)
        latestLoad = ++loadsIssued
        core.command("loadfile", target, "replace")
    }

    /**
     * file:// URIs become plain paths; a missing local file is reported as such instead of mpv's generic error.
     * mpv's internal protocols (fdclose://, edl:// and the like) are never taken from the caller: such an address
     * fails to open like any other unplayable one.
     */
    private fun mpvTarget(url: String): String {
        if (MediaUrls.isInternalProtocol(url)) {
            System.err.println("mpv: refusing mpv-internal address ${MediaUrls.redact(url)}")
            return MediaUrls.REFUSED_TARGET
        }
        if (!url.startsWith("file:")) return StreamRoutes.route(url)
        val path = runCatching { Paths.get(URI(url)).toString() }.getOrElse { return url }
        if (!File(path).isFile) openError = "File not found"
        return path
    }

    override fun stop() {
        currentUrl = null
        explicitAid = null
        latestLoad = -1
        userSeekedFlag = false
        synchronized(controlLock) { bumpControl() }
        resetPresentation()
        core.command("stop")
        _state.value = PlaybackState()
        _tracks.value = emptyList()
    }

    override fun setPaused(paused: Boolean) = synchronized(controlLock) {
        snapshotPosition()
        cachedPaused = paused
        _state.update { it.copy(paused = paused) }
        // Async: a busy core (opening, buffering, seeking) must not block the caller.
        core.setFlagAsync("pause", paused)
        bumpControl()
    }

    override fun seek(position: Double) = performSeek(position, userInitiated = true)

    override fun seekFromSync(position: Double) = performSeek(position, userInitiated = false)

    private fun performSeek(position: Double, userInitiated: Boolean) = synchronized(controlLock) {
        val target = position.coerceAtLeast(0.0)
        val now = System.nanoTime()
        if (userInitiated) undoPosition = currentPosition()
        userSeekedFlag = userInitiated
        lastSeekTarget = target
        lastSeekAt = now
        cachedPosition = target
        cachedPositionAt = now
        signals.position(now / 1_000_000, seeking = true)
        _state.update { it.copy(position = target, seeking = true) }
        core.commandAsync("seek", target.toString(), "absolute+exact")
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
        core.setDoubleAsync("speed", speed)
        bumpControl()
    }

    override fun add(property: String, delta: Double) {
        core.command("add", property, delta.toString())
    }

    override fun cycle(property: String, down: Boolean) {
        if (down) core.command("cycle", property, "down") else core.command("cycle", property)
    }

    override fun command(vararg args: String): Boolean {
        val rewritten = if (args.firstOrNull() == "sub-add" && args.size > 1) {
            arrayOf("sub-add", mpvTarget(args[1]), *args.drop(2).toTypedArray())
        } else {
            args
        }
        return core.command(*rewritten) >= 0
    }

    override fun markUserSeek() {
        userSeekedFlag = true
        acceptJump = true
        lastSeekAt = System.nanoTime()
    }

    override fun seekUndoPosition(): Double? = undoPosition

    override fun setUserAudioDelay(seconds: Double) {
        compensator.userAudioDelay = seconds
    }

    override fun userAudioDelay(): Double = compensator.userAudioDelay

    override fun propertyDouble(name: String): Double? = core.getDouble(name)

    override fun propertyString(name: String): String? = core.getString(name)

    override fun setAudioVisualizerColor(rgb: Int) {
        synchronized(vizLock) { commitVisualizer(visualizer.onColor(rgb)) }
    }

    @Volatile private var appliedSubtitleScale = SubtitleScale.DEFAULT

    override fun subtitleScale(): Double = appliedSubtitleScale

    override fun setSubtitleScale(scale: Double) {
        appliedSubtitleScale = scale
        core.setDouble("sub-scale", scale)
    }

    override fun selectTrack(type: TrackType, id: Int?) {
        if (type == TrackType.AUDIO) explicitAid = id?.toString() ?: "no"
        core.setString(type.property, id?.toString() ?: "no")
        loadTracks()
    }

    override fun showText(text: String, durationMs: Int) {
        core.command("show-text", text, durationMs.toString())
    }

    override fun screenshot(path: String, subtitles: Boolean): Boolean =
        core.command("screenshot-to-file", path, if (subtitles) "subtitles" else "video") >= 0 && File(path).length() > 0

    /** Also unmutes, since a muted player would ignore the new volume. */
    fun setVolume(percent: Double) {
        val value = percent.coerceIn(0.0, MAX_VOLUME)
        _volume.value = value
        core.setDouble("volume", value)
        if (_muted.value) setMuted(false)
    }

    fun changeVolume(delta: Double) = setVolume(_volume.value + delta)

    fun setMuted(muted: Boolean) {
        _muted.value = muted
        core.setFlag("mute", muted)
    }

    /** The user's audio delay in seconds, on top of the automatic display-latency compensation. */
    fun setAudioDelay(seconds: Double) = setUserAudioDelay(seconds)

    // --- Fast reads for the sync engine -------------------------------------------

    override val isFileLoaded: Boolean get() = _state.value.fileLoaded
    override val isPaused: Boolean get() = cachedPaused
    override val duration: Double get() = _state.value.duration
    override val userSeeked: Boolean get() = userSeekedFlag

    override fun currentPosition(): Double {
        val base = cachedPosition
        val s = _state.value
        if (cachedPaused || s.buffering || s.seeking || !s.fileLoaded) return base
        val elapsed = (System.nanoTime() - cachedPositionAt) / 1e9
        return base + elapsed.coerceIn(0.0, 1.0) * cachedSpeed
    }

    private fun snapshotPosition() {
        cachedPosition = currentPosition()
        cachedPositionAt = System.nanoTime()
    }

    // --- mpv events ------------------------------------------------------------------

    private fun onEvent(event: MpvEvent) {
        when (event) {
            is MpvEvent.PropertyChange -> onProperty(event.name, event.value)
            MpvEvent.StartFile -> openingLatest = ++filesStarted == latestLoad
            MpvEvent.FileLoaded -> {
                openingLatest = false
                val now = System.nanoTime()
                val duration = core.getDouble("duration") ?: 0.0
                val position = core.getDouble("time-pos") ?: cachedPosition
                cachedPosition = position
                cachedPositionAt = now
                lastSeekTarget = position
                lastSeekAt = now
                acceptVisualizer = true
                signals.reset()
                _state.update { it.copy(fileLoaded = true, duration = duration, position = position, eofReached = false) }
                loadTracks()
                currentUrl?.let { _events.tryEmit(PlayerEvent.FileLoaded(it, duration)) }
            }
            is MpvEvent.EndFile -> {
                _state.update { it.copy(fileLoaded = false) }
                MpvBackgroundLoad.setPlayerActive(false)
                val failedToOpen = openingLatest && filesStarted == latestLoad
                openingLatest = false
                if (failedToOpen) {
                    val reason = openError
                        ?: event.error.takeIf { it < 0 }?.let { "Couldn't open the file (${core.lib.mpv_error_string(it)})" }
                        ?: "Couldn't open the file"
                    reportOpenFailure(currentUrl, reason)
                }
            }
            MpvEvent.PlaybackRestart -> {
                if (_state.value.seeking) cachedPositionAt = System.nanoTime()
                _state.update { it.copy(seeking = false) }
            }
            is MpvEvent.Log -> onLog(event)
            else -> Unit
        }
    }

    private fun onProperty(name: String, value: Any?) {
        when (name) {
            "track-list" -> loadTracks()
            "chapter-list" -> loadChapters()
            "width" -> if (!_state.value.audioOnly) (value as? Long)?.let { v -> _state.update { it.copy(videoWidth = v.toInt()) } }
            "height" -> if (!_state.value.audioOnly) (value as? Long)?.let { v -> _state.update { it.copy(videoHeight = v.toInt()) } }
            "time-pos" -> (value as? Double)?.let(::onTimePos)
            "duration" -> (value as? Double)?.let { v -> _state.update { it.copy(duration = v) } }
            "video-params/aspect" -> if (!_state.value.audioOnly) _state.update { it.copy(displayAspect = (value as? Double) ?: 0.0) }
            "speed" -> (value as? Double)?.let { v ->
                cachedSpeed = v
                _state.update { it.copy(speed = v) }
            }
            "volume" -> (value as? Double)?.let { _volume.value = it }
            "mute" -> (value as? Boolean)?.let { _muted.value = it }
            "demuxer-cache-duration" -> (value as? Double)?.let { v ->
                if (signals.cache(v, _state.value.buffering)) _state.update { it.copy(cacheSeconds = v) }
            }
            "pause" -> (value as? Boolean)?.let { v ->
                if (v != cachedPaused) snapshotPosition()
                cachedPaused = v
                _state.update { it.copy(paused = v) }
            }
            "paused-for-cache" -> (value as? Boolean)?.let { v ->
                snapshotPosition()
                _state.update { it.copy(buffering = v) }
            }
            "seeking" -> (value as? Boolean)?.let { v ->
                if (!v) cachedPositionAt = System.nanoTime()
                _state.update { it.copy(seeking = v) }
            }
            "eof-reached" -> (value as? Boolean)?.let { v -> _state.update { it.copy(eofReached = v) } }
            "video-codec" -> if (!_state.value.audioOnly) _state.update { it.copy(videoCodec = value as? String) }
            "hwdec-current" -> if (!_state.value.audioOnly) _state.update { it.copy(hwdec = value as? String) }
            "frame-drop-count" -> (value as? Long)?.let { v ->
                if (v != _state.value.frameDrops) _state.update { it.copy(frameDrops = v) }
            }
            "decoder-frame-drop-count" -> (value as? Long)?.let { v ->
                if (v != _state.value.decoderFrameDrops) _state.update { it.copy(decoderFrameDrops = v) }
            }
            "avsync" -> (value as? Double)?.let { v ->
                if (signals.stats(System.nanoTime() / 1_000_000)) {
                    _state.update { it.copy(avSync = v, displayLatencyMs = compensator.appliedMs) }
                }
            }
        }
    }

    private fun onTimePos(value: Double) {
        val now = System.nanoTime()
        if (_state.value.seeking && now - lastSeekAt < SEEK_SETTLE_NS && kotlin.math.abs(value - lastSeekTarget) > UNINITIATED_JUMP_THRESHOLD) {
            return
        }
        if (_state.value.fileLoaded && !openingLatest && !_state.value.seeking) {
            val elapsed = ((now - cachedPositionAt) / 1e9).coerceAtLeast(0.0)
            val expectedMax = cachedPosition + (if (cachedPaused) 0.0 else elapsed * cachedSpeed)
            val nearRecentSeek = now - lastSeekAt < SEEK_SETTLE_NS && kotlin.math.abs(value - lastSeekTarget) <= UNINITIATED_JUMP_THRESHOLD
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
        if (signals.position(now / 1_000_000)) _state.update { it.copy(position = value) }
    }

    /**
     * mpv's log can say why a file didn't open a moment after END_FILE, so the reason is read a little later: a
     * certificate that couldn't be verified names its host for the app to ask about.
     */
    private fun reportOpenFailure(url: String?, reason: String) {
        val issued = loadsIssued
        // cplayer may log the real reason during this window. It is not an EndFile by itself.
        captureOpenError = true
        scope.launch {
            delay(LOG_GRACE_MS)
            // Another file (or the same one again) was loaded meanwhile: this failure is no longer news.
            if (issued != loadsIssued) return@launch
            captureOpenError = false
            val request = lastLoad
            if (tls.retryUnchecked() && request != null && request.url == url) {
                System.err.println("mpv: the trusted certificates couldn't be loaded; opening without checking certificates")
                load(request.url, request.mediaTitle, request.startPaused, request.startPosition)
                return@launch
            }
            val host = tls.rejectedHost()
            val why = if (host != null) "$host's certificate can't be verified" else (openError ?: reason)
            _events.tryEmit(PlayerEvent.EndFile(url, why, untrustedHost = host))
        }
    }

    /** True while a file is still opening, or the open-failure grace window is waiting for a cplayer line. */
    @Volatile private var captureOpenError = false

    private var lastLogLine = ""
    private var lastLogAt = 0L

    private fun onLog(event: MpvEvent.Log) {
        tls.onLog(event.text)
        val level = logLevel(event.level)
        if (level > LOG_WARN) return
        val now = System.nanoTime()
        if (event.text == lastLogLine && now - lastLogAt < 1_000_000_000L) return
        lastLogLine = event.text
        lastLogAt = now
        System.err.println(MediaUrls.redact("mpv [${event.prefix}] ${event.level}: ${event.text}"))
        _events.tryEmit(PlayerEvent.Log(event.prefix, level, event.text))
        // A cplayer error is not the file ending. sub-add and other mid-playback failures log here too.
        // While the file is still opening, keep the line so reportOpenFailure can say why after the TLS grace.
        if (event.prefix == "cplayer" && level <= LOG_ERROR && openError == null && (openingLatest || captureOpenError)) {
            openError = event.text
        }
        if (level <= LOG_ERROR && _state.value.audioVisualizer && lavfiRejected(event.text)) giveUpOnVisualizer()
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
        renderer.setVisualizerEdge(null)
        _state.update { it.copy(audioVisualizer = false) }
    }

    private fun commitVisualizer(command: VisualizerCommand) {
        val showing = visualizer.commit(command) { graph -> assignGraph(graph) }
        if (showing != null) {
            _state.update { it.copy(audioVisualizer = showing) }
            // The spectrum picture is only profile.longEdge pixels. Reading back the whole window
            // would upscale it on the GPU and copy that larger frame every tick.
            renderer.setVisualizerEdge(if (showing) visualizer.profile.longEdge else null)
        }
    }

    /**
     * Puts a spectrum graph on, or takes it off. An empty graph is the teardown: the audio track
     * the graph owned is selected again, or `auto` when none was chosen.
     */
    private fun assignGraph(graph: String): Boolean {
        if (graph.isEmpty()) {
            clearLavfi()
            return true
        }
        return core.setString("lavfi-complex", graph) >= 0
    }

    private fun clearLavfi() {
        if (!core.getString("lavfi-complex").isNullOrEmpty()) core.setString("lavfi-complex", "")
        restoreAudioTrack()
    }

    /** Re-selects the audio track the graph had taken. Setting the same id again can be a no-op. */
    private fun restoreAudioTrack() {
        val value = aidAfterLavfiClear(explicitAid)
        if (value == "no") {
            core.setString("aid", "no")
            return
        }
        core.setString("aid", "no")
        core.setString("aid", value)
    }

    private fun refreshVisualizer() {
        val tracks = if (acceptVisualizer) latestTracks else emptyList()
        synchronized(vizLock) { commitVisualizer(visualizer.onTracks(tracks, canRender = acceptVisualizer)) }
    }

    /** Drops a graph from the previous file before the next one opens, and forgets its cover. */
    private fun resetPresentation() {
        acceptVisualizer = false
        coverGeneration++
        coverFor = null
        _cover.value = null
        latestTracks = emptyList()
        synchronized(vizLock) { commitVisualizer(visualizer.onNewFile()) }
        renderer.setVisualizerEdge(null)
    }

    private fun scheduleCover(url: String?) {
        val generation = ++coverGeneration
        coverFor = url
        _cover.value = null
        if (url == null) return
        scope.launch(Dispatchers.IO) {
            val bytes = EmbeddedMedia.readPrefix(url) ?: return@launch
            if (generation != coverGeneration) return@launch
            val tags = EmbeddedMedia.read(bytes)
            if (generation != coverGeneration) return@launch
            if (tags.picture != null) _cover.value = tags.picture
            if (tags.title == null && tags.artist == null) return@launch
            _state.update { current ->
                if (!current.audioOnly || generation != coverGeneration) current
                else current.copy(
                    mediaTitle = current.mediaTitle ?: tags.title?.takeIf { it.isNotBlank() },
                    mediaArtist = current.mediaArtist ?: tags.artist?.takeIf { it.isNotBlank() },
                )
            }
        }
    }

    private fun loadChapters() {
        val count = core.getLong("chapter-list/count")?.toInt() ?: 0
        val chapters = (0 until count).mapNotNull { i ->
            Chapter(core.getString("chapter-list/$i/title"), core.getDouble("chapter-list/$i/time") ?: return@mapNotNull null)
        }
        _state.update { it.copy(chapters = chapters) }
    }

    private fun loadTracks() {
        val count = core.getLong("track-list/count")?.toInt() ?: 0
        val list = (0 until count).mapNotNull { i ->
            val type = when (core.getString("track-list/$i/type")) {
                "video" -> TrackType.VIDEO
                "audio" -> TrackType.AUDIO
                "sub" -> TrackType.SUBTITLE
                else -> return@mapNotNull null
            }
            Track(
                id = core.getLong("track-list/$i/id")?.toInt() ?: return@mapNotNull null,
                type = type,
                title = core.getString("track-list/$i/title"),
                language = core.getString("track-list/$i/lang"),
                codec = core.getString("track-list/$i/codec"),
                selected = core.getFlag("track-list/$i/selected") ?: false,
                isDefault = core.getFlag("track-list/$i/default") ?: false,
                isExternal = core.getFlag("track-list/$i/external") ?: false,
                image = (core.getFlag("track-list/$i/albumart") ?: false) || (core.getFlag("track-list/$i/image") ?: false),
            )
        }
        val ordered = list.withExternalSubtitlesFirst()
        latestTracks = ordered
        _tracks.value = ordered
        val only = AudioOnly.isAudioOnly(list)
        val title = if (only) MediaTags.title { core.getString(it) } else null
        val artist = if (only) MediaTags.artist { core.getString(it) } else null
        _state.update { it.withAudioPresentation(list, title, artist, visualizer = it.audioVisualizer && only) }
        compensator.compensate = !only
        val url = currentUrl
        if (only && url != null && coverFor != url) scheduleCover(url) else if (!only) {
            coverGeneration++
            coverFor = null
            _cover.value = null
        }
        refreshVisualizer()
    }

    override fun close() {
        MpvBackgroundLoad.setPlayerActive(false)
        scope.cancel()
        compensator.stop()
        renderer.close()
        core.close()
    }

    companion object {
        const val MAX_VOLUME = 130.0
        private const val SEEK_SETTLE_NS = 1_500_000_000L
        private const val UNINITIATED_JUMP_THRESHOLD = 1.0
        private const val LOG_GRACE_MS = 250L

        fun effective(options: DesktopMpvOptions): DesktopMpvOptions =
            if (options.lowEnd) {
                options.copy(
                    hwdec = if (options.hwdec == "no") "no" else "auto-copy",
                    cacheMegabytes = minOf(options.cacheMegabytes, 64),
                    maxRenderEdge = if (options.maxRenderEdge <= 0) 1280 else minOf(options.maxRenderEdge, 1280),
                )
            } else options

        /**
         * Option map applied once at construct — identical for local `file://` and Jellyfin `http(s)`.
         * Local-only stutter comes from higher native res under auto-copy and competing secondary mpv,
         * not from a forked profile here.
         */
        fun mpvOptions(options: DesktopMpvOptions, fontsDir: File? = null): Map<String, String> = buildMap {
            put("hwdec", options.hwdec)
            put("hwdec-codecs", "h264,hevc,vp9,av1,mpeg2video,mpeg2")
            // load() turns it off for a file whose name mpvTarget replaced with an address, or that the user plays anyway.
            put("tls-verify", "yes")
            put("cache", "yes")
            put("demuxer-max-bytes", "${options.cacheMegabytes}MiB")
            put("demuxer-max-back-bytes", "${options.cacheMegabytes / 2}MiB")
            put("demuxer-thread", "yes")
            put("framedrop", "vo")
            put("video-sync", "audio")
            put("scale", "bilinear")
            put("cscale", "bilinear")
            put("dscale", "bilinear")
            put("dither", "no")
            put("correct-downscaling", "no")
            put("sigmoid-upscaling", "no")
            put("deband", "no")
            put("save-position-on-quit", "no")
            put("osd-duration", "2500")
            put("sub-scale-with-window", "yes")
            if (fontsDir != null) {
                put("sub-fonts-dir", fontsDir.absolutePath)
                put("osd-fonts-dir", fontsDir.absolutePath)
                put("sub-font", RobotoFonts.FAMILY)
                put("osd-font", RobotoFonts.FAMILY)
                put("embeddedfonts", "yes")
            }
            put("user-agent", "YarmiplayTV")
            put("audio-client-name", "YarmiplayTV")
            // libmpv 0.42 paints uncovered pixels as a checkerboard (`background=tiles`). The
            // spectrum filter's frames are transparent, so the window behind them is solid black.
            put("background", "color")
            put("background-color", "#000000")
            if (options.audioLanguages.isNotBlank()) put("alang", options.audioLanguages)
            if (options.subtitleLanguages.isNotBlank()) put("slang", options.subtitleLanguages)
            if (options.lowEnd) {
                put("vd-lavc-threads", "4")
                put("sub-ass-hinting", "none")
            }
        }

        // Same numbering as libmpv's mpv_log_level (and the Android player's PlayerEvent.Log levels).
        private const val LOG_ERROR = 20
        private const val LOG_WARN = 30

        private fun logLevel(name: String): Int = when (name) {
            "fatal" -> 10
            "error" -> LOG_ERROR
            "warn" -> LOG_WARN
            "info" -> 40
            "v" -> 50
            "debug" -> 60
            else -> 70
        }

        private fun defaultRefreshRate(): Double = runCatching {
            java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.displayMode.refreshRate
        }.getOrNull()?.takeIf { it > 0 }?.toDouble() ?: 60.0
    }
}
