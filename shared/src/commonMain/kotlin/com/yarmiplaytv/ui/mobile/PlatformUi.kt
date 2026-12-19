package com.yarmiplaytv.ui.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Dp
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.player.Player
import com.yarmiplaytv.relay.SaveTarget

/** Lets uiautomator (`scripts/ui.ps1 -Id`) see test tags. Dialogs and sheets are separate windows and need their own. */
expect fun Modifier.exposeTestTags(): Modifier

/** System back on Android; Esc or the mouse back button on desktop. */
@Composable
expect fun PlatformBackHandler(enabled: Boolean = true, onBack: () -> Unit)

/** Desktop gamepad LB/RB cycle the sidebar; Android ignores this. */
internal expect fun bindSectionCycle(cycle: (Int) -> Unit)
internal expect fun unbindSectionCycle()

/** Where the player draws its video. */
@Composable
expect fun VideoSurface(player: Player, modifier: Modifier = Modifier)

/** What the player screen does in response to input; each platform maps its own gestures and keys onto it. */
class PlayerInput(
    val seekStep: Double,
    val controlsVisible: Boolean,
    val toggleControls: () -> Unit,
    val showControls: () -> Unit,
    val togglePause: () -> Unit,
    val seekBy: (Double) -> Unit,
    /** The room playlist's next (true) or previous entry; nothing when there's none. */
    val skip: (Boolean) -> Unit = {},
)

/** How long the player controls stay up without input while a video plays and the pointer isn't on them. */
expect val controlsHideMillis: Long

/** Counts a screen's compositions. Desktop tests read it; other platforms ignore it. */
expect fun noteScreenComposition(screen: String)

/** Desktop: the player's top bar has a Hide button (and H hides), since a click on the video pauses instead. */
expect val hideControlsButton: Boolean

/** How tall the player's thin tracks (seek bar, volume) are to the pointer: taller for fingers than for the mouse. */
expect val playerTrackTouchHeight: Dp

/** Mute button and volume slider in the player's bar: mpv's volume on desktop, the device's media volume on Android. */
@Composable
expect fun PlayerVolumeControl(onInteract: () -> Unit, modifier: Modifier = Modifier, onVideo: Boolean = true)

/** On the whole player screen: desktop mouse movement, scroll wheel and keyboard shortcuts. Nothing on Android. */
@Composable
expect fun Modifier.playerScreenInput(input: PlayerInput): Modifier

/**
 * On the video area. Android: tap toggles the controls, double tap seeks back/forward or pauses by screen
 * thirds. Desktop: left click clears focus, double-click toggles full screen, click-drag moves the window,
 * right-click toggles play/pause; overlay controls sit above this layer.
 */
@Composable
expect fun Modifier.videoGestures(input: PlayerInput): Modifier

enum class RoomPanelTab(val label: String) { ROOM("Room"), PLAYLIST("Playlist"), CHAT("Chat"), MAL("List") }

/** The three room sections on Android tabs and the desktop side list. Playlist is first so it can be the default. */
enum class RoomPane(val label: String) { PLAYLIST("Playlist"), CHAT("Chat"), ROOM("Room") }

/**
 * Desktop shows room, playlist and chat in a side panel next to the video: opens it on [tab] (or closes it
 * when it's already showing that tab) and returns true. Android returns false and uses bottom sheets.
 */
expect fun toggleRoomSidePanel(tab: RoomPanelTab): Boolean

/** The side panel next to the video while it's open (desktop); nothing on Android. */
@Composable
expect fun RoomSidePanel(container: AppContainer)

/**
 * Keeps the screen on while the player is on screen, and hides the system bars unless [systemBars] (the portrait
 * layout keeps them; landscape and portrait full screen are edge to edge). In picture-in-picture
 * ([pictureInPicture]) only the screen stays on: the window is the system's then.
 */
@Composable
expect fun FullscreenLandscape(pictureInPicture: Boolean = false, systemBars: Boolean = false)

/**
 * Turns an Android phone or tablet between portrait and full-screen landscape, or null on desktop (where
 * double-click and F toggle the window's full screen). [isPortrait] is the orientation now.
 */
@Composable
expect fun rememberFullscreenToggle(isPortrait: Boolean): (() -> Unit)?

/**
 * Picture-in-picture for the player: Android's PiP window, the desktop's mini player. [active] while the video is
 * in it; [toggle] goes in (and on desktop, back out: Android's window is expanded with the system's controls).
 */
class PictureInPicture(val supported: Boolean, val active: Boolean, val toggle: () -> Unit)

/** Whether the player is in picture-in-picture right now, so the app's dialogs stay out of the small window. */
object PlayerPictureInPicture {
    var active: Boolean by mutableStateOf(false)
}

