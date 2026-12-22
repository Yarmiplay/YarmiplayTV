package com.yarmiplaytv.ui.player

import com.yarmiplaytv.data.AppSettings
import com.yarmiplaytv.data.PlaybackPrefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvPlayerChromeTest {
    @Test
    fun `Simple mode on hides seek screenshot and pip but keeps previous and next`() {
        val chrome = tvPlayerChrome(PlaybackPrefs(tvSimpleMode = true, showPrevNextButtons = true), iconLabels = true)
        assertFalse(chrome.showSeekButtons)
        assertFalse(chrome.showScreenshotButton)
        assertFalse(chrome.showPipButton)
        assertTrue(chrome.showPrevNextButtons)
        assertFalse(chrome.showIconLabels)
    }

    @Test
    fun `Simple mode off restores the full TV player`() {
        val chrome = tvPlayerChrome(PlaybackPrefs(tvSimpleMode = false, showPrevNextButtons = true), iconLabels = true)
        assertTrue(chrome.showSeekButtons)
        assertTrue(chrome.showScreenshotButton)
        assertTrue(chrome.showPipButton)
        assertTrue(chrome.showPrevNextButtons)
        assertTrue(chrome.showIconLabels)
    }

    @Test
    fun `previous and next stay independent of Simple mode`() {
        val simpleOffSkip = tvPlayerChrome(PlaybackPrefs(tvSimpleMode = true, showPrevNextButtons = false))
        assertFalse(simpleOffSkip.showSeekButtons)
        assertFalse(simpleOffSkip.showPrevNextButtons)

        val fullWithoutSkip = tvPlayerChrome(PlaybackPrefs(tvSimpleMode = false, showPrevNextButtons = false), iconLabels = true)
        assertTrue(fullWithoutSkip.showSeekButtons)
        assertFalse(fullWithoutSkip.showPrevNextButtons)
        assertTrue(fullWithoutSkip.showIconLabels)
    }

    @Test
    fun `labels stay off when Simple mode is on even if Labels under icons is on`() {
        val settings = AppSettings(
            playback = PlaybackPrefs(tvSimpleMode = true),
            iconLabels = true,
        )
        assertFalse(tvShowsIconLabels(settings))
        assertTrue(tvShowsIconLabels(settings.copy(playback = settings.playback.copy(tvSimpleMode = false))))
        assertFalse(
            tvShowsIconLabels(
                settings.copy(playback = settings.playback.copy(tvSimpleMode = false), iconLabels = false),
            ),
        )
    }
}
