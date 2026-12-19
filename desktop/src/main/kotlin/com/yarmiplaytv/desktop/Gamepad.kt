package com.yarmiplaytv.desktop

import kotlin.math.abs

/** Standard gamepad buttons, matching the Xbox / Steam Input layout. */
internal enum class PadButton {
    A, B, X, Y, LB, RB, LT, RT, START, SELECT,
    DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT,
}

/** One poll of a controller. Axes are −1..1; triggers are 0..1. */
internal data class PadSnapshot(
    val buttons: Set<PadButton> = emptySet(),
    val leftX: Float = 0f,
    val leftY: Float = 0f,
    val leftTrigger: Float = 0f,
    val rightTrigger: Float = 0f,
) {
    fun pressed(button: PadButton): Boolean = button in buttons

    companion object {
        val EMPTY = PadSnapshot()
    }
}

/** What a mapped press should do. The window applies these on the Swing thread. */
internal sealed interface PadAction {
    data class Focus(val dx: Int, val dy: Int) : PadAction
    data object Activate : PadAction
    data object Back : PadAction
    data class CycleSection(val delta: Int) : PadAction
    data object PlayPause : PadAction
    data class Seek(val seconds: Double) : PadAction
    data class Volume(val delta: Double) : PadAction
    data object CycleSubtitles : PadAction
    data object CycleAudio : PadAction
    data object ToggleOverlay : PadAction
}

/**
 * Turns button edges and stick/trigger holds into [PadAction]s.
 * Navigation uses D-pad and the left stick; watching uses transport mapping.
 */
