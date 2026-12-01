package com.yarmiplaytv.tv

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yarmiplaytv.MainActivity
import com.yarmiplaytv.TestSupport
import com.yarmiplaytv.ui.nav.Screen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Debug mode, for bug reports from devices nobody here has (issue #59): the panel over the video shows this app's
 * logcat with mpv's lines in it, and the report lands in Download/YarmiplayTV.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class DebugModeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val container get() = TestSupport.container
    private lateinit var restoreRoom: () -> Unit
    private var clip: Uri? = null
    private val clipName = "YarmiplayTV Debug Clip - ${System.currentTimeMillis() % 100000}.mp4"

    @Before
    fun setUp() {
        restoreRoom = TestSupport.isolateFromRoom()
        clip = TestSupport.insertClip(clipName)
    }

    @After
    fun tearDown() {
        runBlocking { container.settingsStore.savePlayback(container.settings.value.playback.copy(debugMode = false)) }
        compose.runOnUiThread {
            container.playlist.stop()
            TestSupport.app.screens.apply {
                clear()
                add(Screen.Home)
            }
        }
        clip?.let { TestSupport.app.contentResolver.delete(it, null, null) }
        restoreRoom()
    }

    /**
     * The stall watchdog's audio stages (PlaybackFallback.INT16_AUDIO and OPENSL_AUDIO) change these options and
     * reload the audio output; this checks that mpv takes both on a playing file. The emulator never stalls, so the
     * watchdog itself doesn't get there here.
     */
    @Test
    fun sixteenBitPcmAndOpenSlEsTakeEffectOnAPlayingFile() {
        val player = container.player
        compose.runOnUiThread { container.playlist.playLocal(clip!!.toString(), inRoom = false) }
        compose.waitUntil(20_000) { player.state.value.fileLoaded && player.propertyString("current-ao") == "audiotrack" }
        assertTrue(player.propertyString("audio-out-params/format").orEmpty().startsWith("float"))
        try {
            player.command("set", "audiotrack-pcm-float", "no")
            player.command("ao-reload")
            compose.waitUntil(10_000) { player.propertyString("audio-out-params/format") == "s16" }
            player.command("set", "ao", "opensles")
            player.command("ao-reload")
            compose.waitUntil(10_000) { player.propertyString("current-ao") == "opensles" }
        } finally {
            player.command("set", "audiotrack-pcm-float", "yes")
            player.command("set", "ao", "audiotrack,opensles")
            player.command("ao-reload")
        }
    }

    @Test
    fun thePanelShowsTheAppsLogcatAndTheReportIsSaved() {
        runBlocking { container.settingsStore.savePlayback(container.settings.value.playback.copy(debugMode = true)) }
        compose.waitUntil(10_000) { container.player.debugInfo.value != null }
        compose.runOnUiThread { container.playlist.playLocal(clip!!.toString(), inRoom = false) }
        compose.waitUntil(20_000) { container.player.state.value.fileLoaded }
        compose.waitUntilExactlyOneExists(hasTestTag("debug_panel"), 10_000)
        compose.waitUntil(15_000) {
            val info = container.player.debugInfo.value ?: return@waitUntil false
            info.logSource == "logcat, this app" && info.log.any { "[cplayer" in it } &&
                info.facts.any { (label, value) -> label == "Audio out" && !value.startsWith("-") }
        }
        // Hold the picture, so the panel describes a loaded file rather than one that has already ended.
        compose.runOnUiThread { container.player.setPaused(true) }
        Thread.sleep(2_500)
        // The panel follows the player: it shows the surface the video is drawn on, which only exists once playing.
        // Its size is the emulator's screen (1920x1080 on a TV, something else on CI's phone), so any size will do.
        val surfaceSize = Regex("surface=\\d+x\\d+")
        compose.waitUntilAtLeastOneExists(
            SemanticsMatcher("shows the video surface's size") { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { surfaceSize.containsMatchIn(it.text) }
            },
            5_000,
        )
        val shown = container.player.debugInfo.value
        File(TestSupport.app.getExternalFilesDir(null), "debug-mode-tv.txt").writeText(
            (shown?.facts.orEmpty().map { "${it.first}: ${it.second}" } + "--- log ${shown?.log?.size}" + shown?.log.orEmpty())
                .joinToString("\n"),
        )
        val screenshot: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val out = File(TestSupport.app.getExternalFilesDir(null), "debug-mode-tv.png")
        out.outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }

        val saved = runBlocking { container.saveDebugReport() }
        assertTrue(saved, saved.startsWith("Saved to Download/YarmiplayTV/yarmiplaytv-debug-"))
        val name = saved.substringAfterLast('/')
        val report = TestSupport.app.contentResolver.query(
            android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(android.provider.MediaStore.Downloads._ID),
            "${android.provider.MediaStore.Downloads.DISPLAY_NAME} = ?",
            arrayOf(name),
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val uri = android.content.ContentUris.withAppendedId(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cursor.getLong(0))
            TestSupport.app.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
                .also { TestSupport.app.contentResolver.delete(uri, null, null) }
        }
        assertNotNull("report $name not found in Downloads", report)
        assertTrue(report!!.startsWith("YarmiplayTV "))
        assertTrue("== Player and device ==" in report)
        assertTrue("Surround setting: " in report)
        assertTrue("[cplayer" in report)
        assertTrue("property read errors stay out of the log", "mpv_get_property(" !in report)
    }
}
