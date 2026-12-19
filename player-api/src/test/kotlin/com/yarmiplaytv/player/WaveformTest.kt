package com.yarmiplaytv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveformTest {
    @Test
    fun pcmPeaksKeepTheirSignAndSilenceStaysFlat() {
        val pcm = shortArrayOf(0, 0, 16_000, -8_000, 0, 0, -32_000, 4_000)
        val out = FloatArray(4)
        Waveform.fromPcm(pcm, pcm.size, channels = 2, out)
        assertEquals(0f, out[0], 0.001f)
        assertTrue(out[1] > 0.4f)
        assertEquals(0f, out[2], 0.001f)
        assertTrue(out[3] < -0.9f)
        Waveform.fromPcm(ShortArray(0), 0, 1, out)
        assertTrue(out.all { it == 0f })
    }

    @Test
    fun idleWaveCrossesTheMiddleAndMovesWithPhase() {
        val a = FloatArray(Waveform.POINTS)
        val b = FloatArray(Waveform.POINTS)
        Waveform.idleInto(0.2f, a)
        Waveform.idleInto(1.4f, b)
        assertTrue(a.any { it > 0.05f })
        assertTrue(a.any { it < -0.05f })
        assertTrue(a.all { it in -1f..1f })
        assertFalse(a.contentEquals(b))
    }

    @Test
    fun pausedApproachHoldsTheFrame() {
        val current = floatArrayOf(-0.2f, 0.4f, 0.1f)
        val held = current.copyOf()
        Waveform.approachInto(current, floatArrayOf(1f, 1f, 1f), dt = 0f)
        assertTrue(current.contentEquals(held))
        Waveform.approachInto(current, floatArrayOf(1f, 1f, 1f), dt = 1f)
        assertTrue(current[0] > held[0])
    }
}
