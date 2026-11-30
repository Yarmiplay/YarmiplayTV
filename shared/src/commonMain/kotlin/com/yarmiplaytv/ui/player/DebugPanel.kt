package com.yarmiplaytv.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yarmiplaytv.player.Player
import com.yarmiplaytv.player.PlayerDebugInfo

/**
 * Debug mode's panel over the video: the player's and the device's facts on one side and the newest log lines on
 * the other (newest at the bottom), so what `adb logcat` would show can be read, or photographed, on the screen.
 * It takes no focus and no touches. Nothing is drawn while debug mode is off.
 */
@Composable
fun DebugPanel(player: Player, appVersion: String, modifier: Modifier = Modifier) {
    val info by player.debugInfo.collectAsState()
    DebugPanel(info ?: return, appVersion, modifier)
}

@Composable
fun DebugPanel(info: PlayerDebugInfo, appVersion: String, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.78f))
            .padding(8.dp)
            .testTag("debug_panel"),
    ) {
        val narrow = maxWidth < 600.dp
        Column(Modifier.fillMaxSize()) {
            Text(
                "DEBUG MODE · YarmiplayTV $appVersion · log: ${info.logSource} · save it in Settings > Playback > Save debug report",
                color = Accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            if (narrow) {
                Facts(info, Modifier.fillMaxWidth().weight(0.45f))
                Log(info, Modifier.fillMaxWidth().weight(0.55f))
            } else {
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Facts(info, Modifier.weight(0.42f).fillMaxHeight())
                    Log(info, Modifier.weight(0.58f).fillMaxHeight())
                }
            }
        }
    }
}

@Composable
private fun Facts(info: PlayerDebugInfo, modifier: Modifier) {
    Box(modifier.clipToBounds()) {
        Column {
            info.facts.forEach { (label, value) ->
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = Accent)) { append("$label: ") }
                        append(value)
                    },
                    color = Color.White,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Composable
private fun Log(info: PlayerDebugInfo, modifier: Modifier) {
    // The newest line sits at the bottom; older ones run off the top.
    Box(modifier.clipToBounds()) {
        Column(Modifier.align(Alignment.BottomStart).wrapContentHeight(Alignment.Bottom, unbounded = true)) {
            info.log.forEach { line ->
                Text(
                    line,
                    color = lineColor(line),
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Errors red and warnings amber, as logcat's `-v time` (`E/tag`) and mpv's own lines mark them. */
internal fun lineColor(line: String): Color = when {
    " E/" in line || " F/" in line -> Color(0xFFFF8A80)
    " W/" in line -> Color(0xFFFFD180)
    else -> Color(0xFFE0E0E0)
}

private val Accent = Color(0xFF80D8FF)
