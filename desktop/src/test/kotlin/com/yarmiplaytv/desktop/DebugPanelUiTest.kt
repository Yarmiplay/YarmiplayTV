package com.yarmiplaytv.desktop

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.yarmiplaytv.player.PlayerDebugInfo
import com.yarmiplaytv.ui.player.DebugPanel
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class DebugPanelUiTest {
    private val info = PlayerDebugInfo(
        facts = listOf(
            "Position" to "0.000 / 1420.512 s, audio-pts -, unchanged 14s",
            "State" to "pause=no core-idle=yes buffering=no seeking=no eof=no idle=no",
            "Audio out" to "audiotrack float 48000 Hz stereo",
            "Fallbacks" to "INT16_AUDIO",
            "Device" to "Hisense PX3-Pro (px3)",
        ),
        // More lines than fit: the oldest run off the top and the newest stays at the bottom.
        log = (1..120).map { "11-30 12:00:${"%02d".format(it % 60)}.000 I/mpv     ( 4242): [cplayer] line $it" } +
            "11-30 12:01:00.000 W/mpv     ( 4242): Playback stalled at 0.00s (audio=float/2ch via audiotrack, hwdec=mediacodec); falling back: INT16_AUDIO",
        logSource = "logcat, this app",
    )

    @Test
    fun theNewestLogLineAndTheFactsAreOnScreen() = runComposeUiTest {
        setContent { DebugPanel(info, "3.3.8", Modifier.size(960.dp, 300.dp)) }
        onNodeWithTag("debug_panel").assertIsDisplayed()
        onNodeWithText("falling back: INT16_AUDIO", substring = true).assertIsDisplayed()
        onNodeWithText("unchanged 14s", substring = true).assertIsDisplayed()
        // For looking at: build/reports/debug-panel.png.
        val image = onRoot().captureToImage().toAwtImage()
        ImageIO.write(image, "png", File("build/reports").apply { mkdirs() }.resolve("debug-panel.png"))
    }
}
