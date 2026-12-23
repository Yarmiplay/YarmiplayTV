package com.yarmiplaytv.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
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
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.SyncplayConfig
import com.yarmiplaytv.ui.mobile.MobileRoomScreen
import com.yarmiplaytv.ui.mobile.MobileTheme
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import java.io.File
import java.io.PrintWriter
import java.net.ServerSocket
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import kotlin.concurrent.thread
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The "Join a Syncplay room" screen on desktop: rooms you know beside the form; phones stack them. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class RoomScreenUiTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var main: ExecutorCoroutineDispatcher
    private lateinit var storeScope: CoroutineScope
    private lateinit var app: AppContainer
    private var server: ServerSocket? = null

    @Before
    fun setUp() {
        main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
        Dispatchers.setMain(main)
        storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = desktopSettingsStore(tmp.root, storeScope)
        runBlocking {
            store.saveRoom(SavedRoom("myname.duckdns.org", 8999, true, "Sam", "anime-club", label = "Anime night", lastUsedMillis = 2))
            store.saveRoomVisit(SavedRoom("syncplay.pl", 8997, true, "Sam", "movie-night", lastUsedMillis = 1))
        }
        app = AppContainer(
            settingsStore = store,
            deviceName = "desk",
            appVersion = "test",
            createPlayer = { IdlePlayer() },
            createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
        )
    }

    @After
    fun tearDown() {
        if (::app.isInitialized) runBlocking(main) { app.sync.disconnect() }
        server?.close()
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
        val nav = Navigator(mutableStateListOf(Screen.Home, Screen.SyncplayConnect))
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MobileTheme { Box(Modifier.size(width.dp, height.dp)) { MobileRoomScreen(app, nav) } }
            }
        }
        waitForIdle()
    }

    @Test
    fun `wide windows show the known rooms beside the form, and a known room fills it`() = runComposeUiTest {
        show(1280, 800)
        // Saved rooms arrive on a flow; waitForIdle alone can race on Windows CI.
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithTag("join_two_panes").fetchSemanticsNodes().isNotEmpty() &&
                onAllNodesWithTag("known_room_myname.duckdns.org:8999/anime-club").fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithTag("join_two_panes").assertIsDisplayed()
        onNodeWithTag("known_room_myname.duckdns.org:8999/anime-club").assertIsDisplayed()
        onNodeWithTag("known_room_syncplay.pl:8997/movie-night").assertIsDisplayed()
        assertTrue(onAllNodesWithText("myname.duckdns.org:8999", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(onAllNodesWithText("syncplay.pl:8997", substring = true).fetchSemanticsNodes().isNotEmpty())
        screenshot("join_wide")

        onNodeWithTag("public_servers").performClick()
        onNodeWithTag("public_8996").performClick()
        onNodeWithTag("field_host").assertTextEquals("Server", "syncplay.pl", includeEditableText = true)
        onNodeWithTag("field_port").assertTextEquals("Port", "8996", includeEditableText = true)

        onNodeWithTag("more_options").performClick()
        onNodeWithTag("field_server_password").assertIsDisplayed()
    }

    @Test
    fun `rooms with the same name on two servers show each server`() = runComposeUiTest {
        runBlocking {
            app.settingsStore.saveRoom(SavedRoom("one.example", 8999, true, "Sam", "club", label = "Club", lastUsedMillis = 4))
            app.settingsStore.saveRoom(SavedRoom("two.example", 8998, true, "Sam", "club", label = "Club", lastUsedMillis = 3))
        }
        show(1280, 800)
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithTag("known_room_one.example:8999/club").fetchSemanticsNodes().isNotEmpty() &&
                onAllNodesWithTag("known_room_two.example:8998/club").fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithTag("known_room_one.example:8999/club").assertIsDisplayed()
        onNodeWithTag("known_room_two.example:8998/club").assertIsDisplayed()
        assertTrue(onAllNodesWithText("one.example:8999", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(onAllNodesWithText("two.example:8998", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `narrow windows stack the rooms above the form`() = runComposeUiTest {
        show(420, 900)
        onNodeWithTag("join_card").assertIsDisplayed()
        onNodeWithTag("join_two_panes").assertDoesNotExist()
        screenshot("join_narrow")
    }

    @Test
    fun `a small phone shows the join form whole`() = runComposeUiTest {
        show(360, 760)
        onNodeWithTag("join_card").assertIsDisplayed()
        screenshot("join_phone")
    }

    @Test
    fun `in a room, wide windows show the playlist, the chat and the room side by side`() = runComposeUiTest {
        joinRoom()
        show(1280, 800)
        onNodeWithTag("room_columns_3").assertIsDisplayed()
        screenshot("room_wide")
    }

    @Test
    fun `in a room, middle widths use two columns and phones one`() = runComposeUiTest {
        joinRoom()
        var width by mutableStateOf(800)
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val nav = Navigator(mutableStateListOf(Screen.Home, Screen.SyncplayConnect))
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MobileTheme { Box(Modifier.size(width.dp, 800.dp)) { MobileRoomScreen(app, nav) } }
            }
        }
        onNodeWithTag("room_columns_2").assertExists()
        width = 420
        waitForIdle()
        onNodeWithTag("room_columns_1").assertExists()
    }

    @Test
    fun `a phone that isn't in a room shows the join form without Playlist or Chat tabs`() = runComposeUiTest {
        app.deviceKind = DeviceKind.PHONE
        show(420, 900)
        onNodeWithTag("field_host").assertIsDisplayed()
        onNodeWithTag("room_tabs").assertDoesNotExist()
        onNodeWithTag("room_tab_playlist").assertDoesNotExist()
        onNodeWithTag("room_tab_chat").assertDoesNotExist()
    }

    @Test
    fun `a phone in a room opens on Playlist with Chat and Room tabs`() = runComposeUiTest {
        app.deviceKind = DeviceKind.PHONE
        joinRoom()
        show(420, 900)
        onNodeWithTag("room_tabs").assertIsDisplayed()
        onNodeWithTag("room_tab_playlist").assertIsDisplayed()
        onNodeWithTag("room_tab_chat").assertIsDisplayed()
        onNodeWithTag("room_tab_room").assertIsDisplayed()
        onNodeWithTag("room_pane_playlist").assertIsDisplayed()
        onNodeWithText("Shared playlist").assertIsDisplayed()
        onNodeWithTag("room_columns_1").assertDoesNotExist()

        onNodeWithTag("room_tab_chat").performClick()
        waitUntil(timeoutMillis = 5_000) {
            runCatching { onNodeWithTag("chat_field").assertIsDisplayed() }.isSuccess
        }

        onNodeWithTag("room_tab_room").performClick()
        waitUntil(timeoutMillis = 5_000) {
            runCatching { onNodeWithTag("disconnect").assertIsDisplayed() }.isSuccess
        }
    }

    @Test
    fun `a tablet in a room uses the same Playlist tabs`() = runComposeUiTest {
        app.deviceKind = DeviceKind.TABLET
        joinRoom()
        show(800, 1200)
        onNodeWithTag("room_tabs").assertIsDisplayed()
        onNodeWithTag("room_pane_playlist").assertIsDisplayed()
        onNodeWithTag("room_columns_2").assertDoesNotExist()
        onNodeWithTag("room_tab_chat").performClick()
        waitUntil(timeoutMillis = 5_000) {
            runCatching { onNodeWithTag("chat_field").assertIsDisplayed() }.isSuccess
        }
    }

    @Test
    fun `leaving the room drops the phone tabs and shows the join form`() = runComposeUiTest {
        app.deviceKind = DeviceKind.PHONE
        joinRoom()
        show(420, 900)
        onNodeWithTag("room_tab_chat").performClick()
        waitUntil(timeoutMillis = 5_000) {
            runCatching { onNodeWithTag("chat_field").assertIsDisplayed() }.isSuccess
        }
        runBlocking(main) { app.sync.disconnect() }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("field_host").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("room_tabs").assertDoesNotExist()
        onNodeWithTag("chat_field").assertDoesNotExist()
        onNodeWithTag("field_host").assertIsDisplayed()
    }

    /** Joins a room on a server that answers Hello and nothing else. */
    private fun joinRoom() {
        val socket = ServerSocket(0).also { server = it }
        thread(isDaemon = true) {
            runCatching {
                val client = socket.accept()
                val reader = client.getInputStream().bufferedReader()
                val writer = PrintWriter(client.getOutputStream().writer(), true)
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.contains("\"Hello\"")) {
                        writer.print(
                            """{"Hello":{"username":"Sam","room":{"name":"movie-night"},"version":"1.2.255","realversion":"1.7.0",""" +
                                """"features":{"chat":true,"readiness":true,"sharedPlaylists":true},"motd":""}}""" + "\r\n",
                        )
                        writer.flush()
                    }
                }
            }
        }
        runBlocking(main) { app.sync.connect(SyncplayConfig("127.0.0.1", socket.localPort, "Sam", "movie-night", useTls = false)) }
        runBlocking {
            withTimeout(10_000) { while (app.sync.room.value.status != ConnectionStatus.CONNECTED) delay(20) }
        }
    }

    private fun ComposeUiTest.screenshot(name: String) {
        val dir = System.getProperty("yarmiplaytv.screenshotDir") ?: return
        val file = File(dir, "${System.getProperty("os.name").substringBefore(' ').lowercase()}/$name.png")
        file.parentFile.mkdirs()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }
}
