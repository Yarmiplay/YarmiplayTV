package com.yarmiplaytv.sync

import com.yarmiplaytv.player.Player
import com.yarmiplaytv.syncplay.PlayerAdapter

/** Exposes the mpv [Player] to the Syncplay engine; reads are served from the player's caches. */
class MpvPlayerAdapter(private val player: Player) : PlayerAdapter {
    override val isFileLoaded: Boolean get() = player.isFileLoaded
    override val duration: Double get() = player.duration
    override val position: Double get() = player.currentPosition()
    override val isPaused: Boolean get() = player.isPaused
    override val userSeeked: Boolean get() = player.userSeeked
    override val controlRevision: Long get() = player.controlRevision

    override fun setPaused(paused: Boolean) = player.setPaused(paused)
    override fun seek(position: Double) = player.seekFromSync(position)
    override fun seekAsUser(position: Double) = player.seek(position)
    override fun setSpeed(speed: Double) = player.setSpeed(speed)
    override fun applyIfRevision(expected: Long, block: () -> Unit): Boolean =
        player.applyIfRevision(expected, block)
}
