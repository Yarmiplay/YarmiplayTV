package com.yarmiplaytv.tv

import android.net.Uri
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yarmiplaytv.MainActivity
import com.yarmiplaytv.TestSupport
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Issue #59: with HDMI passthrough on, every file froze on its first frame on every device, because the bundled
 * FFmpeg had no spdif muxer and mpv's passthrough decoder never produced anything. Here passthrough is asked for
 * on an AC-3 file and the clip has to play. The emulator can't take a bitstream, so mpv falls back to PCM at the
 * output, which it only gets to once the passthrough decoder works.
 */
@RunWith(AndroidJUnit4::class)
class PassthroughTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val container get() = TestSupport.container
    private lateinit var restoreRoom: () -> Unit
    private var clip: Uri? = null

    @Before
    fun setUp() {
        restoreRoom = TestSupport.isolateFromRoom()
        clip = TestSupport.insertClip("YarmiplayTV AC-3 Clip - ${System.currentTimeMillis() % 100000}.mp4", AC3_CLIP)
    }

    @After
    fun tearDown() {
        container.player.command("set", "audio-spdif", "")
        compose.runOnUiThread { container.playlist.stop() }
        clip?.let { TestSupport.delete(it) }
        restoreRoom()
    }

    @Test
    fun anAc3FilePlaysWithPassthroughOn() {
        val player = container.player
        player.command("set", "audio-spdif", "ac3")
        compose.runOnUiThread { container.playlist.playLocal(clip!!.toString(), inRoom = false) }
        compose.waitUntil(20_000) { player.state.value.fileLoaded }
        compose.runOnUiThread { player.setPaused(false) }
        // Within the stall watchdog's window, so the watchdog giving passthrough up doesn't count as playing.
        compose.waitUntil(8_000) { (player.propertyDouble("time-pos") ?: 0.0) > 3.0 }
        assertTrue("passthrough was still asked for", player.propertyString("audio-spdif") == "ac3")
    }

    private companion object {
        const val AC3_CLIP = "yarmiplaytv-ac3-clip.mkv"
    }
}
