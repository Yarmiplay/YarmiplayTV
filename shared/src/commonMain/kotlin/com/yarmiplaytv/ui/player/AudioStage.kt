package com.yarmiplaytv.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.yarmiplaytv.player.Player
import com.yarmiplaytv.player.PlaybackState
import com.yarmiplaytv.player.Waveform
import com.yarmiplaytv.ui.theme.AppColors
import kotlinx.coroutines.isActive

/**
 * What an audio-only file shows instead of a black frame.
 *
 * The wave is drawn here from samples the player taps beside playback. Nothing in this screen
 * installs or clears an mpv filter, so opening or leaving the player cannot restart the audio.
 * A video file never gets here.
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
    val background = AppColors.Background
    val text = AppColors.Text
    val textDim = AppColors.TextDim
    val cover by player.coverArt.collectAsStateWithLifecycle()
    val heading = state.mediaTitle ?: title
    val byline = state.mediaArtist ?: subtitle
    val motion = remember(state.url) { LiveWave() }
    // Draw-only host: each frame invalidates the wave canvas and does not write snapshot state,
    // so the title stays put and Compose can go idle between draws.
    val waveHost = remember(state.url) { WaveHost() }
    LaunchedEffect(state.paused, state.buffering, state.url) {
        if (state.paused || state.buffering) return@LaunchedEffect
        var last = 0L
        while (isActive) {
            androidx.compose.runtime.withFrameNanos { now ->
                val dt = if (last == 0L) 0.016f else ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                motion.phase += dt
                if (!player.copyWaveform(motion.sampled)) {
                    Waveform.idleInto(motion.phase, motion.sampled)
                }
                Waveform.approachInto(motion.wave, motion.sampled, dt)
                waveHost.redraw()
            }
        }
    }
    val fill = remember(accent) {
        listOf(accent.copy(alpha = 0.55f), accent.copy(alpha = 0.12f), accent.copy(alpha = 0.55f))
    }
    Box(Modifier.fillMaxSize().testTag("audio_stage")) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    listOf(accent.copy(alpha = 0.28f), background, background.copy(alpha = 1f)),
                    radius = 900f,
                ),
            ),
        )
        Box(
            Modifier
                .fillMaxSize()
                .testTag("audio_wave")
                .then(AudioWaveElement(waveHost, motion, accent, fill, compact)),
        )
        Column(
            Modifier.align(Alignment.Center).padding(horizontal = 32.dp).padding(bottom = if (compact) 72.dp else 120.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp),
        ) {
            CoverArt(cover, artworkUrl, if (compact) 96.dp else 148.dp)
            Text(
                heading,
                color = text,
                style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!byline.isNullOrBlank()) {
                Text(
                    byline,
                    color = textDim,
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

private class LiveWave {
    var phase = 0f
    val wave = FloatArray(Waveform.POINTS).also { Waveform.idleInto(0f, it) }
    val sampled = FloatArray(Waveform.POINTS)
}

private class WaveHost {
    var node: AudioWaveNode? = null
    fun redraw() {
        node?.invalidateDraw()
    }
}

private data class AudioWaveElement(
    val host: WaveHost,
    val motion: LiveWave,
    val accent: Color,
    val fill: List<Color>,
    val compact: Boolean,
) : ModifierNodeElement<AudioWaveNode>() {
    override fun create() = AudioWaveNode(host, motion, accent, fill, compact)

    override fun update(node: AudioWaveNode) {
        node.host = host
        node.motion = motion
        node.accent = accent
        node.fill = fill
        node.compact = compact
        host.node = node
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "audioWave"
    }
}

private class AudioWaveNode(
    var host: WaveHost,
    var motion: LiveWave,
    var accent: Color,
    var fill: List<Color>,
    var compact: Boolean,
) : Modifier.Node(), DrawModifierNode {
    override fun onAttach() {
        host.node = this
    }

    override fun onDetach() {
        if (host.node === this) host.node = null
    }

    override fun ContentDrawScope.draw() {
        val n = motion.wave.size
        if (n >= 2) {
            val mid = size.height * 0.50f
            val amp = size.height * (if (compact) 0.16f else 0.22f)
            val path = Path()
            addSmoothWave(path, n, size.width, mid, amp, motion.wave, top = true)
            addSmoothWave(path, n, size.width, mid, amp, motion.wave, top = false)
            path.close()
            drawPath(path, brush = Brush.verticalGradient(fill, startY = mid - amp, endY = mid + amp))
            val stroke = Path()
            addSmoothWave(stroke, n, size.width, mid, amp, motion.wave, top = true)
            drawPath(
                stroke,
                color = accent.copy(alpha = 0.95f),
                style = Stroke(width = if (compact) 3.5f else 5f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawLine(
                color = accent.copy(alpha = 0.28f),
                start = Offset(0f, mid),
                end = Offset(size.width, mid),
                strokeWidth = 2f,
            )
        }
        drawContent()
    }
}

/** Quadratic mid-point curve so the centre wave stays smooth as samples move. */
private fun addSmoothWave(
    path: Path,
    n: Int,
    width: Float,
    mid: Float,
    amp: Float,
    wave: FloatArray,
    top: Boolean,
) {
    fun xAt(i: Int) = width * i / (n - 1f)
    fun yAt(i: Int) = if (top) mid - wave[i] * amp else mid + wave[i] * amp
    if (top) {
        path.moveTo(xAt(0), yAt(0))
        for (i in 0 until n - 1) {
            val x = xAt(i)
            val y = yAt(i)
            val nx = xAt(i + 1)
            val ny = yAt(i + 1)
            path.quadraticTo(x, y, (x + nx) / 2f, (y + ny) / 2f)
        }
        path.lineTo(xAt(n - 1), yAt(n - 1))
    } else {
        path.lineTo(xAt(n - 1), yAt(n - 1))
        for (i in n - 1 downTo 1) {
            val x = xAt(i)
            val y = yAt(i)
            val nx = xAt(i - 1)
            val ny = yAt(i - 1)
            path.quadraticTo(x, y, (x + nx) / 2f, (y + ny) / 2f)
        }
        path.lineTo(xAt(0), yAt(0))
    }
}
