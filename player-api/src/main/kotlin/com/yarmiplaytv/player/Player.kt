package com.yarmiplaytv.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** A media player as the app and the sync engine see it; each platform attaches video output its own way. */
interface Player {
    val state: StateFlow<PlaybackState>
    val tracks: StateFlow<List<Track>>
    val events: SharedFlow<PlayerEvent>

    /**
     * Load [url]. [mediaTitle] is shown in mpv's OSD; [startPaused] keeps the file paused once loaded;
     * [startPosition] (seconds) starts playback there.
     */
    fun load(url: String, mediaTitle: String? = null, startPaused: Boolean = true, startPosition: Double = 0.0)
    fun stop()

    fun setPaused(paused: Boolean)
    fun seek(position: Double)

    /**
     * Increments when pause, seek, or speed is requested. Syncplay drops a room command that was
     * queued before a newer local change. Players that leave this at 0 do not track it.
     */
    val controlRevision: Long get() = 0L

    /**
     * Runs [block] only when [controlRevision] is still [expected], under the same lock as [setPaused],
     * [seek], and [setSpeed]. Players that bump [controlRevision] must override this so a local play or
     * seek cannot land between the check and a room command. The default always runs [block].
     */
    fun applyIfRevision(expected: Long, block: () -> Unit): Boolean {
        block()
        return true
    }
    /** Seek triggered by Syncplay room synchronization rather than the local user or skip button. */
    fun seekFromSync(position: Double) = seek(position)
    fun seekRelative(offset: Double)
    fun setSpeed(speed: Double)

    /** Adds [delta] to an mpv numeric property. Players that are not mpv ignore it. */
    fun add(property: String, delta: Double) {}

    /** Cycles an mpv property, backwards when [down] is true. */
    fun cycle(property: String, down: Boolean = false) {}

    /** Runs an mpv command. False when the player has no mpv or mpv rejected it. */
    fun command(vararg args: String): Boolean = false

    /**
     * The next position jump mpv makes on its own (a frame step, a subtitle seek) is this user's seek,
     * so a room treats it as one.
     */
    fun markUserSeek() {}

    /** Where playback was just before the latest user seek, for undoing it. */
    fun seekUndoPosition(): Double? = null

    /** The user's audio delay in seconds, on top of any automatic correction. */
    fun setUserAudioDelay(seconds: Double) {}

    fun userAudioDelay(): Double = 0.0

    fun propertyDouble(name: String): Double? = null

    fun propertyString(name: String): String? = null

    /** null disables the track. */
    fun selectTrack(type: TrackType, id: Int?)

    /**
     * mpv's `sub-scale`: 1 is the normal size. Players that don't draw subtitles leave this unchanged.
     * The value last passed here is what [subtitleScale] reports.
     */
    fun setSubtitleScale(scale: Double) {}

    /** The scale last applied with [setSubtitleScale], or [SubtitleScale.DEFAULT] when none has been. */
    fun subtitleScale(): Double = SubtitleScale.DEFAULT

    /** Short text shown by mpv's on-screen display. */
    fun showText(text: String, durationMs: Int = 3000)

    /**
     * Writes the current video frame, with its subtitles unless [subtitles] is false, to [path] (the extension picks
     * the image format) and returns whether it did. Blocks until the file is written, so call it off the main thread.
     */
    fun screenshot(path: String, subtitles: Boolean = true): Boolean = false

    // Fast reads for the sync engine: they reflect commands immediately, before mpv confirms them.
    val isFileLoaded: Boolean
    val isPaused: Boolean
    val duration: Double
    /** Whether the current position reflects an intentional user/skip seek rather than an uninitiated demuxer jump. */
    val userSeeked: Boolean get() = true

    /** Position extrapolated from the last update, so polling between mpv updates stays smooth. */
    fun currentPosition(): Double

    /**
     * Embedded cover art for the file that's playing, when one was found without disturbing playback.
     * Empty while a video is playing and for players that don't look for one.
     */
    val coverArt: StateFlow<ByteArray?> get() = NoCover

    /**
     * Accent for the audio visualizer, as `0xRRGGBB`. The picture is drawn by the UI from
     * [copyWaveform], so players ignore this; it stays so older callers still compile.
     */
    fun setAudioVisualizerColor(rgb: Int) {}

    /**
     * Fills [out] with the current audio wave in `-1..1` for the on-screen visualizer.
     * False when this player has no samples (a video, a stream the tap cannot read, or no tap).
     * Never touches the playback pipeline.
     */
    fun copyWaveform(out: FloatArray): Boolean = false

    /**
     * Debug mode: while on, the player keeps the app's log and refreshes [debugInfo] about once a second, for the
     * on-screen debug panel and [saveDebugReport]. Turning it off drops what was kept.
     */
    fun setDebugMode(on: Boolean) {}

