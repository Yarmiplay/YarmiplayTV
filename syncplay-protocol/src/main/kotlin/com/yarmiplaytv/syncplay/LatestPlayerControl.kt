package com.yarmiplaytv.syncplay

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Applies [setPaused], [seek] and [setSpeed] on a thread that is not [SyncplayClient]'s protocol dispatcher.
 *
 * libmpv's synchronous property and command calls block while a file is opening, buffering or seeking.
 * Those calls used to run on the client's single thread, so it stopped reading the socket and stopped
 * answering State. Commands return as soon as they are queued. A newer pause, seek or speed replaces one
 * that has not started, and reads report the latest command immediately.
 *
 * The UI and tests change the underlying player directly. A command that is still queued when that
 * happens is dropped: applying it afterwards would put the room's old pause or seek back and the shadow
 * would hide the local change, so the engine would never send it.
 */
internal class LatestPlayerControl(
    private val player: PlayerAdapter,
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "syncplay-player").apply { isDaemon = true }
    },
) : PlayerAdapter {
    private val lock = Any()
    private var pendingPause: Boolean? = null
    private var pendingSeek: Double? = null
    private var pendingSeekAsUser = false
    private var pendingSpeed: Double? = null
    private var scheduled = false
    /** [PlayerAdapter.controlRevision] when the newest queued command was recorded. */
    private var queuedAtRevision = 0L

    @Volatile private var closed = false
    @Volatile private var shadowPaused: Boolean? = null
    @Volatile private var shadowUserSeeked: Boolean? = null
    @Volatile private var shadowSpeed: Double? = null
    @Volatile private var shadowPosition: Double? = null
    @Volatile private var shadowPositionAt = 0L

    override val isFileLoaded: Boolean get() = player.isFileLoaded
    override val duration: Double get() = player.duration
    override val userSeeked: Boolean get() = shadowUserSeeked ?: player.userSeeked
    override val isPaused: Boolean get() = shadowPaused ?: player.isPaused

    override val position: Double
        get() {
            val pos = shadowPosition ?: return player.position
            val paused = shadowPaused ?: player.isPaused
            if (paused) return pos
            val elapsed = (System.nanoTime() - shadowPositionAt) / 1e9
            return pos + elapsed * (shadowSpeed ?: 1.0)
        }

    override fun setPaused(paused: Boolean) {
        shadowPaused = paused
        if (!paused && shadowPosition == null) {
            shadowPosition = player.position
            shadowPositionAt = System.nanoTime()
        }
        enqueue { pendingPause = paused }
    }

    override fun seek(position: Double) = queueSeek(position, asUser = false)

    override fun seekAsUser(position: Double) = queueSeek(position, asUser = true)

    override fun setSpeed(speed: Double) {
        val current = shadowPosition
        if (current != null && shadowPaused != true) {
            val elapsed = (System.nanoTime() - shadowPositionAt) / 1e9
            shadowPosition = current + elapsed * (shadowSpeed ?: 1.0)
            shadowPositionAt = System.nanoTime()
        }
        shadowSpeed = speed
        enqueue { pendingSpeed = speed }
    }

    fun close() {
        closed = true
        executor.shutdownNow()
    }

    private fun queueSeek(position: Double, asUser: Boolean) {
        shadowPosition = position
        shadowPositionAt = System.nanoTime()
        shadowUserSeeked = asUser
        enqueue {
            pendingSeek = position
            pendingSeekAsUser = asUser
        }
    }

    private fun enqueue(update: () -> Unit) {
        if (closed) return
        val start = synchronized(lock) {
            update()
            queuedAtRevision = player.controlRevision
            if (scheduled) {
                false
            } else {
                scheduled = true
                true
            }
        }
        if (!start) return
        try {
            executor.execute { drain() }
        } catch (_: RejectedExecutionException) {
            synchronized(lock) { scheduled = false }
        }
    }

    private fun drain() {
        while (!closed && !Thread.currentThread().isInterrupted) {
            val pause: Boolean?
            val seek: Double?
            val asUser: Boolean
            val speed: Double?
            val baseline: Long
            synchronized(lock) {
                baseline = queuedAtRevision
                if (player.controlRevision != baseline) {
                    dropLocked()
                    return
                }
                pause = pendingPause
                pendingPause = null
                seek = pendingSeek
                pendingSeek = null
                asUser = pendingSeekAsUser
                speed = pendingSpeed
                pendingSpeed = null
                if (pause == null && seek == null && speed == null) {
                    scheduled = false
                    return
                }
            }
            if (closed) return
            var calls = 0
            try {
                if (speed != null) {
                    player.setSpeed(speed)
                    calls++
                }
                if (seek != null) {
                    if (asUser) player.seekAsUser(seek) else player.seek(seek)
                    calls++
                }
                if (pause != null) {
                    player.setPaused(pause)
                    calls++
                }
            } catch (e: Exception) {
                // A failed player call must not retire this thread: scheduled would stay set and
                // later pause, seek, and speed commands would never run.
                if (e is InterruptedException) Thread.currentThread().interrupt()
            } finally {
                val appliedRevision = player.controlRevision
                synchronized(lock) {
                    // Each of our calls bumps a tracking player by one. Advance the mark by just
                    // that, so a command queued during the call is not treated as stale. A bump
                    // we did not make is a local change; leave the mark behind and the next pass
                    // drops whatever was queued before it.
                    if (calls > 0 && appliedRevision == baseline + calls && queuedAtRevision < appliedRevision) {
                        queuedAtRevision = appliedRevision
                    }
                    if (pendingSpeed == null) shadowSpeed = null
                    if (pendingSeek == null) {
                        shadowPosition = null
                        shadowUserSeeked = null
                    }
                    if (pendingPause == null) shadowPaused = null
                }
            }
        }
    }

    private fun dropLocked() {
        pendingPause = null
        pendingSeek = null
        pendingSpeed = null
        scheduled = false
        shadowPaused = null
        shadowPosition = null
        shadowPositionAt = 0L
        shadowUserSeeked = null
        shadowSpeed = null
    }
}
