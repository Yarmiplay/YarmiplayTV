package com.yarmiplaytv.ui.player

import com.yarmiplaytv.data.AppSettings
import com.yarmiplaytv.data.PlaybackPrefs

/**
 * Which extra Android player controls are on screen. Simple mode hides the same extras a computer hides by
 * default, except Previous and Next, which follow [PlaybackPrefs.showPrevNextButtons] on their own.
 */
data class SimplePlayerChrome(
    val showSeekButtons: Boolean,
    val showScreenshotButton: Boolean,
    val showPipButton: Boolean,
    val showPrevNextButtons: Boolean,
    val showIconLabels: Boolean,
)

fun simplePlayerChrome(settings: AppSettings): SimplePlayerChrome =
    simplePlayerChrome(settings.playback, settings.iconLabels)

fun simplePlayerChrome(playback: PlaybackPrefs, iconLabels: Boolean = true): SimplePlayerChrome {
    val simple = playback.simpleMode
    return SimplePlayerChrome(
        showSeekButtons = !simple,
        showScreenshotButton = !simple,
        showPipButton = !simple,
        showPrevNextButtons = playback.showPrevNextButtons,
        showIconLabels = iconLabels && !simple,
    )
}

/** Android labels: Simple mode hides them; otherwise Labels under icons decides. */
fun simpleShowsIconLabels(settings: AppSettings): Boolean = simplePlayerChrome(settings).showIconLabels
