package com.yarmiplaytv.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.local.FileLocalLibrary
import com.yarmiplaytv.player.PlaybackState
import com.yarmiplaytv.player.Player
import com.yarmiplaytv.player.PlayerEvent
import com.yarmiplaytv.player.Track
import com.yarmiplaytv.player.TrackType
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.FileInfo
import com.yarmiplaytv.syncplay.SyncplayConfig
import com.yarmiplaytv.ui.mobile.DesktopRoomPanel
import com.yarmiplaytv.ui.mobile.MobileTheme
import com.yarmiplaytv.ui.mobile.RoomPanelTab
import com.yarmiplaytv.ui.mobile.RoomSidePanel
import com.yarmiplaytv.ui.theme.AppColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Executors
import javax.imageio.ImageIO

/**
 * The desktop side panel driven like a user would, against a real syncplay-server (SYNCPLAY_TEST_SERVER=host:port).
 * Screenshots of the panel go to the yarmiplaytv.screenshotDir system property, for checking fonts per OS by eye.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class RoomPanelUiTest {
    @get:Rule val tmp = TemporaryFolder()

    private val server = System.getenv("SYNCPLAY_TEST_SERVER").orEmpty()
    private val room = "panel-" + System.nanoTime()
    private lateinit var main: ExecutorCoroutineDispatcher
    private lateinit var storeScope: CoroutineScope
    private val apps = mutableListOf<AppContainer>()

    @Before
    fun setUp() {
        assumeTrue("SYNCPLAY_TEST_SERVER not set", server.isNotBlank())
        main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
        storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        Dispatchers.setMain(main)
        DesktopRoomPanel.open = true
        DesktopRoomPanel.tab = RoomPanelTab.PLAYLIST
    }

    @After
    fun tearDown() {
        val installed = ::main.isInitialized
        try {
            if (installed && apps.isNotEmpty()) onMain { apps.forEach { it.sync.disconnect() } }
        } finally {
            DesktopRoomPanel.open = false
            releaseDesktopTestMain(
                main = if (installed) main else null,
                scopes = buildList {
                    apps.forEach { add(it.scope) }
                    if (::storeScope.isInitialized) add(storeScope)
                },
            )
        }
    }

    private fun <T> onMain(block: () -> T): T = runBlocking(main) { block() }

    private fun ComposeUiTest.awaitTrue(what: String, condition: () -> Boolean) {
        runCatching { waitUntil(timeoutMillis = 10_000) { onMain(condition) } }
            .onFailure { throw AssertionError("Timed out waiting for $what (${apps.map { it.sync.room.value.playlist }})") }
    }

    private fun join(name: String): AppContainer {
        val app = AppContainer(
            settingsStore = desktopSettingsStore(tmp.root.resolve(name), storeScope).allowingPlainText(),
            deviceName = name,
            appVersion = "test",
            createPlayer = { IdlePlayer() },
            createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
        )
        apps += app
        val (host, port) = server.split(":").let { it[0] to it[1].toInt() }
        onMain { app.sync.connect(SyncplayConfig(host, port, name, room)) }
        runBlocking { withTimeout(10_000) { while (onMain { app.sync.room.value.status } != ConnectionStatus.CONNECTED) delay(20) } }
        return app
    }

    private fun ComposeUiTest.screenshot(name: String) {
        val dir = System.getProperty("yarmiplaytv.screenshotDir") ?: return
        waitForIdle()
        val file = File(dir, "${System.getProperty("os.name").substringBefore(' ').lowercase()}/$name.png")
        file.parentFile.mkdirs()
        // A tooltip Popup is a second semantics root, so the whole composition is not a single root while one is open.
        ImageIO.write(onNodeWithTag("room_panel").captureToImage().toAwtImage(), "png", file)
    }

    @Test
    fun `the playlist keeps a long name to two lines with an ellipsis`() = runComposeUiTest {
        val alice = join("alice")
        val long = "[SubsPlease] Tensei Kizoku, Kantei Skill de Nariagaru - 30 (1080p) [518A744A].mkv"
        onMain { alice.playlist.shared.add(listOf(long, "two.mkv")) }
        awaitTrue("the playlist to arrive") { alice.sync.room.value.playlist.size == 2 }

        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MobileTheme {
                    Box(Modifier.size(420.dp, 640.dp).background(AppColors.Background)) { RoomSidePanel(alice) }
                }
            }
        }
        waitUntil { onAllNodesWithTag("playlist_row_1").fetchSemanticsNodes().isNotEmpty() }
        screenshot("panel_playlist_long_name")
        val tall = onNodeWithTag("playlist_row_0").getBoundsInRoot().let { it.bottom - it.top }
        val short = onNodeWithTag("playlist_row_1").getBoundsInRoot().let { it.bottom - it.top }
        // Title is capped at two lines; meta can add a little height, but not the old unbounded wrap.
        assertTrue("the long row is $tall tall, the short one $short", tall < short * 3.5f && tall >= short)
        val layout = mutableListOf<TextLayoutResult>()
        onNodeWithTag("playlist_title_0").fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
        val result = layout.single()
        assertTrue("title stays within two lines (was ${result.lineCount})", result.lineCount in 1..2)
        assertTrue("long title is ellipsized", result.isLineEllipsized(result.lineCount - 1) || result.hasVisualOverflow)
    }

    @Test
    fun `the playlist is edited with the mouse and keyboard, and chat sends, recalls and badges`() = runComposeUiTest {
        val alice = join("alice")
        val bob = join("bob")
        onMain { bob.playlist.shared.add(listOf("one.mkv", "two.mkv", "three.mkv")) }
        awaitTrue("alice to get bob's playlist") { alice.sync.room.value.playlist.size == 3 }

        // A window provides a lifecycle; this bare composition needs its own.
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MobileTheme {
                    Box(Modifier.size(420.dp, 640.dp).background(AppColors.Background)) { RoomSidePanel(alice) }
                }
            }
        }
        waitUntil { onAllNodesWithTag("playlist_row_2").fetchSemanticsNodes().isNotEmpty() }
        screenshot("panel_playlist")

        // Click selects, Alt+Down moves, Delete removes, Ctrl+Z puts it back.
        onNodeWithTag("playlist_row_0").performMouseInput { click() }
        // Rows also take double-clicks, so a single click lands once the double-click time has passed.
        mainClock.advanceTimeBy(500)
        onNodeWithTag("playlist_list").performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
        awaitTrue("one.mkv to move down") { alice.sync.room.value.playlist == listOf("two.mkv", "one.mkv", "three.mkv") }
        onNodeWithTag("playlist_list").performKeyInput { pressKey(Key.Delete) }
        awaitTrue("one.mkv to be removed") { bob.sync.room.value.playlist == listOf("two.mkv", "three.mkv") }
        onNodeWithTag("playlist_list").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
        awaitTrue("the removal to be undone") { bob.sync.room.value.playlist == listOf("two.mkv", "one.mkv", "three.mkv") }

        // Ctrl+A then Delete empties it; undo again. Double-click picks an entry for the room.
        onNodeWithTag("playlist_list").performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.A) }
            pressKey(Key.Delete)
        }
        awaitTrue("the playlist to empty") { bob.sync.room.value.playlist.isEmpty() }
        onNodeWithTag("playlist_list").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
        awaitTrue("the playlist to come back") { bob.sync.room.value.playlist.size == 3 }
        onNodeWithTag("playlist_row_2").performMouseInput { doubleClick() }
        awaitTrue("bob to follow the pick") { bob.sync.room.value.playlistIndex == 2 }

        // Playing the pick from files of different sizes marks its row, as Syncplay warns about it.
        onMain {
            alice.sync.reportFile(FileInfo("three.mkv", 100.0, 2048), resetPosition = false)
            bob.sync.reportFile(FileInfo("three.mkv", 100.0, 4096), resetPosition = false)
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("playlist_size_warning_2").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("playlist_size_warning_2").assert(hasContentDescription("File size differs from bob's: 4 KB vs your 2 KB"))
        onNodeWithTag("playlist_size_warning_0").assertDoesNotExist()
        screenshot("panel_playlist_size_warning")

        // Chat from the panel reaches bob; Up recalls what was sent.
        onNodeWithTag("panel_tab_CHAT").performClick()
        onNodeWithTag("chat_field").performClick()
        onNodeWithTag("chat_field").performTextInput("hello from the desktop")
        onNodeWithTag("chat_field").performKeyInput { pressKey(Key.Enter) }
        awaitTrue("bob to get the message") { bob.sync.feed.value.any { it.from == "alice" && it.text == "hello from the desktop" } }
        onNodeWithTag("chat_field").assert(hasText("hello from the desktop").not())
        onNodeWithTag("chat_field").performKeyInput { pressKey(Key.DirectionUp) }
        onNodeWithTag("chat_field").assert(hasText("hello from the desktop"))

        // A message while another tab shows raises the Chat tab's badge, which opening the tab clears.
        onNodeWithTag("panel_tab_ROOM").performClick()
        onMain { bob.sync.sendChat("hi alice") }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("1").fetchSemanticsNodes().isNotEmpty() }
        screenshot("panel_chat_badge")
        onNodeWithTag("panel_tab_CHAT").performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("hi alice", substring = true).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("1").assertDoesNotExist()
        screenshot("panel_chat")

        // Blocking bob in the room list hides his lines, the one already shown too. Alice's own line comes back
        // through the server after bob's, so once it's there bob's has arrived and been dropped.
        onNodeWithTag("panel_tab_ROOM").performClick()
        onNodeWithTag("block_bob").performClick()
        awaitTrue("bob's lines to be hidden") { alice.sync.feed.value.none { it.from == "bob" } }
        onMain { bob.sync.sendChat("can you hear me?") }
        onMain { alice.sync.sendChat("quiet now") }
        awaitTrue("alice's own line") { alice.sync.feed.value.any { it.from == "alice" && it.text == "quiet now" } }
        assertTrue(onMain { alice.sync.feed.value.none { it.from == "bob" } })

        // Hiding chat removes every line and the message field.
        onNodeWithTag("panel_tab_CHAT").performClick()
        onNodeWithTag("toggle_chat").performClick()
        awaitTrue("chat to be hidden") { !alice.settings.value.showRoomChat && alice.sync.feed.value.none { it.from != null } }
        onNodeWithTag("chat_field").assertDoesNotExist()
    }
}

internal class IdlePlayer : Player {
    override val state = MutableStateFlow(PlaybackState())
    override val tracks = MutableStateFlow<List<Track>>(emptyList())
    override val events = MutableSharedFlow<PlayerEvent>(extraBufferCapacity = 16)
    override fun load(url: String, mediaTitle: String?, startPaused: Boolean, startPosition: Double) = Unit
    override fun stop() = Unit
    val pauses = mutableListOf<Boolean>()
    override fun setPaused(paused: Boolean) { pauses += paused }
    val seeks = mutableListOf<Double>()
    override fun seek(position: Double) { seeks += position }
    override fun seekRelative(offset: Double) = Unit
    override fun setSpeed(speed: Double) = Unit
    override fun selectTrack(type: TrackType, id: Int?) = Unit
    override fun showText(text: String, durationMs: Int) = Unit
    override val isFileLoaded: Boolean get() = false
    override val isPaused: Boolean get() = true
    override val duration: Double get() = 0.0
    override fun currentPosition(): Double = 0.0
}
