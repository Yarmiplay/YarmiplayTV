package com.yarmiplaytv.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.yarmiplaytv.player.Player
import com.yarmiplaytv.player.PlaybackState
import com.yarmiplaytv.player.SpectrumMotion
import com.yarmiplaytv.ui.theme.AppColors
import kotlinx.coroutines.isActive

/**
 * What an audio-only file shows instead of a black frame.
 *
 * When the player is drawing a spectrum from the audio ([PlaybackState.audioVisualizer]), this is only the
 * title, artist and cover, so the picture underneath stays visible. Otherwise it draws an idle spectrum that
 * holds still while playback is paused. A video file never gets here.
 */
@Composable
fun BoxScope.AudioStage(
    player: Player,
    state: PlaybackState,
    fileName: String,
    title: String,
    subtitle: String?,
    compact: Boolean,
    artworkUrl: String? = null,
    forceAudio: Boolean = false,
) {
    // A known audio item covers the video surface immediately, before tracks (or a blank video track) arrive.
    val show = forceAudio || (state.fileLoaded && !playbackShowsVideo(state, fileName, forceAudio))
    if (!show) return
    val accent = AppColors.Accent
    val cover by player.coverArt.collectAsStateWithLifecycle()
    val heading = state.mediaTitle ?: title
    val byline = state.mediaArtist ?: subtitle
    LaunchedEffect(accent, state.audioOnly) {
        if (state.audioOnly) player.setAudioVisualizerColor(accent.toArgb() and 0xFFFFFF)
    }
    if (state.audioVisualizer) {
        Row(
            Modifier
                .align(Alignment.BottomStart)
                .padding(if (compact) 16.dp else 28.dp)
                .widthIn(max = if (compact) 360.dp else 560.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color.Black.copy(alpha = 0.46f))
                .padding(12.dp)
                .testTag("audio_stage"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            CoverArt(cover, artworkUrl, if (compact) 56.dp else 84.dp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(heading, color = Color.White, style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!byline.isNullOrBlank()) {
                    Text(byline, color = Color.White.copy(alpha = 0.72f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        return
    }
    val motion = remember(state.url) { IdleSpectrum() }
    // Read only inside Canvas, so a new frame redraws the bars and does not recompose the title and cover.
    val clock = remember(state.url) { androidx.compose.runtime.mutableLongStateOf(0L) }
    LaunchedEffect(state.paused, state.buffering, state.url) {
        if (state.paused || state.buffering) return@LaunchedEffect
        var last = 0L
        while (isActive) {
            androidx.compose.runtime.withFrameNanos { now ->
                val dt = if (last == 0L) 0.016f else ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                motion.phase += dt
                // In place: the same levels as approach(levels, idle(phase), dt), without two new arrays a frame.
                SpectrumMotion.idleInto(motion.phase, motion.target)
                SpectrumMotion.approachInto(motion.levels, motion.target, dt, motion.levels)
                clock.longValue = now
            }
        }
    }
    // The same for every bar, so worked out once rather than per bar per frame.
    val barColors = remember(accent) { listOf(accent.copy(alpha = 0.95f), accent.copy(alpha = 0.18f)) }
    val reflection = remember(accent) { accent.copy(alpha = 0.10f) }
    Box(Modifier.fillMaxSize().testTag("audio_stage")) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    listOf(accent.copy(alpha = 0.28f), Color(0xFF07090D), Color.Black),
                    radius = 900f,
                ),
            ),
        )
        Canvas(Modifier.fillMaxSize()) {
            // Reading [clock] here redraws this canvas only. A paused playback holds the last value.
            if (clock.longValue < 0L) return@Canvas
            val n = motion.levels.size
            val gap = size.width * 0.008f
            val barW = (size.width - gap * (n + 1)) / n
            val base = size.height * 0.90f
            val maxH = size.height * (if (compact) 0.28f else 0.34f)
            val corner = CornerRadius(barW / 2f, barW / 2f)
            for (i in 0 until n) {
                val h = (maxH * motion.levels[i]).coerceAtLeast(4f)
                val x = gap + i * (barW + gap)
                drawRoundRect(
                    // Spans this bar's own height, so it is the one thing made per bar.
                    brush = Brush.verticalGradient(barColors, startY = base - h, endY = base),
                    topLeft = Offset(x, base - h),
                    size = Size(barW, h),
                    cornerRadius = corner,
                )
                drawRoundRect(
                    color = reflection,
                    topLeft = Offset(x, base + 6f),
                    size = Size(barW, h * 0.28f),
                    cornerRadius = corner,
                )
            }
        }
        Column(
            Modifier.align(Alignment.Center).padding(horizontal = 32.dp).padding(bottom = if (compact) 24.dp else 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp),
        ) {
            CoverArt(cover, artworkUrl, if (compact) 96.dp else 148.dp)
            Text(
                heading,
                color = Color.White,
                style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!byline.isNullOrBlank()) {
                Text(
                    byline,
                    color = Color.White.copy(alpha = 0.72f),
                    style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CoverArt(bytes: ByteArray?, url: String?, edge: Dp) {
    Box(
        Modifier.size(edge).clip(RoundedCornerShape(edge * 0.16f)).background(AppColors.SurfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Audiotrack, contentDescription = null, tint = AppColors.Accent, modifier = Modifier.size(edge * 0.42f))
        val model = bytes ?: url?.takeIf { it.isNotBlank() }
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private class IdleSpectrum {
    var phase = 0f
    val levels = SpectrumMotion.idle(0f)
    /** Where [levels] head this frame; refilled each frame rather than allocated. */
    val target = FloatArray(levels.size)
}
