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
 * happens is dropped, and reads stop reflecting it immediately: waiting for the player thread to drop
 * it would hide the local play, so the engine would keep reporting the room's old pause. The drop is
 * checked again under the player's own lock as the command is applied, so a local play cannot land
 * in the gap after the check.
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
    /** How many of [player]'s revision bumps were this wrapper applying a queued command. */
    private val ownBumps = java.util.concurrent.atomic.AtomicLong()

    @Volatile private var closed = false
    @Volatile private var shadowPaused: Boolean? = null
    @Volatile private var shadowPausedRevision = 0L
    @Volatile private var shadowUserSeeked: Boolean? = null
    @Volatile private var shadowUserSeekedRevision = 0L
    @Volatile private var shadowSpeed: Double? = null
    @Volatile private var shadowPosition: Double? = null
    @Volatile private var shadowPositionAt = 0L
    /** [PlayerAdapter.controlRevision] when [shadowPosition] was taken. A newer local seek makes it stale. */
    @Volatile private var shadowPositionRevision = 0L

    override val isFileLoaded: Boolean get() = player.isFileLoaded
    override val duration: Double get() = player.duration
    override val controlRevision: Long get() = player.controlRevision
    override val externalRevision: Long get() = player.controlRevision - ownBumps.get()
    override val userSeeked: Boolean
        get() = shadowUserSeeked?.takeIf { player.controlRevision == shadowUserSeekedRevision } ?: player.userSeeked
    override val isPaused: Boolean
        get() = shadowPaused?.takeIf { player.controlRevision == shadowPausedRevision } ?: player.isPaused

    override val position: Double
        get() {
            // A local play or seek bumps the revision while this command is still queued. The shadow would
            // hide that until the player thread drops it, and under load that thread runs late: the engine
            // then treats the room's old pause as the truth and never sends the local press.
            val pos = shadowPosition?.takeIf { player.controlRevision == shadowPositionRevision } ?: return player.position
            val paused = shadowPaused?.takeIf { player.controlRevision == shadowPausedRevision } ?: player.isPaused
            if (paused) return pos
            val elapsed = (System.nanoTime() - shadowPositionAt) / 1e9
            return pos + elapsed * (shadowSpeed ?: 1.0)
        }

    override fun setPaused(paused: Boolean) {
        val revision = player.controlRevision
        shadowPaused = paused
        shadowPausedRevision = revision
        if (!paused && (shadowPosition == null || player.controlRevision != shadowPositionRevision)) {
            shadowPosition = player.position
            shadowPositionAt = System.nanoTime()
            shadowPositionRevision = revision
        }
        enqueue { pendingPause = paused }
    }

    override fun setPausedWhen(paused: Boolean, observedRevision: Long) {
        val start = synchronized(lock) {
            if (closed || externalRevision != observedRevision) return
            val revision = player.controlRevision
            shadowPaused = paused
            shadowPausedRevision = revision
            if (!paused && (shadowPosition == null || player.controlRevision != shadowPositionRevision)) {
                shadowPosition = player.position
                shadowPositionAt = System.nanoTime()
                shadowPositionRevision = revision
            }
            pendingPause = paused
            queuedAtRevision = revision
            if (scheduled) {
                false
            } else {
                scheduled = true
                true
            }
        }
        if (start) startDrain()
    }

    override fun seek(position: Double) = queueSeek(position, asUser = false)

    override fun seekWhen(position: Double, observedRevision: Long) {
        val start = synchronized(lock) {
            if (closed || externalRevision != observedRevision) return
            val revision = player.controlRevision
            shadowPosition = position
            shadowPositionAt = System.nanoTime()
            shadowPositionRevision = revision
            shadowUserSeeked = false
            shadowUserSeekedRevision = revision
            pendingSeek = position
            pendingSeekAsUser = false
            queuedAtRevision = revision
            if (scheduled) false else {
                scheduled = true
                true
            }
        }
        if (start) startDrain()
    }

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
        val revision = player.controlRevision
        shadowPosition = position
        shadowPositionAt = System.nanoTime()
        shadowPositionRevision = revision
        shadowUserSeeked = asUser
        shadowUserSeekedRevision = revision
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
        startDrain()
    }

    private fun startDrain() {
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
            // Checked again inside the player. A local play can bump the revision after the read
            // above and before this call; applying the copy then would put the old pause back.
            val applied = try {
                player.applyIfRevision(baseline) {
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
                }
            } catch (e: Exception) {
                // A failed player call must not retire this thread: scheduled would stay set and
                // later pause, seek, and speed commands would never run.
                if (e is InterruptedException) Thread.currentThread().interrupt()
                false
            }
            if (closed || Thread.currentThread().isInterrupted) return
            synchronized(lock) {
                val appliedRevision = player.controlRevision
                // Each of our calls bumps a tracking player by one. Advance the mark by just
                // that, so a command queued during the call is not treated as stale. A bump
                // we did not make is a local change; leave the mark behind and the next pass
                // drops whatever was queued before it.
                if (applied && calls > 0 && appliedRevision == baseline + calls) {
                    ownBumps.addAndGet(calls.toLong())
                    if (queuedAtRevision < appliedRevision) queuedAtRevision = appliedRevision
                }
                if (pendingSpeed == null) shadowSpeed = null
                if (pendingSeek == null) {
                    shadowPosition = null
                    shadowUserSeeked = null
                }
                if (pendingPause == null) shadowPaused = null
                if (!applied && pendingPause == null && pendingSeek == null && pendingSpeed == null) {
                    scheduled = false
                    return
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
