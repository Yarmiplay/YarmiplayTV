package com.yarmiplaytv.ui.player

import com.yarmiplaytv.data.PlaybackPrefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Simple mode and the Previous/Next switch on Android TV, phone and tablet, without a device. */
class SimpleModeTest {
    @Test
    fun defaultsMatchTheSimplifiedPlayer() {
        val chrome = simplePlayerChrome(PlaybackPrefs(simpleMode = true, showPrevNextButtons = true))
        assertFalse(chrome.showSeekButtons)
        assertFalse(chrome.showScreenshotButton)
        assertFalse(chrome.showPipButton)
        assertTrue(chrome.showPrevNextButtons)
        assertFalse(chrome.showIconLabels)
    }

    @Test
    fun turningSimpleModeOffRestoresSeekAndScreenshot() {
        val chrome = simplePlayerChrome(
            PlaybackPrefs(simpleMode = false, showPrevNextButtons = true),
            iconLabels = true,
        )
        assertTrue(chrome.showSeekButtons)
        assertTrue(chrome.showScreenshotButton)
        assertTrue(chrome.showPrevNextButtons)
        assertTrue(chrome.showIconLabels)
    }

    @Test
    fun previousAndNextCanBeHiddenWhileSimpleModeStaysOn() {
        val chrome = simplePlayerChrome(PlaybackPrefs(simpleMode = true, showPrevNextButtons = false))
        assertFalse(chrome.showPrevNextButtons)
        assertFalse(chrome.showSeekButtons)
    }
}
