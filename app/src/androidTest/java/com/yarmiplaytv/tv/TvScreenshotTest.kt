package com.yarmiplaytv.tv

import android.graphics.RectF
import android.view.KeyEvent
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.DeviceUi
import com.yarmiplaytv.MainActivity
import com.yarmiplaytv.TestSupport
import com.yarmiplaytv.media.CompositeMediaSource
import com.yarmiplaytv.sync.PlaylistStatus
import com.yarmiplaytv.support.AppState
import com.yarmiplaytv.support.AppState.Companion.onMain
import com.yarmiplaytv.support.AppState.Companion.waitUntil
import com.yarmiplaytv.support.FakeJellyfin
import com.yarmiplaytv.support.FakePlex
import com.yarmiplaytv.support.FakeSyncplayServer
import com.yarmiplaytv.support.Scenarios
import com.yarmiplaytv.support.Screenshots
import com.yarmiplaytv.support.TvUi
import org.junit.After
import org.junit.AfterClass
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Reference screenshots of every TV screen, player overlay and panel in fixed states. */
@RunWith(AndroidJUnit4::class)
class TvScreenshotTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val tv = TvUi(compose)
    private val scenarios = Scenarios(state, syncplay, jellyfin)
    private var activity: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        Screenshots.idle = { compose.waitForIdle() }
        scenarios.baseline()
    }

    @After
    fun tearDown() {
        activity?.close()
        Screenshots.idle = {}
        scenarios.tearDown()
    }

    private fun launch() {
        activity = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
    }

    /** Close before setting up the next state, or the open activity handles its "open the player" request. */
    private fun closeActivity() {
        activity?.close()
        activity = null
    }

    private fun shot(name: String, ignore: List<RectF> = emptyList()) {
        compose.waitForIdle()
        Screenshots.check(name, ignore = ignore)
    }

    @Test
    fun signedOutScreens() {
        launch()
        tv.await("Join a Syncplay room")
        shot("home")
        tv.click("Join a Syncplay room"); tv.await("Syncplay room")
        shot("connect")
        tv.back(); tv.await("Media servers")
        tv.click("Media servers"); tv.await("Add Jellyfin server")
        tv.click("Add Jellyfin server"); tv.await("Quick Connect")
        tv.await("Living Room")
        shot("jellyfin_login")
        tv.back(); tv.await("Add Plex server")
        tv.click("Add Plex server"); tv.await("Link this TV to your Plex account")
        shot("plex_login")
        tv.back(); tv.await("Add Jellyfin server")
        tv.back(); tv.await("Join a Syncplay room")
        tv.click("Settings"); tv.await("Add Jellyfin and Plex servers")
        shot("settings")
        Screenshots.assertAllMatched()
    }

    @Test
    fun signedInAndInRoom() {
        scenarios.busyRoom()
        launch()
        // The home screen's rows below the libraries start off screen, where the list doesn't lay them out.
        tv.await("Libraries"); tv.await("Movies")
        shot("home_full")
        tv.click("Shows"); tv.await("Harbor Lights")
        shot("browse_shows")
        tv.click("Orbit Station"); tv.await("Docking")
        shot("browse_series")
        tv.click("Docking"); tv.await("Play for everyone")
        shot("item_actions")
        tv.back(); tv.awaitGone("Play for everyone"); tv.awaitActivityFocus()
        tv.back(); tv.awaitGone("Docking")
        tv.back(); tv.await("Libraries")
        tv.click("Search"); tv.await("Type to search")
        shot("search")
        tv.back()
        // The room tile opens the room; its Connection button opens the join form, which says where we are.
        tv.click("Room: ${FakeSyncplayServer.ROOM}"); tv.await("Connection")
        tv.click("Connection"); tv.await("Connected to")
        shot("connect_connected")
        Screenshots.assertAllMatched()
    }

    @Test
    fun bothServers() {
        state.signInJellyfin(jellyfin)
        state.signInPlex(plex)
        waitUntil(5_000) { TestSupport.container.mediaSource.value is CompositeMediaSource }
        launch()
        tv.await("Films"); tv.await("Movies")
        shot("home_both_servers")
        tv.click("Settings"); tv.awaitFocus("Media")
        tv.key(KeyEvent.KEYCODE_DPAD_RIGHT); tv.key(KeyEvent.KEYCODE_DPAD_DOWN); tv.awaitFocus("Preferred server")
        shot("settings_both_servers")
        Screenshots.assertAllMatched()
    }

    @Test
    fun manyServers() {
        state.signInJellyfin(jellyfin)
        state.signInJellyfin(jellyfin2)
        state.signInPlex(plex)
        waitUntil(5_000) { (TestSupport.container.mediaSource.value as? CompositeMediaSource)?.sources?.size == 3 }
        launch()
        tv.await("Jellyfin: 2 servers"); tv.await("Libraries"); tv.await("Movies")
        shot("home_many_servers")
        tv.click("Jellyfin: 2 servers"); tv.await("Media servers"); tv.await("Plex Server")
        shot("servers")
        Screenshots.assertAllMatched()
    }

    @Test
    fun playerControlsAndPanels() {
        scenarios.clipPlayingInRoom()
        launch()
        waitUntil(10_000) { TestSupport.container.player.state.value.fileLoaded }
        scenarios.awaitCacheSettled()
        shot("player")
        tv.key(KeyEvent.KEYCODE_DPAD_CENTER); tv.await("0:00")
        shot("player_controls", ignore = listOf(SEEK_BAR_CACHE_END))
        // Menus opens the room; each menu's tab switches to it.
        tv.click("Menus"); tv.await("I'm ready")
        val panels = listOf("Shared playlist" to "playlist", "Room" to "room", "Chat" to "chat", "Audio" to "audio", "Subtitles" to "subtitles")
        for ((label, slug) in panels) {
            tv.click(label)
            tv.await(
                when (slug) {
                    "playlist" -> "everyone sees these changes"
                    "room" -> "I'm ready"
                    "chat" -> "Message"
                    "audio" -> "Audio"
                    else -> "Off"
                },
            )
            shot("player_panel_$slug")
        }
        Screenshots.assertAllMatched()
    }

    @Test
    fun playerStatusCards() {
        scenarios.loadingStream()
        launch()
        tv.await("Loading")
        shot("player_loading")

        closeActivity()
        onMain { TestSupport.container.playlist.stop() }
        scenarios.failedStream()
        launch()
        tv.await("Couldn't play this file")
        shot("player_failed")

        closeActivity()
        onMain { TestSupport.container.playlist.stop() }
        scenarios.fileNotFound()
        launch()
        tv.await("Couldn't find this file")
        shot("player_not_found")
        tv.click("Dismiss"); tv.await("Nothing playing")
        shot("player_nothing_playing")
        Screenshots.assertAllMatched()
    }

    @Test
    fun pickManuallyFromJellyfin() {
        state.signInJellyfin(jellyfin)
        scenarios.fileNotFound()
        waitUntil(10_000) { (TestSupport.container.playlist.status.value as? PlaylistStatus.NotFound)?.reason?.contains("Screenshot Server") == true }
        launch()
        tv.await("Pick manually")
        shot("player_not_found_jellyfin")
        tv.click("Pick manually"); tv.await("Pick the item to play for")
        compose.mainClock.advanceTimeBy(1_000) // the search debounce runs on the test clock
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Harbor Lights")).fetchSemanticsNodes().size >= 2 }
        shot("search_pick")
        Screenshots.assertAllMatched()
    }

    companion object {
        /** The end of the seek bar's buffered part follows mpv's demuxer cache, which settles a frame apart between runs. */
        private val SEEK_BAR_CACHE_END = RectF(0.80f, 0.765f, 0.95f, 0.79f)

        private val state = AppState()
        private lateinit var syncplay: FakeSyncplayServer
        private lateinit var jellyfin: FakeJellyfin
        private lateinit var jellyfin2: FakeJellyfin
        private lateinit var plex: FakePlex

        @BeforeClass
        @JvmStatic
        fun setUpClass() {
            assumeTrue("TV only", DeviceUi.kind(TestSupport.app) == DeviceKind.TV)
            assumeTrue("needs -e screenshots true", Screenshots.enabled)
            syncplay = FakeSyncplayServer()
            jellyfin = FakeJellyfin()
            jellyfin2 = FakeJellyfin(FakeJellyfin.PORT + 1, serverId = "fake-server-2", serverName = "Bedroom Server")
            plex = FakePlex()
            state.snapshot()
            Screenshots.prepareDevice()
        }

        @AfterClass
        @JvmStatic
        fun tearDownClass() {
            if (!::syncplay.isInitialized) return
            Screenshots.restoreDevice()
            syncplay.close()
            jellyfin.close()
            jellyfin2.close()
            plex.close()
            state.restore()
        }
    }
}
