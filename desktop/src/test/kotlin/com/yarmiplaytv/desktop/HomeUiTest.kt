package com.yarmiplaytv.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.yarmiplaytv.ui.mobile.resetScreenCompositions
import com.yarmiplaytv.ui.mobile.screenCompositionCount
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.data.SavedRoom
import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.local.FileLocalLibrary
import com.yarmiplaytv.media.MediaItem
import com.yarmiplaytv.media.MediaItemType
import com.yarmiplaytv.ui.mobile.MobileRoot
import com.yarmiplaytv.ui.mobile.MobileTheme
import com.yarmiplaytv.ui.mobile.RecentRow
import com.yarmiplaytv.ui.mobile.appPalette
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The home screen on desktop: every card's text shows in full, from the smallest window to a large one. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class HomeUiTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var main: ExecutorCoroutineDispatcher
    private lateinit var storeScope: CoroutineScope
    private lateinit var app: AppContainer
    private lateinit var store: com.yarmiplaytv.data.SettingsStore

    @Before
    fun setUp() {
        main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
        Dispatchers.setMain(main)
        storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        store = desktopSettingsStore(tmp.newFolder(), storeScope)
        runBlocking { store.saveRoomVisit(SavedRoom("syncplay.example-friends-server.net", 8999, false, "desk", "Saturday anime night")) }
        app = AppContainer(
            settingsStore = store,
            deviceName = "desk",
            appVersion = "1.9.1",
            createPlayer = { IdlePlayer() },
            createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
            malClientId = "test",
        ).also { it.deviceKind = DeviceKind.DESKTOP }
        runBlocking { app.settings.first { it.savedRooms.isNotEmpty() } }
    }

    @After
    fun tearDown() {
        releaseDesktopTestMain(
            main = if (::main.isInitialized) main else null,
            scopes = listOfNotNull(
                if (::app.isInitialized) app.scope else null,
                if (::storeScope.isInitialized) storeScope else null,
            ),
        )
    }

    private fun ComposeUiTest.show(width: Int, height: Int) {
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MobileTheme(appPalette(app)) { Box(Modifier.size(width.dp, height.dp)) { MobileRoot(app, DeviceKind.DESKTOP) } }
            }
        }
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithTag("home").fetchSemanticsNodes().isNotEmpty() &&
                app.settings.value.savedRooms.isNotEmpty()
        }
        waitForIdle()
    }

    /** Texts that are cut off, or wrapped one character at a time, anywhere on the home window (page and side list). */
    private fun ComposeUiTest.cutOff(): List<String> =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().mapNotNull { node ->
                val layouts = mutableListOf<TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                val cut = layouts.any { layout ->
                    layout.multiParagraph.didExceedMaxLines ||
                        (0 until layout.lineCount).any { layout.isLineEllipsized(it) } ||
                        (0 until layout.lineCount - 1).any { line ->
                            layout.getLineEnd(line, visibleEnd = true) - layout.getLineStart(line) <= 1
                        }
                }
                node.config[SemanticsProperties.Text].joinToString().takeIf { cut }
            }

    private fun ComposeUiTest.assertOneLine(text: String) {
        val nodes = onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("missing \"$text\"", nodes.isNotEmpty())
        nodes.forEach { node ->
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            layouts.forEach { layout ->
                assertEquals("\"$text\" should stay on one line", 1, layout.lineCount)
            }
        }
    }

    /** Labels that must stay on one line from the smallest window up to a maximized one. */
    private fun ComposeUiTest.assertHomeLabels() {
        listOf(
            "Comfyplay", "Home", "Library", "Room", "Settings", "Exit",
            "Join a Syncplay room", "Media servers", "Network shares", "Files on this device",
        ).forEach { assertOneLine(it) }
        listOf(
            "Browse and play from your Jellyfin or Plex server",
            "Open a video or add media folders",
            "Play videos from a PC or NAS over SMB or FTP",
            "Rejoin Saturday anime night on syncplay.example-friends-server.net:8999",
        ).forEach { text ->
            assertTrue("missing \"$text\"", onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        }
        assertTrue("cut off: ${cutOff()}", cutOff().isEmpty())
    }

    /** On a wide window the page stays in a centered column instead of stretching to the edges. */
    private fun ComposeUiTest.assertReadableWidth(windowWidth: Int) {
        val content = onNodeWithTag("desktop_home_content").fetchSemanticsNode().boundsInRoot
        assertTrue("content is ${content.width}px, wider than 1520", content.width <= 1520f + 1f)
        if (windowWidth >= 1800) {
            assertTrue("content runs to the window edge (${content.right} of $windowWidth)", content.right < windowWidth - 40f)
            assertTrue("content overlaps the side list", content.left > 280f)
        }
    }

    @Test
    fun `the cards show all their text in a large window`() = runDesktopComposeUiTest(1280, 800) {
        show(1280, 800)
        screenshot("home_wide")
        assertHomeLabels()
    }

    @Test
    fun `a 900 by 600 window keeps labels on one line`() = runDesktopComposeUiTest(900, 600) {
        show(900, 600)
        screenshot("home_900x600")
        assertHomeLabels()
    }

    @Test
    fun `a maximized 1440p window keeps a readable content width`() = runDesktopComposeUiTest(1920, 1080) {
        show(1920, 1080)
        screenshot("home_1440p")
        assertHomeLabels()
        assertReadableWidth(1920)
    }

    @Test
    fun `a 4k window keeps a readable content width`() = runDesktopComposeUiTest(2560, 1440) {
        show(2560, 1440)
        screenshot("home_4k")
        assertHomeLabels()
        assertReadableWidth(2560)
    }

    @Test
    fun `a fresh install home screen uses Lilac`() = runDesktopComposeUiTest(1280, 800) {
        // setUp writes a saved room first, which pins an existing install to Dark. A fresh store
        // has no saved keys, so Lilac stays the default.
        app.scope.cancel()
        storeScope.cancel()
        storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        store = desktopSettingsStore(tmp.newFolder("fresh-lilac"), storeScope)
        app = AppContainer(
            settingsStore = store,
            deviceName = "desk",
            appVersion = "1.9.1",
            createPlayer = { IdlePlayer() },
            createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
            malClientId = "test",
        ).also { it.deviceKind = DeviceKind.DESKTOP }
        runBlocking { store.saveRoomVisit(SavedRoom("syncplay.example-friends-server.net", 8999, false, "desk", "Saturday anime night")) }
        runBlocking { app.settings.first { it.savedRooms.isNotEmpty() } }
        assertEquals("lilac", app.settings.value.theme)
        show(1280, 800)
        screenshot("home_lilac")
        assertHomeLabels()
    }

    @Test
    fun `the home screen in the light, lilac and monochrome themes`() = runDesktopComposeUiTest(1280, 800) {
        saveTheme("light")
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "light" }
        show(1280, 800)
        screenshot("home_light")
        assertTrue("cut off: ${cutOff()}", cutOff().isEmpty())
        // A saved "noire" is the previous name of Lilac.
        saveTheme("noire")
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "lilac" }
        waitForIdle()
        screenshot("home_lilac")
        saveTheme("monochrome")
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "monochrome" }
        waitForIdle()
        screenshot("home_monochrome")
        // The player takes the light theme; what's written on the video stays white on see-through black.
        saveTheme("light")
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "light" }
        runBlocking { store.saveShowPlayerTab(true) }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("tab_Player").fetchSemanticsNodes().isNotEmpty() }
        assertOneLine("Player")
        onNodeWithTag("tab_Player").performClick()
        waitForIdle()
        screenshot("player_in_light_theme")
    }

    @Test
    fun `the cards show all their text in the smallest window`() = runDesktopComposeUiTest(WindowBounds.MIN_WIDTH.toInt(), WindowBounds.MIN_HEIGHT.toInt()) {
        show(WindowBounds.MIN_WIDTH.toInt(), WindowBounds.MIN_HEIGHT.toInt())
        screenshot("home_narrow")
        assertHomeLabels()
        onNodeWithText("MyAnimeList").performScrollTo().assertIsDisplayed()
        onNodeWithText("Open a video or add media folders").performScrollTo().assertIsDisplayed()
        screenshot("home_narrow_scrolled")
    }

    @Test
    fun `the What's new card is highlighted within its rounded corners`() = runDesktopComposeUiTest(1280, 800) {
        runBlocking { store.saveLastSeenVersion("1.9.0") }
        show(1280, 800)
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("whats_new_card").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("whats_new_card").performMouseInput { moveTo(Offset(width * 0.4f, height / 2f)) }
        waitForIdle()
        screenshot("home_whats_new_hover")
        // The corner just outside the rounding shows the page, not the highlight.
        val image = onRoot().captureToImage().toAwtImage() as java.awt.image.BufferedImage
        val card = onNodeWithTag("whats_new_card").fetchSemanticsNode().boundsInRoot
        val corner = image.getRGB(card.left.toInt() + 1, card.top.toInt() + 1)
        val page = image.getRGB(card.left.toInt() - 4, card.top.toInt() + 1)
        assertEquals("corner outside the rounding", page, corner)
    }

    @Test
    fun `action cards show a pointer hover and a keyboard focus ring`() = runDesktopComposeUiTest(1280, 800) {
        show(1280, 800)
        onNodeWithTag("card_room").performMouseInput { moveTo(Offset(width * 0.5f, height * 0.5f)) }
        waitForIdle()
        screenshot("home_card_hover")
        onNodeWithTag("card_room").requestFocus()
        onNodeWithTag("card_room").assertIsFocused()
        waitForIdle()
        screenshot("home_card_focus")
        assertTrue("cut off: ${cutOff()}", cutOff().isEmpty())
    }

    @Test
    fun `moving the pointer does not rebuild the home screen`() = runDesktopComposeUiTest(1280, 800) {
        show(1280, 800)
        waitForIdle()
        resetScreenCompositions()
        onNodeWithTag("home").performMouseInput {
            repeat(12) { i -> moveTo(Offset(80f + i * 40f, 40f)) }
        }
        waitForIdle()
        val rebuilt = screenCompositionCount("home")
        assertTrue("pointer moves rebuilt home $rebuilt times", rebuilt <= 1)
    }

    @Test
    fun `every home card still opens its screen`() = runDesktopComposeUiTest(1280, 800) {
        show(1280, 800)
        onNodeWithTag("card_room").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("connect").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("tab_Home").performClick()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithTag("home").fetchSemanticsNodes().isNotEmpty() &&
                app.settings.value.savedRooms.isNotEmpty()
        }
        onNodeWithTag("card_local").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("local_list").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("tab_Home").performClick()
        // Jellyfin and Plex share the Media servers card, which opens their screen with an Add for each.
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("card_servers").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("card_servers").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("servers").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("add_jellyfin").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("jellyfin_url").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("tab_Home").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("card_servers").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("card_servers").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("servers").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("add_plex").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("plex_link").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("tab_Home").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("card_network").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("card_network").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("network_shares").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `a network share is added, fails to open with a reason, and is removed`() = runDesktopComposeUiTest(1280, 800) {
        show(1280, 800)
        // Files on this device no longer opens network shares. Home and Settings still do.
        onNodeWithTag("card_local").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("local_list").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(onAllNodesWithTag("open_network_shares").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithText("FTP and SMB").fetchSemanticsNodes().isEmpty())
        onNodeWithTag("tab_Home").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("card_network").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("card_network").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("add_share").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Play videos from your network").assertIsDisplayed()
        screenshot("network_shares_empty")

        onNodeWithTag("add_share").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("share_form").fetchSemanticsNodes().isNotEmpty() }
        // SMB is the default and needs a share name.
        onNodeWithTag("share_host").performTextInput("127.0.0.1")
        onNodeWithTag("share_port").performTextInput("1")
        onNodeWithTag("save_share").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Enter the SMB share name").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("share_name").performScrollTo().performTextInput("Media")
        onNodeWithTag("share_label").performScrollTo().performTextInput("Closed port")
        onNodeWithTag("protocol_smb").performScrollTo()
        screenshot("network_shares_form")
        onNodeWithTag("save_share").performScrollTo().performClick()

        // Saving opens the share; nothing listens on port 1, so it says why and offers to try again.
        waitUntil(timeoutMillis = 30_000) { onAllNodesWithTag("share_error").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("share_retry").assertIsDisplayed()
        onNodeWithText("Nothing answered at 127.0.0.1:1. Check the address and port, and that SMB sharing is on.").assertIsDisplayed()
        screenshot("network_shares_error")
        assertEquals(listOf("Closed port"), app.shares.locations.value.map { it.name })
        assertEquals(1, app.shares.locations.value.single().port)

        onNodeWithContentDescription("Back").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("share_card").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("SMB · 127.0.0.1:1 · Media · guest").assertIsDisplayed()
        screenshot("network_shares_list")
        onNodeWithTag("remove_share").performClick()
        onNodeWithTag("confirm_remove_share").performClick()
        waitUntil(timeoutMillis = 5_000) { app.shares.locations.value.isEmpty() }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("add_share").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `exit option on home triggers exitApp`() = runDesktopComposeUiTest(1280, 800) {
        var exited = false
        app.onExitApp = { exited = true }
        show(1280, 800)
        onNodeWithTag("home_exit_app").performClick()
        assertTrue("Exit option on home should trigger exitApp", exited)
    }

    @Test
    fun `exit option on sidebar triggers exitApp`() = runDesktopComposeUiTest(1280, 800) {
        var exited = false
        app.onExitApp = { exited = true }
        show(1280, 800)
        onNodeWithTag("sidebar_exit").performClick()
        assertTrue("Exit option on sidebar should trigger exitApp", exited)
    }

    @Test
    fun `continue watching wraps onto new rows on desktop rather than scrolling right`() = runDesktopComposeUiTest(600, 800) {
        val nav = Navigator(mutableStateListOf(Screen.Home))
        val items = (1..6).map { i ->
            MediaItem("id_$i", "Episode $i", MediaItemType.EPISODE, isFolder = false, played = false, seriesName = "Series $i")
        }
        setContent {
            MobileTheme {
                Box(Modifier.size(600.dp, 800.dp)) {
                    RecentRow(app, nav, "Continue watching & recently added", items, null, 260.dp, wrap = true)
                }
            }
        }
        waitForIdle()
        val top1 = onNodeWithText("Episode 1").fetchSemanticsNode().boundsInRoot.top
        val top2 = onNodeWithText("Episode 2").fetchSemanticsNode().boundsInRoot.top
        val top3 = onNodeWithText("Episode 3").fetchSemanticsNode().boundsInRoot.top
        assertEquals("Episode 1 and 2 should be on the first row", top1, top2, 1.0f)
        assertTrue("Episode 3 should wrap to a new row below row 1", top3 > top1 + 100f)
    }

    /**
     * Windows sometimes refuses the rename DataStore uses to replace its file, and reports that as this store
     * being open twice. The next attempt succeeds once the previous handle is gone.
     */
    private fun saveTheme(key: String) {
        runBlocking {
            var last: IOException? = null
            repeat(5) { attempt ->
                try {
                    app.settingsStore.saveTheme(key)
                    return@runBlocking
                } catch (e: IOException) {
                    last = e
                    if (attempt < 4) Thread.sleep(50L * (attempt + 1))
                }
            }
            throw last!!
        }
    }

    private fun ComposeUiTest.screenshot(name: String) {
        val dir = System.getProperty("yarmiplaytv.screenshotDir") ?: return
        val file = File(dir, "${System.getProperty("os.name").substringBefore(' ').lowercase()}/$name.png")
        file.parentFile.mkdirs()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }
}
