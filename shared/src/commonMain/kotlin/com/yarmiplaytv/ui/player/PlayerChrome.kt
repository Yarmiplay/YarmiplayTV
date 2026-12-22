package com.yarmiplaytv.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.ManagedRooms
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.OnVideo
import com.yarmiplaytv.ui.theme.onVideoLabel
import com.yarmiplaytv.voice.MicActivityRing
import kotlinx.coroutines.delay

/** A soft shadow so white text stays readable on the picture when it has no background. */
val OnVideoTextShadow = Shadow(Color.Black.copy(alpha = 0.9f), Offset(0f, 1f), blurRadius = 6f)

/** [pill] keeps the style; off, the text carries [OnVideoTextShadow] instead of a dark box. */
fun TextStyle.legibleOnVideo(pill: Boolean): TextStyle = if (pill) this else copy(shadow = OnVideoTextShadow)

/**
 * A clock drawn on the video. [pill] is the dark label background (off by default); without it the time is plain
 * text with a light shadow.
 */
@Composable
fun PlayerClockText(
    time: String,
    pill: Boolean,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    Text(
        time,
        color = OnVideo.Text,
        style = style.legibleOnVideo(pill),
        maxLines = 1,
        modifier = modifier.then(if (pill) Modifier.onVideoLabel() else Modifier),
    )
}

/**
 * Whether the room readout should be up. [enabled] is the Settings toggle (off by default). The first room state
 * is not shown; later changes to the connection, the room, the viewers, or the ready count show it for a few seconds.
 */
@Composable
fun rememberRoomStatusFlash(room: RoomState, enabled: Boolean): Boolean {
    val cue = room.roomStatusCue()
    val flash = remember { RoomStatusFlash() }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(cue, enabled) {
        if (!enabled) {
            visible = false
            return@LaunchedEffect
        }
        val now = System.currentTimeMillis()
        visible = flash.visible(cue, now)
        if (visible) {
            delay(flash.remaining(now).coerceAtLeast(1L))
            visible = false
        }
    }
    return visible && enabled
}

/**
 * The room readout, on screen only while [rememberRoomStatusFlash] says so. [pill] draws the dark container behind
 * it; off, the name and the count badges sit on the picture.
 */
@Composable
fun TransientRoomStatus(
    room: RoomState,
    enabled: Boolean,
    pill: Boolean,
    modifier: Modifier = Modifier,
    streaming: String? = null,
    micLive: Boolean = false,
    micLevel: Float = 0f,
) {
    val visible = rememberRoomStatusFlash(room, enabled)
    AnimatedVisibility(visible, modifier = modifier, enter = fadeIn(), exit = fadeOut()) {
        RoomStatusReadout(room, pill, streaming, micLive, micLevel)
    }
}

@Composable
fun RoomStatusReadout(
    room: RoomState,
    pill: Boolean,
    streaming: String? = null,
    micLive: Boolean = false,
    micLevel: Float = 0f,
    modifier: Modifier = Modifier,
) {
    val style = MaterialTheme.typography.labelMedium.legibleOnVideo(pill)
    Row(
        modifier
            .then(
                if (pill) {
                    Modifier.clip(RoundedCornerShape(50)).background(OnVideo.Background).padding(horizontal = 12.dp, vertical = 4.dp)
                } else {
                    Modifier
                },
            )
            .testTag(
                when {
                    !streaming.isNullOrBlank() && room.status == ConnectionStatus.CONNECTED -> "relay_streaming"
                    micLive && room.status == ConnectionStatus.CONNECTED -> "status_mic_live"
                    else -> "room_status"
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (room.status) {
            ConnectionStatus.CONNECTED -> {
                val ready = room.users.count { it.isReady == true }
                NameBit(AppColors.Ready, ManagedRooms.label(room.room), style)
                CountBit(Icons.Filled.Groups, "${room.users.size} watching", style)
                CountBit(Icons.Filled.Check, "$ready ready", style)
                streaming?.takeIf { it.isNotBlank() }?.let { CountBit(null, it, style) }
            }
            ConnectionStatus.CONNECTING, ConnectionStatus.RECONNECTING -> NameBit(AppColors.NotReady, "Connecting…", style)
            ConnectionStatus.DISCONNECTED -> NameBit(OnVideo.Text.copy(alpha = 0.6f), "Not in a room", style)
        }
        if (micLive && room.status == ConnectionStatus.CONNECTED) {
            MicActivityRing(
                level = micLevel,
                active = true,
                color = AppColors.Ready,
                modifier = Modifier.padding(start = 2.dp),
                size = 18.dp,
                stroke = 1.5.dp,
            )
        }
    }
}

@Composable
private fun NameBit(dot: Color, text: String, style: TextStyle) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Text(text, color = OnVideo.Text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A small badge. The icon and the words sit together, with space between badges instead of a dot or a dash. */
@Composable
private fun CountBit(icon: ImageVector?, text: String, style: TextStyle) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = OnVideo.Text, modifier = Modifier.size(14.dp))
        }
        Text(text, color = OnVideo.Text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