internal class GamepadMapper(
    private val deadzone: Float = 0.45f,
    private val triggerThreshold: Float = 0.55f,
    private val firstRepeatMs: Long = 280,
    private val repeatMs: Long = 90,
    private val seekSeconds: Double = 5.0,
    private val volumeStep: Double = 5.0,
) {
    private var previous = PadSnapshot.EMPTY
    private var holdDirX = 0
    private var holdDirY = 0
    private var holdSince = 0L
    private var lastRepeat = 0L
    private var holdSeek = 0
    private var holdVolume = 0
    private var holdSeekSince = 0L
    private var holdVolumeSince = 0L
    private var lastSeekRepeat = 0L
    private var lastVolumeRepeat = 0L

    fun reset() {
        previous = PadSnapshot.EMPTY
        holdDirX = 0
        holdDirY = 0
        holdSeek = 0
        holdVolume = 0
    }

    fun map(now: PadSnapshot, playerShowing: Boolean, timeMs: Long): List<PadAction> {
        val actions = mutableListOf<PadAction>()
        val pressed = now.buttons - previous.buttons
        if (playerShowing) {
            mapPlayer(now, pressed, timeMs, actions)
        } else {
            mapUi(now, pressed, timeMs, actions)
        }
        previous = now
        return actions
    }

    private fun mapUi(now: PadSnapshot, pressed: Set<PadButton>, timeMs: Long, out: MutableList<PadAction>) {
        if (PadButton.A in pressed) out += PadAction.Activate
        if (PadButton.B in pressed) out += PadAction.Back
        if (PadButton.LB in pressed) out += PadAction.CycleSection(-1)
        if (PadButton.RB in pressed) out += PadAction.CycleSection(1)
        if (PadButton.START in pressed) out += PadAction.PlayPause
        val (dx, dy) = direction(now)
        emitHold(dx, dy, timeMs, out) { x, y -> PadAction.Focus(x, y) }
    }

    private fun mapPlayer(now: PadSnapshot, pressed: Set<PadButton>, timeMs: Long, out: MutableList<PadAction>) {
        if (PadButton.A in pressed || PadButton.START in pressed) out += PadAction.PlayPause
        if (PadButton.B in pressed) out += PadAction.Back
        if (PadButton.Y in pressed) out += PadAction.CycleSubtitles
        if (PadButton.X in pressed) out += PadAction.CycleAudio
        if (PadButton.SELECT in pressed) out += PadAction.ToggleOverlay
        val seek = when {
            now.pressed(PadButton.DPAD_LEFT) || now.leftTrigger >= triggerThreshold || now.leftX <= -deadzone -> -1
            now.pressed(PadButton.DPAD_RIGHT) || now.rightTrigger >= triggerThreshold || now.leftX >= deadzone -> 1
            else -> 0
        }
        val volume = when {
            now.pressed(PadButton.DPAD_UP) || now.leftY <= -deadzone -> 1
            now.pressed(PadButton.DPAD_DOWN) || now.leftY >= deadzone -> -1
            else -> 0
        }
        emitAxisHold(seek, timeMs, holdSeek, holdSeekSince, lastSeekRepeat, { holdSeek = it }, { holdSeekSince = it }, { lastSeekRepeat = it }) {
            out += PadAction.Seek(it * seekSeconds)
        }
        emitAxisHold(volume, timeMs, holdVolume, holdVolumeSince, lastVolumeRepeat, { holdVolume = it }, { holdVolumeSince = it }, { lastVolumeRepeat = it }) {
            out += PadAction.Volume(it * volumeStep)
        }
    }

    private fun direction(now: PadSnapshot): Pair<Int, Int> {
        val dx = when {
            now.pressed(PadButton.DPAD_LEFT) || now.leftX <= -deadzone -> -1
            now.pressed(PadButton.DPAD_RIGHT) || now.leftX >= deadzone -> 1
            else -> 0
        }
        val dy = when {
            now.pressed(PadButton.DPAD_UP) || now.leftY <= -deadzone -> -1
            now.pressed(PadButton.DPAD_DOWN) || now.leftY >= deadzone -> 1
            else -> 0
        }
        // Prefer the stronger axis so a diagonal stick doesn't skip two ways at once.
        return if (dx != 0 && dy != 0) {
            if (abs(now.leftX) >= abs(now.leftY)) dx to 0 else 0 to dy
        } else {
            dx to dy
        }
    }

    private fun emitHold(dx: Int, dy: Int, timeMs: Long, out: MutableList<PadAction>, action: (Int, Int) -> PadAction) {
        if (dx == 0 && dy == 0) {
            holdDirX = 0
            holdDirY = 0
            return
        }
        val changed = dx != holdDirX || dy != holdDirY
        if (changed) {
            holdDirX = dx
            holdDirY = dy
            holdSince = timeMs
            lastRepeat = timeMs
            out += action(dx, dy)
            return
        }
        val held = timeMs - holdSince
        val wait = if (held < firstRepeatMs) firstRepeatMs else repeatMs
        if (timeMs - lastRepeat >= wait && held >= firstRepeatMs) {
            lastRepeat = timeMs
            out += action(dx, dy)
        }
    }

    private fun emitAxisHold(
        value: Int,
        timeMs: Long,
        current: Int,
        since: Long,
        last: Long,
        setCurrent: (Int) -> Unit,
        setSince: (Long) -> Unit,
        setLast: (Long) -> Unit,
        emit: (Int) -> Unit,
    ) {
        if (value == 0) {
            setCurrent(0)
            return
        }
        if (value != current) {
            setCurrent(value)
            setSince(timeMs)
            setLast(timeMs)
            emit(value)
            return
        }
        val held = timeMs - since
        val wait = if (held < firstRepeatMs) firstRepeatMs else repeatMs
        if (timeMs - last >= wait && held >= firstRepeatMs) {
            setLast(timeMs)
            emit(value)
        }
    }
}

/** Merges several snapshots (Deck + USB pad) by taking pressed buttons and the largest axis. */
internal fun mergeSnapshots(parts: List<PadSnapshot>): PadSnapshot {
    if (parts.isEmpty()) return PadSnapshot.EMPTY
    if (parts.size == 1) return parts[0]
    val buttons = parts.flatMap { it.buttons }.toSet()
    fun axis(pick: (PadSnapshot) -> Float) = parts.maxBy { abs(pick(it)) }.let(pick)
    fun trigger(pick: (PadSnapshot) -> Float) = parts.maxOf(pick)
    return PadSnapshot(
        buttons = buttons,
        leftX = axis { it.leftX },
        leftY = axis { it.leftY },
        leftTrigger = trigger { it.leftTrigger },
        rightTrigger = trigger { it.rightTrigger },
    )
}
