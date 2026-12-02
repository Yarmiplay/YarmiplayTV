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
}

fun interface Clock {
    /** Seconds; only differences matter. */
    fun now(): Double

    companion object {
        val System = Clock { java.lang.System.currentTimeMillis() / 1000.0 }
    }
}
