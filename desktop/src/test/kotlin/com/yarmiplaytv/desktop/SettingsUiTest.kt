package com.yarmiplaytv.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sun.net.httpserver.HttpServer
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.data.WindowsRenderer
import com.yarmiplaytv.data.WindowsRendererRuntime
import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.voice.NullVoiceEngine
import com.yarmiplaytv.voice.VoiceEngine
import com.yarmiplaytv.device.FileDeviceKeyStore
import com.yarmiplaytv.local.FileLocalLibrary
import com.yarmiplaytv.ui.mobile.DesktopBack
import com.yarmiplaytv.ui.mobile.MobileSettingsScreen
import com.yarmiplaytv.ui.mobile.MobileTheme
import com.yarmiplaytv.ui.mobile.appPalette
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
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
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.imageio.ImageIO

/** Settings on desktop: categories beside the settings on wide windows, and text boxes that keep the caret. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class SettingsUiTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var main: ExecutorCoroutineDispatcher
    private lateinit var storeScope: CoroutineScope
    private lateinit var app: AppContainer
    private val opened = mutableListOf<AppContainer>()
    private lateinit var site: HttpServer
    /** The version the fake download page offers. */
    @Volatile private var offered = "1.0"

    @Before
    fun setUp() {
        main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
        Dispatchers.setMain(main)
        storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        // The fake download page signs its version.json as the release does, with a key of its own.
        val siteKey = java.security.KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        fun manifest() = """{"page": "./", "platforms": {"windows": {"version": "$offered", "file": "YarmiplayTV.msi", "sha256": "00"}}}"""
            .toByteArray()
        site = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/version.json") { exchange ->
                val body = if (exchange.requestURI.path.endsWith(".sig")) {
                    java.util.Base64.getEncoder().encode(
                        java.security.Signature.getInstance("SHA256withECDSA").run {
                            initSign(siteKey.private)
                            update(manifest())
                            sign()
                        },
                    )
                } else {
                    manifest()
                }
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }
        System.setProperty("yarmiplaytv.updateManifest", "http://127.0.0.1:${site.address.port}/version.json")
        System.setProperty("yarmiplaytv.updatePublicKey", java.util.Base64.getEncoder().encodeToString(siteKey.public.encoded))
        app = container()
        app.updates.platform = "windows"
    }

    @After
    fun tearDown() {
        System.clearProperty("yarmiplaytv.updateManifest")
        System.clearProperty("yarmiplaytv.updatePublicKey")
        if (::site.isInitialized) site.stop(0)
        releaseDesktopTestMain(
            main = if (::main.isInitialized) main else null,
            scopes = buildList {
                if (::app.isInitialized) {
                    add(app.scope)
                    opened.forEach { if (it !== app) add(it.scope) }
                }
                if (::storeScope.isInitialized) add(storeScope)
            },
        )
    }

    private fun container(dir: File = tmp.root, voiceEngine: VoiceEngine = NullVoiceEngine()) = AppContainer(
        settingsStore = desktopSettingsStore(dir, storeScope),
        deviceName = "desk",
        appVersion = "1.0",
        createPlayer = { IdlePlayer() },
        createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
        deviceKeys = FileDeviceKeyStore(File(dir, "keys").apply { mkdirs() }),
        voiceEngine = voiceEngine,
        malClientId = "test",
        anilistClientId = "test",
    ).also { opened += it }

    private fun ComposeUiTest.show(width: Int, height: Int) {
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val nav = Navigator(mutableStateListOf(Screen.Settings))
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MobileTheme(appPalette(app)) { Box(Modifier.size(width.dp, height.dp)) { MobileSettingsScreen(app, nav) } }
            }
        }
        waitForIdle()
    }

    @Test
    fun `voice settings start and stop a mic test`() = runComposeUiTest {
        // The shared settings screen talks to VoiceEngine. A flag engine avoids opening a real device.
        app = container(tmp.newFolder("mic-settings"), FlagMicEngine())
        show(1280, 800)
        onNodeWithTag("settings_category_voice").performClick()
        onNodeWithTag("voice_mic_test").performScrollTo().assertIsDisplayed().assertTextContains("Start")
        onNodeWithTag("voice_mic_test").performClick()
        waitUntil(timeoutMillis = 5_000) { app.voice.micTestActive.value }
        onNodeWithTag("voice_mic_test").assertTextContains("Stop")
        onNodeWithTag("voice_mic_test_level", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithTag("voice_mic_test").performClick()
        waitUntil(timeoutMillis = 5_000) { !app.voice.micTestActive.value }
    }

    @Test
    fun `instant playlist toggles default off and save on their own`() = runComposeUiTest {
        show(1280, 900)
        onNodeWithTag("settings_category_syncing").performClick()
        onNodeWithTag("toggle_instant_add").performScrollTo().assertIsDisplayed()
        onNodeWithText("Instantly add to playlist").assertIsDisplayed()
        onNodeWithTag("toggle_instant_play").performScrollTo().assertIsDisplayed()
        onNodeWithText("Instantly start playing after adding to playlist").assertIsDisplayed()
        assertFalse(app.settings.value.instantAddToPlaylist)
        assertFalse(app.settings.value.instantPlayAfterAdd)

        onNodeWithTag("toggle_instant_add").performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.instantAddToPlaylist }
        assertFalse(app.settings.value.instantPlayAfterAdd)

        onNodeWithTag("toggle_instant_play").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.instantPlayAfterAdd }
        assertTrue(app.settings.value.instantAddToPlaylist)
        val saved = runBlocking { app.settingsStore.current() }
        assertTrue(saved.instantAddToPlaylist)
        assertTrue(saved.instantPlayAfterAdd)
    }

    @Test
    fun `wide windows list the categories beside the chosen one's settings`() = runComposeUiTest {
        show(1280, 800)
        onNodeWithTag("settings_two_panes").assertIsDisplayed()
        onNodeWithTag("toggle_report_playback").assertIsDisplayed()
        onNodeWithTag("toggle_show_chat").assertDoesNotExist()
        screenshot("settings_wide")

        onNodeWithTag("settings_category_syncing").performClick()
        onNodeWithTag("toggle_show_chat").assertIsDisplayed()
        onNodeWithTag("toggle_report_playback").assertDoesNotExist()

        // MyAnimeList and AniList share one Anime lists category.
        onNodeWithTag("settings_category_mal").assertDoesNotExist()
        onNodeWithTag("settings_category_anilist").assertDoesNotExist()
        onNodeWithTag("settings_category_anime").performClick()
        onNodeWithTag("settings_mal_sign_in").assertIsDisplayed()
        onNodeWithTag("settings_anilist_sign_in").assertIsDisplayed()
        screenshot("settings_anime")

        onNodeWithTag("settings_category_about").performClick()
        onNodeWithTag("about_manual").assertIsDisplayed()
        screenshot("settings_about")
    }

    @Test
    fun `phones list the categories, each opening its own page, and Back returns to the list`() = runComposeUiTest {
        show(420, 900)
        onNodeWithTag("settings_two_panes").assertDoesNotExist()
        onNodeWithTag("toggle_show_chat").assertDoesNotExist()
        screenshot("settings_phone")
        onNodeWithTag("settings_category_syncing").performClick()
        onNodeWithTag("toggle_show_chat").performScrollTo().assertIsDisplayed()
        onNodeWithTag("settings_category_media").assertDoesNotExist()
        screenshot("settings_phone_syncing")
        runOnUiThread { assertTrue(DesktopBack.dispatch()) }
        waitForIdle()
        onNodeWithTag("settings_category_updates").performClick()
        onNodeWithTag("check_updates").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `listening for openings has its own switch, and the mobile data one only while it's on`() = runComposeUiTest {
        show(1280, 800)
        onNodeWithTag("settings_category_playback").performClick()
        onNodeWithTag("toggle_detect_skips").performScrollTo().assertIsDisplayed()
        onNodeWithTag("toggle_detect_any_network").performScrollTo().assertIsDisplayed()
        onNodeWithTag("toggle_detect_skips").performClick()
        waitUntil(timeoutMillis = 5_000) { !app.settings.value.playback.detectSkips }
        waitForIdle()
        onNodeWithTag("toggle_detect_any_network").assertDoesNotExist()
        // Saved, as a later start reads it.
        assertEquals(false, runBlocking { app.settingsStore.current() }.playback.detectSkips)
    }

    @Test
    fun `Appearance picks the theme, and the settings take its colours at once`() = runComposeUiTest {
        show(1280, 800)
        onNodeWithTag("settings_category_appearance").performClick()
        onNodeWithTag("settings_themes").assertIsDisplayed().assertTextContains("Lilac", substring = true)
        screenshot("settings_appearance_lilac")
        onNodeWithTag("theme_dark").assertDoesNotExist()
        onNodeWithTag("settings_themes").performClick()
        screenshot("settings_appearance_lilac_picker")
        onNodeWithTag("theme_dark").assertIsDisplayed()
        onNodeWithTag("theme_light").performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "light" }
        waitForIdle()
        screenshot("settings_appearance_light")
        onNodeWithTag("theme_lilac").performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "lilac" }
        waitForIdle()
        screenshot("settings_appearance_lilac")
        assertEquals("lilac", runBlocking { app.settingsStore.current() }.theme)
        onNodeWithTag("theme_noire").assertDoesNotExist()
        onNodeWithTag("theme_monochrome").performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "monochrome" }
        waitForIdle()
        screenshot("settings_appearance_monochrome")
        assertEquals("monochrome", runBlocking { app.settingsStore.current() }.theme)
        onNodeWithTag("settings_themes_back").performClick()
        onNodeWithTag("settings_themes").assertIsDisplayed().assertTextContains("Monochrome", substring = true)
        onNodeWithTag("theme_dark").assertDoesNotExist()
    }

    @Test
    fun `desktop player control toggles start off and save when turned on`() = runComposeUiTest {
        app.deviceKind = com.yarmiplaytv.DeviceKind.DESKTOP
        show(1280, 900)
        onNodeWithTag("settings_category_appearance").performClick()
        onNodeWithTag("toggle_icon_labels").performScrollTo().assertIsDisplayed()
        assertEquals(false, app.settings.value.iconLabels)
        onNodeWithTag("toggle_icon_labels").performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.iconLabels }
        assertEquals(true, runBlocking { app.settingsStore.current() }.iconLabels)

        onNodeWithTag("toggle_seek_buttons").performScrollTo().assertIsDisplayed()
        assertEquals(false, app.settings.value.playback.showSeekButtons)
        onNodeWithTag("toggle_seek_buttons").performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.playback.showSeekButtons }
        onNodeWithTag("toggle_screenshot_button").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.playback.showScreenshotButton }
        onNodeWithTag("toggle_download_button").performScrollTo().assertIsDisplayed()
        assertEquals(false, app.settings.value.playback.showDownloadButton)
        onNodeWithTag("toggle_download_button").performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.playback.showDownloadButton }
        onNodeWithTag("toggle_hide_controls_button").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.playback.showHideControlsButton }
        onNodeWithTag("toggle_pip_button").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.playback.showPipButton }
        onNodeWithTag("toggle_prev_next").performScrollTo().assertIsDisplayed()
        assertEquals(false, app.settings.value.playback.showPrevNextButtons)
        onNodeWithTag("toggle_prev_next").performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.playback.showPrevNextButtons }
        val saved = runBlocking { app.settingsStore.current() }.playback
        assertEquals(true, saved.showSeekButtons)
        assertEquals(true, saved.showScreenshotButton)
        assertEquals(true, saved.showDownloadButton)
        assertEquals(true, saved.showHideControlsButton)
        assertEquals(true, saved.showPipButton)
        assertEquals(true, saved.showPrevNextButtons)
        onNodeWithTag("settings_category_playback").performClick()
        onNodeWithTag("toggle_seek_buttons").assertDoesNotExist()
        onNodeWithTag("toggle_advanced_mode").assertDoesNotExist()
    }

    @Test
    fun `Advanced mode turns its extras on and off together and individual extras stay independent`() = runComposeUiTest {
        app.deviceKind = com.yarmiplaytv.DeviceKind.DESKTOP
        show(1280, 900)
        onNodeWithTag("settings_category_appearance").performClick()
        onNodeWithTag("toggle_advanced_mode").performScrollTo().assertIsDisplayed()
        assertEquals(false, app.settings.value.playback.showSeekButtons)
        assertEquals(false, app.settings.value.playback.showDownloadButton)
        assertEquals(false, app.settings.value.iconLabels)
        onNodeWithTag("toggle_advanced_mode").performClick()
        waitUntil(timeoutMillis = 5_000) {
            app.settings.value.playback.showSeekButtons &&
                app.settings.value.playback.showScreenshotButton &&
                app.settings.value.playback.showDownloadButton &&
                app.settings.value.playback.showPipButton &&
                app.settings.value.iconLabels
        }
        assertEquals(false, app.settings.value.playback.showPrevNextButtons)
        onNodeWithTag("toggle_download_button").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { !app.settings.value.playback.showDownloadButton }
        assertEquals(true, app.settings.value.playback.showSeekButtons)
        onNodeWithTag("toggle_screenshot_button").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { !app.settings.value.playback.showScreenshotButton }
        assertEquals(true, app.settings.value.playback.showSeekButtons)
        onNodeWithTag("toggle_advanced_mode").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) {
            app.settings.value.playback.showScreenshotButton && app.settings.value.playback.showDownloadButton
        }
        onNodeWithTag("toggle_advanced_mode").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) {
            !app.settings.value.playback.showSeekButtons &&
                !app.settings.value.playback.showScreenshotButton &&
                !app.settings.value.playback.showDownloadButton &&
                !app.settings.value.playback.showPipButton &&
                !app.settings.value.iconLabels
        }
        onNodeWithTag("toggle_seek_buttons").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.playback.showSeekButtons }
        onNodeWithTag("toggle_download_button").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.playback.showDownloadButton }
        assertEquals(false, app.settings.value.playback.showScreenshotButton)
        val saved = runBlocking { app.settingsStore.current() }
        assertEquals(true, saved.playback.showSeekButtons)
        assertEquals(false, saved.playback.showScreenshotButton)
        assertEquals(true, saved.playback.showDownloadButton)
        assertEquals(false, saved.iconLabels)
    }

    @Test
    fun `Show Player tab starts on for desktop and can be turned off`() = runComposeUiTest {
        show(1280, 800)
        onNodeWithTag("settings_category_appearance").performClick()
        onNodeWithTag("toggle_show_player_tab").performScrollTo().assertIsDisplayed()
        assertEquals(true, app.settings.value.showPlayerTab)
        onNodeWithTag("toggle_show_player_tab").performClick()
        waitUntil(timeoutMillis = 5_000) { !app.settings.value.showPlayerTab }
        assertEquals(false, runBlocking { app.settingsStore.current() }.showPlayerTab)
    }

    @Test
    fun `Merge Room sidebar stays off until it is turned on`() = runComposeUiTest {
        app.deviceKind = com.yarmiplaytv.DeviceKind.DESKTOP
        show(1280, 800)
        onNodeWithTag("settings_category_appearance").performClick()
        onNodeWithTag("toggle_merge_room_sidebar").performScrollTo().assertIsDisplayed()
        assertEquals(false, app.settings.value.mergeRoomSidebar)
        onNodeWithTag("toggle_merge_room_sidebar").performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.mergeRoomSidebar }
        assertEquals(true, runBlocking { app.settingsStore.current() }.mergeRoomSidebar)
    }

    @Test
    fun `Classic is a desktop theme and switching back restores Dark`() = runComposeUiTest {
        app.deviceKind = com.yarmiplaytv.DeviceKind.DESKTOP
        show(1280, 900)
        onNodeWithTag("settings_category_appearance").performClick()
        onNodeWithTag("settings_themes").performClick()
        onNodeWithTag("theme_classic").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "classic" }
        assertEquals("classic", runBlocking { app.settingsStore.current() }.theme)
        onNodeWithText("Classic (Syncplay-style)").assertIsDisplayed()
        onNodeWithTag("theme_classic-dark").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "classic-dark" }
        assertEquals("classic-dark", runBlocking { app.settingsStore.current() }.theme)
        onNodeWithText("Classic Dark (Syncplay-style)").assertIsDisplayed()
        assertTrue(com.yarmiplaytv.ui.theme.AppTheme.choices(desktop = false).none { it.desktopOnly })
        assertTrue(com.yarmiplaytv.ui.theme.AppTheme.choices(desktop = true).any { it.key == "classic-dark" })
        onNodeWithTag("theme_dark").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { app.settings.value.theme == "dark" }
        onNodeWithText("Classic (Syncplay-style)").assertIsDisplayed()
    }

    @Test
    fun `typing a device name keeps the caret after each letter and saves it once typing stops`() = runComposeUiTest {
        show(1280, 800)
        onNodeWithTag("settings_category_syncing").performClick()
        val field = onNodeWithTag("device_name")
        field.performTextInput("A")
        field.performTextInput("b")
        field.performTextInput("c")
        field.assertTextContains("Abc")
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(3)))
        waitUntil(timeoutMillis = 5_000) { app.settings.value.deviceName == "Abc" }
        // A save landing after more typing doesn't put the old text back.
        field.performTextInput("d")
        mainClock.advanceTimeBy(100)
        field.assertTextContains("Abcd")
        waitUntil(timeoutMillis = 5_000) { app.settings.value.deviceName == "Abcd" }
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(4)))
    }

    @Test
    fun `check for updates says when it's up to date and shows a newer version to install`() = runComposeUiTest {
        show(1280, 800)
        onNodeWithTag("settings_category_updates").performClick()
        onNodeWithTag("check_updates").performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag("update_check_result") and hasText("You're up to date.")).fetchSemanticsNodes().isNotEmpty() }

        offered = "99.0"
        onNodeWithTag("check_updates").performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText("Comfyplay 99.0 is available")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("99.0", app.updates.state.value?.update?.version)
        onNodeWithTag("update_state").assertIsDisplayed()
        screenshot("settings_updates")
    }

    @Test
    fun `windows renderer is a dropdown and restart is offered when the running renderer differs`() = runComposeUiTest {
        val openGl = WindowsRendererRuntime.usingOpenGl
        val supported = WindowsRendererRuntime.openGlSupported
        System.setProperty("yarmiplaytv.windowsRendererSetting", "true")
        WindowsRendererRuntime.usingOpenGl = false
        var restarted = false
        app.relaunchApp = { restarted = true; false }
        try {
            show(1280, 900)
            onNodeWithTag("settings_category_playback").performClick()
            onNodeWithTag("renderer").performScrollTo().assertIsDisplayed().assertTextContains("OpenGL", substring = true)
            onNodeWithTag("renderer_restart_note").assertTextContains("Restart Comfyplay", substring = true)
            onNodeWithTag("renderer_restart").performScrollTo().performClick()
            waitUntil(timeoutMillis = 5_000) { restarted }
            onNodeWithTag("renderer_restart_failed").assertIsDisplayed()

            onNodeWithTag("renderer").performScrollTo().performClick()
            onNodeWithTag("renderer_direct3d").performClick()
            waitUntil(timeoutMillis = 5_000) { app.settings.value.windowsRenderer == WindowsRenderer.DIRECT3D }
            onNodeWithTag("renderer_restart_note").assertDoesNotExist()
            onNodeWithTag("renderer_active").assertTextContains("Direct3D", substring = true)
            onNodeWithTag("renderer").assertTextContains("Direct3D", substring = true)

            onNodeWithTag("renderer").performScrollTo().performClick()
            onNodeWithTag("renderer_opengl").performClick()
            waitUntil(timeoutMillis = 5_000) { app.settings.value.windowsRenderer == WindowsRenderer.OPENGL }
            onNodeWithTag("renderer_restart_note").assertTextContains("Restart Comfyplay", substring = true)
        } finally {
            System.clearProperty("yarmiplaytv.windowsRendererSetting")
            WindowsRendererRuntime.usingOpenGl = openGl
            WindowsRendererRuntime.openGlSupported = supported
            app.relaunchApp = null
        }
    }

    private fun ComposeUiTest.screenshot(name: String) {
        val dir = System.getProperty("yarmiplaytv.screenshotDir") ?: return
        val file = File(dir, "${System.getProperty("os.name").substringBefore(' ').lowercase()}/$name.png")
        file.parentFile.mkdirs()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }
}

/** Records mic-test on/off without opening a capture device. */
private class FlagMicEngine : VoiceEngine by NullVoiceEngine() {
    private val active = AtomicBoolean(false)
    override fun setMicTest(active: Boolean) { this.active.set(active) }
    override fun isMicTestActive(): Boolean = active.get()
    override fun micTestLevel(): Float = if (active.get()) 0.42f else 0f
}
