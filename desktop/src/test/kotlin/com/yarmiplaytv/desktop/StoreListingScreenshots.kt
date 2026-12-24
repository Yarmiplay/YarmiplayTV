package com.yarmiplaytv.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.data.SavedRoom
import com.yarmiplaytv.data.SyncplayProfile
import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.local.FileLocalLibrary
import com.yarmiplaytv.player.PlaybackState
import com.yarmiplaytv.player.Player
import com.yarmiplaytv.sync.FeedMessage
import com.yarmiplaytv.sync.NowPlaying
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.FileInfo
import com.yarmiplaytv.syncplay.PlayerAdapter
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.syncplay.RoomUser
import com.yarmiplaytv.syncplay.SyncplayClient
import com.yarmiplaytv.syncplay.SyncplayConfig
import com.yarmiplaytv.ui.mobile.DesktopRoomPanel
import com.yarmiplaytv.ui.mobile.DesktopVideo
import com.yarmiplaytv.ui.mobile.MobilePlayerScreen
import com.yarmiplaytv.ui.mobile.MobileRoot
import com.yarmiplaytv.ui.mobile.MobileRoomScreen
import com.yarmiplaytv.ui.mobile.MobileSettingsScreen
import com.yarmiplaytv.ui.mobile.MobileTheme
import com.yarmiplaytv.ui.mobile.RoomPanelTab
import com.yarmiplaytv.ui.mobile.appPalette
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.theme.AppColors
import java.awt.Color
import java.awt.GradientPaint
import java.awt.RadialGradientPaint
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The desktop pictures (1920x1080) for the Microsoft Store listing (0*.png, a room, and the player in one), and for
 * the website, the manual, the README and Linux app stores (home, the room and the player). Writes docs/ only when
 * YARMIPLAYTV_STORE_SHOTS=1, so a normal test run does nothing.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class StoreListingScreenshots {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var main: ExecutorCoroutineDispatcher
    private lateinit var storeScope: CoroutineScope
    private lateinit var app: AppContainer
    private val idle = IdlePlayer()
    private val player = object : Player by idle {
        override val isFileLoaded: Boolean get() = state.value.fileLoaded
        override val isPaused: Boolean get() = state.value.paused
        override val duration: Double get() = state.value.duration
        override fun currentPosition(): Double = state.value.position
    }

    @Before
    fun setUp() {
        if (System.getenv("YARMIPLAYTV_STORE_SHOTS") != "1") return
        main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
        Dispatchers.setMain(main)
        storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = desktopSettingsStore(tmp.root, storeScope)
        runBlocking {
            store.saveSyncplay(SyncplayProfile(username = "Sam"))
            store.saveRoom(SavedRoom("myname.duckdns.org", 8999, true, "Sam", "anime-club", label = "Anime night", lastUsedMillis = 2))
            store.saveRoomVisit(SavedRoom("syncplay.pl", 8997, true, "Sam", "movie-night", lastUsedMillis = 1))
        }
        app = AppContainer(
            settingsStore = store,
            deviceName = "desk",
            appVersion = "3.7.24",
            createPlayer = { player },
            createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
            malClientId = "store-shots",
        ).also { it.deviceKind = DeviceKind.DESKTOP }
    }

    @After
    fun tearDown() {
        if (System.getenv("YARMIPLAYTV_STORE_SHOTS") != "1") return
        DesktopRoomPanel.open = false
        DesktopVideo.surface = { _, modifier -> Box(modifier) }
        releaseDesktopTestMain(
            main = if (::main.isInitialized) main else null,
            scopes = listOfNotNull(
                if (::app.isInitialized) app.scope else null,
                if (::storeScope.isInitialized) storeScope else null,
            ),
        )
    }

    @Test
    fun `desktop store listing`() = runDesktopComposeUiTest(1920, 1080) {
        if (System.getenv("YARMIPLAYTV_STORE_SHOTS") != "1") return@runDesktopComposeUiTest
        val out = File(root, "docs/store/screenshots")
        show { MobileRoot(app, DeviceKind.DESKTOP) }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("home").fetchSemanticsNodes().isNotEmpty() }
        shot(out, "01-home")

        runBlocking { app.settingsStore.saveTheme("sky") }
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "sky" }
        waitForIdle()
        shot(out, "02-home-sky")

        runBlocking { app.settingsStore.saveTheme("grass") }
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "grass" }
        waitForIdle()
        shot(out, "03-home-grass")

        runBlocking { app.settingsStore.saveTheme("dark") }
        show { MobileRoomScreen(app, Navigator(mutableStateListOf(Screen.Home, Screen.SyncplayConnect))) }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("known_room_myname.duckdns.org:8999/anime-club").fetchSemanticsNodes().isNotEmpty() }
        shot(out, "04-join")

        show { MobileSettingsScreen(app, Navigator(mutableStateListOf(Screen.Settings))) }
        onNodeWithTag("settings_category_appearance").performClick()
        onNodeWithTag("settings_themes").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("theme_sky").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("theme_snow").performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "snow" }
        waitForIdle()
        shot(out, "05-appearance")
    }

    @Test
    fun `website, manual and README pictures`() = runDesktopComposeUiTest(1920, 1080) {
        if (System.getenv("YARMIPLAYTV_STORE_SHOTS") != "1") return@runDesktopComposeUiTest
        val out = File(root, "docs/store/screenshots")
        show(scale = 1.5f) { MobileRoot(app, DeviceKind.DESKTOP) }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("home").fetchSemanticsNodes().isNotEmpty() }
        shot(out, "1-home")

        joinDemoRoom()
        runBlocking {
            app.settingsStore.saveMergeRoomSidebar(true)
            withTimeout(5_000) { while (!app.settings.value.mergeRoomSidebar) delay(20) }
        }
        onNodeWithTag("tab_Room").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("room_columns_3").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        shot(File(root, "docs/screenshots"), "desktop-room")

        // The app's own player screen; only the film is ours, drawn where mpv would draw it.
        val film = orbitFrame(1920, 1080).toComposeImageBitmap()
        DesktopVideo.surface = { _, modifier -> Image(film, null, modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        DesktopRoomPanel.tab = RoomPanelTab.CHAT
        DesktopRoomPanel.open = true
        mainClock.autoAdvance = false
        show(scale = 1.5f) { MobilePlayerScreen(app, Navigator(mutableStateListOf(Screen.Home, Screen.Player))) }
        // Long enough for the fades, short of the controls hiding again.
        mainClock.advanceTimeBy(700)
        waitForIdle()
        shot(out, "2-player-in-room")
    }

    private val root: File
        get() = File(System.getProperty("user.dir")).let { if (File(it, "docs/store").isDirectory) it else it.parentFile }

    /** Three friends, a season in the playlist and some chat. The show is made up. */
    private fun joinDemoRoom() {
        val episodes = listOf("Undocked", "Low Light", "The Long Way Round", "Signal Lost", "Home Side")
            .mapIndexed { i, title -> "Orbit Station - S01E0${i + 1} - $title.mkv" }
        val file = FileInfo(episodes[1], 1440.0, 812_000_000)
        idle.state.value = PlaybackState(url = episodes[1], fileLoaded = true, duration = 1440.0, position = 512.0, paused = false)
        setPrivate(app.playlist, "_nowPlaying", NowPlaying("Low Light", episodes[1], file.size, file.duration, "file:///${episodes[1]}"))
        app.sync.setTestRoom(
            RoomState(
                status = ConnectionStatus.CONNECTED,
                username = "Sam",
                room = "movie-night",
                serverVersion = "1.7.4",
                tls = true,
                users = listOf("Sam", "Alex", "Jordan").map { RoomUser(it, "movie-night", file, isReady = true) },
                playlist = episodes,
                playlistReceived = true,
                playlistIndex = 1,
                isReady = true,
                globalPaused = false,
                globalPosition = 512.0,
                serverFeatures = mapOf("chat" to true, "readiness" to true, "sharedPlaylists" to true, "managedRooms" to true),
            ),
        )
        // Never connected: it only gives the room its server's name.
        val adapter = app.sync.javaClass.getDeclaredField("adapter").apply { isAccessible = true }.get(app.sync) as PlayerAdapter
        setPrivate(app.sync, "clientFlow", SyncplayClient(SyncplayConfig("myname.duckdns.org", 8999, "Sam", "movie-night"), adapter, parentScope = app.scope))
        fun said(minute: Int, text: String, from: String? = null) =
            FeedMessage(text, from, at = LocalDate.now().atTime(21, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        setPrivate(
            app.sync, "_feed",
            listOf(
                said(9, "Joined room 'movie-night' as Sam (TLS)"),
                said(11, "Alex joined the room"),
                said(14, "Jordan joined the room"),
                said(15, "Episode 2 tonight?", "Alex"),
                said(16, "Yes! Whole season is in the playlist", "Sam"),
                said(18, "Snacks ready, go", "Jordan"),
                said(27, "That view though", "Alex"),
            ),
        )
    }

    private fun setPrivate(owner: Any, name: String, value: Any) {
        val field = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (field.get(owner) as MutableStateFlow<Any>).value = value
    }

    /** A frame of the made-up show: sunrise over a planet, with a station crossing it. */
    private fun orbitFrame(width: Int, height: Int): BufferedImage {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        fun glow(x: Float, y: Float, radius: Float, vararg stops: Pair<Float, Color>) {
            g.paint = RadialGradientPaint(x, y, radius, stops.map { it.first }.toFloatArray(), stops.map { it.second }.toTypedArray())
            g.fillRect(0, 0, width, height)
        }
        g.paint = GradientPaint(0f, 0f, Color(5, 8, 20), 0f, height.toFloat(), Color(14, 24, 52))
        g.fillRect(0, 0, width, height)
        glow(width * 0.2f, height * 0.15f, width * 0.5f, 0f to Color(70, 60, 130, 70), 1f to Color(70, 60, 130, 0))
        val random = java.util.Random(7)
        repeat(700) {
            val size = 1f + random.nextFloat() * random.nextFloat() * 3f
            g.color = Color(220, 230, 255, 60 + random.nextInt(190))
            g.fill(Ellipse2D.Float(random.nextFloat() * width, random.nextFloat() * height, size, size))
        }
        // The planet: its air, its lit edge, its night side.
        val radius = width * 1.1f
        val x = width * 0.55f
        val y = height * 0.62f + radius
        glow(x, y, radius * 1.07f, 0f to Color(90, 170, 255, 0), 0.925f to Color(90, 170, 255, 0), 0.936f to Color(130, 200, 255, 190), 0.96f to Color(70, 130, 255, 60), 1f to Color(70, 130, 255, 0))
        g.paint = RadialGradientPaint(x, y, radius, floatArrayOf(0f, 0.8f, 0.95f, 0.992f, 1f), arrayOf(Color(4, 10, 24), Color(6, 18, 42), Color(16, 58, 104), Color(70, 150, 210), Color(190, 230, 255)))
        g.fill(Ellipse2D.Float(x - radius, y - radius, radius * 2, radius * 2))
        // The sun coming over the edge.
        val sunX = width * 0.76f
        val sunY = y - Math.sqrt((radius * radius - (sunX - x) * (sunX - x)).toDouble()).toFloat()
        glow(sunX, sunY, width * 0.3f, 0f to Color(255, 250, 235, 255), 0.04f to Color(255, 238, 200, 225), 0.12f to Color(255, 205, 135, 120), 0.3f to Color(255, 170, 90, 55), 0.6f to Color(255, 150, 80, 18), 1f to Color(255, 140, 70, 0))
        // The station, dark against the sky with its near side lit.
        g.translate(width * 0.36, height * 0.36)
        g.rotate(-0.2)
        val unit = width / 1920f
        fun part(px: Int, py: Int, w: Int, h: Int, round: Int, from: Color, to: Color) {
            g.paint = GradientPaint(px * unit, py * unit, from, px * unit, (py + h) * unit, to)
            g.fill(RoundRectangle2D.Float(px * unit, py * unit, w * unit, h * unit, round * unit, round * unit))
        }
        part(-250, -5, 500, 10, 4, Color(190, 200, 215), Color(80, 88, 105))
        for (side in listOf(-250, -150, 100, 200)) for (row in listOf(-105, 15)) {
            part(side, row, 50, 90, 4, Color(52, 92, 170), Color(22, 38, 84))
            g.color = Color(150, 185, 240, 90)
            for (line in 1..4) g.fill(Rectangle2D.Float(side * unit, (row + line * 18) * unit, 50 * unit, unit))
        }
        part(-75, -26, 150, 52, 26, Color(236, 240, 246), Color(98, 106, 124))
        part(-20, -80, 40, 160, 20, Color(214, 220, 230), Color(88, 96, 114))
        g.color = Color(255, 214, 130)
        for (window in -2..2) g.fill(Ellipse2D.Float((window * 24 - 5) * unit, -6 * unit, 10 * unit, 10 * unit))
        g.dispose()
        return image
    }

    private fun ComposeUiTest.show(scale: Float = 1f, content: @androidx.compose.runtime.Composable () -> Unit) {
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                CompositionLocalProvider(LocalDensity provides Density(scale)) {
                    MobileTheme(appPalette(app)) { Surface(Modifier.size((1920 / scale).dp, (1080 / scale).dp), color = AppColors.Background, contentColor = AppColors.Text) { content() } }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.shot(dir: File, name: String) {
        dir.mkdirs()
        val image = onRoot().captureToImage().toAwtImage()
        ImageIO.write(image, "png", File(dir, "$name.png"))
    }
}
