package com.yarmiplaytv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStallTest {
    @Test
    fun aPositionStuckWhilePlayingIsAStall() {
        val stall = PlaybackStall(stallMs = 6_000)
        assertFalse(stall.check(0, 0.0, running = true))
        assertFalse(stall.check(5_999, 0.2, running = true))
        assertTrue(stall.check(6_000, 0.3, running = true))
        // The window starts over, so the next stage gets its own six seconds.
        assertFalse(stall.check(7_000, 0.3, running = true))
        assertTrue(stall.check(12_000, 0.3, running = true))
    }

    @Test
    fun progressPausesAndSeeksAreNotStalls() {
        val stall = PlaybackStall(stallMs = 6_000)
        var now = 0L
        var position = 0.0
        repeat(20) {
            assertFalse(stall.check(now, position, running = true))
            now += 1_000
            position += 1.0
        }
        // Paused (or seeking, or buffering) for a long time without moving.
        repeat(20) {
            assertFalse(stall.check(now, position, running = false))
            now += 1_000
        }
        // A seek lands somewhere else: that is movement, and the window starts there.
        assertFalse(stall.check(now, 300.0, running = true))
        assertFalse(stall.check(now + 5_000, 300.0, running = true))
        assertTrue(stall.check(now + 6_000, 300.0, running = true))
    }

    @Test
    fun resetForgetsTheWindow() {
        val stall = PlaybackStall(stallMs = 6_000)
        stall.check(0, 0.0, running = true)
        stall.reset()
        assertFalse(stall.check(6_000, 0.0, running = true))
        assertTrue(stall.check(12_000, 0.0, running = true))
    }

    @Test
    fun fallbacksGoFromPassthroughToSurroundToPcmFormatToOutputToVideoDecoding() {
        val applied = mutableSetOf<PlaybackFallback>()
        fun next(format: String?, channels: Int?, ao: String?, hwdec: String?) =
            PlaybackFallback.next(format, channels, ao, hwdec, applied)?.also { applied += it }

        assertEquals(PlaybackFallback.DECODE_AUDIO, next("spdif-ac3", 2, "audiotrack", "mediacodec"))
        assertEquals(PlaybackFallback.STEREO_AUDIO, next("float", 6, "audiotrack", "mediacodec"))
        assertEquals(PlaybackFallback.INT16_AUDIO, next("float", 2, "audiotrack", "mediacodec"))
        assertEquals(PlaybackFallback.OPENSL_AUDIO, next("s16", 2, "audiotrack", "mediacodec"))
        assertEquals(PlaybackFallback.COPY_VIDEO, next("s16", 2, "opensles", "mediacodec"))
        assertEquals(PlaybackFallback.SOFTWARE_VIDEO, next("s16", 2, "opensles", "mediacodec-copy"))
        assertNull(next("s16", 2, "opensles", "no"))
    }

    @Test
    fun onlyStagesThatApplyAreTried() {
        // Stereo 16-bit PCM through OpenSL ES with software decoding has nothing to give up.
        assertNull(PlaybackFallback.next("s16", 2, "opensles", "no", emptySet()))
        // 16-bit PCM already: straight to the other output.
        assertEquals(PlaybackFallback.OPENSL_AUDIO, PlaybackFallback.next("s16", 2, "audiotrack", "no", emptySet()))
        // No audio output (an audio track Android plays itself, or none): only video stages.
        assertEquals(PlaybackFallback.COPY_VIDEO, PlaybackFallback.next(null, null, null, "mediacodec", emptySet()))
        // TrueHD rides an 8-channel IEC carrier; passthrough goes before any downmix.
        assertEquals(PlaybackFallback.DECODE_AUDIO, PlaybackFallback.next("spdif-truehd", 8, "audiotrack", null, emptySet()))
    }

    @Test
    fun debugModeFinallyTriesWithoutAudio() {
        val everything = PlaybackFallback.entries.toSet() - PlaybackFallback.NO_AUDIO
        assertNull(PlaybackFallback.next("s16", 2, "opensles", "no", everything))
        assertEquals(PlaybackFallback.NO_AUDIO, PlaybackFallback.next("s16", 2, "opensles", "no", everything, debug = true))
        // Nothing to turn off once there is no audio output.
        assertNull(PlaybackFallback.next("s16", 2, "null", "no", PlaybackFallback.entries.toSet(), debug = true))
        assertNull(PlaybackFallback.next(null, null, null, "no", everything, debug = true))
    }
}