    /** What the debug panel shows; null while debug mode is off or for players that have none. */
    val debugInfo: StateFlow<PlayerDebugInfo?> get() = NoDebugInfo

    /**
     * Writes [header], the debug facts and the whole kept log to a text file the user can reach, and returns
     * where it went. Null when debug mode is off or the player keeps none. Blocks, so call it off the main thread.
     */
    fun saveDebugReport(header: List<String>): String? = null
}

/** Shared empty debug info, for players without a debug mode. */
private val NoDebugInfo = MutableStateFlow<PlayerDebugInfo?>(null)

/**
 * The debug panel's content. [facts] are labelled values about the device and what the player is doing; [log] is
 * the newest lines of the log, oldest first, already redacted; [logSource] says where they come from.
 */
data class PlayerDebugInfo(
    val facts: List<Pair<String, String>>,
    val log: List<String>,
    val logSource: String,
)

/** Shared empty cover, so a player that never finds one doesn't allocate a flow per instance. */
private val NoCover = MutableStateFlow<ByteArray?>(null)

data class PlaybackState(
    val url: String? = null,
    val fileLoaded: Boolean = false,
    val position: Double = 0.0,
    val duration: Double = 0.0,
    val paused: Boolean = true,
    val buffering: Boolean = false,
    val seeking: Boolean = false,
    val eofReached: Boolean = false,
    val speed: Double = 1.0,
    val cacheSeconds: Double = 0.0,
    val videoCodec: String? = null,
    val hwdec: String? = null,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    /** Width over height as the video is shown (pixel aspect and rotation applied); 0 until known. */
    val displayAspect: Double = 0.0,
    /** The file's chapters, in order; empty when it has none. */
    val chapters: List<Chapter> = emptyList(),
    /** mpv `frame-drop-count` (VO drops); null when the platform does not report it. */
    val frameDrops: Long? = null,
    /** mpv `decoder-frame-drop-count`; null when unknown. */
    val decoderFrameDrops: Long? = null,
    /** mpv `avsync` in seconds (negative = audio behind); null when unknown. */
    val avSync: Double? = null,
    /** Display handoff compensation currently applied to audio, in ms (desktop). */
    val displayLatencyMs: Double? = null,
    /**
     * The file has audio and no real video track. An embedded cover is not a video track.
     * The visualizer is shown only while this is true.
     */
    val audioOnly: Boolean = false,
    /** Unused by the UI wave, which never depends on a player-side spectrum. Kept for older state copies. */
    val audioVisualizer: Boolean = false,
    /** Title from the file's tags, when it has one. */
    val mediaTitle: String? = null,
    /** Artist from the file's tags, when it has one. */
    val mediaArtist: String? = null,
)

/** A chapter of the playing file: its [title] (when it has one) and where it starts, in seconds. */
data class Chapter(val title: String?, val time: Double)

enum class TrackType(val mpvName: String, val property: String) {
    VIDEO("video", "vid"),
    AUDIO("audio", "aid"),
    SUBTITLE("sub", "sid"),
}

data class Track(
    val id: Int,
    val type: TrackType,
    val title: String?,
    val language: String?,
    val codec: String?,
    val selected: Boolean,
    val isDefault: Boolean,
    val isExternal: Boolean,
    /** An attached still picture (cover art), not a moving image. */
    val image: Boolean = false,
    /**
     * False when this device cannot play the track. It stays in the list so the choice is visible,
     * and selecting it does not replace the track that is playing.
     */
    val playable: Boolean = true,
) {
    val label: String
        get() = listOfNotNull(
            title?.takeIf { it.isNotBlank() },
            language?.takeIf { it.isNotBlank() }?.uppercase(),
            codec?.takeIf { it.isNotBlank() },
        ).joinToString(" · ").ifEmpty { "Track $id" }.let { if (playable) it else "$it · unsupported" }
}

sealed interface PlayerEvent {
    data class FileLoaded(val url: String, val duration: Double) : PlayerEvent
    /**
     * The file ended or failed to open. [untrustedHost] is set when it failed because that host's HTTPS certificate
     * couldn't be verified ([StreamTls]); playing it anyway means [StreamTls.allowUnverified] and loading it again.
     */
    data class EndFile(val url: String?, val error: String?, val untrustedHost: String? = null) : PlayerEvent
    data class Log(val prefix: String, val level: Int, val text: String) : PlayerEvent
    /** The demuxer jumped [from] -> [to] on its own without a seek command (e.g. across a hole in a partial file). */
    data class UninitiatedJump(val url: String?, val from: Double, val to: Double) : PlayerEvent
}
