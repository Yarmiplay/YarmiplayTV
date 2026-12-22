package com.yarmiplaytv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.ui.player.simpleShowsIconLabels

/**
 * Whether icon-only buttons (the player bar, the menu tabs, the playlist tools) show a short name under the icon.
 * Settings > Appearance > Labels under icons. Phones, tablets and TV start with this on; a computer starts with it off.
 * On Android, Simple mode also hides the names until that switch is turned off.
 */
val LocalIconLabels = staticCompositionLocalOf { true }

/** The Labels under icons setting, for a theme to provide as [LocalIconLabels]. */
@Composable
fun appIconLabels(container: AppContainer): Boolean {
    val settings by container.settings.collectAsStateWithLifecycle()
    return settings.iconLabels
}

/** Android labels: off while Simple mode is on; otherwise the Labels under icons setting. */
@Composable
fun simpleIconLabels(container: AppContainer): Boolean {
    val settings by container.settings.collectAsStateWithLifecycle()
    return simpleShowsIconLabels(settings)
}

/** TV labels: off while Simple mode is on; otherwise the Labels under icons setting. */
@Composable
fun tvIconLabels(container: AppContainer): Boolean = simpleIconLabels(container)

/** What Settings says about the labels switch. */
const val ICON_LABELS_TITLE = "Labels under icons"
const val ICON_LABELS_NOTE = "A short name under the player's buttons, including Ready and Voice, the menu tabs and the playlist tools. Off shows only the icons. A computer starts with this off."

/** The switch for the shared playlist's compact rows. */
const val COMPACT_PLAYLIST_TITLE = "Compact playlist"
const val COMPACT_PLAYLIST_NOTE = "Each shared playlist entry on one short line, so more fit. Off shows the whole name (and the thumbnail on a computer)."

/** The switch for the Player entry on the phone, tablet and desktop navigation. */
const val SHOW_PLAYER_TAB_TITLE = "Show Player tab"
const val SHOW_PLAYER_TAB_NOTE =
    "Puts Player with Home, Library, Room and Settings. Off, those four stay. On a computer Player starts on the side list. While something is playing, a bar above them opens the player."

/** Desktop: fold Playlist, Chat and Room back into one side-list item. */
const val MERGE_ROOM_SIDEBAR_TITLE = "Merge Room sidebar"
const val MERGE_ROOM_SIDEBAR_NOTE =
    "Puts Playlist, Chat and Room back into one Room item in the side list. Off, those three sit there on their own while you're in a room. Playlist and Chat stay hidden until you join."

/** The switch for the codec line under the seek bar. */
const val PLAYBACK_DETAILS_TITLE = "Show playback details"
const val PLAYBACK_DETAILS_NOTE = "Under the seek bar: the video's codec, height and hardware or software decoding"

const val DEBUG_MODE_TITLE = "Debug mode"
const val DEBUG_MODE_NOTE =
    "Shows a panel over the video with the player's state, this device's audio outputs and the app's log (what adb logcat would show). Turn it on, play the file that misbehaves, then save the report here"
const val DEBUG_SAVE_TITLE = "Save debug report"
const val DEBUG_SAVE_NOTE = "Writes the panel and the whole log to a text file in Download/YarmiplayTV, ready to attach to a GitHub issue. Links' keys and tokens are removed"
