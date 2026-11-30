package com.yarmiplaytv.screenshots

import android.view.KeyEvent
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.DeviceUi
import com.yarmiplaytv.MainActivity
import com.yarmiplaytv.TestSupport
import com.yarmiplaytv.media.CompositeMediaSource
import com.yarmiplaytv.support.AppState
import com.yarmiplaytv.support.AppState.Companion.onMain
import com.yarmiplaytv.support.AppState.Companion.waitUntil
import com.yarmiplaytv.support.FakeJellyfin
import com.yarmiplaytv.support.FakePlex
import com.yarmiplaytv.support.FakeSyncplayServer
import com.yarmiplaytv.support.Scenarios
import com.yarmiplaytv.support.Screenshots
import org.junit.After
import org.junit.AfterClass
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Reference screenshots of every phone/tablet screen in fixed states (fake Syncplay server, fake
 * Jellyfin, fixed status bar). Part of the Android safety net: the screens must stay pixel-identical
 * while code moves into the shared module.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class MobileScreenshotTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val scenarios = Scenarios(state, syncplay, jellyfin)
    private var activity: ActivityScenario<MainActivity>? = null
    private val phone get() = DeviceUi.kind(TestSupport.app) == DeviceKind.PHONE

    @Before
    fun setUp() {
        Screenshots.idle = { compose.waitForIdle() }
        scenarios.baseline()
    }

    @After
    fun tearDown() {
        activity?.close()
        Screenshots.idle = {}
        Screenshots.rotate(landscape = false)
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

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performClick()
    private fun tapText(text: String) = compose.onNodeWithText(text).performClick()
    private fun boundsOf(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    private fun await(tag: String) = onTimeoutSaveScreen("timeout_$tag") { compose.waitUntilAtLeastOneExists(hasTestTag(tag), 10_000) }
    private fun awaitText(text: String) = onTimeoutSaveScreen("timeout_text") { compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000) }

    private fun onTimeoutSaveScreen(name: String, wait: () -> Unit) {
        try {
            wait()
        } catch (e: ComposeTimeoutException) {
            throw AssertionError("${e.message} (screen: ${Screenshots.saveFailure(name)})", e)
        }
    }

    /** A real BACK key, so dialogs and bottom sheets (separate windows) get it too. */
    private fun back() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
    }

    private fun hideKeyboard() {
        activity!!.onActivity {
            it.currentFocus?.clearFocus()
            WindowCompat.getInsetsController(it.window, it.window.decorView).hide(WindowInsetsCompat.Type.ime())
        }
        compose.waitForIdle()
        Thread.sleep(800)
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        Screenshots.check(name)
    }

    @Test
    fun signedOutScreens() {
        launch()
        await("home")
        shot("home")
        tap("tab_Room"); await("field_host")
        shot("connect")
        tap("tab_Settings"); await("settings")
        shot("settings")
        tap("top_search"); await("search_field")
        shot("search_signed_out")
        tap("tab_Home"); await("home")
        tap("card_local"); await("open_video")
        shot("local_files_empty")
        back()
        tap("card_servers"); await("servers")
        tap("add_jellyfin"); await("jellyfin_url")
        awaitText("Living Room")
        shot("jellyfin_login")
        back()
        await("servers")
        compose.onNodeWithTag("add_plex").performScrollTo().performClick(); await("plex_link")
        shot("plex_login")
        back()
        await("servers")
        back()
        await("home")
        if (phone) {
            Screenshots.rotate(landscape = true)
            shot("home_landscape")
            tap("tab_Room"); await("field_host")
            shot("connect_landscape")
            tap("tab_Settings"); await("settings")
            shot("settings_landscape")
            Screenshots.rotate(landscape = false)
        }
        Screenshots.assertAllMatched()
    }

    @Test
    fun signedInAndInRoom() {
        scenarios.busyRoom()
        launch()
        await("home")
        shot("home_full")
        if (phone) {
            Screenshots.rotate(landscape = true)
            shot("home_full_landscape")
            Screenshots.rotate(landscape = false)
        }
        tap("tab_Library"); await("grid"); awaitText("Harbor Lights")
        shot("browse_shows")
        tapText("Orbit Station"); awaitText("Docking")
        shot("browse_series")
        compose.onNode(hasText("Docking", substring = true)).performClick()
        await("action_play_room")
        shot("item_actions")
        back()
        compose.waitUntilDoesNotExist(hasTestTag("action_play_room"), 5_000)

        tap("tab_Home"); await("home")
        tap("top_search"); await("search_field")
        compose.onNodeWithTag("search_field").performTextInput("orbit")
        hideKeyboard()
        compose.mainClock.advanceTimeBy(1_000) // the search debounce runs on the test clock
        awaitText("Docking")
        shot("search_results")

        tap("tab_Home"); await("home")
        tap("card_local"); await("local_list"); awaitText("Shows")
        shot("local_files")
        tapText("Shows"); await("local_subfolder")
        tapText("Orbit Station"); awaitText("Season 1")
        tapText("Season 1"); awaitText("Orbit Station S01E02.mkv")
        shot("local_folder")
        tapText("Orbit Station S01E01.mkv"); await("local_play_room")
        shot("local_file_actions")
        back()
        compose.waitUntilDoesNotExist(hasTestTag("local_play_room"), 5_000)

        tap("tab_Room"); await("disconnect")
        shot("room")
        // On a phone the chat is further down the room page; a tablet's room has it in a column of its own.
        val scrolledToChat = hasTestTag("chat_field") and hasAnyAncestor(hasScrollAction())
        if (compose.onAllNodes(scrolledToChat).fetchSemanticsNodes().isNotEmpty()) compose.onNode(scrolledToChat).performScrollTo()
        shot("room_chat")
        tap("tab_Settings"); await("settings")
        shot("settings_signed_in")
        Screenshots.assertAllMatched()
    }

    @Test
    fun bothServers() {
        state.signInJellyfin(jellyfin)
        state.signInPlex(plex)
        waitUntil(5_000) { TestSupport.container.mediaSource.value is CompositeMediaSource }
        launch()
        // On phones the Plex library is off screen to the right. The recent rows appear once every server has answered.
        await("home"); awaitText("Continue watching · Screenshot Server")
        shot("home_both_servers")
        tap("tab_Settings"); await("settings")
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
        await("home"); awaitText("Jellyfin: 2 servers · Plex: Plex Server"); awaitText("Continue watching · Screenshot Server")
        shot("home_many_servers")
        tap("card_servers"); await("servers"); awaitText("Plex Server")
        shot("servers")
        Screenshots.assertAllMatched()
    }

    @Test
    fun playerAndSheets() {
        scenarios.clipPlayingInRoom()
        launch()
        await("player_controls"); await("play_pause")
        scenarios.awaitCacheSettled()
        shot("player")
        // TV-style Menus: one control + tab strip (sheet_tab_*), not one icon per panel.
        val sheets = listOf("playlist", "room", "chat", "audio", "subtitles")
        await("player_menus")
        val menusRest = boundsOf("player_menus")
        for (slug in sheets) {
            compose.waitUntil(5_000) { boundsOf("player_menus") == menusRest }
            tap("player_menus"); await("player_sheet")
            tap("sheet_tab_$slug")
            shot("player_sheet_$slug")
            back()
            compose.waitUntilDoesNotExist(hasTestTag("player_sheet"), 5_000)
        }
        Screenshots.assertAllMatched()
    }

    @Test
    fun playerStatusCards() {
        scenarios.loadingStream()
        launch()
        await("player"); awaitText("Loading")
        shot("player_loading")

        closeActivity()
        onMain { TestSupport.container.playlist.stop() }
        scenarios.failedStream()
        launch()
        await("not_found")
        shot("player_failed")

        closeActivity()
        onMain { TestSupport.container.playlist.stop() }
        scenarios.fileNotFound()
        launch()
        await("not_found"); await("pick_file")
        shot("player_not_found")
        tapText("Dismiss"); awaitText("Nothing playing")
        shot("player_nothing_playing")
        Screenshots.assertAllMatched()
    }

    companion object {
        private val state = AppState()
        private lateinit var syncplay: FakeSyncplayServer
        private lateinit var jellyfin: FakeJellyfin
        private lateinit var jellyfin2: FakeJellyfin
        private lateinit var plex: FakePlex

        @BeforeClass
        @JvmStatic
        fun setUpClass() {
            assumeTrue("phone/tablet only", DeviceUi.kind(TestSupport.app) != DeviceKind.TV)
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
