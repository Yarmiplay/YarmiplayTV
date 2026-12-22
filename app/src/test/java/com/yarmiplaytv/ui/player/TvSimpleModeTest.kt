package com.yarmiplaytv.ui.player

import com.yarmiplaytv.data.PlaybackPrefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TV Simple mode and the Previous/Next switch, without a device. */
class TvSimpleModeTest {
    @Test
    fun defaultsMatchTheTvPlayer() {
        val chrome = tvPlayerChrome(PlaybackPrefs(tvSimpleMode = true, showPrevNextButtons = true))
        assertFalse(chrome.showSeekButtons)
        assertFalse(chrome.showScreenshotButton)
        assertFalse(chrome.showPipButton)
        assertTrue(chrome.showPrevNextButtons)
        assertFalse(chrome.showIconLabels)
    }

    @Test
    fun turningSimpleModeOffRestoresSeekAndScreenshot() {
        val chrome = tvPlayerChrome(
            PlaybackPrefs(tvSimpleMode = false, showPrevNextButtons = true),
            iconLabels = true,
        )
        assertTrue(chrome.showSeekButtons)
        assertTrue(chrome.showScreenshotButton)
        assertTrue(chrome.showPrevNextButtons)
        assertTrue(chrome.showIconLabels)
    }

    @Test
    fun previousAndNextCanBeHiddenWhileSimpleModeStaysOn() {
        val chrome = tvPlayerChrome(PlaybackPrefs(tvSimpleMode = true, showPrevNextButtons = false))
        assertFalse(chrome.showPrevNextButtons)
        assertFalse(chrome.showSeekButtons)
    }
}
