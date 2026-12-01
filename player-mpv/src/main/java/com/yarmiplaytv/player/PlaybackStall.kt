package com.yarmiplaytv.player

/**
 * Notices playback that mpv says is running while the position does not move.
 *
 * Some TV audio HALs accept a passthrough or multichannel AudioTrack and never drain it. mpv's clock follows the
 * audio, so the picture then sits on its first frame with the position stuck at 0:00, and seeking only moves the
 * stuck point (issue #59, a Hisense PX3-Pro in front of a Denon receiver). [PlaybackFallback] says what to give up
 * next when that happens.
 *
 * Playback that never starts looks different: mpv waits for the audio before it ends the start (or a seek), so it
 * keeps saying it is seeking. In issue #59 that wait never ended, because the passthrough decoder produced nothing,
 * and a watchdog that skipped seeking never saw it. Seeking counts as running here, with a longer window.
 */
internal class PlaybackStall(private val stallMs: Long = STALL_MS, private val seekStallMs: Long = SEEK_STALL_MS) {
    private var anchorAt = -1L
    private var anchorPosition = 0.0

    /**
     * [running] is true while the file is loaded, unpaused, not waiting for the cache and not at its end; [seeking]
     * while mpv is still starting or finishing a seek. True when the position has moved less than [MIN_PROGRESS]
     * seconds for [stallMs] ([seekStallMs] while seeking) while running; the window then starts over, so the next
     * stage is judged on its own.
     */
    fun check(now: Long, position: Double, running: Boolean, seeking: Boolean = false): Boolean {
        if (!running || anchorAt < 0 || kotlin.math.abs(position - anchorPosition) >= MIN_PROGRESS) {
            restart(now, position)
            return false
        }
        if (now - anchorAt < if (seeking) seekStallMs else stallMs) return false
        restart(now, position)
        return true
    }

    fun reset() {
        anchorAt = -1L
    }

    private fun restart(now: Long, position: Double) {
        anchorAt = now
        anchorPosition = position
    }

    companion object {
        /** Long enough for a slow start of a 4K stream; short enough not to look like a hang. */
        const val STALL_MS = 6_000L
        /** A start or seek over a slow network can take a while before mpv says it is waiting for the cache. */
        const val SEEK_STALL_MS = 10_000L
        const val MIN_PROGRESS = 0.5
    }
}

/**
 * What a stalled player gives up next, cheapest loss first. Each stays in effect for the rest of the session.
 *
 * The audio stages come first: mpv's clock follows the audio output, so an AudioTrack that is accepted and then
 * never drained holds the picture on its first frame. ExoPlayer and VLC, which play on the device in issue #59,
 * write 16-bit PCM where mpv writes float, and OpenSL ES is mpv's other Android output.
 */
internal enum class PlaybackFallback(val message: String) {
    /** Decode AC-3/DTS/... to PCM instead of sending the bitstream to HDMI. */
    DECODE_AUDIO("Audio passthrough didn't play here, so audio is decoded now"),
    /** Mix multichannel PCM down to stereo. */
    STEREO_AUDIO("Surround audio didn't play here, so audio is stereo now"),
    /** Write 16-bit PCM to the AudioTrack instead of float (`audiotrack-pcm-float=no`). */
    INT16_AUDIO("Audio didn't play here, so it is sent as 16-bit PCM now"),
    /** Play through OpenSL ES instead of AudioTrack. */
    OPENSL_AUDIO("Audio didn't play here, so it goes through OpenSL ES now"),
    /** Copy hardware-decoded frames instead of rendering them straight to the surface. */
    COPY_VIDEO("Video didn't play with direct hardware decoding; trying copied frames"),
    /** Decode video in software. */
    SOFTWARE_VIDEO("Video didn't play with hardware decoding; decoding in software"),
    /**
     * Debug mode only, when nothing else helped: no audio output at all. If the picture then moves, the audio
     * output is what held it, which is worth knowing even though the video plays silently.
     */
    NO_AUDIO("Debug mode: audio is off now, to see whether the video plays without it"),
    ;

    companion object {
        /**
         * The first stage that applies to what mpv is playing. [audioFormat] is `audio-out-params/format` ("spdif-ac3"
         * for passthrough, "float" or "s16" for PCM), [audioChannels] its channel count, [audioOutput] `current-ao`
         * and [hwdec] `hwdec-current`. [passthrough] is whether `audio-spdif` names any codec: when it does and no
         * audio output has opened at all, the passthrough decoder may be what never produced anything (issue #59:
         * a libmpv without FFmpeg's spdif muxer), so passthrough goes first then too. [debug] adds [NO_AUDIO] at
         * the end. Null when nothing is left.
         */
        fun next(
            audioFormat: String?,
            audioChannels: Int?,
            audioOutput: String?,
            hwdec: String?,
            applied: Set<PlaybackFallback>,
            debug: Boolean = false,
            passthrough: Boolean = false,
        ): PlaybackFallback? {
            val playsAudio = !audioFormat.isNullOrEmpty() && audioOutput != "null"
            val candidates = buildList {
                if (audioFormat?.startsWith("spdif") == true || (passthrough && audioFormat.isNullOrEmpty())) add(DECODE_AUDIO)
                if ((audioChannels ?: 0) > 2) add(STEREO_AUDIO)
                if (playsAudio && audioOutput == "audiotrack") {
                    if (audioFormat?.startsWith("float") == true) add(INT16_AUDIO)
                    add(OPENSL_AUDIO)
                }
                when (hwdec) {
                    null, "", "no" -> Unit
                    "mediacodec-copy" -> add(SOFTWARE_VIDEO)
                    else -> add(COPY_VIDEO)
                }
                if (debug && playsAudio) add(NO_AUDIO)
            }
            return candidates.firstOrNull { it !in applied }
        }
    }
}
