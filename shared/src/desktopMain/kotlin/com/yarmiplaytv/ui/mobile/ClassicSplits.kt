package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.LocalClassicChrome
import java.awt.Cursor
import java.util.Locale

/**
 * Where the room window's dividers sit, as the first pane's share of the space, for each layout:
 * Playlist column (left column against the playlist; people against chat) and Syncplay style (chat against the
 * right column; people against playlist). Kept in one setting as "column:0.5,0.4;syncplay:0.42,0.45".
 */
data class ClassicSplits(
    val columnWidth: Float = DEFAULT.columnWidth,
    val columnPeople: Float = DEFAULT.columnPeople,
    val syncplayChat: Float = DEFAULT.syncplayChat,
    val syncplayPeople: Float = DEFAULT.syncplayPeople,
) {
    fun encode(): String = "column:${f(columnWidth)},${f(columnPeople)};syncplay:${f(syncplayChat)},${f(syncplayPeople)}"

    companion object {
        val DEFAULT = ClassicSplits(columnWidth = 0.5f, columnPeople = 0.4f, syncplayChat = 0.425f, syncplayPeople = 0.45f)
        const val MIN = 0.2f
        const val MAX = 0.8f

        fun clamp(value: Float): Float = value.coerceIn(MIN, MAX)

        /** Missing or unreadable parts keep their defaults. */
        fun parse(text: String): ClassicSplits {
            var out = DEFAULT
            for (part in text.split(';')) {
                val name = part.substringBefore(':', "").trim()
                val values = part.substringAfter(':', "").split(',').map { it.trim().toFloatOrNull()?.takeIf(Float::isFinite)?.let(::clamp) }
                val a = values.getOrNull(0)
                val b = values.getOrNull(1)
                out = when (name) {
                    "column" -> out.copy(columnWidth = a ?: out.columnWidth, columnPeople = b ?: out.columnPeople)
                    "syncplay" -> out.copy(syncplayChat = a ?: out.syncplayChat, syncplayPeople = b ?: out.syncplayPeople)
                    else -> out
                }
            }
            return out
        }

        private fun f(value: Float) = String.format(Locale.ROOT, "%.3f", value)
    }
}

/**
 * Two panes with a divider between them that can be dragged to share the space differently. [horizontal] puts the
 * panes side by side. [fraction] is the first pane's share; [onDrag] gets the new one as it moves and [onDone] when
 * the drag ends. A double click on the divider puts it back to [reset].
 */
@Composable
internal fun ClassicSplit(
    horizontal: Boolean,
    fraction: Float,
    reset: Float,
    onDrag: (Float) -> Unit,
    onDone: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
    /** The least each pane may get, so what's in it (the room's controls, a table's columns) never gets squeezed. */
    minFirst: Dp = 0.dp,
    minSecond: Dp = 0.dp,
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val bar = if (LocalClassicChrome.current) CHROME_DIVIDER else DIVIDER
        val space = with(density) { ((if (horizontal) maxWidth else maxHeight) - bar).toPx() }.coerceAtLeast(1f)
        val range = shareRange(space, with(density) { minFirst.toPx() }, with(density) { minSecond.toPx() })
        val share = fraction.coerceIn(range)
        val divider: @Composable () -> Unit = {
            Divider(horizontal, bar, tag, onDelta = { delta -> onDrag((share + delta / space).coerceIn(range)) }, onDone = onDone) {
                onDrag(reset.coerceIn(range))
                onDone()
            }
        }
        if (horizontal) {
            Row(Modifier.fillMaxSize()) {
                first(Modifier.weight(share).fillMaxHeight())
                divider()
                second(Modifier.weight(1f - share).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                first(Modifier.weight(share).fillMaxWidth())
                divider()
                second(Modifier.weight(1f - share).fillMaxWidth())
            }
        }
    }
}

/**
 * The shares the first pane may take in [space] pixels: within [ClassicSplits.MIN]..[ClassicSplits.MAX] and leaving
 * each pane its least size. When the space can't give both theirs, they split it in proportion to what they need.
 */
internal fun shareRange(space: Float, minFirst: Float, minSecond: Float): ClosedFloatingPointRange<Float> {
    val lo = maxOf(ClassicSplits.MIN, minFirst / space)
    val hi = minOf(ClassicSplits.MAX, 1f - minSecond / space)
    if (lo <= hi) return lo..hi
    val needed = minFirst + minSecond
    val even = if (needed > 0f) minFirst / needed else 0.5f
    return even..even
}

/**
 * The gap between two panels. The Classic themes use Syncplay's thin splitter (a line the full length of the gap).
 * The other looks keep a short grip that lights up under the pointer.
 */
@Composable
private fun Divider(horizontal: Boolean, thickness: Dp, tag: String, onDelta: (Float) -> Unit, onDone: () -> Unit, onReset: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val dragged by interaction.collectIsDraggedAsState()
    val state = rememberDraggableState(onDelta)
    val cursor = remember(horizontal) { PointerIcon(Cursor(if (horizontal) Cursor.E_RESIZE_CURSOR else Cursor.N_RESIZE_CURSOR)) }
    val chrome = LocalClassicChrome.current
    Box(
        (if (horizontal) Modifier.width(thickness).fillMaxHeight() else Modifier.height(thickness).fillMaxWidth())
            .hoverable(interaction)
            .pointerHoverIcon(cursor)
            .draggable(
                state,
                if (horizontal) Orientation.Horizontal else Orientation.Vertical,
                interactionSource = interaction,
                onDragStopped = { onDone() },
            )
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onReset() }) }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        if (chrome) {
            val active = hovered || dragged
            Box(
                (if (horizontal) Modifier.width(1.dp).fillMaxHeight() else Modifier.height(1.dp).fillMaxWidth())
                    .background(if (active) AppColors.Accent else classicBorder()),
            )
        } else {
            val active = hovered || dragged
            Box(
                Modifier
                    .then(if (horizontal) Modifier.size(4.dp, 40.dp) else Modifier.size(40.dp, 4.dp))
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (active) AppColors.Accent else AppColors.TextDim.copy(alpha = 0.3f)),
            )
        }
    }
}

private val DIVIDER = 12.dp

/** Syncplay's QSplitter handle is 6px and runs the whole edge, with no short grip. */
private val CHROME_DIVIDER = 6.dp
