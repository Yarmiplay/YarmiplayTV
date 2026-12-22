package com.yarmiplaytv.ui.player

import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.RoomState

/** How long the room readout stays up after the room, the viewers, or the ready count changes. */
const val ROOM_STATUS_HOLD_MILLIS = 4_000L

/**
 * What the player compares to decide the room readout changed. Ping and the streaming line are left out: those
 * move on their own and would keep the readout on screen.
 */
data class RoomStatusCue(
    val phase: ConnectionStatus,
    val room: String,
    val watching: Int,
    val ready: Int,
)

fun RoomState.roomStatusCue(): RoomStatusCue = RoomStatusCue(
    phase = status,
    room = room,
    watching = if (status == ConnectionStatus.CONNECTED) users.size else 0,
    ready = if (status == ConnectionStatus.CONNECTED) users.count { it.isReady == true } else 0,
)

/**
 * The room readout is hidden until something in [RoomStatusCue] changes, then it stays up for [holdMillis].
 * The first cue is remembered and not shown, so opening the player does not flash the current room.
 */
class RoomStatusFlash(private val holdMillis: Long = ROOM_STATUS_HOLD_MILLIS) {
    private var seen: RoomStatusCue? = null
    private var untilMillis: Long = 0L

    /** True while the readout should be on screen at [nowMillis]. */
    fun visible(cue: RoomStatusCue, nowMillis: Long): Boolean {
        val previous = seen
        if (previous != cue) {
            seen = cue
            if (previous != null) untilMillis = nowMillis + holdMillis
        }
        return nowMillis < untilMillis
    }

    /** Milliseconds left in the current showing, or 0 when it is already over. */
    fun remaining(nowMillis: Long): Long = (untilMillis - nowMillis).coerceAtLeast(0L)
}
