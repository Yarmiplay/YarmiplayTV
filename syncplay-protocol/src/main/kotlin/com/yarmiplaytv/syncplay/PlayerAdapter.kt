package com.yarmiplaytv.syncplay

/**
 * What the sync logic needs from a media player. Reads must be cheap and thread-safe;
 * they are polled every [Constants.PLAYER_ASK_DELAY_MS].
 *
 * Reads must reflect commands immediately: after [setPaused] or [seek], [isPaused] and
 * [position] return the requested values even if the player applies them asynchronously.
 */
interface PlayerAdapter {
    val isFileLoaded: Boolean
    /** Seconds, 0 when unknown. */
    val duration: Double
    /** Seconds. */
    val position: Double
    val isPaused: Boolean
    /**
     * Whether a jump in [position] was initiated by a user/skip seek rather than the demuxer jumping on its own
     * across a corrupt or incomplete local file.
     */
    val userSeeked: Boolean get() = true

    fun setPaused(paused: Boolean)
    fun seek(position: Double)
    /** Seeks as a local/user-initiated action so [SyncEngine] broadcasts the new position to the room (e.g. single-file loop). */
    fun seekAsUser(position: Double) = seek(position)
    fun setSpeed(speed: Double)

    /**
     * Increments when pause, position, or speed changes on this player, including a change made past
     * [LatestPlayerControl]. That wrapper drops a command queued against an older value, so a play or
     * seek on the player itself is not overwritten by a room command that has not been applied yet.
     * A player that leaves this at 0 does not track changes, and its queued commands are always applied.
     */
    val controlRevision: Long get() = 0L
}

fun interface Clock {
    /** Seconds; only differences matter. */
    fun now(): Double

    companion object {
        val System = Clock { java.lang.System.currentTimeMillis() / 1000.0 }
    }
}
