package com.yarmiplaytv.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.DeviceUi
import com.yarmiplaytv.MainActivity
import com.yarmiplaytv.TestSupport
import com.yarmiplaytv.support.AppState
import com.yarmiplaytv.support.AppState.Companion.onMain
import com.yarmiplaytv.support.AppState.Companion.waitUntil
import com.yarmiplaytv.media.CompositeMediaSource
import com.yarmiplaytv.sync.PlaylistStatus
import com.yarmiplaytv.support.FakeJellyfin
import com.yarmiplaytv.support.FakePlex
import com.yarmiplaytv.support.FakeSyncplayServer
import com.yarmiplaytv.support.Scenarios
import com.yarmiplaytv.support.Screenshots
import com.yarmiplaytv.support.TvUi
import com.yarmiplaytv.ui.shared.openSourceComponents
import com.yarmiplaytv.update.Update
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** D-pad navigation through the TV UI: home, connect, settings, browse, the player panels and local playback. */
@RunWith(AndroidJUnit4::class)
class TvNavigationTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val tv = TvUi(compose)
    private val scenarios = Scenarios(state, syncplay, jellyfin)
    private var activity: ActivityScenario<MainActivity>? = null
    private val container get() = TestSupport.container

    @Before
    fun setUp() {
        Screenshots.idle = { compose.waitForIdle() }
        scenarios.baseline()
    }

    @After
    fun tearDown() {
        activity?.close()
        scenarios.tearDown()
        Screenshots.idle = {}
    }

    private fun launch() {
        activity = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
    }

    @Test
    fun homeTilesAndConnectForm() {
        launch()
        tv.awaitFocus("Join a Syncplay room")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Media servers")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Network shares")
        tv.key(KeyEvent.KEYCODE_DPAD_LEFT, times = 2)
        tv.awaitFocus("Join a Syncplay room")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.await("Syncplay room")
        tv.awaitFocus(AppState.PROFILE.host)
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus(AppState.PROFILE.username)
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus(AppState.PROFILE.room)
        tv.back()
        tv.awaitFocus("Join a Syncplay room")
    }

    @Test
    fun settingsToggleWithDpad() {
        launch()
        tv.awaitFocus("Join a Syncplay room")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Settings")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        // The categories come first; Syncing's settings show beside them, and Right goes into them.
        tv.awaitFocus("Media")
        tv.click("Syncing")
        tv.await("When I unpause")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("When I unpause")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Rewind when I'm ahead")
        val before = container.settings.value.sync.rewindOnDesync
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        waitUntil(5_000) { container.settings.value.sync.rewindOnDesync == !before }
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        waitUntil(5_000) { container.settings.value.sync.rewindOnDesync == before }
        tv.back()
        tv.awaitFocus("Join a Syncplay room")
    }

    @Test
    fun advancedModeAndPrevNextTogglesWithDpad() {
        launch()
        tv.awaitFocus("Join a Syncplay room")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Settings")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("Media")
        tv.click("Appearance")
        tv.await("Advanced mode")
        assertEquals(false, container.settings.value.playback.showSeekButtons)
        assertEquals(false, container.settings.value.playback.showDownloadButton)
        assertEquals(true, container.settings.value.playback.showPrevNextButtons)
        tv.click("Advanced mode")
        waitUntil(5_000) {
            container.settings.value.playback.showSeekButtons &&
                container.settings.value.playback.showDownloadButton &&
                container.settings.value.iconLabels
        }
        tv.click("Previous and next buttons")
        waitUntil(5_000) { !container.settings.value.playback.showPrevNextButtons }
        tv.click("Show download button")
        waitUntil(5_000) { !container.settings.value.playback.showDownloadButton }
        tv.click("Show screenshot button")
        waitUntil(5_000) { !container.settings.value.playback.showScreenshotButton }
        tv.click("Advanced mode")
        waitUntil(5_000) {
            container.settings.value.playback.showScreenshotButton && container.settings.value.playback.showDownloadButton
        }
        tv.click("Advanced mode")
        waitUntil(5_000) {
            !container.settings.value.playback.showSeekButtons &&
                !container.settings.value.playback.showDownloadButton &&
                !container.settings.value.iconLabels
        }
        tv.click("Previous and next buttons")
        waitUntil(5_000) { container.settings.value.playback.showPrevNextButtons }
        tv.back()
        tv.awaitFocus("Join a Syncplay room")
    }

    @Test
    fun appearanceThemesSubmenuWithDpad() {
        launch()
        tv.awaitFocus("Join a Syncplay room")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Settings")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("Media")
        tv.click("Appearance")
        tv.await("Themes")
        tv.click("Themes")
        tv.await("Back to Appearance")
        tv.click("Light")
        waitUntil(5_000) { container.settings.value.theme == "light" }
        tv.click("Appearance")
        tv.await("Advanced mode")
        tv.back()
        tv.awaitFocus("Join a Syncplay room")
        runBlocking { container.settingsStore.saveTheme("dark") }
    }

    @Test
    fun playerFocusFollowsAdvancedModeAndPrevNext() {
        scenarios.clipPlayingInRoom()
        launch()
        waitUntil(10_000) { container.player.state.value.fileLoaded }

        fun openControls() {
            tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
            tv.awaitFocus("Play/pause")
        }
        fun hideControls() {
            tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
            tv.awaitGone(HIDE_HINT)
        }

        // Defaults: Advanced mode off, previous and next on.
        openControls()
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Previous in the playlist")
        hideControls()

        // Advanced mode on, previous and next still on: rewind and screenshot return.
        runBlocking { container.settingsStore.saveAdvancedMode(true) }
        waitUntil(5_000) { container.settings.value.playback.showSeekButtons }
        openControls()
        for (next in listOf("Back", "Forward", "Previous in the playlist", "Next in the playlist", "Ready", "Screenshot")) {
            tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
            tv.awaitFocus(next)
        }
        hideControls()

        // Previous and next off, Advanced mode still on: rewind stays, skip buttons go.
        runBlocking {
            container.settingsStore.savePlayback(container.settings.value.playback.copy(showPrevNextButtons = false))
        }
        waitUntil(5_000) { !container.settings.value.playback.showPrevNextButtons }
        openControls()
        for (next in listOf("Back", "Forward", "Ready")) {
            tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
            tv.awaitFocus(next)
        }
        hideControls()

        // Advanced mode off and previous/next off: play/pause goes straight to Ready.
        runBlocking {
            container.settingsStore.saveAdvancedMode(false)
            container.settingsStore.savePlayback(container.settings.value.playback.copy(showPrevNextButtons = false))
        }
        waitUntil(5_000) { !container.settings.value.playback.showSeekButtons && !container.settings.value.playback.showPrevNextButtons }
        openControls()
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Ready")
        hideControls()
    }

    @Test
    fun controlsHideSettingPresetsAndCustom() {
        launch()
        tv.awaitFocus("Join a Syncplay room")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Settings")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("Media")
        tv.click("Playback")
        tv.await("Hide player controls after")
        fun hideSeconds() = container.settings.value.playback.controlsHideSeconds
        assertEquals(3, hideSeconds())
        for (expected in listOf(5, 10, 0)) {
            tv.click("Hide player controls after")
            waitUntil(5_000) { hideSeconds() == expected }
        }
        tv.await("Never")
        tv.click("Hide player controls after")
        tv.await("Custom time (seconds)")
        // On the Playback page the custom field comes first, then the language fields.
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("7")
        waitUntil(5_000) { hideSeconds() == 7 }
        tv.await("7 s (custom)")
        tv.click("Hide player controls after")
        waitUntil(5_000) { hideSeconds() == 2 }
        tv.awaitGone("Custom time (seconds)")
    }

    @Test
    fun updateNoticeWithDpad() {
        launch()
        tv.awaitFocus("Join a Syncplay room")
        onMain { container.updates.show(Update("99.0", "https://tv.yarmiplay.com/", "https://tv.yarmiplay.com/YarmiplayTV.apk", null)) }
        tv.await("YarmiplayTV 99.0 is available")
        // The download page's APK installs updates itself; OK on the notice would download this one, so Not now.
        tv.await("Install it now")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("YarmiplayTV 99.0 is available")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Settings")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("YarmiplayTV 99.0 is available")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Not now")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        waitUntil(5_000) { container.updates.state.value == null && container.settings.value.dismissedUpdate == "99.0" }
        tv.awaitFocus("Join a Syncplay room")
    }

    @Test
    fun licensesScrollWithDpad() {
        launch()
        tv.awaitFocus("Join a Syncplay room")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Settings")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("Media")
        tv.click("About")
        tv.click("Open-source licenses")
        tv.awaitFocus("mpv")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("FFmpeg")
        // Down all the way reaches the last entry, however long the list gets.
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN, times = openSourceComponents.size + 2)
        tv.awaitFocus(openSourceComponents.last().name)
        tv.back()
        tv.awaitFocus("Media")
    }

    @Test
    fun settingsOpensMediaServersWithDpad() {
        launch()
        tv.awaitFocus("Join a Syncplay room")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Settings")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        // Media is the first category, and its settings show beside it: Right goes to Media servers.
        tv.awaitFocus("Media")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Add Jellyfin and Plex servers")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.await("No media servers yet")
        tv.awaitFocus("Add Jellyfin server")
        tv.back()
        tv.await("Add Jellyfin and Plex servers")
    }

    @Test
    fun browseLibraryWithDpad() {
        state.signInJellyfin(jellyfin)
        launch()
        tv.await("Libraries")
        tv.awaitFocus("Join a Syncplay room")
        // The tiles' second row (Player, under the room tile) is on the way down to the libraries.
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Open player")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Shows")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("Orbit Station")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Harbor Lights")
        tv.key(KeyEvent.KEYCODE_DPAD_LEFT)
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("Docking")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("Play")
        tv.await("Join a Syncplay room to watch together")
        tv.back()
        tv.awaitFocus("Docking")
        tv.awaitActivityFocus()
        tv.back()
        tv.awaitGone("Docking")
        tv.back()
        tv.await("Libraries")
    }

    @Test
    fun plexLinkAndServersScreens() {
        launch()
        tv.awaitFocus("Join a Syncplay room")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Media servers")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        // Jellyfin and Plex side by side, focus on the first Add.
        tv.awaitFocus("Add Jellyfin server")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Add Plex server")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.await("Link this TV to your Plex account")
        tv.awaitFocus("Get a link code")
        tv.back()
        tv.awaitFocus("Add Jellyfin server")
        tv.back()
        tv.await("Join a Syncplay room")

        state.signInPlex(plex)
        tv.click("Plex: Plex Server")
        tv.await("Add Plex server")
        tv.awaitFocus("Sign out")
        tv.awaitGone("Get a link code")
        tv.back()
        tv.await("Plex: Plex Server")
    }

    @Test
    fun signOutOfOneOfTwoServersWithDpad() {
        state.signInJellyfin(jellyfin)
        state.signInJellyfin(jellyfin2)
        launch()
        tv.awaitFocus("Join a Syncplay room")
        tv.click("Jellyfin: 2 servers")
        tv.await("Media servers")
        tv.await("Bedroom Server")
        tv.awaitFocus("Sign out")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        waitUntil(5_000) { container.servers.value.map { it.key } == listOf(jellyfin2.key) }
        tv.awaitGone("Screenshot Server")
        tv.awaitFocus("Sign out")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Add Plex server")
        tv.back()
        tv.await("Jellyfin: Bedroom Server")
    }

    @Test
    fun browseBothServersWithDpad() {
        state.signInJellyfin(jellyfin)
        state.signInPlex(plex)
        waitUntil(5_000) { container.mediaSource.value is CompositeMediaSource }
        launch()
        tv.await("Libraries")
        tv.awaitFocus("Join a Syncplay room")
        // The tiles' second row (Player, under the room tile) is on the way down to the libraries.
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Open player")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Shows")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT, times = 2)
        tv.awaitFocus("Films")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("Lantern Festival")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Paper Boats")
        tv.back()
        tv.await("Libraries")
    }

    @Test
    fun playerPanelsWithDpad() {
        scenarios.clipPlayingInRoom()
        launch()
        waitUntil(10_000) { container.player.state.value.fileLoaded }

        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("Play/pause")
        // Advanced mode starts off: rewind, forward and screenshot stay hidden. Previous and next stay on.
        for (next in listOf("Previous in the playlist", "Next in the playlist", "Ready", "Menus", "Browse")) {
            tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
            tv.awaitFocus(next)
        }
        // Menus opens the room the first time.
        tv.key(KeyEvent.KEYCODE_DPAD_LEFT)
        tv.awaitFocus("Menus")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("I'm ready")
        tv.await("Different size than yours")
        // Up reaches the room's tab, and moving along the tabs switches menu.
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Room")
        tv.key(KeyEvent.KEYCODE_DPAD_LEFT)
        tv.awaitFocus("Shared playlist")
        tv.await("everyone sees these changes"); tv.await("File size differs from Alex's")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT, times = 2)
        tv.awaitFocus("Chat")
        tv.await("Give me a minute")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Audio")
        // Down from the tab enters the timing row; right moves across it; up returns to the tab.
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Reset audio timing")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Earlier audio")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Later audio")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Audio")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Subtitles")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Reset subtitle size")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Smaller subtitles")
        val scale = container.subtitleScale.value
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Larger subtitles")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        waitUntil(5_000) { container.subtitleScale.value > scale }
        // Down the rows reaches the track list. Left from Off stays in the menu.
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Reset subtitle timing")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Reset subtitle placement")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Off")
        tv.key(KeyEvent.KEYCODE_DPAD_LEFT)
        tv.awaitFocus("Off")
        // Back closes it, straight back to the video; up opens the menu used last.
        tv.back()
        tv.awaitGone("Off")
        tv.awaitGone(HIDE_HINT)
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Off")
        // Menu closes it too.
        tv.key(KeyEvent.KEYCODE_MENU)
        tv.awaitGone("Off")
        // Down and Menu each show and hide the controls.
        for (key in listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU)) {
            tv.key(key)
            tv.awaitFocus("Play/pause")
            tv.await(HIDE_HINT)
            tv.key(key)
            tv.awaitGone(HIDE_HINT)
        }
        // Up from the controls' buttons opens the menu used last.
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("Play/pause")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Off")
        tv.awaitGone(HIDE_HINT)
        tv.back()
        tv.awaitGone("Off")
        tv.awaitGone(HIDE_HINT)
        assertEquals(true, container.player.state.value.paused)
    }

    @Test
    fun emptyPlaylistConfirmKeepsFocusOnTv() {
        scenarios.clipPlayingInRoom()
        launch()
        waitUntil(10_000) { container.player.state.value.fileLoaded }
        waitUntil(5_000) { container.sync.room.value.playlist.size == 3 }
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("Play/pause")
        for (next in listOf("Previous in the playlist", "Next in the playlist", "Ready", "Menus")) {
            tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
            tv.awaitFocus(next)
        }
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("I'm ready")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Room")
        tv.key(KeyEvent.KEYCODE_DPAD_LEFT)
        tv.awaitFocus("Shared playlist")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        // Walk the playlist actions until Empty playlist is focused.
        repeat(8) {
            val focused = compose.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes()
            val labels = focused.flatMap { node ->
                node.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.map { it.text }
            }
            if (labels.any { it.contains("Empty playlist") }) return@repeat
            tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
        tv.awaitFocus("Empty playlist")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.await("Remove every entry for everyone in the room?")
        tv.awaitFocus("Empty playlist")
        compose.onNodeWithTag("playlist_empty_confirm").assertIsFocused()
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Cancel")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitGone("Remove every entry for everyone in the room?")
        tv.awaitFocus("Empty playlist")
        compose.onNodeWithTag("playlist_empty").assertIsFocused()
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("Empty playlist")
        compose.onNodeWithTag("playlist_empty_confirm").assertIsFocused()
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.await("The playlist is empty.")
        tv.awaitFocus("Add from your libraries")
    }

    @Test
    fun videoAdjustmentsWithDpad() {
        scenarios.clipPlayingInRoom()
        launch()
        waitUntil(10_000) { container.player.state.value.fileLoaded }
        // Up opens the menus on the room panel's first button; Up from there reaches its tab.
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("I'm ready")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Room")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT, times = 4)
        tv.awaitFocus("Video")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Reset speed")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Slower")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Faster")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Reset zoom")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Reset speed")
        tv.key(KeyEvent.KEYCODE_DPAD_LEFT)
        tv.awaitFocus("Reset speed")
        tv.back()
        tv.awaitGone("Reset speed")
        tv.awaitGone(HIDE_HINT)
    }

    @Test
    fun fileNotFoundDismissWithDpad() {
        scenarios.fileNotFound()
        launch()
        tv.await("Couldn't find this file")
        tv.awaitFocus("Search again")
        tv.key(KeyEvent.KEYCODE_DPAD_LEFT)
        tv.awaitFocus("Search again")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Connect Jellyfin")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Connect Plex")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Dismiss")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Dismiss")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.await("Nothing playing")
        // The room's file is still there to look for.
        tv.await("Harbor Lights S02E05.mkv")
        tv.awaitFocus("Search again")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Browse")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Exit")
        tv.key(KeyEvent.KEYCODE_DPAD_LEFT, times = 2)
        tv.awaitFocus("Search again")
    }

    @Test
    fun fileNotFoundSecondRowWithDpad() {
        scenarios.fileNotFound()
        launch()
        tv.await("Couldn't find this file")
        tv.await("Browse")
        tv.await("Room")
        tv.await("Playlist")
        tv.awaitFocus("Search again")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Browse")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Room")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Playlist")
        // The row ends at Playlist. Down stays there too.
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Playlist")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Playlist")
        tv.key(KeyEvent.KEYCODE_DPAD_LEFT, times = 2)
        tv.awaitFocus("Browse")
        tv.key(KeyEvent.KEYCODE_DPAD_LEFT)
        tv.awaitFocus("Browse")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Search again")
        // Dismiss is past the second row's end, so Down steps onto Playlist and Up returns to the button above it.
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT, times = 3)
        tv.awaitFocus("Dismiss")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Playlist")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Connect Plex")
        tv.key(KeyEvent.KEYCODE_DPAD_LEFT)
        tv.awaitFocus("Connect Jellyfin")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Room")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Connect Jellyfin")
    }

    @Test
    fun fileNotFoundSecondRowWithALibrary() {
        state.signInJellyfin(jellyfin)
        scenarios.fileNotFound()
        launch()
        tv.await("Pick manually")
        tv.awaitFocus("Search again")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Browse")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Room")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Playlist")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Dismiss")
        tv.key(KeyEvent.KEYCODE_DPAD_LEFT)
        tv.awaitFocus("Pick manually")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Room")
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.awaitFocus("Pick manually")
        tv.key(KeyEvent.KEYCODE_DPAD_LEFT)
        tv.awaitFocus("Search again")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Browse")
    }

    @Test
    fun fileNotFoundBrowseRoomAndPlaylist() {
        scenarios.fileNotFound()
        launch()
        tv.awaitFocus("Search again")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("Browse")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.await("Files on this device")
        tv.back()
        tv.await("Couldn't find this file")
        tv.awaitFocus("Search again")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Room")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.awaitFocus("ready")
        tv.back()
        tv.await("Couldn't find this file")
        tv.awaitFocus("Search again")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT, times = 2)
        tv.awaitFocus("Playlist")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.await("Shared playlist")
        tv.back()
        tv.await("Couldn't find this file")
        // Back still closes the card, then leaves the player.
        tv.awaitFocus("Search again")
        tv.back()
        tv.await("Nothing playing")
        tv.back()
        tv.awaitGone("Nothing playing")
    }

    @Test
    fun fileNotFoundDismissWithBack() {
        scenarios.fileNotFound()
        launch()
        tv.awaitFocus("Search again")
        tv.back()
        tv.await("Nothing playing")
        tv.awaitFocus("Search again")
    }

    @Test
    fun fileNotFoundWithLibraryDismissesFromTheRemote() {
        state.signInJellyfin(jellyfin)
        scenarios.fileNotFound()
        launch()
        tv.await("Pick manually")
        tv.awaitFocus("Search again")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Pick manually")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tv.awaitFocus("Dismiss")
        tv.back()
        tv.await("Nothing playing")
    }

    @Test
    fun searchAgainFindsTheFileOnceItIsThere() {
        scenarios.fileNotFound(ON_JELLYFIN)
        launch()
        tv.await("Couldn't find this file")
        tv.awaitFocus("Search again")
        state.signInJellyfin(jellyfin)
        tv.await("Pick manually")
        tv.awaitFocus("Search again")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        waitUntil(15_000) { container.playlist.nowPlaying.value?.fileName == ON_JELLYFIN }
        tv.awaitGone("Couldn't find this file")
    }

    @Test
    fun searchAgainFromNothingPlaying() {
        scenarios.fileNotFound(ON_JELLYFIN)
        launch()
        tv.awaitFocus("Search again")
        tv.back()
        tv.await("Nothing playing")
        tv.awaitFocus("Search again")
        // Still nowhere to look: the card comes back, on Search again.
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.await("Couldn't find this file")
        tv.awaitFocus("Search again")
        tv.back()
        tv.awaitFocus("Search again")
        state.signInJellyfin(jellyfin)
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
        waitUntil(15_000) { container.playlist.nowPlaying.value?.fileName == ON_JELLYFIN }
        tv.awaitGone("Nothing playing")
    }

    @Test
    fun reopeningThePlayerLooksAgainForAGivenUpFile() {
        scenarios.fileNotFound(ON_JELLYFIN)
        launch()
        tv.awaitFocus("Search again")
        tv.back()
        tv.await("Nothing playing")
        tv.back()
        tv.awaitGone("Nothing playing")
        state.signInJellyfin(jellyfin)
        assertTrue(container.playlist.status.value !is PlaylistStatus.Resolving)
        tv.click("Open player")
        waitUntil(15_000) { container.playlist.nowPlaying.value?.fileName == ON_JELLYFIN }
        tv.awaitGone("Couldn't find this file")
    }

    @Test
    fun localClipPlaysOnTv() {
        val uri = TestSupport.insertClip("YarmiplayTV TV Clip - ${System.currentTimeMillis() % 100000}.mp4")
        try {
            launch()
            tv.awaitFocus("Join a Syncplay room")
            container.playlist.playLocal(uri.toString(), inRoom = false)
            waitUntil(20_000) { container.player.state.value.fileLoaded }
            waitUntil(10_000) { !container.player.state.value.paused && container.player.currentPosition() > 0.5 }
            // While playing, the controls hide after 3 s of the test clock, which the position ticker races through.
            onMain { container.player.setPaused(true) }
            tv.key(KeyEvent.KEYCODE_DPAD_CENTER)
            tv.awaitFocus("Play/pause")
            tv.await("YarmiplayTV TV Clip")
        } finally {
            TestSupport.delete(uri)
        }
    }

    companion object {
            private const val HIDE_HINT = "▼ Hide"
        /** A file the fake Jellyfin has, so it's found once that server is signed in. */
        private const val ON_JELLYFIN = "Paper Boats (2018).mkv"
        private val state = AppState()
        private lateinit var syncplay: FakeSyncplayServer
        private lateinit var jellyfin: FakeJellyfin
        private lateinit var jellyfin2: FakeJellyfin
        private lateinit var plex: FakePlex

        @BeforeClass
        @JvmStatic
        fun setUpClass() {
            assumeTrue("TV only", DeviceUi.kind(TestSupport.app) == DeviceKind.TV)
            syncplay = FakeSyncplayServer()
            jellyfin = FakeJellyfin()
            jellyfin2 = FakeJellyfin(FakeJellyfin.PORT + 1, serverId = "fake-server-2", serverName = "Bedroom Server")
            plex = FakePlex()
            state.snapshot()
        }

        @AfterClass
        @JvmStatic
        fun tearDownClass() {
            if (!::syncplay.isInitialized) return
            syncplay.close()
            jellyfin.close()
            jellyfin2.close()
            plex.close()
            state.restore()
        }
    }
}