/**
 * A portrait video fills the upright screen (portrait full screen). The player owns it; the root reads it to leave
 * out the navigation bar, as it does in landscape and picture-in-picture.
 */
object PlayerPortraitFullscreen {
    var active: Boolean by mutableStateOf(false)
}

/**
 * While the player is on screen. [autoEnter]: Android goes into PiP by itself when the app is left while a video
 * plays. Android also puts a play/pause button in the PiP window, and closing the window pauses a video watched
 * alone (in a room that would pause everyone, so there it plays on as when switching apps).
 */
@Composable
expect fun rememberPictureInPicture(player: Player, autoEnter: Boolean, inRoom: Boolean, audioOnly: Boolean = false): PictureInPicture

/** Settings have a row to go into picture-in-picture automatically ([autoPictureInPictureTitle]). */
expect val autoPictureInPictureSetting: Boolean

/** That row: "when leaving the app" on Android, "when minimized" on desktop. */
expect val autoPictureInPictureTitle: String
expect val autoPictureInPictureSubtitle: String

/** The key that presses the player's Skip button, shown on it: Y on desktop, none on Android. */
expect val skipKeyHint: String?

/** The player's picture-in-picture button: "Picture-in-picture" on Android, "Picture-in-picture (F12)" on desktop. */
expect val pictureInPictureLabel: String

/**
 * Picture-in-picture is a window of its own (desktop): while it's open the player screen shows where the video went,
 * and the rest of the app stays usable. On Android the activity itself becomes the PiP window.
 */
expect val pictureInPictureWindow: Boolean

/** System "open video" picker; [onPicked] gets a content:// (Android) or file:// (desktop) URI. */
@Composable
expect fun rememberVideoPicker(onPicked: (String) -> Unit): () -> Unit

/** System picker for a subtitle file (.srt, .ass, .ssa, .vtt). [onPicked] gets its URI. */
@Composable
expect fun rememberSubtitlePicker(onPicked: (String) -> Unit): () -> Unit

/** Picks a folder and adds it to the media folders. */
@Composable
expect fun rememberFolderPicker(container: AppContainer): () -> Unit

/**
 * A storage action on the Files screen. [label] is the button. [run] scans mounted volumes (website APK)
 * or opens the system folder picker (Play).
 */
data class StorageScan(val label: String, val run: () -> Unit)

/**
 * On Android, either scans USB and shared storage (website APK, after all-files access) or opens the
 * folder picker (Play). [onUnavailable] gets a note when the device has no documents UI.
 * Null where the platform has no separate volume action (desktop already picks folders).
 */
@Composable
expect fun rememberStorageScan(container: AppContainer, onUnavailable: (String) -> Unit): StorageScan?

/**
 * Asks where to save a copy of a relayed file named `fileName`, or uses the download folder from settings without
 * asking. `onPicked` isn't called when the user cancels.
 */
@Composable
expect fun rememberSavePicker(container: AppContainer): (fileName: String, onPicked: (SaveTarget) -> Unit) -> Unit

/**
 * Picks a folder to save into; [onPicked] gets its URI (a writable content:// tree on Android, file:// on desktop).
 * [title] heads the desktop dialog.
 */
@Composable
expect fun rememberDirectoryPicker(title: String, onPicked: (String) -> Unit): () -> Unit

/** File name from the last segment of a file URI, for files the local library doesn't list. */
expect fun uriFileName(uri: String): String?

@Composable
expect fun appLogoPainter(): Painter

/**
 * Signing in to MyAnimeList happens on its page inside the app ([MalSignInPage]) on Android: in the browser the app
 * would be in the background, where Android freezes or closes it and the redirect to localhost goes unanswered.
 * Desktop opens the browser and catches the redirect with a loopback server.
 */
expect val malSignInInApp: Boolean

/**
 * MyAnimeList's sign-in page at [url] in a web view (Android; nothing on desktop). [onNavigate] sees where the page
 * goes and returns true for the redirect it handled; the app never reads the form, and the web view's cookies and
 * storage are deleted afterwards. [remotePointer] (TV) adds a pointer the remote's arrows move and OK taps with.
 */
@Composable
expect fun MalSignInPage(url: String, onNavigate: (String) -> Boolean, modifier: Modifier = Modifier, remotePointer: Boolean = false)

/**
 * The Windows renderer setting. False on Android, macOS and Linux, so those builds never show it.
 * A desktop test sets `yarmiplaytv.windowsRendererSetting` to draw it without a Windows machine.
 */
expect fun showWindowsRendererSetting(): Boolean
