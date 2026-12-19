package com.yarmiplaytv.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.yarmiplaytv.player.PlaybackState
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.local.FileLocalLibrary
import com.yarmiplaytv.ui.mobile.DesktopBack
import com.yarmiplaytv.ui.mobile.DesktopPip
import com.yarmiplaytv.ui.mobile.MobileRoot
import com.yarmiplaytv.ui.mobile.MobileTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.Executors

/** The navigation rail's Player entry opens the player from any screen, and Esc goes back to where it was opened. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class PlayerTabUiTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var main: ExecutorCoroutineDispatcher
    private lateinit var storeScope: CoroutineScope
    private lateinit var app: AppContainer
    private lateinit var player: IdlePlayer

    @Before
    fun setUp() {
        DesktopPip.open = false
        DesktopPip.toggle = { DesktopPip.open = !DesktopPip.open }
        main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
        Dispatchers.setMain(main)
        storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        player = IdlePlayer()
        app = AppContainer(
            settingsStore = desktopSettingsStore(tmp.root.resolve("app"), storeScope),
            deviceName = "desk",
            appVersion = "test",
            createPlayer = { player },
            createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
        ).also { it.deviceKind = DeviceKind.DESKTOP }
    }

    @After
    fun tearDown() {
        DesktopPip.open = false
        releaseDesktopTestMain(
            main = if (::main.isInitialized) main else null,
            scopes = listOfNotNull(
                if (::app.isInitialized) app.scope else null,
                if (::storeScope.isInitialized) storeScope else null,
            ),
        )
    }

    private fun enablePlayerTab() {
        runBlocking {
            app.settingsStore.saveShowPlayerTab(true)
            withTimeout(5_000) { while (!app.settings.value.showPlayerTab) delay(20) }
        }
    }

    private fun ComposeUiTest.showApp(kind: DeviceKind = DeviceKind.DESKTOP, width: Int = 1100, height: Int = 700) {
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MobileTheme { Box(Modifier.size(width.dp, height.dp)) { MobileRoot(app, kind) } }
            }
        }
    }

    private fun ComposeUiTest.showing(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `the Player entry opens the player over the current screen`() = runComposeUiTest {
        enablePlayerTab()
        showApp()
        listOf("Home", "Player", "Library", "Room", "Settings").forEach { onNodeWithTag("tab_$it").assertIsDisplayed() }

        onNodeWithTag("tab_Settings").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("settings") }
        onNodeWithTag("tab_Player").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("player") }
        // Nothing is playing yet: the player offers to open a video or browse.
        onNodeWithText("Open a video").assertIsDisplayed()
        onNodeWithText("Browse").assertIsDisplayed()
        assertTrue("the rail is covered by the player", !showing("tab_Home"))

        runOnUiThread { assertTrue(DesktopBack.dispatch()) }
        waitUntil(timeoutMillis = 5_000) { showing("settings") }
        assertTrue(!showing("player"))
    }

    @Test
    fun `opening the player again from the rail doesn't stack a second one`() = runComposeUiTest {
        enablePlayerTab()
        showApp()
        onNodeWithTag("tab_Player").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("player") }
        runOnUiThread { DesktopBack.dispatch() }
        waitUntil(timeoutMillis = 5_000) { showing("home") }
        onNodeWithTag("tab_Player").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("player") }
        runOnUiThread { DesktopBack.dispatch() }
        waitUntil(timeoutMillis = 5_000) { showing("home") }
        // Back from Home has nowhere to go.
        runOnUiThread { assertTrue(!DesktopBack.dispatch()) }
    }

    @Test
    fun `going picture-in-picture returns the main window to menus so tabs can be browsed`() = runComposeUiTest {
        enablePlayerTab()
        showApp()
        onNodeWithTag("tab_Settings").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("settings") }
        onNodeWithTag("tab_Player").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("player") }

        // Entering picture-in-picture leaves the fullscreen player back to the previous menu screen.
        runOnUiThread { DesktopPip.toggle() }
        waitUntil(timeoutMillis = 5_000) { showing("settings") }
        assertFalse(showing("player_pip_elsewhere"))
        listOf("Home", "Player", "Library", "Room", "Settings").forEach { onNodeWithTag("tab_$it").assertIsDisplayed() }

        // Other menus can be browsed freely while picture-in-picture is active.
        onNodeWithTag("tab_Library").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("library") }
        onNodeWithTag("tab_Room").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("public_servers") }
        onNodeWithTag("tab_Home").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("home") }

        // Even if the user clicks the Player tab while in PiP, the sidebar remains visible so they aren't stuck.
        onNodeWithTag("tab_Player").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("player_pip_elsewhere") }
        listOf("Home", "Player", "Library", "Room", "Settings").forEach { onNodeWithTag("tab_$it").assertIsDisplayed() }
        onNodeWithTag("pip_back_here").performClick()
        waitUntil(timeoutMillis = 5_000) { !DesktopPip.open && showing("player") }
    }

    @Test
    fun `the player tab starts on the desktop sidebar, and the now-playing bar opens the player`() = runComposeUiTest {
        showApp()
        listOf("Home", "Player", "Library", "Room", "Settings").forEach { onNodeWithTag("tab_$it").assertIsDisplayed() }
        onNodeWithTag("sidebar_search").assertIsDisplayed()
        val search = onNodeWithTag("sidebar_search").fetchSemanticsNode().boundsInRoot
        val exit = onNodeWithTag("sidebar_exit").fetchSemanticsNode().boundsInRoot
        assertTrue("Search sits above Exit", search.bottom <= exit.top + 1f)
        assertTrue("nothing is playing yet", !showing("mini_player"))

        player.state.value = PlaybackState(
            url = "file:///music/evening.mp3",
            fileLoaded = true,
            paused = true,
            duration = 200.0,
            audioOnly = true,
            mediaTitle = "Evening",
            mediaArtist = "Night Owls",
        )
        waitUntil(timeoutMillis = 5_000) { showing("mini_player") }
        onNodeWithText("Evening", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("Night Owls", useUnmergedTree = true).assertIsDisplayed()
        val home = onNodeWithTag("home").fetchSemanticsNode().boundsInRoot
        val bar = onNodeWithTag("mini_player").fetchSemanticsNode().boundsInRoot
        val sidebar = onNodeWithTag("sidebar").fetchSemanticsNode().boundsInRoot
        assertTrue("the page stays above the now-playing bar", home.bottom <= bar.top + 1f)
        assertTrue("the bar stays in the page, beside the side list", bar.left >= sidebar.right - 1f)

        onNodeWithTag("mini_play_pause", useUnmergedTree = true).performClick()
        waitUntil(timeoutMillis = 5_000) { player.pauses.lastOrNull() == false }
        assertTrue("play and pause stays on this screen", showing("home"))

        onNodeWithTag("mini_player").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("player") }
        assertTrue(!showing("mini_player"))

        runOnUiThread { assertTrue(DesktopBack.dispatch()) }
        waitUntil(timeoutMillis = 5_000) { showing("home") && showing("mini_player") }

        runOnUiThread { DesktopPip.open = true }
        waitUntil(timeoutMillis = 5_000) { !showing("mini_player") }
        runOnUiThread { DesktopPip.open = false }
        waitUntil(timeoutMillis = 5_000) { showing("mini_player") }

        runBlocking {
            app.settingsStore.saveShowPlayerTab(false)
            withTimeout(5_000) { while (app.settings.value.showPlayerTab) delay(20) }
        }
        waitUntil(timeoutMillis = 5_000) { !showing("tab_Player") }
        listOf("Home", "Library", "Room", "Settings").forEach { onNodeWithTag("tab_$it").assertIsDisplayed() }
    }

    @Test
    fun `on a phone the now-playing bar sits above the four tabs`() = runComposeUiTest {
        runBlocking {
            app.settingsStore.saveShowPlayerTab(false)
            withTimeout(5_000) { while (app.settings.value.showPlayerTab) delay(20) }
        }
        showApp(DeviceKind.PHONE, width = 400, height = 800)
        listOf("Home", "Library", "Room", "Settings").forEach { onNodeWithTag("tab_$it").assertIsDisplayed() }
        assertTrue("the Player tab stays hidden", !showing("tab_Player"))
        onNodeWithTag("sidebar_search").assertDoesNotExist()

        player.state.value = PlaybackState(
            url = "file:///videos/harbor.mkv",
            fileLoaded = true,
            paused = false,
            duration = 600.0,
            mediaTitle = "Harbor Lights",
        )
        waitUntil(timeoutMillis = 5_000) { showing("mini_player") }
        onNodeWithText("Harbor Lights", useUnmergedTree = true).assertIsDisplayed()
        val home = onNodeWithTag("home").fetchSemanticsNode().boundsInRoot
        val bar = onNodeWithTag("mini_player").fetchSemanticsNode().boundsInRoot
        val tab = onNodeWithTag("tab_Home").fetchSemanticsNode().boundsInRoot
        assertTrue("the page stays above the now-playing bar", home.bottom <= bar.top + 1f)
        assertTrue("the bar sits above the tabs", bar.bottom <= tab.top + 1f)

        onNodeWithTag("mini_player").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("player") }
        assertTrue("the bar leaves while the player is open", !showing("mini_player"))
        listOf("Home", "Library", "Room", "Settings").forEach { onNodeWithTag("tab_$it").assertIsDisplayed() }
    }
}
