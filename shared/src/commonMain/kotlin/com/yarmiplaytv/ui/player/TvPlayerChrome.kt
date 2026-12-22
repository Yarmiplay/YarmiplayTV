package com.yarmiplaytv.ui.player

import com.yarmiplaytv.data.AppSettings
import com.yarmiplaytv.data.PlaybackPrefs

/**
 * Which extra TV player controls are on screen. Simple mode hides the same extras a computer hides by default,
 * except Previous and Next, which follow [PlaybackPrefs.showPrevNextButtons] on their own.
 */
data class TvPlayerChrome(
    val showSeekButtons: Boolean,
    val showScreenshotButton: Boolean,
    val showPipButton: Boolean,
    val showPrevNextButtons: Boolean,
    val showIconLabels: Boolean,
)

fun tvPlayerChrome(settings: AppSettings): TvPlayerChrome = tvPlayerChrome(settings.playback, settings.iconLabels)

fun tvPlayerChrome(playback: PlaybackPrefs, iconLabels: Boolean = true): TvPlayerChrome {
    val simple = playback.tvSimpleMode
    return TvPlayerChrome(
        showSeekButtons = !simple,
        showScreenshotButton = !simple,
        showPipButton = !simple,
        showPrevNextButtons = playback.showPrevNextButtons,
        showIconLabels = iconLabels && !simple,
    )
}

/** TV labels: Simple mode hides them; otherwise Labels under icons decides. */
fun tvShowsIconLabels(settings: AppSettings): Boolean = tvPlayerChrome(settings).showIconLabels
