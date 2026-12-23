package com.yarmiplaytv.ui.player

import com.yarmiplaytv.data.PlaybackPrefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Advanced mode and the Previous/Next switch on Android TV, phone and tablet, without a device. */
class AdvancedModeTest {
    @Test
    fun defaultsMatchTheUnclutteredPlayer() {
        val chrome = simplePlayerChrome(PlaybackPrefs(), iconLabels = false)
        assertFalse(chrome.showSeekButtons)
        assertFalse(chrome.showScreenshotButton)
        assertFalse(chrome.showDownloadButton)
        assertFalse(chrome.showPipButton)
        assertTrue(chrome.showPrevNextButtons)
        assertFalse(chrome.showIconLabels)
        assertFalse(advancedModeOn(PlaybackPrefs(), iconLabels = false))
    }

    @Test
    fun turningAdvancedModeOnShowsSeekScreenshotDownloadPipAndLabels() {
        val playback = PlaybackPrefs().withAdvancedMode(true)
        val chrome = simplePlayerChrome(playback, iconLabels = true)
        assertTrue(chrome.showSeekButtons)
        assertTrue(chrome.showScreenshotButton)
        assertTrue(chrome.showDownloadButton)
        assertTrue(chrome.showPipButton)
        assertTrue(chrome.showPrevNextButtons)
        assertTrue(chrome.showIconLabels)
        assertTrue(advancedModeOn(playback, iconLabels = true))
    }

    @Test
    fun previousAndNextCanBeHiddenWhileAdvancedModeStaysOff() {
        val chrome = simplePlayerChrome(PlaybackPrefs(showPrevNextButtons = false), iconLabels = false)
        assertFalse(chrome.showPrevNextButtons)
        assertFalse(chrome.showSeekButtons)
        assertFalse(chrome.showDownloadButton)
        assertFalse(advancedModeOn(PlaybackPrefs(showPrevNextButtons = false), iconLabels = false))
    }

    @Test
    fun oneExtraOffLeavesAdvancedModeOff() {
        val playback = PlaybackPrefs().withAdvancedMode(true).copy(showScreenshotButton = false)
        assertFalse(advancedModeOn(playback, iconLabels = true))
        assertTrue(simplePlayerChrome(playback, iconLabels = true).showSeekButtons)
        assertTrue(simplePlayerChrome(playback, iconLabels = true).showDownloadButton)
        assertFalse(simplePlayerChrome(playback, iconLabels = true).showScreenshotButton)
    }

    @Test
    fun downloadCanHideWhileTheOtherAdvancedExtrasStayOn() {
        val playback = PlaybackPrefs().withAdvancedMode(true).copy(showDownloadButton = false)
        assertFalse(advancedModeOn(playback, iconLabels = true))
        assertTrue(simplePlayerChrome(playback, iconLabels = true).showSeekButtons)
        assertFalse(simplePlayerChrome(playback, iconLabels = true).showDownloadButton)
    }

    @Test
    fun downloadCanShowWhileAdvancedModeStaysOff() {
        val playback = PlaybackPrefs(showDownloadButton = true)
        val chrome = simplePlayerChrome(playback, iconLabels = false)
        assertTrue(chrome.showDownloadButton)
        assertFalse(chrome.showSeekButtons)
        assertFalse(advancedModeOn(playback, iconLabels = false))
    }
}
