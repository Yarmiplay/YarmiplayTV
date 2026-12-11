package com.yarmiplaytv.ui.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortraitFullscreenTest {
    @Test
    fun `a portrait video fills the upright screen`() {
        assertEquals(FullscreenMove.ENTER_PORTRAIT, fullscreenMove(isPortrait = true, portraitFullscreen = false, aspect = 9.0 / 16))
    }

    @Test
    fun `the button leaves portrait full screen`() {
        assertEquals(FullscreenMove.EXIT_PORTRAIT, fullscreenMove(isPortrait = true, portraitFullscreen = true, aspect = 9.0 / 16))
    }

    @Test
    fun `a landscape or unknown video turns the phone, and landscape always turns it back`() {
        assertEquals(FullscreenMove.ROTATE, fullscreenMove(isPortrait = true, portraitFullscreen = false, aspect = 16.0 / 9))
        assertEquals(FullscreenMove.ROTATE, fullscreenMove(isPortrait = true, portraitFullscreen = false, aspect = 0.0))
        assertEquals(FullscreenMove.ROTATE, fullscreenMove(isPortrait = false, portraitFullscreen = false, aspect = 9.0 / 16))
        assertEquals(FullscreenMove.ROTATE, fullscreenMove(isPortrait = false, portraitFullscreen = true, aspect = 9.0 / 16))
    }

    @Test
    fun `square and unknown videos are not portrait`() {
        assertTrue(isPortraitVideo(0.5625))
        assertFalse(isPortraitVideo(1.0))
        assertFalse(isPortraitVideo(0.0))
    }

    @Test
    fun `the strip follows the video's shape between 16 to 9 and half the screen`() {
        assertEquals(1080 * 9 / 16, portraitStripHeight(1080, 2400, 16.0 / 9))
        assertEquals(1080 * 9 / 16, portraitStripHeight(1080, 2400, 0.0))
        assertEquals(1080 * 9 / 16, portraitStripHeight(1080, 2400, 2.39))
        assertEquals(1080, portraitStripHeight(1080, 2400, 1.0))
        assertEquals(1200, portraitStripHeight(1080, 2400, 9.0 / 16))
    }
}
