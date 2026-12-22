package com.yarmiplaytv.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import com.yarmiplaytv.player.desktop.DesktopMpvPlayer
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.SyncplayConfig
import com.yarmiplaytv.ui.mobile.ClassicRoomWindow
import com.yarmiplaytv.ui.mobile.ClassicWindows
import com.yarmiplaytv.ui.mobile.MobileTheme
import com.yarmiplaytv.ui.mobile.appPalette
import com.yarmiplaytv.ui.nav.Screen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.util.concurrent.Executors
import javax.imageio.ImageIO

/**
 * The Classic theme against a real Syncplay server on 127.0.0.1:8999, when one is already running.
 * CI has no server, so the test is skipped there.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class ClassicThemeLiveTest {
    @get:Rule val tmp = TemporaryFolder()

    private var main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
    private lateinit var storeScope: CoroutineScope
    private lateinit var app: AppContainer
    private var player: DesktopMpvPlayer? = null

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        if (::app.isInitialized) runBlocking(main) { app.sync.disconnect() }
        player?.close()
        releaseDesktopTestMain(
            main,
            listOfNotNull(
                if (::app.isInitialized) app.scope else null,
                if (::storeScope.isInitialized) storeScope else null,
            ),
        )
        ClassicWindows.nav.popTo(Screen.Room)
        ClassicWindows.showMoreSettings = false
    }

    @Test
    fun `classic theme joins a real server, syncs play and pause, chats, and switches themes`() {
        // CI already runs a Syncplay server on 8999 for other tests. This one needs the official GUI as well,
        // so it stays off unless someone asks for it.
        assumeTrue(
            "set YARMI_CLASSIC_LIVE=1 to run against a local Syncplay client and server",
            System.getenv("YARMI_CLASSIC_LIVE") == "1",
        )
        assumeTrue("no Syncplay server on 127.0.0.1:8999", serverUp())
        runComposeUiTest { live() }
    }

    private fun ComposeUiTest.live() {
        val clip = tmp.newFile("classic-sync.mp4")
        val made = ProcessBuilder(
            "ffmpeg", "-y", "-f", "lavfi", "-i", "testsrc=size=320x240:rate=30",
            "-t", "4", "-pix_fmt", "yuv420p", clip.absolutePath,
        ).redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor()
        assumeTrue("ffmpeg could not make a clip", made == 0 && clip.length() > 0)

        storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = desktopSettingsStore(tmp.root, storeScope)
        runBlocking {
            store.saveClassicMode(true)
            store.saveClassicPlaylistColumn(false)
            store.saveTheme("classic")
        }
        val mpv = DesktopMpvPlayer().apply { renderer.setSize(640, 360) }
        player = mpv
        app = AppContainer(
            settingsStore = store,
            deviceName = "Yarmi",
            appVersion = "3.7.4",
            createPlayer = { mpv },
            createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
        )
        app.deviceKind = DeviceKind.DESKTOP
        ClassicWindows.nav.popTo(Screen.Room)
        app.local.addFolders(listOf(FileLocalLibrary.uriOf(clip.parentFile.toPath())))
        runBlocking {
            withTimeout(15_000) { while (!app.playlist.isAvailable("classic-sync.mp4")) delay(50) }
        }

        runBlocking(main) { app.sync.connect(SyncplayConfig("127.0.0.1", 8999, "Yarmi", "movie-night", useTls = false)) }
        runBlocking {
            withTimeout(15_000) { while (app.sync.room.value.status != ConnectionStatus.CONNECTED) delay(30) }
        }
        assertTrue(app.sync.room.value.users.any { it.name == "Yarmi" })

        show(1100, 720)
        onNodeWithText("Notifications").assertIsDisplayed()
        onNodeWithText("List of who is playing what").assertIsDisplayed()
        screenshot("classic_live_joined")

        val note = "classic theme hello"
        app.sync.sendChat(note)
        runBlocking {
            withTimeout(10_000) { while (app.sync.feed.value.none { it.text.contains(note) }) delay(30) }
        }
        waitForIdle()
        onNodeWithText(note, substring = true).assertIsDisplayed()
        screenshot("classic_live_chat")

        runBlocking {
            withTimeoutOrNull(8_000) {
                while (app.sync.room.value.playlist.none { it.contains("classic-sync") }) delay(50)
            }
        }
        waitForIdle()
        if (app.sync.room.value.playlist.any { it.contains("classic-sync") }) {
            assertTrue(
                "the shared playlist shows the room's file",
                onAllNodesWithText("classic-sync.mp4", substring = true).fetchSemanticsNodes().isNotEmpty(),
            )
        }
        if (app.sync.room.value.playlist.none { it == "not-in-media-dirs.mkv" }) {
            app.playlist.shared.add(listOf("not-in-media-dirs.mkv"))
        }
        runBlocking {
            withTimeout(8_000) { while (app.sync.room.value.playlist.none { it == "not-in-media-dirs.mkv" }) delay(50) }
        }
        waitForIdle()
        onNodeWithText("not-in-media-dirs.mkv").assertIsDisplayed()
        onNodeWithTag("classic_shared_playlist_toggle").assertDoesNotExist()
        screenshot("classic_live_playlist")
        onNodeWithTag("classic_menu_view").performClick()
        onNodeWithTag("classic_shared_playlist_toggle").assertIsDisplayed()
        screenshot("classic_live_shared_menu")
        onNodeWithTag("classic_shared_playlist_toggle").performClick()
        runBlocking {
            withTimeout(5_000) { while (app.settings.value.sync.sharedPlaylists) delay(30) }
        }
        onNodeWithTag("classic_menu_view").performClick()
        onNodeWithTag("classic_shared_playlist_toggle").performClick()
        runBlocking {
            withTimeout(5_000) { while (!app.settings.value.sync.sharedPlaylists) delay(30) }
        }
        val stray = app.sync.room.value.playlist.indexOf("not-in-media-dirs.mkv")
        if (stray >= 0) app.playlist.shared.remove(setOf(stray))

        app.playlist.playLocal(FileLocalLibrary.uriOf(clip.toPath()), inRoom = true)
        runBlocking {
            withTimeout(20_000) { while (!mpv.state.value.fileLoaded) delay(50) }
        }
        loadInOfficialClient(clip)
        mpv.setPaused(false)
        runBlocking {
            withTimeout(10_000) { while (app.sync.room.value.globalPaused) delay(50) }
        }
        mpv.setPaused(true)
        runBlocking {
            withTimeout(10_000) { while (!app.sync.room.value.globalPaused) delay(50) }
        }
        val officialPaused = waitForOfficialPause()
        assertTrue("official Syncplay client followed the pause (mpv said: $officialPaused)", officialPaused)

        onNodeWithTag("classic_menu_view").performClick()
        onNodeWithText("Settings…").performClick()
        onNodeWithTag("settings_category_appearance").performClick()
        onNodeWithTag("settings_themes").performClick()
        onNodeWithTag("theme_dark").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "dark" }
        onNodeWithTag("classic_back").performClick()
        waitForIdle()
        screenshot("classic_live_dark")
        onNodeWithTag("classic_room").assertIsDisplayed()
        assertTrue(
            "Dark leaves the Classic notification title",
            onAllNodesWithText("Notifications").fetchSemanticsNodes().isEmpty(),
        )
        onNodeWithText("PLAYING WHAT", substring = true).assertIsDisplayed()
        onNodeWithTag("classic_menu_view").performClick()
        onNodeWithText("Settings…").performClick()
        onNodeWithTag("settings_category_appearance").performClick()
        onNodeWithTag("settings_themes").performClick()
        onNodeWithTag("theme_classic").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "classic" }
        onNodeWithTag("classic_back").performClick()
        onNodeWithText("Notifications").assertIsDisplayed()
        screenshot("classic_live_theme_restored")
        onNodeWithTag("classic_menu_view").performClick()
        onNodeWithText("Settings…").performClick()
        onNodeWithTag("settings_category_appearance").performClick()
        onNodeWithTag("settings_themes").performClick()
        onNodeWithTag("theme_classic-dark").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "classic-dark" }
        onNodeWithTag("classic_back").performClick()
        waitForIdle()
        onNodeWithText("Enable shared playlists").assertDoesNotExist()
        screenshot("classic_live_classic_dark")
    }

    private fun ComposeUiTest.show(width: Int, height: Int) {
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MobileTheme(palette = appPalette(app)) {
                    Box(Modifier.size(width.dp, height.dp)) { ClassicRoomWindow(app, onRegularView = {}) }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.screenshot(name: String) {
        val dir = System.getProperty("yarmiplaytv.screenshotDir") ?: return
        val file = File(dir, "${System.getProperty("os.name").substringBefore(' ').lowercase()}/$name.png")
        file.parentFile.mkdirs()
        val node = if (name.endsWith("_menu")) {
            onNode(isRoot() and hasAnyDescendant(hasText("Enable shared playlists")))
        } else {
            onRoot()
        }
        ImageIO.write(node.captureToImage().toAwtImage(), "png", file)
    }

    private fun serverUp(): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", 8999), 400) }
        true
    }.getOrDefault(false)

    /** Ask the official client's mpv to open the same file, so pause can travel both ways. */
    private fun loadInOfficialClient(clip: File) {
        val path = clip.absolutePath.replace("\\", "\\\\").replace("\"", "\\\"")
        mpv("{\"command\":[\"loadfile\",\"$path\",\"replace\"]}")
        repeat(20) {
            val name = mpv("{\"command\":[\"get_property\",\"filename\"]}")
            if (name.contains(clip.name)) return
            Thread.sleep(100)
        }
    }

    private fun waitForOfficialPause(): Boolean {
        repeat(30) {
            val answer = mpv("{\"command\":[\"get_property\",\"pause\"]}")
            if (answer.contains("\"data\":true") || answer.contains("\"data\": true")) return true
            Thread.sleep(100)
        }
        return false
    }

    private fun mpv(json: String): String {
        val sock = Files.list(File("/tmp").toPath()).use { paths ->
            paths.filter { it.fileName.toString().startsWith("syncplay-") }
                .map { it.resolve("mpv-socket") }
                .filter { Files.exists(it) }
                .findFirst()
                .orElse(null)
        } ?: return ""
        return runCatching {
            SocketChannel.open(java.net.UnixDomainSocketAddress.of(sock)).use { channel ->
                channel.configureBlocking(false)
                val sent = ByteBuffer.wrap((json + "\n").toByteArray())
                val writeDeadline = System.currentTimeMillis() + 1000
                while (sent.hasRemaining() && System.currentTimeMillis() < writeDeadline) channel.write(sent)
                val got = ByteBuffer.allocate(8192)
                val readDeadline = System.currentTimeMillis() + 1500
                while (got.position() == 0 && System.currentTimeMillis() < readDeadline) {
                    channel.read(got)
                    if (got.position() == 0) Thread.sleep(30)
                }
                val n = got.position()
                if (n <= 0) "" else String(got.array(), 0, n)
            }
        }.getOrDefault("")
    }
}
