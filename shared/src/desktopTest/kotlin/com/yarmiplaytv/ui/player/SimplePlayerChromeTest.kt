package com.yarmiplaytv.ui.player

import com.yarmiplaytv.data.AppSettings
import com.yarmiplaytv.data.PlaybackPrefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SimplePlayerChromeTest {
    @Test
    fun `Simple mode on hides seek screenshot and pip but keeps previous and next`() {
        val chrome = simplePlayerChrome(PlaybackPrefs(simpleMode = true, showPrevNextButtons = true), iconLabels = true)
        assertFalse(chrome.showSeekButtons)
        assertFalse(chrome.showScreenshotButton)
        assertFalse(chrome.showPipButton)
        assertTrue(chrome.showPrevNextButtons)
        assertFalse(chrome.showIconLabels)
    }

    @Test
    fun `Simple mode off restores the full player`() {
        val chrome = simplePlayerChrome(PlaybackPrefs(simpleMode = false, showPrevNextButtons = true), iconLabels = true)
        assertTrue(chrome.showSeekButtons)
        assertTrue(chrome.showScreenshotButton)
        assertTrue(chrome.showPipButton)
        assertTrue(chrome.showPrevNextButtons)
        assertTrue(chrome.showIconLabels)
    }

    @Test
    fun `previous and next stay independent of Simple mode`() {
        val simpleOffSkip = simplePlayerChrome(PlaybackPrefs(simpleMode = true, showPrevNextButtons = false))
        assertFalse(simpleOffSkip.showSeekButtons)
        assertFalse(simpleOffSkip.showPrevNextButtons)

        val fullWithoutSkip = simplePlayerChrome(PlaybackPrefs(simpleMode = false, showPrevNextButtons = false), iconLabels = true)
        assertTrue(fullWithoutSkip.showSeekButtons)
        assertFalse(fullWithoutSkip.showPrevNextButtons)
        assertTrue(fullWithoutSkip.showIconLabels)
    }

    @Test
    fun `labels stay off when Simple mode is on even if Labels under icons is on`() {
        val settings = AppSettings(
            playback = PlaybackPrefs(simpleMode = true),
            iconLabels = true,
        )
        assertFalse(simpleShowsIconLabels(settings))
        assertTrue(simpleShowsIconLabels(settings.copy(playback = settings.playback.copy(simpleMode = false))))
        assertFalse(
            simpleShowsIconLabels(
                settings.copy(playback = settings.playback.copy(simpleMode = false), iconLabels = false),
            ),
        )
    }
}
