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
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.local.FileLocalLibrary
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.SyncplayConfig
import com.yarmiplaytv.ui.mobile.MobileRoot
import com.yarmiplaytv.ui.mobile.MobileTheme
import java.io.PrintWriter
import java.net.ServerSocket
import java.util.concurrent.Executors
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Desktop side list: Playlist, Chat and Room while in a room; only Room when not; merge folds them back. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class RoomSidebarUiTest {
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
        app = AppContainer(
            settingsStore = desktopSettingsStore(tmp.root, storeScope),
            deviceName = "desk",
            appVersion = "test",
            createPlayer = { IdlePlayer() },
            createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
        ).also { it.deviceKind = DeviceKind.DESKTOP }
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

    private fun ComposeUiTest.show() {
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MobileTheme { Box(Modifier.size(1280.dp, 800.dp)) { MobileRoot(app, DeviceKind.DESKTOP) } }
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("home").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
    }

    private fun ComposeUiTest.showing(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `disconnected desktop keeps a single Room item and hides Playlist and Chat`() = runComposeUiTest {
        show()
        onNodeWithTag("tab_Room").assertIsDisplayed()
        onNodeWithTag("tab_Playlist").assertDoesNotExist()
        onNodeWithTag("tab_Chat").assertDoesNotExist()
        onNodeWithTag("tab_Room").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("field_host") }
        onNodeWithTag("room_tabs").assertDoesNotExist()
        onNodeWithTag("room_pane_playlist").assertDoesNotExist()
    }

    @Test
    fun `in a room the desktop side list splits Playlist, Chat and Room`() = runComposeUiTest {
        joinRoom()
        show()
        waitUntil(timeoutMillis = 5_000) { showing("tab_Playlist") && showing("tab_Chat") }
        onNodeWithTag("tab_Playlist").assertIsDisplayed()
        onNodeWithTag("tab_Chat").assertIsDisplayed()
        onNodeWithTag("tab_Room").assertIsDisplayed()

        onNodeWithTag("tab_Playlist").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("room_pane_playlist") }
        onNodeWithTag("room_pane_playlist").assertIsDisplayed()
        onNodeWithTag("room_columns_3").assertDoesNotExist()

        onNodeWithTag("tab_Chat").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("chat_field") }
        onNodeWithTag("chat_field").assertIsDisplayed()

        onNodeWithTag("tab_Room").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("disconnect") }
        onNodeWithTag("disconnect").assertIsDisplayed()
    }

    @Test
    fun `Merge Room sidebar puts the three sections back into one Room view`() = runComposeUiTest {
        joinRoom()
        runBlocking {
            app.settingsStore.saveMergeRoomSidebar(true)
            withTimeout(5_000) { while (!app.settings.value.mergeRoomSidebar) delay(20) }
        }
        show()
        onNodeWithTag("tab_Room").assertIsDisplayed()
        onNodeWithTag("tab_Playlist").assertDoesNotExist()
        onNodeWithTag("tab_Chat").assertDoesNotExist()
        onNodeWithTag("tab_Room").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("room_columns_3") || showing("room_columns_2") }
        onNodeWithTag("room_tabs").assertDoesNotExist()
        onNodeWithTag("room_pane_playlist").assertDoesNotExist()
        onNodeWithTag("disconnect").assertIsDisplayed()
    }

    @Test
    fun `leaving the room from Chat returns to Room and hides Playlist and Chat`() = runComposeUiTest {
        joinRoom()
        show()
        waitUntil(timeoutMillis = 5_000) { showing("tab_Chat") }
        onNodeWithTag("tab_Chat").performClick()
        waitUntil(timeoutMillis = 5_000) { showing("chat_field") }
        runBlocking(main) { app.sync.disconnect() }
        waitUntil(timeoutMillis = 5_000) { showing("field_host") && !showing("tab_Chat") && !showing("tab_Playlist") }
        onNodeWithTag("tab_Room").assertIsDisplayed()
        onNodeWithTag("field_host").assertIsDisplayed()
        onNodeWithTag("chat_field").assertDoesNotExist()
        onNodeWithTag("room_pane_chat").assertDoesNotExist()
    }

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
}
