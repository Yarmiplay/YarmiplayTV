package com.yarmiplaytv.syncplay

import kotlin.math.abs
import kotlin.math.max

/**
 * Keeps the local player in step with the room. This is a port of the playback-state half of
 * Syncplay's client.py (updatePlayerStatus, updateGlobalState, getLocalState and helpers), so the
 * TV behaves the same way desktop users are used to.
 *
 * Not thread-safe: all calls must come from one thread/dispatcher.
 */
class SyncEngine(
    private val player: PlayerAdapter,
    private val clock: Clock,
    var settings: SyncSettings,
    private val host: Host,
) {
    interface Host {
        val username: String
        val readinessSupported: Boolean
        /** False in a managed room we're not an operator of: the room's operators control playback. */
        val controlsPlayback: Boolean get() = true
        val isReady: Boolean?
        /** Duration of the file we reported to the server, 0 when none. */
        val currentFileDuration: Double
        fun areAllOtherUsersReady(): Boolean
        fun notJustChangedPlaylist(): Boolean
        fun sendState(position: Double?, paused: Boolean?, doSeek: Boolean, latencyCalculation: Double?, stateChange: Boolean)
        fun changeReadyState(ready: Boolean, manuallyInitiated: Boolean)
        fun notify(message: String)
        fun advancePlaylistCheck()
    }

    data class LocalState(val position: Double, val paused: Boolean, val doSeek: Boolean, val stateChange: Boolean)

    private var globalPosition = 0.0
    private var globalPaused = true
    private var lastGlobalUpdate: Double? = null

    private var playerPosition = 0.0
    private var playerPaused = true
    private var lastPlayerUpdate: Double? = null

    private var speedChanged = false
    private var lastRewindTime: Double? = null
    /** When the last file finished loading; after it, a rewind's guard is short (Syncplay's lastUpdatedFileTime). */
    private var lastFileLoadTime: Double? = null
    /** Play was pressed while the file was opening: it's pressed for the user once the new file has settled. */
    private var unpauseAt: Double? = null
    /**
     * Instant playlist play asked to start, but the file was still opening. Cleared if another file
     * starts opening, so a stale request cannot start whatever loads next.
     */
    private var playWhenReady = false
    private var lastAdvanceTime: Double? = null
    private var lastBlockedNotice: Double? = null
    /** After a reset-to-start file switch the player reports position 0 until this time, like Syncplay's mpv wrapper. */
    private var resetIgnoreUntil: Double? = null
    /**
     * The player was already playing when the link dropped. The next room's default pause is not a play the user
     * pressed while waiting for this connection's first State, so it must not be published as one.
     */
    private var playingAcrossDisconnect = false
    /** [PlayerAdapter.externalRevision] last time [poll] looked at the player. A newer value is a local play or pause. */
    private var syncedExternal = 0L
    /**
     * False between [onFileLoading] and [onFileLoaded]. The player already reports the new file
     * (paused at 0) before the room knows about it, which would otherwise look like a local pause + seek.
     */
    private var fileReady = true
    private val playerReady: Boolean get() = fileReady && player.isFileLoaded

    val hasGlobalState: Boolean get() = lastGlobalUpdate != null

    fun onDisconnected() {
        playingAcrossDisconnect = playerReady && !player.isPaused
        unpauseAt = null
        playWhenReady = false
        lastGlobalUpdate = null
        lastPlayerUpdate = null
        if (speedChanged) {
            player.setSpeed(1.0)
            speedChanged = false
        }
    }

    // --- Player side ---------------------------------------------------------

    private fun readPlayerPosition(): Double {
        val now = clock.now()
        resetIgnoreUntil?.let { if (now < it) return 0.0 else resetIgnoreUntil = null }
        return if (playerReady) max(player.position, 0.0) else getGlobalPosition()
    }

    private fun readPlayerPaused(): Boolean =
        if (playerReady) player.isPaused else getGlobalPaused()

    /** Call every [Constants.PLAYER_ASK_DELAY_MS] while connected. */
    fun poll() {
        unpauseAt?.let { at ->
            if (clock.now() >= at) {
                unpauseAt = null
                // As if pressed now: the next lines see a local unpause, which plays or marks us ready as usual.
                if (playerReady && player.isPaused) player.setPaused(false)
            }
        }
        updatePlayerStatus(readPlayerPaused(), readPlayerPosition())
        syncedExternal = player.externalRevision
    }

    private fun determinePlayerStateChange(paused: Boolean, position: Double): Pair<Boolean, Boolean> {
        val pauseChange = getPlayerPaused() != paused && getGlobalPaused() != paused
        val playerDiff = abs(getPlayerPosition() - position)
        val globalDiff = abs(getGlobalPosition() - position)
        val seeked = playerDiff > Constants.SEEK_THRESHOLD && globalDiff > Constants.SEEK_THRESHOLD && player.userSeeked
        return pauseChange to seeked
    }

    private fun updatePlayerStatus(paused: Boolean, position: Double) {
        val rawJump = abs(getPlayerPosition() - position) > Constants.SEEK_THRESHOLD &&
            abs(getGlobalPosition() - position) > Constants.SEEK_THRESHOLD
        var (pauseChange, seeked) = determinePlayerStateChange(paused, position)
        if ((pauseChange || seeked) && lastGlobalUpdate != null && !host.controlsPlayback) {
            followOperators(pauseChange, seeked)
            return
        }
        playerPosition = if (rawJump && !seeked && lastGlobalUpdate != null) getGlobalPosition() else position
        playerPaused = paused
        val length = host.currentFileDuration
        val nearEnd = abs(playerPosition - length) < Constants.PLAYLIST_LOAD_NEXT_FILE_TIME_FROM_END_THRESHOLD
        if (pauseChange && paused && length > Constants.PLAYLIST_LOAD_NEXT_FILE_MINIMUM_LENGTH && nearEnd) {
            host.advancePlaylistCheck()
        } else if (pauseChange && host.readinessSupported) {
            if (length <= 0 || !(!host.notJustChangedPlaylist() && nearEnd)) {
                pauseChange = toggleReady(pauseChange, paused)
            }
        }
        if (lastGlobalUpdate != null) {
            lastPlayerUpdate = clock.now()
            if (pauseChange || seeked) {
                if (recentlyRewound() || recentlyAdvanced()) {
                    host.sendState(globalPosition, getPlayerPaused(), false, null, true)
                    return
                }
                if (seeked) host.notify("You jumped to ${formatTime(position)}")
                host.sendState(getPlayerPosition(), getPlayerPaused(), seeked, null, true)
            }
        }
    }

    /**
     * In a managed room we're not an operator of: a local pause, unpause or seek isn't sent (the server would put it
     * back anyway). The player goes straight back to the room's state, without touching readiness.
     */
    private fun followOperators(pauseChange: Boolean, seeked: Boolean) {
        val position = getGlobalPosition()
        val paused = getGlobalPaused()
        if (seeked) setPosition(position)
        if (pauseChange) setPlayerPaused(paused)
        playerPosition = position
        playerPaused = paused
        lastPlayerUpdate = clock.now()
        val now = clock.now()
        if (lastBlockedNotice.let { it == null || now - it >= BLOCKED_NOTICE_INTERVAL }) {
            lastBlockedNotice = now
            host.notify("Only room operators can control playback")
        }
    }

    private fun toggleReady(pauseChange: Boolean, paused: Boolean): Boolean {
        if (recentlyRewound() && globalPaused && !recentlyAdvanced()) {
            setPlayerPaused(globalPaused)
            playerPaused = globalPaused
            return false
        }
        if (!paused && !instaplayConditionsMet()) {
            setPlayerPaused(true)
            playerPaused = true
            host.changeReadyState(true, manuallyInitiated = true)
            host.notify("You are ready. Waiting for the others; press play again to start anyway.")
            return false
        }
        host.changeReadyState(!getPlayerPaused(), manuallyInitiated = false)
        return pauseChange
    }

    private fun instaplayConditionsMet(): Boolean = when {
        host.isReady == true || settings.unpauseMode == UnpauseMode.ALWAYS -> true
        settings.unpauseMode == UnpauseMode.IF_OTHERS_READY && host.areAllOtherUsersReady() -> true
        else -> false
    }

    /** Reply payload for a server State message. Null until the first server State arrives. */
    fun getLocalState(): LocalState? {
        if (lastGlobalUpdate == null) return null
        val paused = getPlayerPaused()
        val position = getPlayerPosition()
        val (pauseChange, seeked) = determinePlayerStateChange(paused, position)
        return LocalState(position, paused, seeked, pauseChange)
    }

    // --- Room side ------------------------------------------------------------

    fun updateGlobalState(position: Double, paused: Boolean, doSeek: Boolean, setBy: String?, messageAge: Double) {
        val adjusted = if (!paused) position + messageAge else position
        // A play or pause on the player itself, not yet polled, must win over a State that is still
        // the room as it was. Applying that State here would undo the press before it is sent.
        val localWins = playerReady && player.externalRevision != syncedExternal && player.isPaused != paused
        val madeChangeOnPlayer = changePlayerStateAccordingToGlobalState(adjusted, paused, doSeek, setBy, localWins)
        // Re-read the player straight away (Syncplay's askPlayer) so the reply to this State
        // carries the state we just applied instead of the stale one from the last poll.
        if (madeChangeOnPlayer || localWins) poll()
    }

    private fun changePlayerStateAccordingToGlobalState(position: Double, paused: Boolean, doSeek: Boolean, setBy: String?, localWins: Boolean): Boolean {
        val firstState = lastGlobalUpdate == null
        val observed = player.externalRevision
        val localPaused = getPlayerPaused()
        val current = getPlayerPosition()
        val emptyRoomDefault = position == 0.0 && (setBy == null || setBy == host.username)
        // The server's first State is often still the default pause, and it can arrive after the user has already
        // pressed play (the other client is visible as soon as Set/List land; State is on a 1 s timer). Applying that
        // pause drops the press on the floor: nothing was sent yet, because there was no global state to differ from.
        val keepLocalPlay = firstState && emptyRoomDefault && playerReady && !localPaused && !playingAcrossDisconnect
        if (firstState) playingAcrossDisconnect = false
        var madeChange = false
        val pauseChanged = !keepLocalPlay && !localWins && (paused != getGlobalPaused() || paused != localPaused)
        val diff = current - position
        if (firstState) madeChange = initPlayerState(position, paused, observed, setBy, applyPause = !keepLocalPlay && !localWins) || madeChange
        globalPaused = paused
        globalPosition = if (emptyRoomDefault && current > 0.0) current else position
        lastGlobalUpdate = clock.now()
        if (doSeek) madeChange = serverSeeked(position, setBy, observed) || madeChange
        if (diff > settings.rewindThreshold && !doSeek && settings.rewindOnDesync && !(emptyRoomDefault && current > 0.0)) {
            madeChange = rewindDueToTimeDifference(position, setBy, observed) || madeChange
        }
        if (!doSeek && !paused && settings.slowOnDesync) madeChange = slowDownToCoverTimeDifference(diff, setBy) || madeChange
        if (!paused && pauseChanged) madeChange = serverUnpaused(setBy, observed) || madeChange
        else if (paused && pauseChanged) madeChange = serverPaused(setBy, observed) || madeChange
        if (keepLocalPlay) madeChange = publishPlayPressedBeforeFirstState() || madeChange
        return madeChange
    }

    private fun initPlayerState(position: Double, paused: Boolean, observed: Long, setBy: String? = null, applyPause: Boolean = true): Boolean {
        if (!playerReady) return false
        val current = getPlayerPosition()
        if (position == 0.0 && (setBy == null || setBy == host.username) && current > 0.0) {
            globalPosition = current
            if (applyPause) setPlayerPaused(paused, observed)
            return applyPause
        }
        if (!applyPause) return false
        setPosition(position, observed)
        setPlayerPaused(paused, observed)
        return true
    }

    /**
     * The user pressed play before any server State. The room is still the untouched pause at 0, so the press is the
     * thing to publish, under the same readiness and rewind rules as a press that lands after the first State.
     */
    private fun publishPlayPressedBeforeFirstState(): Boolean {
        if (recentlyRewound() && globalPaused && !recentlyAdvanced()) {
            setPlayerPaused(true)
            playerPaused = true
            return true
        }
        if (!instaplayConditionsMet()) {
            setPlayerPaused(true)
            playerPaused = true
            host.changeReadyState(true, manuallyInitiated = true)
            host.notify("You are ready. Waiting for the others; press play again to start anyway.")
            return true
        }
        host.changeReadyState(!getPlayerPaused(), manuallyInitiated = false)
        host.sendState(getPlayerPosition(), false, false, null, true)
        playerPaused = false
        return true
    }

    private fun serverSeeked(position: Double, setBy: String?, observed: Long): Boolean {
        if (host.username == setBy) return false
        val before = getPlayerPosition()
        setPosition(position, observed)
        // A new file starting at 0 also arrives as a seek; "jumped from 00:00 to 00:00" would only be noise.
        if (abs(before - position) > Constants.SEEK_THRESHOLD) {
            host.notify("${setBy ?: "Someone"} jumped from ${formatTime(before)} to ${formatTime(position)}")
        }
        return true
    }

    private fun rewindDueToTimeDifference(position: Double, setBy: String?, observed: Long): Boolean {
        if (host.username == setBy) return false
        if (position == 0.0 && (setBy == null || setBy == host.username)) return false
        setPosition(position, observed)
        host.notify("Rewinded due to time difference with ${setBy ?: "the room"}")
        return true
    }

    private fun slowDownToCoverTimeDifference(diff: Double, setBy: String?): Boolean {
        if (settings.slowdownThreshold < diff && !speedChanged) {
            if (host.username == setBy) return false
            player.setSpeed(Constants.SLOWDOWN_RATE)
            speedChanged = true
            return true
        } else if (speedChanged && diff < Constants.SLOWDOWN_RESET_THRESHOLD) {
            player.setSpeed(1.0)
            speedChanged = false
            return true
        }
        return false
    }

    private fun serverUnpaused(setBy: String?, observed: Long): Boolean {
        setPlayerPaused(false, observed)
        if (setBy != null && setBy != host.username) host.notify("$setBy unpaused")
        return true
    }

    private fun serverPaused(setBy: String?, observed: Long): Boolean {
        if (host.username != setBy && !(getGlobalPosition() == 0.0 && setBy == null)) {
            setPosition(getGlobalPosition(), observed)
        }
        setPlayerPaused(true, observed)
        if (setBy != null && setBy != host.username) host.notify("$setBy paused at ${formatTime(getGlobalPosition())}")
        return true
    }

    // --- File switching -------------------------------------------------------

    /**
     * Call once the player has loaded a new file.
     * With [resetPosition] (a playlist switch) playback starts from 0 for everyone, as in Syncplay: a spot this device
     * remembers ([initialPosition]) isn't the room's, so it's ignored. Otherwise the player jumps to the room's
     * position, or to [initialPosition] (or where it already is) while the room has none to give.
     */
    fun onFileLoaded(resetPosition: Boolean, initialPosition: Double = 0.0) {
        fileReady = true
        val now = clock.now()
        // Sample together. A play can land on another thread before the calls below; pausing from this
        // older sample would undo it, and under load that thread runs before this one continues.
        val observed = player.externalRevision
        val playPressed = player.isFileLoaded && !player.isPaused && player.externalRevision == observed
        lastFileLoadTime = now
        val current = if (player.isFileLoaded) max(player.position, 0.0) else 0.0
        val pos = if (initialPosition > 0.0) initialPosition else if (current > 0.0) current else 0.0
        if (resetPosition) {
            resetIgnoreUntil = now + Constants.NEWFILE_IGNORE_TIME
            seekForFile(0.0)
            lastRewindTime = now
            if (lastGlobalUpdate != null && !playPressed) pauseIfStill(globalPaused, observed)
        } else if (lastGlobalUpdate != null && !playPressed) {
            val global = getGlobalPosition()
            seekForFile(if (global > 0.0) global else pos)
            pauseIfStill(getGlobalPaused(), observed)
        } else if (pos > 0.0 && !playPressed) {
            seekForFile(pos)
        }
        if (lastPlayerUpdate != null) lastPlayerUpdate = now
        // The room's pause wins for now; the press counts once the switch can no longer be mistaken for it.
        val playingNow = player.isFileLoaded && !player.isPaused
        unpauseAt = if ((playPressed || playingNow) && lastGlobalUpdate != null && getGlobalPaused()) now + REWIND_GUARD_AFTER_LOAD + 0.1 else null
        if (playWhenReady) {
            playWhenReady = false
            startPlayNowOrAfterGuard()
        }
    }

    /**
     * Starts playback as a local play, even when the room is paused. Used when "Instantly start playing
     * after adding to playlist" switches to the new entry: the file opens paused, and [onFileLoaded]
     * then applies the room's pause, so a switch alone never unpauses.
     *
     * A play inside the rewind guard after a file switch is held until that guard ends, the same way a
     * press while the file was opening is. Readiness still applies: if the room is waiting on others,
     * this marks ready instead of starting, like pressing play.
     */
    fun requestPlay() {
        if (!playerReady) {
            playWhenReady = true
            return
        }
        startPlayNowOrAfterGuard()
    }

    private fun startPlayNowOrAfterGuard() {
        if (!playerReady || !player.isPaused) return
        val loaded = lastFileLoadTime
        val readyAt = if (loaded != null) loaded + REWIND_GUARD_AFTER_LOAD + 0.1 else clock.now()
        if (lastGlobalUpdate != null && getGlobalPaused() && clock.now() < readyAt) {
            unpauseAt = readyAt
        } else {
            player.setPaused(false)
        }
    }

    /** Applies [paused] only if the player is still the one observed at [observed]. */
    private fun pauseIfStill(paused: Boolean, observed: Long) {
        if (!playerReady) return
        player.setPausedWhen(paused, observed)
    }

    /**
     * Moves the player for a file that just loaded and takes [position] as where it now is. The player flags this seek
     * as not the user's, and [updatePlayerStatus] puts any such jump down to the room's position, so unless it's
     * recorded here the engine would go on reporting the room's position while the player is really at [position].
     */
    private fun seekForFile(position: Double) {
        player.seek(position)
        playerPosition = position
    }

    /** Call when the player starts opening a new file; it's ignored until [onFileLoaded]. */
    fun onFileLoading() {
        fileReady = false
        unpauseAt = null
        playWhenReady = false
    }

    fun markAdvanced() {
        lastAdvanceTime = clock.now()
    }

    // --- Helpers ----------------------------------------------------------------

    private fun setPosition(position: Double, observed: Long? = null) {
        val now = clock.now()
        if (lastPlayerUpdate != null) lastPlayerUpdate = now
        val rewound = lastRewindTime
        if (rewound != null && abs(now - rewound) < 1.0 && position > 5) return
        if (!playerReady) return
        if (observed != null) player.seekWhen(max(position, 0.0), observed) else player.seek(max(position, 0.0))
    }

    private fun setPlayerPaused(paused: Boolean, observed: Long? = null) {
        if (!playerReady) return
        if (lastPlayerUpdate != null && !paused) lastPlayerUpdate = clock.now()
        if (paused && speedChanged) {
            player.setSpeed(1.0)
            speedChanged = false
        }
        if (observed != null) player.setPausedWhen(paused, observed) else player.setPaused(paused)
    }

    /**
     * Just after a rewind, a local pause or play is taken for the player settling, not the user. As in Syncplay, once
     * the file has loaded after the rewind this lasts only [REWIND_GUARD_AFTER_LOAD], else a play pressed as soon as a
     * switched file appears would be undone.
     */
    private fun recentlyRewound(): Boolean {
        val rewound = lastRewindTime ?: return false
        val loaded = lastFileLoadTime
        val t = if (loaded != null && loaded >= rewound) rewound - (Constants.RECENT_REWIND_THRESHOLD - REWIND_GUARD_AFTER_LOAD) else rewound
        return abs(clock.now() - t) < Constants.RECENT_REWIND_THRESHOLD
    }

    private fun recentlyAdvanced(): Boolean {
        val t = lastAdvanceTime ?: return false
        return clock.now() - t < Constants.AUTOPLAY_DELAY + 5
    }

    fun getPlayerPosition(): Double {
        val lpu = lastPlayerUpdate ?: return if (playerReady) max(player.position, 0.0) else if (lastGlobalUpdate != null) getGlobalPosition() else 0.0
        var position = playerPosition
        if (!playerPaused) position += clock.now() - lpu
        return position
    }

    fun getPlayerPaused(): Boolean {
        if (lastPlayerUpdate == null) return if (playerReady) player.isPaused else if (lastGlobalUpdate != null) getGlobalPaused() else true
        return playerPaused
    }

    fun getGlobalPosition(): Double {
        val lgu = lastGlobalUpdate ?: return 0.0
        var position = globalPosition
        if (!globalPaused) position += clock.now() - lgu
        return position
    }

    fun getGlobalPaused(): Boolean = if (lastGlobalUpdate == null) true else globalPaused

    private companion object {
        /** Seconds between "Only room operators can control playback" notices. */
        const val BLOCKED_NOTICE_INTERVAL = 10.0
        /** Seconds a rewind's guard lasts once the file has loaded after it (Syncplay's 5 s less 4.5). */
        const val REWIND_GUARD_AFTER_LOAD = 0.5
    }
}

fun formatTime(seconds: Double): String {
    val total = max(seconds, 0.0).toLong()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
