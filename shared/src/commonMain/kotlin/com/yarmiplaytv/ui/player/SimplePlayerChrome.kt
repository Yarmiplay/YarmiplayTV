package com.yarmiplaytv.ui.player

import com.yarmiplaytv.data.AppSettings
import com.yarmiplaytv.data.PlaybackPrefs

/**
 * Which extra player controls are on screen. Each follows its own Appearance toggle. Advanced mode is a
 * preset that turns the extras it owns on or off together; Previous and next stay independent.
 */
data class SimplePlayerChrome(
    val showSeekButtons: Boolean,
    val showScreenshotButton: Boolean,
    val showDownloadButton: Boolean,
    val showPipButton: Boolean,
    val showPrevNextButtons: Boolean,
    val showIconLabels: Boolean,
)

fun simplePlayerChrome(settings: AppSettings): SimplePlayerChrome =
    simplePlayerChrome(settings.playback, settings.iconLabels)

fun simplePlayerChrome(playback: PlaybackPrefs, iconLabels: Boolean = false): SimplePlayerChrome =
    SimplePlayerChrome(
        showSeekButtons = playback.showSeekButtons,
        showScreenshotButton = playback.showScreenshotButton,
        showDownloadButton = playback.showDownloadButton,
        showPipButton = playback.showPipButton,
        showPrevNextButtons = playback.showPrevNextButtons,
        showIconLabels = iconLabels,
    )

/** Labels under icons follows its own switch. */
fun simpleShowsIconLabels(settings: AppSettings): Boolean = settings.iconLabels

/**
 * Advanced mode is on only when every extra it owns is on: rewind and forward, screenshot,
 * download, picture-in-picture where that button exists, and labels under icons. Mixed extras leave it off.
 */
fun advancedModeOn(playback: PlaybackPrefs, iconLabels: Boolean, pipApplies: Boolean = true): Boolean =
    playback.showSeekButtons &&
        playback.showScreenshotButton &&
        playback.showDownloadButton &&
        iconLabels &&
        (!pipApplies || playback.showPipButton)

/** The extras Advanced mode turns on or off together. Previous and next are left alone. */
fun PlaybackPrefs.withAdvancedMode(on: Boolean): PlaybackPrefs = copy(
    showSeekButtons = on,
    showScreenshotButton = on,
    showDownloadButton = on,
    showPipButton = on,
    simpleMode = !on,
)

const val ADVANCED_MODE_TITLE = "Advanced mode"
const val ADVANCED_MODE_NOTE =
    "Off by default: rewind, forward, screenshot, download, picture-in-picture and the names under icons stay hidden. " +
        "On turns those extras on together. Each extra also has its own switch. Previous and next stay independent."
const val PREV_NEXT_TITLE = "Previous and next buttons"
const val PREV_NEXT_NOTE =
    "On by default on Android TV, phones and tablets, including while Advanced mode is off. " +
        "Skip still changes playlist entries when the buttons are hidden. A computer starts with them off."
const val SEEK_BUTTONS_TITLE = "Show seek buttons"
const val SEEK_BUTTONS_NOTE =
    "Rewind and forward in the player. Off leaves play and pause; seeking still works from the bar, keys and gestures."
const val SCREENSHOT_BUTTON_TITLE = "Show screenshot button"
const val SCREENSHOT_BUTTON_NOTE = "The camera button in the player. Off, a screenshot shortcut still takes one where the device has it."
const val DOWNLOAD_BUTTON_TITLE = "Show download button"
const val DOWNLOAD_BUTTON_NOTE =
    "The download button that saves a copy of a file playing through the room's file relay. Starts off; Advanced mode turns it on with the other extras."
const val HIDE_CONTROLS_BUTTON_TITLE = "Show Hide (H) button"
const val HIDE_CONTROLS_BUTTON_NOTE = "The Hide (H) button on the player. Off, H still hides and shows the controls."
const val PIP_BUTTON_TITLE = "Show picture-in-picture button"
const val PIP_BUTTON_NOTE = "The picture-in-picture button in the player. Off, picture-in-picture can still open from a shortcut where the device has one."
const val ROOM_STATUS_TITLE = "Show room status"
const val ROOM_STATUS_NOTE =
    "Off by default. On, the room name and how many people are watching and ready appear for a few seconds when that changes."
const val LABEL_BACKGROUND_TITLE = "Clock and status background"
const val LABEL_BACKGROUND_NOTE =
    "A dark background behind the player clock and the room status. Off leaves the text on the picture."
const val THEMES_TITLE = "Themes"
