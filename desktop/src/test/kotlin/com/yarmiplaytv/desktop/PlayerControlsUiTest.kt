package com.yarmiplaytv.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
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
import com.yarmiplaytv.local.SeekFrames
import com.yarmiplaytv.player.Chapter
import com.yarmiplaytv.player.PlaybackState
import com.yarmiplaytv.relay.RelayStatus
import com.yarmiplaytv.screenshot.FolderScreenshotStore
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.syncplay.RoomUser
import com.yarmiplaytv.syncplay.VoiceDescriptor
import com.yarmiplaytv.syncplay.YarmiplayCapabilities
import com.yarmiplaytv.syncplay.YarmiplayInfo
import com.yarmiplaytv.ui.mobile.DesktopBack
import com.yarmiplaytv.ui.mobile.DesktopPip
import com.yarmiplaytv.ui.mobile.DesktopPlayerInput
import com.yarmiplaytv.ui.mobile.MobilePlayerScreen
import com.yarmiplaytv.ui.mobile.resetScreenCompositions
import com.yarmiplaytv.ui.mobile.screenCompositionCount
import com.yarmiplaytv.ui.mobile.MobileTheme
import com.yarmiplaytv.ui.mobile.PipContent
import com.yarmiplaytv.ui.mobile.PlayerInput
import com.yarmiplaytv.ui.mobile.PlayerVolume
import com.yarmiplaytv.ui.mobile.videoGestures
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.voice.VoiceCaptureKind
import com.yarmiplaytv.voice.VoiceConnection
import com.yarmiplaytv.voice.VoiceUiState
import java.io.File
import java.lang.reflect.Field
import java.util.Collections
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The player's controls on desktop: they hide quickly while a video plays, can be hidden by hand, and have a
 * volume control. A screenshot of the bar goes to the yarmiplaytv.screenshotDir system property.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class PlayerControlsUiTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var main: ExecutorCoroutineDispatcher
    private lateinit var storeScope: CoroutineScope
    private lateinit var app: AppContainer
    private val player = IdlePlayer()
    private val volume = object : PlayerVolume {
        override val volume = MutableStateFlow(80.0)
        override val muted = MutableStateFlow(false)
        override val max = 130.0
        override fun setVolume(percent: Double) { volume.value = percent; muted.value = false }
        override fun setMuted(muted: Boolean) { this.muted.value = muted }
    }

    /** Seek bar previews: a blank frame, and which video and time each was asked for. */
    private val frames = object : SeekFrames {
        val asked: MutableList<Pair<String, Double>> = Collections.synchronizedList(mutableListOf())
        override fun frame(uri: String, seconds: Double, width: Int): ImageBitmap {
            asked += uri to seconds
            return ImageBitmap(width, width * 9 / 16)
        }
    }

    @Before
    fun setUp() {
        main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
        Dispatchers.setMain(main)
        storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        app = AppContainer(
            settingsStore = desktopSettingsStore(tmp.root, storeScope),
            deviceName = "test",
            appVersion = "test",
            createPlayer = { player },
            createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
            seekFrames = frames,
        ).also { it.deviceKind = DeviceKind.DESKTOP }
        player.state.value = PlaybackState(fileLoaded = true, duration = 600.0, paused = false)
        DesktopPlayerInput.volume = volume
        // Existing control tests cover the buttons when they are shown; defaults stay off (see the dedicated tests).
        runBlocking {
            val playback = app.settingsStore.current().playback
            app.settingsStore.savePlayback(
                playback.copy(
                    showSeekButtons = true,
                    showPrevNextButtons = true,
                    showScreenshotButton = true,
                    showDownloadButton = true,
                    showHideControlsButton = true,
                    showPipButton = true,
                    showReadyOnPlayer = true,
                    showVoiceOnPlayer = true,
                ),
            )
            app.settingsStore.saveIconLabels(true)
        }
    }

    @After
    fun tearDown() {
        DesktopPlayerInput.volume = null
        DesktopPlayerInput.toggleFullscreen = {}
        DesktopPlayerInput.moveWindow = { _, _ -> }
        DesktopPlayerInput.screenPointerForWindowDrag = {
            runCatching { java.awt.MouseInfo.getPointerInfo()?.location }.getOrNull()
        }
        DesktopPip.open = false
        DesktopPip.toggle = { DesktopPip.open = !DesktopPip.open }
        releaseDesktopTestMain(
            main = if (::main.isInitialized) main else null,
            scopes = listOfNotNull(
                if (::app.isInitialized) app.scope else null,
                if (::storeScope.isInitialized) storeScope else null,
            ),
        )
    }

    /** Player tests follow Labels under icons, the same way the desktop window does. */
    @Composable
    private fun PlayerTestTheme(content: @Composable () -> Unit) {
        val settings by app.settings.collectAsState()
        MobileTheme(iconLabels = settings.iconLabels, content = content)
    }

    private fun ComposeUiTest.showPlayer() {
        // A window provides a lifecycle; this bare composition needs its own.
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val nav = Navigator(mutableStateListOf(Screen.Home, Screen.Player))
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                PlayerTestTheme { Box(Modifier.size(960.dp, 540.dp)) { MobilePlayerScreen(app, nav) } }
            }
        }
        settle()
    }

    /** Lets the fade animations finish without reaching the 2 s auto-hide. */
    private fun ComposeUiTest.settle() {
        mainClock.advanceTimeBy(500)
        waitForIdle()
    }

    private fun ComposeUiTest.bubbleText(text: String) = onNode(hasText(text) and hasAnyAncestor(hasTestTag("seek_preview")))

    private fun ComposeUiTest.controlsShowing() = onAllNodesWithTag("player_controls").fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `desktop has no Menus button and keeps 2_7_9 sheet controls directly accessible`() = runComposeUiTest {
        player.state.value = player.state.value.copy(paused = true)
        showPlayer()
        onNodeWithTag("player_menus").assertDoesNotExist()
        // Controls that 2.8.0 wrongly moved into Menus on desktop — restored as direct sheet buttons.
        listOf(
            "sheet_Shared playlist",
            "sheet_Room",
            "sheet_Chat",
            "sheet_Audio",
            "sheet_Subtitles",
            "sheet_Video",
        ).forEach { tag ->
            onNodeWithTag(tag).assertExists()
        }
        // 2.8.0 keepers still present beside the restored row.
        onNodeWithTag("volume_mute").assertExists()
        onNodeWithTag("player_ready").assertDoesNotExist() // not in a room in this fixture
    }

    @Test
    fun `the volume control shows the level, mutes and sets the volume`() = runComposeUiTest {
        player.state.value = player.state.value.copy(paused = true)
        showPlayer()
        assertPercentReadsAcross("80%")
        screenshot("player_controls")

        onNodeWithTag("volume_mute").performMouseInput { click() }
        settle()
        assertTrue(volume.muted.value)
        assertPercentReadsAcross("Muted")
        onNodeWithTag("volume_mute").assertContentDescriptionEquals("Unmute (M)")
        onNodeWithTag("volume_mute").performMouseInput { click() }
        settle()
        assertFalse(volume.muted.value)

        onNodeWithTag("volume_slider").performSemanticsAction(SemanticsActions.SetProgress) { it(65f) }
        settle()
        assertEquals(65.0, volume.volume.value, 0.0)
        assertPercentReadsAcross("65%")
    }

    @Test
    fun `clicking or dragging along the seek bar seeks there`() = runComposeUiTest {
        player.state.value = player.state.value.copy(paused = true)
        showPlayer()
        onNodeWithTag("seek_slider").performMouseInput { click(Offset(width * 0.25f, centerY)) }
        settle()
        assertEquals(150.0, player.seeks.single(), 1.0)

        onNodeWithTag("seek_slider").performMouseInput {
            moveTo(Offset(width * 0.5f, centerY))
            press()
            moveTo(Offset(width * 0.75f, centerY))
            release()
        }
        settle()
        assertEquals("one seek when the button is let go", 2, player.seeks.size)
        assertEquals(450.0, player.seeks.last(), 1.0)

        onNodeWithTag("seek_slider").performSemanticsAction(SemanticsActions.SetProgress) { it(60f) }
        assertEquals(60.0, player.seeks.last(), 0.0)
    }

    @Test
    fun `the seek bar shows the time it points at, with a frame there for a file on this device`() = runComposeUiTest {
        player.state.value = player.state.value.copy(paused = true, url = "https://example.com/stream.mkv")
        showPlayer()
        onNodeWithTag("seek_slider").performMouseInput { moveTo(Offset(width * 0.5f, centerY)) }
        settle()
        onNodeWithTag("seek_preview").assertExists()
        bubbleText("5:00").assertExists()
        screenshot("seek_time")
        waitUntil("the stream frame", timeoutMillis = 5_000) { frames.asked.isNotEmpty() }
        assertTrue(frames.asked.last().first.startsWith("https://example.com/"))
        assertEquals(300.0, frames.asked.last().second, 3.0)
        waitUntil("the stream picture", timeoutMillis = 5_000) { onAllNodesWithTag("seek_frame").fetchSemanticsNodes().isNotEmpty() }
        frames.asked.clear()

        onNodeWithTag("seek_slider").performMouseInput { moveTo(Offset(width * 0.5f, -200f)) }
        settle()
        onNodeWithTag("seek_preview").assertDoesNotExist()

        player.state.value = player.state.value.copy(url = File(tmp.root, "episode.mkv").toURI().toString())
        settle()
        onNodeWithTag("seek_slider").performMouseInput {
            moveTo(Offset(width * 0.25f, centerY))
            press()
            moveTo(Offset(width * 0.75f, centerY))
        }
        settle()
        bubbleText("7:30").assertExists()
        waitUntil("the frame", timeoutMillis = 5_000) { onAllNodesWithTag("seek_frame").fetchSemanticsNodes().isNotEmpty() }
        screenshot("seek_preview")
        assertEquals("only where the drag stopped", 450.0, frames.asked.last().second, 3.0)
        assertTrue(frames.asked.last().first.endsWith("episode.mkv"))
        onNodeWithTag("seek_slider").performMouseInput { release() }
        settle()
        assertEquals(450.0, player.seeks.last(), 1.0)
    }

    @Test
    fun `hovering or dragging the seek bar names the chapter, and a file with none has no marks`() = runComposeUiTest {
        player.state.value = player.state.value.copy(
            paused = true,
            chapters = listOf(
                Chapter("Cold open", 0.0),
                Chapter(null, 120.0),
                Chapter("Part A", 300.0),
                Chapter("After the file", 9_999.0),
                Chapter("Not a time", Double.NaN),
            ),
        )
        showPlayer()
        onNodeWithTag("chapter_marks").assertExists()
        onNodeWithTag("seek_slider").performMouseInput { moveTo(Offset(width * 0.1f, centerY)) }
        settle()
        onNodeWithTag("seek_chapter").assertTextEquals("Cold open")
        bubbleText("1:00").assertExists()

        onNodeWithTag("seek_slider").performMouseInput { moveTo(Offset(width * 0.3f, centerY)) }
        settle()
        onNodeWithTag("seek_chapter").assertTextEquals("Chapter 2")

        onNodeWithTag("seek_slider").performMouseInput {
            moveTo(Offset(width * 0.5f, centerY))
            press()
            moveTo(Offset(width * 0.7f, centerY))
        }
        settle()
        onNodeWithTag("seek_chapter").assertTextEquals("Part A")
        bubbleText("7:00").assertExists()
        onNodeWithTag("seek_slider").performMouseInput { release() }
        settle()
        assertEquals(420.0, player.seeks.last(), 1.0)

        player.state.value = player.state.value.copy(url = "file:///other.mkv", chapters = listOf(Chapter("Second file", 0.0)))
        settle()
        onNodeWithTag("seek_slider").performMouseInput { moveTo(Offset(width * 0.2f, centerY)) }
        settle()
        onNodeWithTag("seek_chapter").assertTextEquals("Second file")

        player.state.value = player.state.value.copy(chapters = emptyList())
        settle()
        onNodeWithTag("seek_chapter").assertDoesNotExist()
        onNodeWithTag("chapter_marks").assertDoesNotExist()
        onNodeWithTag("seek_slider").performMouseInput { click(Offset(width * 0.25f, centerY)) }
        settle()
        assertEquals(150.0, player.seeks.last(), 1.0)
    }

    @Test
    fun `picture-in-picture moves the video to its own window, and the player says where it went`() = runComposeUiTest {
        DesktopPip.toggle = { DesktopPip.open = !DesktopPip.open }
        showPlayer()
        onNodeWithTag("pip").assertContentDescriptionEquals("Picture-in-picture (F12)")
        // The click action, not a mouse click: the pointer left over the video would show the hover controls.
        onNodeWithTag("pip").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertTrue(DesktopPip.open)
        onNodeWithTag("player_pip_elsewhere").assertExists()
        assertFalse("no controls while it plays elsewhere", controlsShowing())

        onNodeWithTag("pip_back_here").performMouseInput { click() }
        settle()
        assertFalse(DesktopPip.open)
        onNodeWithTag("player_pip_elsewhere").assertDoesNotExist()
        assertTrue("the controls are back", controlsShowing())

        // Esc (the back handler) brings it back here too, without leaving the player.
        DesktopPip.open = true
        settle()
        runOnUiThread { assertTrue(DesktopBack.dispatch()) }
        settle()
        assertFalse(DesktopPip.open)
        onNodeWithTag("player").assertExists()
    }

    @Test
    fun `the picture-in-picture window plays, pauses, goes back and closes`() = runComposeUiTest {
        var back = 0
        var closed = 0
        player.state.value = player.state.value.copy(paused = true)
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                PlayerTestTheme {
                    Box(Modifier.size(400.dp, 225.dp)) {
                        PipContent(app, onBack = { back++ }, onClose = { closed++ }, onMove = { _, _ -> }, onResize = { _, _ -> })
                    }
                }
            }
        }
        settle()
        onNodeWithTag("pip_play_pause").assertDoesNotExist()
        onNodeWithTag("pip_window").performMouseInput { moveTo(center) }
        settle()
        screenshot("pip_window")
        onNodeWithTag("pip_play_pause").performMouseInput { click() }
        settle()
        assertEquals(listOf(false), player.pauses)
        onNodeWithTag("seek_slider").assertExists()
        onNodeWithTag("pip_back").performMouseInput { click() }
        onNodeWithTag("pip_close").performMouseInput { click() }
        settle()
        assertEquals(1 to 1, back to closed)
        onNodeWithTag("pip_window").performMouseInput { doubleClick(Offset(width * 0.15f, height * 0.5f)) }
        settle()
        assertEquals("double-click goes back to the app", 2, back)
    }

    private fun ComposeUiTest.screenshot(name: String) {
        val dir = System.getProperty("yarmiplaytv.screenshotDir") ?: return
        val file = File(dir, "${System.getProperty("os.name").substringBefore(' ').lowercase()}/$name.png")
        file.parentFile.mkdirs()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    @Test
    fun `controls hide after 2 seconds of playing, but not while the mouse is on them`() = runComposeUiTest {
        showPlayer()
        assertTrue(controlsShowing())
        mainClock.advanceTimeBy(2_500)
        waitForIdle()
        assertFalse("hidden after 2 s", controlsShowing())

        onNodeWithTag("player").performMouseInput { moveTo(Offset(100f, 100f)); moveTo(Offset(400f, 300f)) }
        settle()
        assertTrue("a mouse move shows them", controlsShowing())
        onNodeWithTag("seek_slider").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(5_000)
        waitForIdle()
        assertTrue("kept while the mouse is on the bar", controlsShowing())
    }

    @Test
    fun `moving the pointer does not rebuild the player`() = runComposeUiTest {
        showPlayer()
        waitForIdle()
        resetScreenCompositions()
        onNodeWithTag("player").performMouseInput {
            repeat(12) { i -> moveTo(Offset(40f + i * 30f, 80f)) }
        }
        waitForIdle()
        val rebuilt = screenCompositionCount("player")
        assertTrue("pointer moves rebuilt the player $rebuilt times", rebuilt <= 1)
    }

    @Test
    fun `Hide and H hide the controls by hand, and only a real mouse move brings them back`() = runComposeUiTest {
        player.state.value = player.state.value.copy(paused = true)
        showPlayer()
        // The player fills the root, so the button's root position is also its position in the player.
        val button = onNodeWithTag("hide_controls").fetchSemanticsNode().boundsInRoot.center
        onNodeWithTag("player").performMouseInput { moveTo(button); click(button) }
        settle()
        assertFalse("hidden by the button, also while paused", controlsShowing())

        onNodeWithTag("player").performMouseInput { moveTo(button + Offset(3f, 2f)) }
        settle()
        assertFalse("a nudged mouse leaves them hidden", controlsShowing())
        onNodeWithTag("player").performMouseInput { moveTo(button + Offset(-80f, 60f)) }
        settle()
        assertTrue("moving the mouse shows them", controlsShowing())

        DesktopPlayerInput.input!!.value.toggleControls()
        settle()
        assertFalse("H hides them", controlsShowing())
        DesktopPlayerInput.input!!.value.toggleControls()
        settle()
        assertTrue("H shows them again", controlsShowing())
    }

    @Test
    fun `portrait player keeps the video clear, with back and picture-in-picture on the title card`() = runComposeUiTest {
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val nav = Navigator(mutableStateListOf(Screen.Home, Screen.Player))
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                PlayerTestTheme { Box(Modifier.size(412.dp, 892.dp)) { MobilePlayerScreen(app, nav) } }
            }
        }
        settle()
        assertTrue(controlsShowing())
        // Only the controls card: nothing is drawn over the video strip.
        assertEquals(1, onAllNodesWithTag("player_controls").fetchSemanticsNodes().size)
        onNode(hasTestTag("player_back") and hasAnyAncestor(hasTestTag("title_card"))).assertExists()
        onNode(hasTestTag("pip") and hasAnyAncestor(hasTestTag("title_card"))).assertExists()

        // The auto-hide timeout has nothing to hide in portrait.
        mainClock.advanceTimeBy(3_000)
        waitForIdle()
        onNodeWithTag("player_back").assertExists()
        assertTrue("portrait controls stay visible", controlsShowing())
        onNodeWithTag("play_pause").assertExists()
        onNodeWithTag("seek_slider").assertExists()
    }

    @Test
    fun `portrait player title expands to show full details and collapses on toggle`() = runComposeUiTest {
        val testFile = File(tmp.root, "Attack on Titan Final Season - The Rumbling (1080p HEVC Dual-Audio AAC).mkv").apply {
            writeBytes(ByteArray(1024))
        }
        app.playlist.playLocal(testFile.toURI().toString(), inRoom = false)

        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val nav = Navigator(mutableStateListOf(Screen.Home, Screen.Player))
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                PlayerTestTheme { Box(Modifier.size(412.dp, 892.dp)) { MobilePlayerScreen(app, nav) } }
            }
        }
        settle()

        onNodeWithTag("title_card").assertExists()
        onNodeWithTag("full_title", useUnmergedTree = true).assertExists()
        onNodeWithTag("title_expand").assertExists()
        assertTrue("initially collapsed", onAllNodesWithTag("full_specs", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())

        // Expand title
        onNodeWithTag("title_expand").performMouseInput { click() }
        settle()
        assertTrue("expanded shows full specs", onAllNodesWithTag("full_specs", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())

        // Collapse title
        onNodeWithTag("title_expand").performMouseInput { click() }
        settle()
        assertTrue("collapsed hides specs again", onAllNodesWithTag("full_specs", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `portrait player displays room details and ready button in dedicated room card without tapping video`() = runComposeUiTest {
        app.sync.setTestRoom(
            RoomState(
                status = ConnectionStatus.CONNECTED,
                room = "AnimeNight",
                username = "Alice",
                isReady = false,
                users = listOf(RoomUser(name = "Alice", room = "AnimeNight", isReady = false), RoomUser(name = "Bob", room = "AnimeNight", isReady = true)),
                rttMillis = 42.0,
            )
        )

        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val nav = Navigator(mutableStateListOf(Screen.Home, Screen.Player))
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                PlayerTestTheme { Box(Modifier.size(412.dp, 892.dp)) { MobilePlayerScreen(app, nav) } }
            }
        }
        settle()

        // Room card and ready button exist in the portrait bottom section
        onNodeWithTag("portrait_room_card").assertExists()
        // The ping has its own flow, out of the room state the card follows.
        assertTrue("ping shown", onAllNodesWithText("42 ms", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        onNodeWithTag("player_ready").assertExists()

        // Toggling ready works from this dedicated position
        onNodeWithTag("player_ready").performMouseInput { click() }
        settle()
        assertTrue("ready toggled to true", app.sync.room.value.isReady == true)

        // Room card and ready button stay after the controls' auto-hide timeout
        mainClock.advanceTimeBy(3_000)
        waitForIdle()
        onNodeWithTag("portrait_room_card").assertExists()
        onNodeWithTag("player_ready").assertExists()
    }

    @Test
    fun `phone portrait Menus is fully on screen and opens sheets, Mic is 48dp beside Ready`() = runComposeUiTest {
        app.deviceKind = DeviceKind.PHONE
        player.state.value = player.state.value.copy(paused = true)
        app.sync.setTestRoom(
            RoomState(
                status = ConnectionStatus.CONNECTED,
                room = "AnimeNight",
                username = "Alice",
                isReady = false,
                users = listOf(RoomUser(name = "Alice", room = "AnimeNight", isReady = false)),
                // Voice reconcile tears a forced connection down when the room has no voice.
                // That raced the Mic lookup on the slower Windows runner.
                yarmiplay = YarmiplayInfo(
                    session = true,
                    capabilities = YarmiplayCapabilities(voice = true),
                    voice = VoiceDescriptor(),
                ),
            )
        )
        forceVoiceConnected()

        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val nav = Navigator(mutableStateListOf(Screen.Home, Screen.Player))
        mainClock.autoAdvance = false
        var densityDpi = 1f
        setContent {
            densityDpi = LocalDensity.current.density
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                // Narrow phone portrait — the regression that crushed Mic and clipped Menus.
                PlayerTestTheme { Box(Modifier.size(360.dp, 800.dp)) { MobilePlayerScreen(app, nav) } }
            }
        }
        settle()

        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val menus = onNodeWithTag("player_menus").fetchSemanticsNode().boundsInRoot
        val volume = onNodeWithTag("volume_slider").fetchSemanticsNode().boundsInRoot
        assertPercentReadsAcross("80%")
        assertTrue("Menus fully on-screen horizontally", menus.left >= root.left - 0.5f && menus.right <= root.right + 0.5f)
        assertTrue("Menus fully on-screen vertically", menus.top >= root.top - 0.5f && menus.bottom <= root.bottom + 0.5f)
        assertTrue("Menus touch target at least 48dp", menus.height >= 48f * densityDpi - 1f)
        // Volume + Menus share one row (centers within ~24dp); slider shrinks instead of wrapping.
        val rowDelta = kotlin.math.abs((volume.top + volume.bottom) / 2f - (menus.top + menus.bottom) / 2f)
        assertTrue("volume and Menus on one row (center delta=$rowDelta)", rowDelta < 24f * densityDpi)
        assertTrue("volume left of Menus", volume.right <= menus.left + 0.5f)

        onNodeWithTag("player_menus").performMouseInput { click() }
        settle()
        onNodeWithTag("player_sheet").assertExists()
        onNodeWithTag("sheet_tab_room").assertExists()
        onNodeWithTag("sheet_tab_chat").assertExists()
        onNodeWithTag("sheet_tab_playlist").assertExists()
        onNodeWithTag("sheet_tab_audio").assertExists()
        onNodeWithTag("sheet_tab_subtitles").assertExists()

        // Re-apply after the sheet settles, in case reconcile ran during the first frames.
        forceVoiceConnected()
        settle()
        val mic = onNodeWithTag("player_mic_toggle").fetchSemanticsNode().boundsInRoot
        assertEquals("Mic is 48dp tall", 48f * densityDpi, mic.height, 1.5f)
        assertEquals("Mic is 48dp wide", 48f * densityDpi, mic.width, 1.5f)
        val ready = onNodeWithTag("player_ready").fetchSemanticsNode().boundsInRoot
        assertEquals("Ready is 48dp tall", 48f * densityDpi, ready.height, 1.5f)
        assertEquals("Ready is 48dp wide", 48f * densityDpi, ready.width, 1.5f)
        assertTrue("Mic stays next to Ready on the room card", kotlin.math.abs(mic.center.y - ready.center.y) < 24f * densityDpi)
        assertTrue("Mic is after Ready", mic.left >= ready.right - 1f)
        val voice = onNodeWithTag("player_voice_leave").fetchSemanticsNode().boundsInRoot
        assertEquals("Headset Join/Leave is 48dp tall", 48f * densityDpi, voice.height, 1.5f)
        assertEquals("Headset Join/Leave is 48dp wide", 48f * densityDpi, voice.width, 1.5f)
        assertTrue("Headset stays next to Mic", kotlin.math.abs(voice.center.y - mic.center.y) < 24f * densityDpi)
        assertTrue("Headset is after Mic", voice.left >= mic.right - 1f)
    }

    @Test
    fun `tablet portrait Menus stays reachable`() = runComposeUiTest {
        app.deviceKind = DeviceKind.TABLET
        player.state.value = player.state.value.copy(paused = true)
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val nav = Navigator(mutableStateListOf(Screen.Home, Screen.Player))
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                PlayerTestTheme { Box(Modifier.size(800.dp, 1280.dp)) { MobilePlayerScreen(app, nav) } }
            }
        }
        settle()
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val menus = onNodeWithTag("player_menus").fetchSemanticsNode().boundsInRoot
        assertTrue(menus.right <= root.right + 0.5f)
        onNodeWithTag("player_menus").performMouseInput { click() }
        settle()
        onNodeWithTag("player_sheet").assertExists()
    }

    @Test
    fun `phone landscape Menus is on the video controls bar`() = runComposeUiTest {
        app.deviceKind = DeviceKind.PHONE
        player.state.value = player.state.value.copy(paused = true)
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val nav = Navigator(mutableStateListOf(Screen.Home, Screen.Player))
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                PlayerTestTheme { Box(Modifier.size(800.dp, 360.dp)) { MobilePlayerScreen(app, nav) } }
            }
        }
        settle()
        onNodeWithTag("player_menus").assertExists()
        assertPercentReadsAcross("80%")
        onNodeWithTag("player_menus").performMouseInput { click() }
        settle()
        onNodeWithTag("player_sheet").assertExists()
    }

    @Test
    fun `portrait volume percent stays on one line beside save, screenshot and menu`() = runComposeUiTest {
        val store = app.settingsStore
        runBlocking { app.scope.coroutineContext.job.cancelAndJoin() }
        val pictures = File(tmp.root, "pictures").apply { mkdirs() }
        app = AppContainer(
            settingsStore = store,
            deviceName = "test",
            appVersion = "test",
            createPlayer = { player },
            createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
            cacheDir = tmp.root,
            screenshotStore = FolderScreenshotStore(File(tmp.root, "scratch").apply { mkdirs() }, { pictures }),
            seekFrames = frames,
        ).also { it.deviceKind = DeviceKind.PHONE }
        player.state.value = PlaybackState(fileLoaded = true, duration = 600.0, paused = true)
        app.sync.setTestRoom(
            RoomState(
                status = ConnectionStatus.CONNECTED,
                room = "yarmiplay",
                username = "Yarmiplay",
                isReady = true,
                users = listOf(RoomUser(name = "Yarmiplay", room = "yarmiplay", isReady = true)),
            ),
        )
        @Suppress("UNCHECKED_CAST")
        val status = app.relay!!.javaClass.getDeclaredField("_status").apply { isAccessible = true }
            .get(app.relay) as MutableStateFlow<RelayStatus?>
        status.value = RelayStatus(
            fileName = "episode.mkv",
            seeders = emptyList(),
            downloading = false,
            haveBytes = 1,
            size = 1,
            bytesPerSecond = null,
            etaSeconds = null,
            waitingToPlay = false,
            complete = true,
            error = null,
        )

        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val nav = Navigator(mutableStateListOf(Screen.Home, Screen.Player))
        mainClock.autoAdvance = false
        var density = 1f
        setContent {
            density = LocalDensity.current.density
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                // The width that crushed "13%" once mute, save, screenshot and menu shared the row.
                PlayerTestTheme { Box(Modifier.size(360.dp, 800.dp)) { MobilePlayerScreen(app, nav) } }
            }
        }
        settle()

        onNodeWithTag("relay_save").assertExists()
        onNodeWithTag("screenshot").assertExists()
        onNodeWithTag("player_menus").assertExists()
        listOf(0.0 to "0%", 13.0 to "13%", 100.0 to "100%", 130.0 to "130%").forEach { (level, text) ->
            volume.muted.value = false
            volume.volume.value = level
            settle()
            assertPortraitVolumeRow(density, text)
        }
        volume.muted.value = true
        settle()
        assertPortraitVolumeRow(density, "Muted")
    }

    /** The screenshot's row: percent on one line, slider still draggable, icons in order and on screen. */
    private fun ComposeUiTest.assertPortraitVolumeRow(density: Float, text: String) {
        assertPercentReadsAcross(text)
        val label = onNodeWithTag("volume_label").fetchSemanticsNode().boundsInRoot
        val slider = onNodeWithTag("volume_slider").fetchSemanticsNode().boundsInRoot
        val mute = onNodeWithTag("volume_mute").fetchSemanticsNode().boundsInRoot
        val save = onNodeWithTag("relay_save").fetchSemanticsNode().boundsInRoot
        val shot = onNodeWithTag("screenshot").fetchSemanticsNode().boundsInRoot
        val menus = onNodeWithTag("player_menus").fetchSemanticsNode().boundsInRoot
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue(
            "\"$text\" is fully on screen (label $label, root $root)",
            label.left >= root.left - 0.5f && label.right <= root.right + 0.5f,
        )
        assertTrue(
            "mute, slider, \"$text\", save stay in order without overlapping",
            slider.left >= mute.right - 1f && label.left >= slider.right - 1f && label.right <= save.left + 1f,
        )
        assertTrue("slider stays usable for \"$text\" (${slider.width}px)", slider.width >= 32f * density)
        assertTrue(
            "save, screenshot and menu stay in order and on screen",
            save.right <= shot.left + 1f && shot.right <= menus.left + 1f && menus.right <= root.right + 0.5f,
        )
        // Mute and save use the default icon button; screenshot and menu set 48dp. Keep each at its own target.
        listOf("mute" to mute, "save" to save).forEach { (name, box) ->
            assertTrue("$name keeps a 40dp target (${box.width}x${box.height})", box.width >= 40f * density - 1f && box.height >= 40f * density - 1f)
        }
        // At least 48dp; with Labels under icons on (the default) the name under the icon makes them a little wider.
        listOf("screenshot" to shot, "menu" to menus).forEach { (name, box) ->
            assertTrue("$name keeps a 48dp target (${box.width}x${box.height})", box.width >= 48f * density - 1.5f && box.height >= 48f * density - 1.5f)
        }
        val centers = listOf(mute, slider, label, save, shot, menus).map { (it.top + it.bottom) / 2f }
        assertTrue("volume row stays on one line", centers.max() - centers.min() < 24f * density)
    }

    private fun ComposeUiTest.assertPercentReadsAcross(text: String) {
        onNodeWithTag("volume_label").assertTextEquals(text)
        val label = onNodeWithTag("volume_label").fetchSemanticsNode().boundsInRoot
        val mute = onNodeWithTag("volume_mute").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "\"$text\" stays on one horizontal line (w=${label.width}, h=${label.height}, mute=${mute.height})",
            label.height <= mute.height / 2f + 2f && label.width > label.height,
        )
    }

    @Test
    fun `right-click on the video toggles play pause and drag moves the window`() = runComposeUiTest {
        val moves = mutableListOf<Pair<Int, Int>>()
        var fullscreenToggles = 0
        var pauses = 0
        DesktopPlayerInput.moveWindow = { dx, dy -> moves += dx to dy }
        DesktopPlayerInput.toggleFullscreen = { fullscreenToggles++ }
        // Null screen pointer forces the local-delta fallback used when MouseInfo is unavailable.
        DesktopPlayerInput.screenPointerForWindowDrag = { null }
        // Bare gesture surface: the full player stacks status/overlays above player_gestures.
        val input = PlayerInput(
            seekStep = 10.0,
            controlsVisible = false,
            toggleControls = {},
            showControls = {},
            togglePause = { pauses++ },
            seekBy = {},
        )
        mainClock.autoAdvance = false
        setContent {
            PlayerTestTheme {
                Box(Modifier.size(400.dp, 225.dp).testTag("player_gestures").videoGestures(input))
            }
        }
        settle()

        onNodeWithTag("player_gestures").performMouseInput {
            moveTo(Offset(80f, 80f))
            press(MouseButton.Secondary)
            release(MouseButton.Secondary)
        }
        settle()
        assertEquals(1, pauses)
        assertTrue(moves.isEmpty())

        onNodeWithTag("player_gestures").performMouseInput {
            moveTo(Offset(100f, 100f))
            press(MouseButton.Primary)
            moveBy(Offset(40f, 15f))
            release(MouseButton.Primary)
        }
        settle()
        assertTrue("drag moves the window: $moves", moves.any { it.first != 0 || it.second != 0 })
        assertEquals(0, fullscreenToggles)

        onNodeWithTag("player_gestures").performMouseInput {
            doubleClick(Offset(120f, 90f))
        }
        settle()
        assertEquals(1, fullscreenToggles)
        assertEquals("right-click only paused once", 1, pauses)
    }

    @Test
    fun `phone Advanced mode off hides seek, screenshot and pip but keeps previous and next`() = runComposeUiTest {
        showPhonePlayer(advancedMode = false, showPrevNextButtons = true)
        onNodeWithTag("play_pause").assertExists()
        onNodeWithTag("skip_next").assertExists()
        onNodeWithTag("skip_previous").assertExists()
        onNodeWithTag("screenshot").assertDoesNotExist()
        onNodeWithTag("pip").assertDoesNotExist()
        onNodeWithContentDescription("Back 10 seconds").assertDoesNotExist()
        onNodeWithContentDescription("Forward 10 seconds").assertDoesNotExist()
    }

    @Test
    fun `phone Advanced mode on restores seek, screenshot and picture-in-picture`() = runComposeUiTest {
        showPhonePlayer(advancedMode = true, showPrevNextButtons = true)
        onNodeWithTag("skip_next").assertExists()
        onNodeWithTag("screenshot").assertExists()
        onNodeWithTag("pip").assertExists()
        onNodeWithContentDescription("Back 10 seconds").assertExists()
        onNodeWithContentDescription("Forward 10 seconds").assertExists()
    }

    @Test
    fun `tablet Advanced mode off hides seek and screenshot while previous and next stay on`() = runComposeUiTest {
        showPhonePlayer(advancedMode = false, showPrevNextButtons = true, kind = DeviceKind.TABLET, width = 1280, height = 800)
        onNodeWithTag("play_pause").assertExists()
        onNodeWithTag("skip_next").assertExists()
        onNodeWithTag("screenshot").assertDoesNotExist()
        onNodeWithContentDescription("Back 10 seconds").assertDoesNotExist()
        onNodeWithContentDescription("Forward 10 seconds").assertDoesNotExist()
    }

    @Test
    fun `phone previous and next can hide while Advanced mode stays off`() = runComposeUiTest {
        showPhonePlayer(advancedMode = false, showPrevNextButtons = false)
        onNodeWithTag("play_pause").assertExists()
        onNodeWithTag("skip_next").assertDoesNotExist()
        onNodeWithTag("skip_previous").assertDoesNotExist()
        onNodeWithContentDescription("Back 10 seconds").assertDoesNotExist()
    }

    @Test
    fun `phone landscape Advanced mode off hides seek and screenshot`() = runComposeUiTest {
        showPhonePlayer(advancedMode = false, showPrevNextButtons = true, width = 800, height = 360)
        onNodeWithTag("play_pause").assertExists()
        onNodeWithTag("skip_next").assertExists()
        onNodeWithTag("screenshot").assertDoesNotExist()
        onNodeWithContentDescription("Back 10 seconds").assertDoesNotExist()
        onNodeWithContentDescription("Forward 10 seconds").assertDoesNotExist()
    }

    @Test
    fun `tablet Advanced mode on restores seek and screenshot`() = runComposeUiTest {
        showPhonePlayer(advancedMode = true, showPrevNextButtons = true, kind = DeviceKind.TABLET, width = 1280, height = 800)
        onNodeWithTag("skip_next").assertExists()
        onNodeWithTag("screenshot").assertExists()
        onNodeWithContentDescription("Back 10 seconds").assertExists()
        onNodeWithContentDescription("Forward 10 seconds").assertExists()
    }

    private fun ComposeUiTest.showPhonePlayer(
        advancedMode: Boolean,
        showPrevNextButtons: Boolean,
        kind: DeviceKind = DeviceKind.PHONE,
        width: Int = 360,
        height: Int = 800,
    ) {
        val store = app.settingsStore
        runBlocking { app.scope.coroutineContext.job.cancelAndJoin() }
        val pictures = File(tmp.root, "pictures-${kind.name}-$advancedMode-$showPrevNextButtons").apply { mkdirs() }
        app = AppContainer(
            settingsStore = store,
            deviceName = "test",
            appVersion = "test",
            createPlayer = { player },
            createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
            cacheDir = tmp.root,
            screenshotStore = FolderScreenshotStore(File(tmp.root, "scratch-${kind.name}").apply { mkdirs() }, { pictures }),
            seekFrames = frames,
        ).also { it.deviceKind = kind }
        runBlocking {
            app.settingsStore.saveAdvancedMode(advancedMode)
            app.settingsStore.savePlayback(app.settingsStore.current().playback.copy(showPrevNextButtons = showPrevNextButtons))
        }
        player.state.value = PlaybackState(fileLoaded = true, duration = 600.0, paused = true)
        app.sync.setTestRoom(
            RoomState(
                status = ConnectionStatus.CONNECTED,
                room = "AnimeNight",
                username = "Alice",
                isReady = false,
                users = listOf(RoomUser(name = "Alice", room = "AnimeNight", isReady = false)),
                playlist = listOf("one.mkv", "two.mkv", "three.mkv"),
                playlistIndex = 1,
            ),
        )
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val nav = Navigator(mutableStateListOf(Screen.Home, Screen.Player))
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                PlayerTestTheme { Box(Modifier.size(width.dp, height.dp)) { MobilePlayerScreen(app, nav) } }
            }
        }
        settle()
    }

    /** Relay needs a cache directory; the default player fixture has none. */
    private fun withRelayCache() {
        val store = app.settingsStore
        runBlocking { app.scope.coroutineContext.job.cancelAndJoin() }
        app = AppContainer(
            settingsStore = store,
            deviceName = "test",
            appVersion = "test",
            createPlayer = { player },
            createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
            cacheDir = tmp.root,
            screenshotStore = FolderScreenshotStore(File(tmp.root, "scratch-desktop").apply { mkdirs() }, { File(tmp.root, "pictures-desktop").apply { mkdirs() } }),
            seekFrames = frames,
        ).also { it.deviceKind = DeviceKind.DESKTOP }
    }

    @Suppress("UNCHECKED_CAST")
    private fun showRelayFile() {
        val status = app.relay!!.javaClass.getDeclaredField("_status").apply { isAccessible = true }
            .get(app.relay) as MutableStateFlow<RelayStatus?>
        status.value = RelayStatus(
            fileName = "episode.mkv",
            seeders = emptyList(),
            downloading = false,
            haveBytes = 1,
            size = 1,
            bytesPerSecond = null,
            etaSeconds = null,
            waitingToPlay = false,
            complete = true,
            error = null,
        )
    }

    @Test
    fun `phone download button stays hidden until Advanced mode or its own switch turns it on`() = runComposeUiTest {
        showPhonePlayer(advancedMode = false, showPrevNextButtons = true)
        showRelayFile()
        settle()
        onNodeWithTag("relay_save").assertDoesNotExist()
        runBlocking { app.settingsStore.saveAdvancedMode(true) }
        settle()
        onNodeWithTag("relay_save").assertExists()
        runBlocking {
            app.settingsStore.savePlayback(app.settingsStore.current().playback.copy(showDownloadButton = false))
        }
        settle()
        onNodeWithTag("relay_save").assertDoesNotExist()
        onNodeWithTag("screenshot").assertExists()
        runBlocking {
            app.settingsStore.saveAdvancedMode(false)
            app.settingsStore.savePlayback(app.settingsStore.current().playback.copy(showDownloadButton = true))
        }
        settle()
        onNodeWithTag("relay_save").assertExists()
        onNodeWithTag("screenshot").assertDoesNotExist()
    }

    @Test
    fun `desktop player hides seek, skip, screenshot, Hide, and picture-in-picture until they are turned on`() = runComposeUiTest {
        runBlocking {
            val playback = app.settingsStore.current().playback
            app.settingsStore.savePlayback(
                playback.copy(
                    showSeekButtons = false,
                    showScreenshotButton = false,
                    showDownloadButton = false,
                    showHideControlsButton = false,
                    showPipButton = false,
                ),
            )
        }
        player.state.value = player.state.value.copy(paused = true)
        withRelayCache()
        showRelayFile()
        showPlayer()
        onNodeWithTag("play_pause").assertExists()
        onNodeWithTag("hide_controls").assertDoesNotExist()
        onNodeWithTag("pip").assertDoesNotExist()
        onNodeWithTag("screenshot").assertDoesNotExist()
        onNodeWithTag("relay_save").assertDoesNotExist()
        onNodeWithTag("skip_next").assertDoesNotExist()
        onNodeWithContentDescription("Back 10 seconds").assertDoesNotExist()
        onNodeWithContentDescription("Forward 10 seconds").assertDoesNotExist()
    }

    @Test
    fun `desktop download button follows Advanced mode and its own switch`() = runComposeUiTest {
        runBlocking { app.settingsStore.saveAdvancedMode(false) }
        player.state.value = player.state.value.copy(paused = true)
        withRelayCache()
        showRelayFile()
        showPlayer()
        onNodeWithTag("relay_save").assertDoesNotExist()
        runBlocking { app.settingsStore.saveAdvancedMode(true) }
        settle()
        onNodeWithTag("relay_save").assertExists()
        runBlocking {
            app.settingsStore.savePlayback(app.settingsStore.current().playback.copy(showDownloadButton = false))
        }
        settle()
        onNodeWithTag("relay_save").assertDoesNotExist()
        onNodeWithTag("screenshot").assertExists()
    }

    @Test
    fun `turning the desktop player buttons on shows them again`() = runComposeUiTest {
        player.state.value = player.state.value.copy(paused = true)
        showPlayer()
        onNodeWithTag("hide_controls").assertExists()
        onNodeWithTag("pip").assertExists()
        onNodeWithContentDescription("Back 10 seconds").assertExists()
        onNodeWithContentDescription("Forward 10 seconds").assertExists()
    }

    @Test
    fun `Syncplay style keeps Ready and Voice on the room window unless the player toggles are on`() = runComposeUiTest {
        runBlocking {
            app.settingsStore.saveClassicMode(true)
            val playback = app.settingsStore.current().playback
            app.settingsStore.savePlayback(playback.copy(showReadyOnPlayer = false, showVoiceOnPlayer = false))
            app.settingsStore.saveIconLabels(true)
        }
        app.sync.setTestRoom(
            RoomState(
                status = ConnectionStatus.CONNECTED,
                room = "AnimeNight",
                username = "Alice",
                isReady = false,
                users = listOf(RoomUser(name = "Alice", room = "AnimeNight", isReady = false)),
                yarmiplay = YarmiplayInfo(
                    session = true,
                    capabilities = YarmiplayCapabilities(voice = true),
                    voice = VoiceDescriptor(),
                ),
            ),
        )
        forceVoiceConnected()
        player.state.value = player.state.value.copy(paused = true)
        showPlayer()
        onNodeWithTag("player_ready").assertDoesNotExist()
        onNodeWithTag("player_voice_leave").assertDoesNotExist()
        onNodeWithTag("player_voice_join").assertDoesNotExist()

        runBlocking {
            val playback = app.settingsStore.current().playback
            app.settingsStore.savePlayback(playback.copy(showReadyOnPlayer = true, showVoiceOnPlayer = true))
        }
        settle()
        onNodeWithTag("player_ready").assertExists()
        onNodeWithText("Not ready").assertExists()
        onNodeWithTag("player_voice_leave").assertExists()
        onNodeWithText("Leave").assertExists()
    }

    /** Drive VoiceController's private UI flow so the Mic button is composed in player tests. */
    @Suppress("UNCHECKED_CAST")
    private fun forceVoiceConnected() {
        val field: Field = app.voice.javaClass.getDeclaredField("_ui").apply { isAccessible = true }
        val flow = field.get(app.voice) as MutableStateFlow<VoiceUiState>
        flow.value = VoiceUiState(
            available = true,
            enabledByClient = true,
            connection = VoiceConnection.CONNECTED,
            capture = VoiceCaptureKind.OPEN,
            talkLatched = false,
            selfMuted = true,
        )
    }
}

