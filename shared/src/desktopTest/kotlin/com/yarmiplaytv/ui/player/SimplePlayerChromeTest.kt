package com.yarmiplaytv.ui.player

import com.yarmiplaytv.data.AppSettings
import com.yarmiplaytv.data.PlaybackPrefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SimplePlayerChromeTest {
    @Test
    fun `player chrome follows the individual extras, not Advanced mode`() {
        val hidden = simplePlayerChrome(
            PlaybackPrefs(
                showSeekButtons = false,
                showScreenshotButton = false,
                showDownloadButton = false,
                showPipButton = false,
                showPrevNextButtons = true,
            ),
            iconLabels = false,
        )
        assertFalse(hidden.showSeekButtons)
        assertFalse(hidden.showScreenshotButton)
        assertFalse(hidden.showDownloadButton)
        assertFalse(hidden.showPipButton)
        assertTrue(hidden.showPrevNextButtons)
        assertFalse(hidden.showIconLabels)

        val mixed = simplePlayerChrome(
            PlaybackPrefs(
                showSeekButtons = true,
                showScreenshotButton = false,
                showDownloadButton = true,
                showPipButton = true,
                showPrevNextButtons = false,
            ),
            iconLabels = true,
        )
        assertTrue(mixed.showSeekButtons)
        assertFalse(mixed.showScreenshotButton)
        assertTrue(mixed.showDownloadButton)
        assertTrue(mixed.showPipButton)
        assertFalse(mixed.showPrevNextButtons)
        assertTrue(mixed.showIconLabels)
    }

    @Test
    fun `Advanced mode is on only when every extra it owns is on`() {
        val extrasOn = PlaybackPrefs(
            showSeekButtons = true,
            showScreenshotButton = true,
            showDownloadButton = true,
            showPipButton = true,
        )
        assertTrue(advancedModeOn(extrasOn, iconLabels = true))
        assertFalse(advancedModeOn(extrasOn.copy(showSeekButtons = false), iconLabels = true))
        assertFalse(advancedModeOn(extrasOn.copy(showDownloadButton = false), iconLabels = true))
        assertFalse(advancedModeOn(extrasOn, iconLabels = false))
        assertTrue(advancedModeOn(extrasOn.copy(showPipButton = false), iconLabels = true, pipApplies = false))
        assertFalse(advancedModeOn(PlaybackPrefs(), iconLabels = false))
        assertFalse(simplePlayerChrome(PlaybackPrefs(), iconLabels = false).showDownloadButton)
    }

    @Test
    fun `turning Advanced mode on or off writes the extras and leaves previous and next alone`() {
        val start = PlaybackPrefs(
            showPrevNextButtons = true,
            showSeekButtons = false,
            showScreenshotButton = false,
            showDownloadButton = false,
            showPipButton = false,
        )
        val on = start.withAdvancedMode(true)
        assertTrue(on.showSeekButtons)
        assertTrue(on.showScreenshotButton)
        assertTrue(on.showDownloadButton)
        assertTrue(on.showPipButton)
        assertTrue(on.showPrevNextButtons)
        val off = on.withAdvancedMode(false)
        assertFalse(off.showSeekButtons)
        assertFalse(off.showScreenshotButton)
        assertFalse(off.showDownloadButton)
        assertFalse(off.showPipButton)
        assertTrue(off.showPrevNextButtons)
    }

    @Test
    fun `download can stay on while Advanced mode is off`() {
        val playback = PlaybackPrefs().withAdvancedMode(true).copy(showDownloadButton = true, showScreenshotButton = false)
        assertFalse(advancedModeOn(playback, iconLabels = true))
        assertTrue(simplePlayerChrome(playback, iconLabels = true).showDownloadButton)
        assertFalse(simplePlayerChrome(playback, iconLabels = true).showScreenshotButton)
    }

    @Test
    fun `labels follow Labels under icons`() {
        val settings = AppSettings(iconLabels = true)
        assertTrue(simpleShowsIconLabels(settings))
        assertFalse(simpleShowsIconLabels(settings.copy(iconLabels = false)))
    }
}
