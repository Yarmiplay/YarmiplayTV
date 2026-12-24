package com.yarmiplaytv.sync

import com.yarmiplaytv.Logger
import com.yarmiplaytv.data.SettingsStore
import com.yarmiplaytv.libraries.LibraryActionResult
import com.yarmiplaytv.libraries.ServerLibraryOrigin
import com.yarmiplaytv.libraries.SoloLibraryQueue
import com.yarmiplaytv.libraries.SoloLibraryTrack
import com.yarmiplaytv.local.LocalFile
import com.yarmiplaytv.local.LocalLibrary
import com.yarmiplaytv.local.LocalMatcher
import com.yarmiplaytv.local.SeekOffers
import com.yarmiplaytv.media.CompositeMediaSource
import com.yarmiplaytv.media.EpisodeInfo
import com.yarmiplaytv.media.ExternalSubtitle
import com.yarmiplaytv.media.FileNames
import com.yarmiplaytv.media.MediaItem
import com.yarmiplaytv.media.MediaSource
import com.yarmiplaytv.media.PlayableMedia
import com.yarmiplaytv.media.preferredSidecar
import com.yarmiplaytv.media.server
import com.yarmiplaytv.player.Player
import com.yarmiplaytv.player.PlayerEvent
import com.yarmiplaytv.player.StreamTls
import com.yarmiplaytv.player.TrackType
import com.yarmiplaytv.relay.RelayManager
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.FileInfo
import com.yarmiplaytv.syncplay.Filenames
import com.yarmiplaytv.syncplay.RelayFile
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.syncplay.SyncplayClient
import com.yarmiplaytv.syncplay.SyncplayEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the player is (about to be) showing. */
data class NowPlaying(
    val title: String,
    val fileName: String,
    val sizeBytes: Long,
    val durationHint: Double,
    val url: String,
    val itemId: String? = null,
    /** Server items that are this file (whichever copy is streamed); playback is reported to each. */
    val copies: List<ServerCopy> = emptyList(),
    /** Which episode of which show this is, from the server or the file name; null for movies and unknown files. */
    val episode: EpisodeInfo? = null,
    /**
     * A file the server is still writing: the player's duration only covers what exists so far, so the room hears
     * [durationHint] instead, and positions in it aren't remembered (its timeline is new each time it is written).
     */
    val growing: Boolean = false,
    /** Station art for an audio item. Shown on the audio card; a video ignores it. */
    val artworkUrl: String? = null,
    /** The server says this file is audio, so the card covers the video surface before tracks arrive. */
    val audioOnly: Boolean = false,
)

/** The episode a file is, from its name (and folder, e.g. "Show/Season 2"), for files no server describes. */
fun episodeFromFile(fileName: String, directory: String? = null): EpisodeInfo? =
    FileNames.parseEpisode(fileName, directory)?.let { p ->
        EpisodeInfo(p.title, p.season, p.episode, p.year, seriesKey = "file/" + FileNames.normalize(p.title))
    }

sealed interface PlaylistStatus {
    data object Idle : PlaylistStatus
    data class Resolving(val fileName: String) : PlaylistStatus
    data class Loading(val fileName: String) : PlaylistStatus
    data class NotFound(val fileName: String, val reason: String) : PlaylistStatus
    data class Failed(val fileName: String, val reason: String) : PlaylistStatus
    /** The room picked a URL that isn't on a trusted domain; it only opens when the user says so. */
    data class Untrusted(val url: String, val domain: String?) : PlaylistStatus
}

/**
 * Keeps the room's shared playlist and the local player in step: when the room selects an entry
 * (or playback reaches the end and advances) the entry's filename is found in the media folders or
 * on the media servers ([MediaLocator]), played in mpv, reported to the room and marked ready — the
 * TV equivalent of the desktop client's media directories. While one entry plays, the next is looked up (and,
 * when only another viewer has it, its start fetched through the relay), so moving on starts at once.
 */
/**
 * When a playback position is worth writing to disk. The in-memory map updates every time;
 * the file does not.
 */
internal object SeekDisk {
    const val MIN_INTERVAL_MS = 5_000L
    const val JUMP_SECONDS = 8.0

    fun due(nowMs: Long, lastMs: Long, position: Double, lastPos: Double, sameFile: Boolean, force: Boolean): Boolean {
        if (force || !sameFile) return true
        if (lastPos.isNaN() || kotlin.math.abs(position - lastPos) >= JUMP_SECONDS) return true
        return nowMs - lastMs >= MIN_INTERVAL_MS
    }
}

class PlaylistController(
    private val scope: CoroutineScope,
    private val sync: SyncController,
    private val player: Player,
    private val mediaSource: StateFlow<MediaSource?>,
    private val local: LocalLibrary,
    private val locator: MediaLocator,
    private val relay: RelayManager? = null,
    private val settingsStore: SettingsStore? = null,
    private val shares: com.yarmiplaytv.network.NetworkLibrary? = null,
) {
    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()

    private val _status = MutableStateFlow<PlaylistStatus>(PlaylistStatus.Idle)
    val status: StateFlow<PlaylistStatus> = _status.asStateFlow()

    /** Set to true by the UI when the player screen should be brought up (e.g. room switched file). */
    private val _openPlayerRequests = MutableStateFlow(0)
    val openPlayerRequests: StateFlow<Int> = _openPlayerRequests.asStateFlow()

    /** Last [openPlayerRequests] value a UI acted on; outlives activities so old requests aren't replayed. */
    var handledPlayerRequests = 0

    var autoReady: Boolean = true
    var trustedDomains: List<String> = TrustedDomains.DEFAULT
    var onlySwitchToTrustedDomains: Boolean = true

    /** Settings > Playback, used when an auto-loaded sidecar is the first subtitle. */
    var subtitleLanguages: String = "eng,en"

    private val queuedSubs = mutableListOf<ExternalSubtitle>()
    private val forceSelect = mutableSetOf<String>()
    /** Subtitles dropped with a video, attached when that file's URL loads. */
    private val sidecarsForUrl = java.util.concurrent.ConcurrentHashMap<String, MutableList<ExternalSubtitle>>()

    /** Syncplay-style editing of the room's playlist (multi-select, shuffle, undo). */
    val shared = SharedPlaylist(scope, sync)

    private val seekPositions = java.util.concurrent.ConcurrentHashMap<String, Double>()
    private var previousMedia: NowPlaying? = null
    private var autoPlayJob: Job? = null

    fun getSeekPosition(fileName: String): Double = seekPositions[fileName.lowercase()] ?: 0.0

    /**
     * Where [media] opens. In a room a playlist switch ([resetPosition]) starts everyone at 0, as in Syncplay: a spot
     * this device remembers isn't the room's, and jumping there alone would leave this player somewhere the room
     * doesn't know about. Outside a room, and when a file is reopened without a switch (a reconnect), it resumes.
     */
    private fun startPosition(media: NowPlaying, resetPosition: Boolean): Double = when {
        media.growing -> 0.0
        resetPosition && sync.isActive -> 0.0
        else -> getSeekPosition(media.fileName)
    }

    private var seekDiskKey: String? = null
    private var seekDiskAt = 0L
    private var seekDiskPos = Double.NaN

    /**
     * Remembers [position] immediately. The settings file is rewritten at most every few seconds,
     * or at once for a seek or a pause: playback used to rewrite it on every position tick.
     */
    fun saveSeekPosition(fileName: String, position: Double, force: Boolean = false) {
        if (fileName.isBlank() || position <= 0.0) return
        val key = fileName.lowercase()
        seekPositions[key] = position
        val now = System.currentTimeMillis()
        if (!SeekDisk.due(now, seekDiskAt, position, seekDiskPos, sameFile = seekDiskKey == key, force = force)) return
        seekDiskKey = key
        seekDiskAt = now
        seekDiskPos = position
        settingsStore?.let { store ->
            scope.launch { store.saveSeekPosition(fileName, position) }
        }
    }

    /** [startAt]: where the file opens, the remembered spot or 0 (see [startPosition]). */
    private data class PendingLoad(val media: NowPlaying, val resetPosition: Boolean, val fromRoom: Boolean, val startAt: Double)

    private var pending: PendingLoad? = null
    /** Filename instant play is waiting to start, once that entry is the one loaded here. */
    private var pendingInstantPlay: String? = null
    /** The entry the room last asked this device to open. */
    private var requestedEntry: String? = null
    /** Opens the file that last failed to open again; see [retryFailed]. */
    private var retry: (() -> Unit)? = null
    /** Why a file last failed to open, without its name, for a problem report. */
    var lastError: String? = null
        private set
    /** Asks whether to play a file whose server's certificate couldn't be verified; another load takes it away. */
    private var certificateQuestion: Job? = null

    /**
     * Whether to play a file anyway when [host]'s HTTPS certificate couldn't be verified; set by the app (which asks
     * the user). False keeps the open error, as for any file that doesn't open.
     */
    var confirmUntrustedCertificate: suspend (host: String) -> Boolean = { false }

    /** The server's libraries (ghost libraries): Next episode and Rest of season look there when nothing else has the show. */
    var serverEpisodes: com.yarmiplaytv.libraries.ServerLibraryEpisodes? = null
    var serverLibraryActions: com.yarmiplaytv.libraries.ServerLibraryActions? = null
    /** Returns a local cached file path if the given server file was already pre-downloaded in full. */
    var preloadedFilePath: (fileName: String, sizeBytes: Long) -> String? = { _, _ -> null }
    private var resolveJob: Job? = null
    /** The room's entry whose search last gave up, until something else loads; [retryGivenUp] looks for it again. */
    private var givenUp: String? = null

    private data class Known(val playable: PlayableMedia, val copies: List<ServerCopy>)

    /** Items the user picked explicitly, so the room echo doesn't need a (possibly ambiguous) lookup. */
    private val knownPlayables = LinkedHashMap<String, Known>()

    /** Where the playlist's next entry was found ahead of time; used when the room gets to it. */
    private class Prepared(val fileName: String, val location: RoomLocation, val atMillis: Long)

    private var prepared: Prepared? = null
    /** The lookup of the next entry under way: an entry selected meanwhile waits for it instead of searching again. */
    private var preparing: Pair<String, Deferred<RoomLocation>>? = null
    /** Tracks to play on this device after the one that is playing, in order. */
    private val soloQueue = SoloLibraryQueue()
    private var advancingSolo = false

    init {
        settingsStore?.let { store ->
            scope.launch {
                val stored = store.allSeekPositions()
                stored.forEach { (name, pos) ->
                    seekPositions.putIfAbsent(name, pos)
                }
            }
        }
        scope.launch { sync.events.collect(::onSyncEvent) }
        scope.launch { player.events.collect(::onPlayerEvent) }
        scope.launch {
            var wasPaused = true
            var wasEof = false
            player.state.collect { st ->
                val pauseEdge = st.paused && !wasPaused
                wasPaused = st.paused
                val eof = st.fileLoaded && st.eofReached
                val eofEdge = eof && !wasEof
                wasEof = eof
                if (pending != null || !st.fileLoaded) return@collect
                val name = _nowPlaying.value?.takeUnless { it.growing }?.fileName
                if (name != null && st.position > 1.0) {
                    saveSeekPosition(name, st.position, force = pauseEdge)
                }
                if (eofEdge && _nowPlaying.value?.growing != true) advanceSoloQueue()
            }
        }
        // Once this entry is loading or playing, look up the next one; again when the playlist, the selection or the
        // relay's files change (a viewer who has it may have joined).
        scope.launch {
            combine(
                sync.room.map { Triple(it.status == ConnectionStatus.CONNECTED, it.playlist, it.playlistIndex) }.distinctUntilChanged(),
                _status.map { it is PlaylistStatus.Resolving }.distinctUntilChanged(),
                relay?.files ?: sync.room.map { it.yarmiplay.relayFiles }.distinctUntilChanged(),
            ) { room, busy, _ -> room to busy }.collectLatest { (_, busy) ->
                if (busy) return@collectLatest
                delay(PREPARE_DELAY_MS)
                prepareNext()
            }
        }
        // A viewer who has the room's file joining (or seeding it) makes "not found" playable,
        // and a larger (complete) relayed copy replaces a smaller (incomplete) local/server copy.
        scope.launch {
            sync.room.collect { room ->
                val missing = _status.value as? PlaylistStatus.NotFound
                if (missing != null && missing.fileName == room.currentPlaylistFile && findRelay(missing.fileName) != null) {
                    loadFromRoom(missing.fileName, resetPosition = false)
                    return@collect
                }
                val current = pending?.media ?: _nowPlaying.value ?: return@collect
                if (isRelayCopy(current)) return@collect
                if (isOutdatedByRelay(current.fileName, current.sizeBytes)) {
                    Logger.i(TAG, "Switching '${current.fileName}' from smaller copy (${current.sizeBytes} B) to larger relay copy")
                    if (player.isFileLoaded && player.currentPosition() > 1.0) {
                        saveSeekPosition(current.fileName, player.currentPosition())
                    }
                    knownPlayables.entries.removeAll { Filenames.same(it.key, current.fileName) && isOutdatedByRelay(current.fileName, it.value.playable.sizeBytes) }
                    loadFromRoom(current.fileName, resetPosition = false)
                }
            }
        }
    }

    private fun findRelay(fileName: String) = relay?.find(fileName) ?: locator.findRelay(fileName)

    private fun isRelayCopy(media: NowPlaying): Boolean =
        relay?.isRelayUrl(media.url) == true || media.url.startsWith("relay://")

    private fun RoomLocation.sizeBytes(): Long = when (this) {
        is RoomLocation.Local -> match.file.sizeBytes
        is RoomLocation.Server -> playable.sizeBytes
        is RoomLocation.Relay -> file.size
        is RoomLocation.Missing -> 0L
    }

    private fun isOutdatedByRelay(fileName: String, sizeBytes: Long): Boolean {
        if (sizeBytes <= 0) return false
        val relayed = findRelay(fileName) ?: return false
        return relayed.comparableSize > sizeBytes
    }

    private fun onSyncEvent(event: SyncplayEvent) {
        when (event) {
            is SyncplayEvent.Connected -> {
                val current = _nowPlaying.value
                if (current != null && !player.isFileLoaded) {
                    val savedPos = getSeekPosition(current.fileName)
                    Logger.i(TAG, "Reconnected with unloaded media '${current.fileName}'; restoring at $savedPos")
                    loadFromRoom(current.fileName, resetPosition = false)
                }
            }
            is SyncplayEvent.SwitchToPlaylistItem -> loadFromRoom(event.filename, event.resetPosition)
            is SyncplayEvent.AdvancePlaylist -> loadFromRoom(event.filename, resetPosition = true)
            else -> Unit
        }
    }

    private fun onPlayerEvent(event: PlayerEvent) {
        when (event) {
            is PlayerEvent.FileLoaded -> {
                val p = pending ?: return
                if (p.media.url != event.url) return
                pending = null
                val duration = if (p.media.growing) p.media.durationHint else event.duration.takeIf { it > 0 } ?: p.media.durationHint
                _status.value = PlaylistStatus.Idle
                val savedPos = p.startAt
                sync.reportFile(FileInfo(p.media.fileName, duration, p.media.sizeBytes), p.resetPosition, savedPos)
                // In a room the sync engine places the player (and keeps what it reports in step with it).
                if (savedPos > 0.0 && !sync.isActive) player.seek(savedPos)
                if (p.fromRoom && autoReady && sync.isActive) sync.setReady(true)
                // Sidecars remembered before the file opened (FTP, a dropped file) are added on this event.
                // The wait in attachSidecars covers anything discovered after the file is already open.
                // The file-loaded flag can still be posted when this event is already running. The event itself
                // means mpv has the file, so the sidecars are added now instead of being put back on the queue.
                if (queuedSubs.isNotEmpty()) flushSubs(fileIsOpen = true)
                val isAudio = FileNames.isAudio(p.media.fileName)
                val isEpisodeSwitch = previousMedia != null && (
                    previousMedia?.episode != null ||
                    p.media.episode != null ||
                    previousMedia?.fileName != p.media.fileName
                )
                previousMedia = p.media
                autoPlayJob?.cancel()
                if (!sync.isActive) {
                    if (isAudio) {
                        player.setPaused(false)
                    } else if (isEpisodeSwitch) {
                        autoPlayJob = scope.launch {
                            delay(2000)
                            player.setPaused(false)
                        }
                    } else {
                        player.setPaused(false)
                    }
                } else {
                    maybeStartInstantPlay()
                }
            }
            is PlayerEvent.EndFile -> {
                val p = pending ?: return
                if (event.url != null && event.url != p.media.url) return
                val host = event.untrustedHost
                if (host == null) {
                    failed(p, event.error)
                    return
                }
                certificateQuestion?.cancel()
                certificateQuestion = scope.launch {
                    val playAnyway = confirmUntrustedCertificate(host)
                    // Still the file to open (a room replaying its selection meanwhile leaves the same one).
                    val now = pending?.takeIf { it.media.url == p.media.url } ?: return@launch
                    if (!playAnyway) {
                        failed(now, event.error)
                        return@launch
                    }
                    Logger.i(TAG, "Playing '${now.media.fileName}' without checking $host's certificate")
                    StreamTls.allowUnverified(host)
                    reopen(now)
                }
            }
            is PlayerEvent.UninitiatedJump -> {
                val now = _nowPlaying.value ?: return
                if (event.url != null && event.url != now.url) return
                if (isRelayCopy(now)) return
                Logger.w(TAG, "Uninitiated jump in '${now.fileName}' (${event.from}s -> ${event.to}s)")
                locator.markLocalUntrusted(now.url)
                relay?.markLocalUnreliable(now.url)
                findRelay(now.fileName) ?: return
                if (event.from > 1.0) saveSeekPosition(now.fileName, event.from)
                knownPlayables.entries.removeAll { Filenames.same(it.key, now.fileName) }
                Logger.i(TAG, "Switching '${now.fileName}' to relay copy after uninitiated jump")
                loadFromRoom(now.fileName, resetPosition = false)
            }
            else -> Unit
        }
    }

    private fun failed(p: PendingLoad, error: String?) {
        pending = null
        dropInstantPlay(p.media.fileName)
        lastError = (error ?: "Playback failed").replace(p.media.fileName, "(file)")
        retry = {
            // The room's entry is looked up again: its server may have another address or copy by now.
            if (p.fromRoom && !Filenames.isUrl(p.media.fileName)) {
                loadFromRoom(p.media.fileName, p.resetPosition)
            } else {
                load(p.media, p.resetPosition, p.fromRoom, keepSoloQueue = true)
            }
        }
        _status.value = PlaylistStatus.Failed(p.media.fileName, error ?: "Playback failed")
        sync.postLocal("Could not play ${p.media.fileName}: $error", isError = true)
    }

    /** Opens the file [p] failed to open again, the way [load] did ([StreamTls] now lets its host's certificate pass). */
    private fun reopen(p: PendingLoad) {
        val media = p.media
        _status.value = PlaylistStatus.Loading(media.fileName)
        player.load(media.url, media.title, startPaused = true, startPosition = p.startAt)
        // The subtitles found for the first try are still queued; they're added once it's open.
        scope.launch {
            withTimeoutOrNull(20_000) {
                while (isActive && !(player.isFileLoaded && player.state.value.url == media.url)) delay(50)
            }
            if (_nowPlaying.value?.url == media.url && player.isFileLoaded) flushSubs()
        }
    }

    /** The entry after the selected one, as the room advances to it, or null when there's none (or a URL, or this one). */
    private fun nextEntry(room: RoomState): String? {
        if (room.status != ConnectionStatus.CONNECTED) return null
        val index = room.playlistIndex ?: return null
        val settings = sync.syncSettings
        val next = SyncplayClient.nextPlaylistIndex(room.playlist.size, index, settings.loopPlaylist, settings.loopSingleFile)
            ?.takeIf { it != index } ?: return null
        return room.playlist.getOrNull(next)?.takeUnless { Filenames.isUrl(it) }
    }

    /**
     * Looks up the playlist's next entry, so it starts at once when the room gets there; when only another viewer has
     * it, fetches its start through the relay. Nothing to do for entries picked here (already known) or URLs.
     */
    private suspend fun prepareNext() {
        val name = nextEntry(sync.room.value) ?: return
        if (knownPlayables.entries.any { Filenames.same(it.key, name) && !isOutdatedByRelay(name, it.value.playable.sizeBytes) }) return
        if (!locator.hasServers && !local.hasFolders && !locator.hasRelay(name)) return
        val fresh = prepared?.takeIf {
            Filenames.same(it.fileName, name) &&
                System.currentTimeMillis() - it.atMillis < PREPARED_MAX_AGE_MS &&
                !isOutdatedByRelay(name, it.location.sizeBytes())
        }
        // A relay entry can show up later (a viewer who has the file joins); found elsewhere (and not smaller) it won't get better.
        val location = if (fresh != null && fresh.location !is RoomLocation.Relay) {
            fresh.location
        } else {
            val lookup = preparing?.takeIf { Filenames.same(it.first, name) }?.second
                ?: scope.async { locate(name) }.also { preparing = name to it }
            lookup.await().also { if (preparing?.second === lookup) preparing = null }
        }
        if (location is RoomLocation.Missing) {
            prepared = null
            return
        }
        if (fresh?.location != location) Logger.i(TAG, "Prepared the next entry '$name': ${location.describe()}")
        prepared = Prepared(name, location, fresh?.atMillis ?: System.currentTimeMillis())
        if (location is RoomLocation.Relay) relay?.prefetch(location.file)
    }

    private suspend fun locate(fileName: String): RoomLocation = try {
        locator.locateForRoom(fileName)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        RoomLocation.Missing(e.message ?: "Lookup failed")
    }

    /** What was found for [filename] ahead of time, or the lookup still under way; null when it wasn't prepared. */
    private fun takePrepared(filename: String): Deferred<RoomLocation>? {
        prepared?.takeIf { Filenames.same(it.fileName, filename) }?.let { p ->
            prepared = null
            if (System.currentTimeMillis() - p.atMillis < PREPARED_MAX_AGE_MS && !isOutdatedByRelay(filename, p.location.sizeBytes())) {
                return CompletableDeferred(p.location)
            }
        }
        return preparing?.takeIf { Filenames.same(it.first, filename) }?.second
    }

    private fun RoomLocation.describe(): String = when (this) {
        is RoomLocation.Local -> "in the media folders"
        is RoomLocation.Server -> "on ${playable.sourceKey}"
        is RoomLocation.Relay -> "through the relay"
        is RoomLocation.Missing -> "not found"
    }

    /**
     * Opens the room's entry [filename]. With [fresh] nothing found earlier is reused: the media folders are indexed
     * again and searched first, then the media servers. [quiet] leaves out the chat message when it isn't found.
     */
    private fun loadFromRoom(filename: String, resetPosition: Boolean, fresh: Boolean = false, quiet: Boolean = false) {
        resolveJob?.cancel()
        givenUp = null
        // The room moved on from the entry instant play was waiting for: opening it again later must not unpause
        // everyone. An older selection that arrives before the room has switched to that entry doesn't count.
        requestedEntry?.takeUnless { Filenames.same(it, filename) }?.let(::dropInstantPlay)
        requestedEntry = filename
        _openPlayerRequests.value++
        if (Filenames.isUrl(filename)) {
            if (onlySwitchToTrustedDomains && !TrustedDomains.isTrusted(filename, trustedDomains)) {
                _status.value = PlaylistStatus.Untrusted(filename, TrustedDomains.domainOf(filename))
                sync.postLocal("Not opening $filename: it isn't on a trusted domain", isError = true)
                return
            }
            load(urlNowPlaying(filename), resetPosition, fromRoom = true)
            return
        }
        if (fresh) {
            if (prepared?.let { Filenames.same(it.fileName, filename) } == true) prepared = null
        } else {
            knownPlayables.entries.firstOrNull { Filenames.same(it.key, filename) }?.value
                ?.takeUnless { isOutdatedByRelay(filename, it.playable.sizeBytes) }
                ?.let {
                    load(it.playable.toNowPlaying(it.copies), resetPosition, fromRoom = true)
                    return
                }
            takePrepared(filename)?.let { ahead ->
                _status.value = PlaylistStatus.Resolving(filename)
                resolveJob = scope.launch {
                    val found = ahead.await()
                    Logger.i(TAG, "'$filename' was prepared ahead: ${found.describe()}")
                    // Missing ahead of time may be there now (e.g. a viewer who has it joined): look again.
                    play(if (found is RoomLocation.Missing) locate(filename) else found, filename, resetPosition, quiet)
                }
                return
            }
        }
        if (!locator.hasServers && !local.hasFolders && !locator.hasRelay(filename)) {
            if (sync.room.value.yarmiplay.relayActive) {
                giveUp(filename, "Nobody in the room is sharing it yet", "Can't load '$filename': nobody in the room is sharing it yet", quiet)
            } else {
                giveUp(filename, "Connect a media server or add a media folder to auto-load playlist items", "Can't load '$filename': no media server or media folders", quiet)
            }
            return
        }
        _status.value = PlaylistStatus.Resolving(filename)
        resolveJob = scope.launch {
            if (fresh && local.hasFolders) local.refresh()
            play(locate(filename), filename, resetPosition, quiet)
        }
    }

    private fun giveUp(filename: String, reason: String, message: String, quiet: Boolean) {
        _status.value = PlaylistStatus.NotFound(filename, reason)
        givenUp = filename
        dropInstantPlay(filename)
        if (!quiet) sync.postLocal(message, isError = true)
    }

    private suspend fun play(found: RoomLocation, filename: String, resetPosition: Boolean, quiet: Boolean = false) {
        when (found) {
            is RoomLocation.Local -> {
                Logger.i(TAG, "Resolved '$filename' locally via ${found.match.kind} -> ${found.match.file.uri}")
                val playable = found.match.file.toPlayable()
                load(playable.toNowPlaying(), resetPosition, fromRoom = true)
                findCopies(playable)
            }
            is RoomLocation.Server -> {
                Logger.i(TAG, "Resolved '$filename' via ${found.matchedBy} -> ${found.playable.sourceKey}/${found.playable.itemId}, copies ${found.copies}")
                val np = found.playable.toNowPlaying(found.copies)
                val cached = preloadedFilePath(np.fileName, np.sizeBytes)
                if (cached != null) {
                    Logger.i(TAG, "Playing '$filename' from pre-downloaded cache: $cached")
                    load(np.copy(url = cached), resetPosition, fromRoom = true)
                } else {
                    load(np, resetPosition, fromRoom = true)
                }
            }
            is RoomLocation.Relay -> {
                Logger.i(TAG, "Resolved '$filename' via the room's file relay (${found.file.sources} source(s))")
                val url = relay?.open(found.file) ?: "relay://${found.file.id}/${found.file.name}"
                val name = found.file.name
                val growing = found.file.media != null
                load(
                    NowPlaying(name, name, found.file.size, found.file.duration, url, episode = episodeFromFile(name), growing = growing),
                    resetPosition,
                    fromRoom = true,
                )
            }
            is RoomLocation.Missing -> {
                // Something else was picked meanwhile (e.g. a manual pick while the player looked again).
                if (_status.value != PlaylistStatus.Resolving(filename)) return
                val servers = mediaSource.value?.let { s -> if (s is CompositeMediaSource && s.sources.size > 2) "your media servers" else s.displayName }
                val where = listOfNotNull(servers, "your media folders".takeIf { local.hasFolders }).joinToString(" or ")
                giveUp(filename, found.reason, "'$filename' not found in $where", quiet)
            }
        }
    }

    private fun load(picked: NowPlaying, resetPosition: Boolean, fromRoom: Boolean, keepSoloQueue: Boolean = false) {
        soloQueue.onLoad(keepSoloQueue)
        // Copies may have been found since the caller took its snapshot.
        val media = knownPlayables[picked.fileName]?.takeIf { it.playable.url == picked.url && it.copies.size > picked.copies.size }
            ?.let { picked.copy(copies = it.copies) } ?: picked
        val alreadyLoading = pending?.media?.url == media.url && pending?.media?.sizeBytes == media.sizeBytes
        val alreadyLoaded = player.isFileLoaded &&
            _nowPlaying.value?.url == media.url &&
            _nowPlaying.value?.sizeBytes == media.sizeBytes &&
            Filenames.same(_nowPlaying.value?.fileName.orEmpty(), media.fileName)
        givenUp = null
        // Picking another file on this device takes the place of the one instant play was waiting for.
        if (!fromRoom) pendingInstantPlay?.takeUnless { Filenames.same(it, media.fileName) }?.let(::dropInstantPlay)
        if (pending?.media?.url != media.url) certificateQuestion?.cancel()
        val savedPos = startPosition(media, resetPosition)
        pending = PendingLoad(media, resetPosition, fromRoom, savedPos)
        // E.g. a reconnect replays the room's selection while a manual pick of the same file is opening,
        // or the exact same file is already playing.
        if (alreadyLoading || alreadyLoaded) {
            if (alreadyLoaded && !fromRoom && resetPosition) {
                player.seek(0.0)
            }
            if (alreadyLoaded) maybeStartInstantPlay()
            return
        }
        if (shares != null && !media.url.startsWith("http://127.0.0.1:")) shares.releasePlayback()
        _nowPlaying.value = media
        _status.value = PlaylistStatus.Loading(media.fileName)
        sync.reportLoading()
        val remembered = sidecarsForUrl.remove(media.url).orEmpty()
        synchronized(queuedSubs) {
            queuedSubs.clear()
            queuedSubs += remembered
        }
        forceSelect.retainAll(remembered.map { it.url }.toSet())
        player.load(media.url, media.title, startPaused = true, startPosition = savedPos)
        rememberSeekOffer(media)
        attachSidecars(media)
    }

    /** A subtitle the user opened or dropped. It is selected, and it stays on this device. */
    fun addExternalSubtitle(url: String, title: String, language: String?) {
        synchronized(queuedSubs) {
            queuedSubs += ExternalSubtitle(url, title, language)
            forceSelect += url
        }
        if (player.isFileLoaded) flushSubs()
    }

    /** Subtitles dropped or discovered beside the video at [url]; [select] picks them over embedded tracks. */
    fun rememberSidecars(url: String, subs: List<ExternalSubtitle>, select: Boolean = true) {
        if (subs.isEmpty()) return
        val list = sidecarsForUrl.getOrPut(url) { mutableListOf() }
        synchronized(list) { list += subs }
        if (select) forceSelect += subs.map { it.url }
    }

    private fun rememberSeekOffer(media: NowPlaying) {
        val item = media.itemId ?: return
        val key = media.copies.firstOrNull()?.sourceKey?.takeIf { it.isNotEmpty() } ?: return
        val url = media.url
        scope.launch {
            val frames = runCatching { mediaSource.value?.server(key)?.storedSeekFrames(item) }.getOrNull() ?: return@launch
            if (_nowPlaying.value?.url == url) SeekOffers.remember(url, frames)
        }
    }

    private fun attachSidecars(media: NowPlaying) {
        val url = media.url
        scope.launch {
            val found = discoverSubs(media)
            if (_nowPlaying.value?.url != url) return@launch
            synchronized(queuedSubs) { queuedSubs += found }
            withTimeoutOrNull(20_000) {
                while (isActive && !(player.isFileLoaded && player.state.value.url == url)) delay(50)
            }
            if (_nowPlaying.value?.url == url && player.isFileLoaded) flushSubs()
        }
    }

    private suspend fun discoverSubs(media: NowPlaying): List<ExternalSubtitle> = withContext(Dispatchers.IO) {
        val beside = runCatching { local.sidecarsBeside(media.url, media.fileName) }.getOrDefault(emptyList())
        val item = media.itemId
        val key = media.copies.firstOrNull()?.sourceKey
        val remote = if (item != null && !key.isNullOrEmpty() && item != media.url) {
            runCatching { mediaSource.value?.server(key)?.externalSubtitles(item) }.getOrNull().orEmpty()
        } else {
            emptyList()
        }
        val already = synchronized(queuedSubs) { queuedSubs.map { it.url }.toSet() }
        (beside + remote).filter { it.url !in already }
    }

    private fun flushSubs(fileIsOpen: Boolean = player.isFileLoaded) {
        val batch = synchronized(queuedSubs) {
            val copy = queuedSubs.toList()
            queuedSubs.clear()
            copy
        }
        if (batch.isEmpty()) return
        if (!fileIsOpen) {
            synchronized(queuedSubs) { queuedSubs.addAll(0, batch) }
            return
        }
        val selected = player.tracks.value.any { it.type == TrackType.SUBTITLE && it.selected }
        val pick = if (selected) null else preferredSidecar(batch.filter { it.url !in forceSelect }, subtitleLanguages)
        for (sub in batch) {
            val select = sub.url in forceSelect || sub == pick
            player.command("sub-add", sub.url, if (select) "select" else "auto", sub.title, sub.language.orEmpty())
            forceSelect.remove(sub.url)
        }
    }

    // --- User actions ------------------------------------------------------------------

    /**
     * Plays [item] for everyone: adds its real filename to the shared playlist (if needed) and
     * selects it; the local load happens when the server echoes the selection. Without a room
     * it just plays locally.
     */
    fun playInRoom(item: MediaItem) {
        val source = mediaSource.value ?: return
        scope.launch {
            val playable = runCatching { source.playable(item) }.getOrElse {
                sync.postLocal("Can't play ${item.name}: ${it.message}", isError = true)
                return@launch
            }
            val known = remember(playable)
            val client = sync.client
            if (client != null && sync.isActive) {
                client.playInRoom(playable.fileName)
            } else {
                _openPlayerRequests.value++
                load(known.toNowPlaying(), resetPosition = true, fromRoom = false)
            }
        }
    }

    /**
     * Plays [title] on this device, then each of [following] as that track ends.
     * The room playlist is not changed.
     */
    fun playSoloSequence(
        title: String,
        fileName: String,
        relayId: String,
        sizeBytes: Long,
        artworkUrl: String?,
        audioOnly: Boolean,
        following: List<SoloLibraryTrack>,
    ) {
        soloQueue.replace(following)
        playServerLibraryFile(title, fileName, relayId, sizeBytes, artworkUrl, audioOnly, keepSoloQueue = true)
    }

    /**
     * Plays a relay file a library request named, on this device only. The room playlist is not changed;
     * a room request is placed by the server itself.
     *
     * A live capture is a growing file. The room's relay list already says so (`media`). That file plays
     * through [RelayManager.open], the same path as a playlist entry, so the player gets the live playlist
     * of what has been written. A finished file has no `media` and keeps the direct open.
     */
    fun playServerLibraryFile(
        title: String,
        fileName: String,
        relayId: String,
        sizeBytes: Long,
        artworkUrl: String? = null,
        audioOnly: Boolean = false,
        keepSoloQueue: Boolean = false,
        startPlaying: Boolean = false,
    ) {
        val manager = relay
        if (manager == null) {
            soloQueue.clear()
            sync.postLocal("Can't play $title", isError = true)
            return
        }
        scope.launch {
            val playing = openLibraryPlayback(manager, title, fileName, relayId, sizeBytes, artworkUrl, audioOnly)
            if (playing == null) {
                sync.postLocal("Can't play $title", isError = true)
                if (keepSoloQueue) advanceSoloQueue() else soloQueue.clear()
                return@launch
            }
            // Outside a room the file starts by itself; a request left waiting would unpause a room joined later.
            if (startPlaying && sync.isActive) pendingInstantPlay = playing.fileName
            _openPlayerRequests.value++
            load(playing, resetPosition = true, fromRoom = false, keepSoloQueue = keepSoloQueue)
        }
    }

    /** Opens the relay file a library request named. Null when the relay cannot hand it over. */
    private suspend fun openLibraryPlayback(
        manager: RelayManager,
        title: String,
        fileName: String,
        relayId: String,
        sizeBytes: Long,
        artworkUrl: String?,
        audioOnly: Boolean,
    ): NowPlaying? {
        val listed = relayFile(relayId)
        val opened = if (listed?.media != null) {
            runCatching { manager.open(listed) }.map { url ->
                NowPlaying(
                    title = title.ifBlank { fileName },
                    fileName = fileName,
                    sizeBytes = listed.size,
                    durationHint = listed.duration,
                    url = url,
                    episode = episodeFromFile(fileName),
                    growing = true,
                    artworkUrl = artworkUrl,
                    audioOnly = audioOnly,
                )
            }
        } else {
            runCatching { manager.openDirect(relayId, fileName, sizeBytes) }.map { url ->
                NowPlaying(
                    title = title.ifBlank { fileName },
                    fileName = fileName,
                    sizeBytes = sizeBytes,
                    durationHint = 0.0,
                    url = url,
                    episode = episodeFromFile(fileName),
                    artworkUrl = artworkUrl,
                    audioOnly = audioOnly,
                )
            }
        }
        return opened.getOrNull()
    }

    /** Plays the next track queued on this device. One failure skips to the track after it. */
    private fun advanceSoloQueue() {
        if (advancingSolo || soloQueue.isEmpty()) return
        val actions = serverLibraryActions
        if (actions == null) {
            soloQueue.clear()
            return
        }
        advancingSolo = true
        scope.launch {
            try {
                while (!soloQueue.isEmpty()) {
                    val next = soloQueue.poll() ?: return@launch
                    when (val result = actions.play(next.libraryId, next.itemId)) {
                        is LibraryActionResult.Ready -> {
                            val manager = relay
                            if (manager == null) {
                                sync.postLocal("Can't play ${next.title}", isError = true)
                                continue
                            }
                            serverEpisodes?.remember(
                                result.name,
                                ServerLibraryOrigin(next.libraryId, next.parentId, next.itemId),
                            )
                            val playing = openLibraryPlayback(
                                manager,
                                next.title,
                                result.name,
                                result.relayId,
                                result.sizeBytes,
                                next.artworkUrl,
                                next.audioOnly,
                            )
                            if (playing == null) {
                                sync.postLocal("Can't play ${next.title}", isError = true)
                                continue
                            }
                            _openPlayerRequests.value++
                            load(playing, resetPosition = true, fromRoom = false, keepSoloQueue = true)
                            return@launch
                        }
                        is LibraryActionResult.Failed -> sync.postLocal(result.message, isError = true)
                        LibraryActionResult.Added -> Unit
                    }
                }
            } finally {
                advancingSolo = false
            }
        }
    }

    /**
     * The relay entry for [id]. The list is sent when the server registers the file, which can land just after
     * the ticket that names it, so a missing id is waited on briefly.
     */
    private suspend fun relayFile(id: String): RelayFile? {
        sync.room.value.yarmiplay.relayFiles.firstOrNull { it.id == id }?.let { return it }
        return withTimeoutOrNull(RELAY_LIST_WAIT_MS) {
            sync.room.first { room -> room.yarmiplay.relayFiles.any { it.id == id } }
                .yarmiplay.relayFiles.first { it.id == id }
        }
    }

    /** Plays locally and reports the file; if it's in the shared playlist the room follows. */
    fun playHere(item: MediaItem) {
        val source = mediaSource.value ?: return
        scope.launch {
            val playable = runCatching { source.playable(item) }.getOrElse {
                sync.postLocal("Can't play ${item.name}: ${it.message}", isError = true)
                return@launch
            }
            val known = remember(playable)
            _openPlayerRequests.value++
            load(known.toNowPlaying(), resetPosition = false, fromRoom = false)
        }
    }

    /** Plays a direct URL locally; Syncplay identifies streams by their URL. */
    fun playUrl(url: String) {
        _openPlayerRequests.value++
        load(urlNowPlaying(url), resetPosition = false, fromRoom = false)
    }

    /** Opens the untrusted URL the room picked, after the user agreed. */
    fun playUntrusted() {
        val status = _status.value as? PlaylistStatus.Untrusted ?: return
        load(urlNowPlaying(status.url), resetPosition = true, fromRoom = true)
    }

    private fun urlNowPlaying(url: String): NowPlaying {
        val name = url.substringBefore('?').substringAfterLast('/').let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
        return NowPlaying(title = name.ifEmpty { url }, fileName = url, sizeBytes = 0, durationHint = 0.0, url = url, episode = episodeFromFile(name))
    }

    /**
     * Whether this device can play a playlist entry without asking: a URL, a file picked here, or one in the
     * media folders. Entries that aren't may still be found on a media server when selected.
     */
    fun isAvailable(fileName: String): Boolean = isAvailable(fileName) { LocalMatcher.find(local.files.value, it) }

    /** [isAvailable] for many entries: [local] is an index of this device's files, built once for all of them. */
    fun isAvailable(fileName: String, local: LocalMatcher.Index): Boolean = isAvailable(fileName, local::find)

    private fun isAvailable(fileName: String, findLocal: (String) -> LocalMatcher.Match?): Boolean =
        Filenames.isUrl(fileName) ||
            knownPlayables.keys.any { Filenames.same(it, fileName) } ||
            findLocal(fileName) != null ||
            locator.hasRelay(fileName)

    /** Adds files from this device to the shared playlist in one edit, before index [at] or at the end, skipping ones already in it. */
    fun addLocalFilesToRoomPlaylist(uris: List<String>, at: Int? = null) {
        if (sync.client == null) {
            sync.postLocal("Join a Syncplay room to use the shared playlist", isError = true)
            return
        }
        scope.launch {
            val names = uris.map { uri -> remember(localPlayable(uri)).playable.fileName }
            reportAdded(names.size, shared.add(names, at))
        }
    }

    /** Adds stream URLs to the shared playlist in one edit; anything that isn't an http(s) URL is ignored. */
    fun addUrlsToRoomPlaylist(urls: List<String>): Int {
        val valid = urls.map { it.trim() }.filter { Filenames.isUrl(it) }
        if (valid.isNotEmpty()) reportAdded(valid.size, shared.add(valid))
        return valid.size
    }

    private fun reportAdded(requested: Int, added: Int) {
        val skipped = requested - added
        when {
            added == 0 && skipped > 0 -> sync.postLocal(if (skipped == 1) "That's already in the playlist" else "Those are already in the playlist")
            skipped > 0 -> sync.postLocal("Added $added to the playlist ($skipped already in it)")
            added > 0 -> sync.postLocal(if (added == 1) "Added 1 entry to the playlist" else "Added $added entries to the playlist")
        }
    }

    fun addToRoomPlaylist(item: MediaItem) {
        val source = mediaSource.value ?: return
        scope.launch {
            val playable = runCatching { source.playable(item) }.getOrElse {
                sync.postLocal("Can't add ${item.name}: ${it.message}", isError = true)
                return@launch
            }
            remember(playable)
            addFileNameToPlaylist(playable.fileName)
        }
    }

    /**
     * Queues [anchor] (when [includeAnchor] or [playAnchor]) and every later episode in the same season
     * into the room's shared playlist in a single undoable edit.
     */
    fun queueRestOfSeason(anchor: MediaItem, playAnchor: Boolean = false, includeAnchor: Boolean = true) {
        val source = mediaSource.value ?: return
        if (sync.client == null) {
            sync.postLocal("Join a Syncplay room to use the shared playlist", isError = true)
            return
        }
        if (addingAll) return
        addingAll = true
        scope.launch {
            try {
                val targetSource = source.server(anchor.sourceKey) ?: source
                val seasonList = runCatching { targetSource.seasonEpisodes(anchor.id) }.getOrDefault(emptyList())
                val anchorPlayable = seasonList.firstOrNull { it.itemId == anchor.id }
                    ?: runCatching { source.playable(anchor) }.getOrNull()
                if (anchorPlayable == null) {
                    sync.postLocal("Can't resolve ${anchor.name}", isError = true)
                    return@launch
                }
                remember(anchorPlayable)
                val remaining = selectRestOfSeason(seasonList, anchorPlayable, includeAnchor = includeAnchor || playAnchor)
                remaining.forEach(::remember)
                val names = remaining.map { it.fileName }
                if (names.isEmpty()) {
                    sync.postLocal("No remaining episodes in this season")
                    return@launch
                }
                if (playAnchor) {
                    shared.add(names)
                    sync.client?.playInRoom(anchorPlayable.fileName)
                    val extra = (names.size - 1).coerceAtLeast(0)
                    if (extra > 0) sync.postLocal("Queued $extra remaining episode${if (extra == 1) "" else "s"} of the season")
                } else {
                    reportAdded(names.size, shared.add(names))
                }
            } finally {
                addingAll = false
            }
        }
    }

    /**
     * Queues the next episode after [anchor] in the same season (skipping episodes already in the playlist,
     * so pressing it again queues the episode after that).
     */
    fun queueNextEpisode(anchor: MediaItem) {
        val source = mediaSource.value ?: return
        if (sync.client == null) {
            sync.postLocal("Join a Syncplay room to use the shared playlist", isError = true)
            return
        }
        if (addingAll) return
        addingAll = true
        scope.launch {
            try {
                val targetSource = source.server(anchor.sourceKey) ?: source
                val seasonList = runCatching { targetSource.seasonEpisodes(anchor.id) }.getOrDefault(emptyList())
                val anchorPlayable = seasonList.firstOrNull { it.itemId == anchor.id }
                    ?: runCatching { source.playable(anchor) }.getOrNull()
                if (anchorPlayable == null) {
                    sync.postLocal("Can't resolve ${anchor.name}", isError = true)
                    return@launch
                }
                val remaining = selectRestOfSeason(seasonList, anchorPlayable, includeAnchor = false)
                if (remaining.isEmpty()) {
                    sync.postLocal("No next episode found in this season")
                    return@launch
                }
                val nextName = pickNextEpisode(remaining.map { it.fileName }, sync.room.value.playlist)
                if (nextName == null) {
                    sync.postLocal("Remaining episodes of this season are already in the playlist")
                    return@launch
                }
                remaining.firstOrNull { Filenames.same(it.fileName, nextName) }?.let(::remember)
                reportAdded(1, shared.add(listOf(nextName)))
            } finally {
                addingAll = false
            }
        }
    }

    /**
     * Queues the next episode after the currently playing episode (Jellyfin, Plex, or local media folders).
     * Repeated presses skip already-queued episodes so you can queue one episode at a time.
     */
    fun queueNextEpisodeForCurrent() {
        val np = _nowPlaying.value ?: return
        if (sync.client == null) {
            sync.postLocal("Join a Syncplay room to use the shared playlist", isError = true)
            return
        }
        if (addingAll) return
        addingAll = true
        scope.launch {
            try {
                val names = resolveRestOfSeasonNames(np)
                if (names.isEmpty()) {
                    if (!queueFromServerLibrary(np, all = false)) sync.postLocal("No next episode found in this season")
                    return@launch
                }
                val nextName = pickNextEpisode(names, sync.room.value.playlist)
                if (nextName == null) {
                    sync.postLocal("Remaining episodes of this season are already in the playlist")
                    return@launch
                }
                reportAdded(1, shared.add(listOf(nextName)))
            } finally {
                addingAll = false
            }
        }
    }

    /**
     * Queues every remaining episode in the currently playing episode's season (works for Jellyfin, Plex,
     * and local media folders). Adds them after what's playing in a single undoable playlist edit.
     */
    fun queueRestOfSeasonForCurrent() {
        val np = _nowPlaying.value ?: return
        if (sync.client == null) {
            sync.postLocal("Join a Syncplay room to use the shared playlist", isError = true)
            return
        }
        if (addingAll) return
        addingAll = true
        scope.launch {
            try {
                val names = resolveRestOfSeasonNames(np)
                if (names.isEmpty()) {
                    if (!queueFromServerLibrary(np, all = true)) sync.postLocal("No remaining episodes found in this season")
                } else {
                    reportAdded(names.size, shared.add(names))
                }
            } finally {
                addingAll = false
            }
        }
    }

    /** Queues remaining local-folder episodes of the same show & season starting from [file]. */
    fun queueRestOfSeasonLocal(file: LocalFile, includeSelf: Boolean = true) {
        if (sync.client == null) {
            sync.postLocal("Join a Syncplay room to use the shared playlist", isError = true)
            return
        }
        val names = localRestOfSeason(file.name, file.directory, local.files.value, includeSelf)
        if (names.isEmpty()) {
            sync.postLocal("No remaining episodes found in this folder")
        } else {
            reportAdded(names.size, shared.add(names))
        }
    }

    /**
     * Next episode or Rest of season from the server's libraries: the server adds each one to the room's playlist,
     * as Add to room playlist does there. False when no library has the show, so the caller says nothing was found.
     */
    private suspend fun queueFromServerLibrary(np: NowPlaying, all: Boolean): Boolean {
        val finder = serverEpisodes ?: return false
        val actions = serverLibraryActions ?: return false
        val found = runCatching { finder.following(np.fileName, np.episode) }.getOrNull() ?: return false
        if (found.episodes.isEmpty()) {
            sync.postLocal(if (all) "No remaining episodes found in this season" else "No next episode found in this season")
            return true
        }
        val pending = com.yarmiplaytv.libraries.notYetQueued(found.episodes, sync.room.value.playlist, np.episode?.seriesName) { episodeFromFile(it) }
        if (pending.isEmpty()) {
            sync.postLocal("Remaining episodes of this season are already in the playlist")
            return true
        }
        val picks = if (all) pending else pending.take(1)
        sync.postLocal(if (picks.size == 1) "Asking the server to add the next episode…" else "Asking the server to add ${picks.size} episodes…")
        var added = 0
        for (item in picks) {
            when (val result = actions.addToPlaylist(found.libraryId, item.id)) {
                is com.yarmiplaytv.libraries.LibraryActionResult.Failed -> {
                    sync.postLocal(result.message, isError = true)
                    break
                }
                else -> added++
            }
        }
        if (added > 0) sync.postLocal(if (added == 1) "The server is adding 1 episode to the playlist" else "The server is adding $added episodes to the playlist")
        return true
    }

    private suspend fun resolveRestOfSeasonNames(np: NowPlaying): List<String> {
        // 1. Media server copy (Jellyfin / Plex)
        val serverCopy = np.copies.firstOrNull()
        val source = mediaSource.value
        if (serverCopy != null && source != null) {
            val srv = source.server(serverCopy.sourceKey) ?: source
            val seasonList = runCatching { srv.seasonEpisodes(serverCopy.itemId) }.getOrDefault(emptyList())
            if (seasonList.isNotEmpty()) {
                val anchor = seasonList.firstOrNull { it.itemId == serverCopy.itemId || Filenames.same(it.fileName, np.fileName) }
                val rest = if (anchor != null) {
                    selectRestOfSeason(seasonList, anchor, includeAnchor = false)
                } else {
                    val curEp = np.episode?.episode
                    if (curEp != null) seasonList.filter { (it.episode?.episode ?: -1) > curEp } else emptyList()
                }
                if (rest.isNotEmpty()) {
                    rest.forEach(::remember)
                    return rest.map { it.fileName }
                }
            }
        }
        // 2. Local media folders (matches files in the same folder & season with higher episode numbers)
        val localMatch = LocalMatcher.find(local.files.value, np.fileName)?.file
        if (localMatch != null) {
            return localRestOfSeason(localMatch.name, localMatch.directory, local.files.value, includeSelf = false)
        }
        return emptyList()
    }

    /** One season's episodes, in the order they are listed, as a single playlist edit. */
    private var addingAll = false

    fun addToRoomPlaylist(items: List<MediaItem>) {
        val source = mediaSource.value ?: return
        if (sync.client == null) {
            sync.postLocal("Join a Syncplay room to use the shared playlist", isError = true)
            return
        }
        val episodes = items.filter { it.isPlayable }
        if (episodes.isEmpty()) {
            sync.postLocal("Nothing to add", isError = true)
            return
        }
        if (addingAll) return
        addingAll = true
        scope.launch {
            try {
                val names = ArrayList<String>(episodes.size)
                var failed = 0
                for (item in episodes) {
                    val playable = runCatching { source.playable(item) }.getOrNull()
                    val name = item.fileName
                    when {
                        playable != null -> {
                            remember(playable)
                            names += playable.fileName
                        }
                        name != null -> names += name
                        else -> failed++
                    }
                }
                if (names.isEmpty()) {
                    sync.postLocal("Couldn't add those episodes", isError = true)
                    return@launch
                }
                reportAdded(names.size, shared.add(names))
                if (failed > 0) sync.postLocal("Couldn't add $failed", isError = true)
            } finally {
                addingAll = false
            }
        }
    }

    /** Manual pick after a failed lookup: play [item] as the substitute for the playlist entry. */
    fun resolveManually(item: MediaItem) {
        val status = _status.value as? PlaylistStatus.NotFound
        val source = mediaSource.value ?: return
        givenUp = null
        scope.launch {
            val playable = runCatching { source.playable(item) }.getOrElse {
                sync.postLocal("Can't play ${item.name}: ${it.message}", isError = true)
                return@launch
            }
            val known = remember(playable)
            if (status != null) knownPlayables[status.fileName] = known
            resolveJob?.cancel()
            _openPlayerRequests.value++
            load(known.toNowPlaying(), resetPosition = true, fromRoom = true)
        }
    }

    /**
     * Plays a file from this device. With [inRoom] (and a room) its filename becomes the room's
     * selection, so the others load their own copy; otherwise it only plays here and is reported.
     */
    fun playLocal(uri: String, inRoom: Boolean) {
        scope.launch {
            val known = try {
                remember(localPlayable(uri))
            } catch (e: Exception) {
                val name = com.yarmiplaytv.network.NetworkUris.fileName(uri) ?: uri.substringAfterLast('/')
                lastError = (e.message ?: "Couldn't open this file").replace(name, "(file)")
                retry = { playLocal(uri, inRoom) }
                _status.value = PlaylistStatus.Failed(name, e.message ?: "Couldn't open this file")
                _openPlayerRequests.value++
                return@launch
            }
            val client = sync.client
            if (inRoom && client != null && sync.isActive) {
                client.playInRoom(known.playable.fileName)
            } else {
                _openPlayerRequests.value++
                load(known.toNowPlaying(), resetPosition = inRoom, fromRoom = false)
            }
        }
    }

    fun addLocalToRoomPlaylist(uri: String) {
        scope.launch {
            val playable = localPlayable(uri)
            remember(playable)
            addFileNameToPlaylist(playable.fileName)
        }
    }

    /** Manual pick after a failed lookup: play a local file as the substitute for the playlist entry. */
    fun resolveManuallyLocal(uri: String) {
        val status = _status.value as? PlaylistStatus.NotFound
        givenUp = null
        scope.launch {
            val known = remember(localPlayable(uri))
            if (status != null) knownPlayables[status.fileName] = known
            resolveJob?.cancel()
            _openPlayerRequests.value++
            load(known.toNowPlaying(), resetPosition = true, fromRoom = true)
        }
    }

    private suspend fun localPlayable(uri: String): PlayableMedia {
        val library = shares
        if (library != null && com.yarmiplaytv.network.NetworkUris.isNetwork(uri)) {
            val opened = library.openForPlayback(uri)
            if (opened.sidecars.isNotEmpty()) rememberSidecars(opened.playbackUrl, opened.sidecars)
            return PlayableMedia(
                itemId = uri,
                url = opened.playbackUrl,
                fileName = opened.fileName,
                sizeBytes = opened.sizeBytes,
                durationSeconds = 0.0,
                title = opened.fileName,
                episode = episodeFromFile(opened.fileName),
            )
        }
        // A file already in a media folder keeps the name from that scan. describe() can fall back to a
        // document id, and then the subtitle beside it no longer matches.
        val indexed = local.files.value.firstOrNull { it.uri == uri }
        if (indexed != null) return indexed.toPlayable()
        return local.describe(uri).also(local::rememberOpened).toPlayable()
    }

    /** Adds one filename already known to the room. "Add current" and the classic room menu use this. */
    fun addFilenameToRoomPlaylist(fileName: String) {
        scope.launch { addFileNameToPlaylist(fileName) }
    }

    /**
     * Adds [fileName] to the room playlist. When "Instantly start playing after adding to playlist" is on,
     * the room switches to that entry in the same edit and playback starts, even if the room was paused.
     * Off, playback is left alone. One file at a time: a season or a dropped list does not come through here.
     */
    private suspend fun addFileNameToPlaylist(fileName: String) {
        if (sync.client == null) {
            sync.postLocal("Join a Syncplay room to use the shared playlist", isError = true)
            return
        }
        val instantPlay = settingsStore?.current()?.instantPlayAfterAdd == true
        val added = shared.addOrSelect(fileName, select = instantPlay)
        when (singlePlaylistAdd(added, instantPlay)) {
            SinglePlaylistAdd.ALREADY -> sync.postLocal("$fileName is already in the playlist")
            SinglePlaylistAdd.ADD, SinglePlaylistAdd.PLAY -> if (added) sync.postLocal("Added $fileName to the room playlist")
        }
        // Selecting the entry only switches the file. The new file opens paused, and the room's pause
        // is applied again when it loads, so instant play has to unpause once that entry is ready.
        if (instantPlay) {
            pendingInstantPlay = fileName
            maybeStartInstantPlay()
        }
    }

    /**
     * The room playlist entry [pendingInstantPlay] is loaded here: start it, even if the room is paused.
     * A different file still opening is left alone; [onPlayerEvent] tries again when that load finishes.
     */
    private fun maybeStartInstantPlay() {
        val want = pendingInstantPlay ?: return
        if (!sync.isActive) return
        val name = _nowPlaying.value?.fileName ?: return
        if (!Filenames.same(want, name) || !player.isFileLoaded) return
        pendingInstantPlay = null
        sync.requestPlay()
    }

    /** Instant play no longer waits for [fileName]. */
    private fun dropInstantPlay(fileName: String) {
        if (pendingInstantPlay?.let { Filenames.same(it, fileName) } == true) pendingInstantPlay = null
    }

    fun selectIndex(index: Int) = sync.client?.selectPlaylistIndex(index)

    /** The entry the next ([forward]) or previous button selects, or null when there's none or the room's operators decide. */
    fun skipTarget(room: RoomState, forward: Boolean): Int? {
        if (room.status != ConnectionStatus.CONNECTED || room.followsOperators) return null
        return skipTarget(room.playlist.size, room.playlistIndex, forward, sync.syncSettings.loopPlaylist)
    }

    /** Selects the playlist's next ([forward]) or previous entry for everyone in the room. */
    fun skip(forward: Boolean) {
        skipTarget(sync.room.value, forward)?.let(::selectIndex)
    }
    fun removeIndex(index: Int) = shared.remove(setOf(index))
    fun move(from: Int, to: Int) = shared.move(from, to)

    /** Asks the UI to show the player screen (e.g. back from the desktop's picture-in-picture window). */
    fun showPlayer() {
        _openPlayerRequests.value++
    }

    /** "Try again" on the card of a file that failed to open. */
    fun retryFailed() {
        if (_status.value !is PlaylistStatus.Failed) return
        retry?.invoke()
    }

    fun dismissStatus() {
        _status.value = PlaylistStatus.Idle
    }

    /**
     * The room's entry this device could look for again: the one whose search gave up, or the room's selection while
     * nothing of it plays here. Null for URLs, outside a room, and while a lookup or load is under way.
     */
    fun searchableEntry(): String? =
        searchableEntry(_status.value, sync.room.value, _nowPlaying.value?.fileName?.takeIf { player.isFileLoaded })

    /** Looks for [searchableEntry] again from scratch: the media folders (indexed again) first, then the media servers. */
    fun searchAgain(): Boolean = searchAgain(quiet = false)

    private fun searchAgain(quiet: Boolean): Boolean {
        val name = searchableEntry() ?: return false
        Logger.i(TAG, "Searching again for '$name'")
        loadFromRoom(name, resetPosition = false, fresh = true, quiet = quiet)
        return true
    }

    /** The player came back on screen: an entry whose search gave up is looked for again, without a second error message. */
    fun retryGivenUp(): Boolean {
        val name = givenUp ?: return false
        if (searchableEntry()?.let { Filenames.same(it, name) } != true) return false
        return searchAgain(quiet = true)
    }

    fun stop() {
        resolveJob?.cancel()
        certificateQuestion?.cancel()
        givenUp = null
        autoPlayJob?.cancel()
        previousMedia = null
        pending = null
        pendingInstantPlay = null
        requestedEntry = null
        _nowPlaying.value = null
        _status.value = PlaylistStatus.Idle
        player.stop()
        // Drop the FTP or SMB transfer. Leaving it open holds the server's session until the process is killed.
        shares?.releasePlayback()
        sync.reportFile(null, resetPosition = false)
    }

    /** Remembers a file the user picked here and starts looking for the same file on the other servers. */
    private fun remember(playable: PlayableMedia): Known {
        val known = Known(playable, MediaLocator.ownCopy(playable))
        knownPlayables[playable.fileName] = known
        while (knownPlayables.size > 200) knownPlayables.remove(knownPlayables.keys.first())
        findCopies(playable)
        return known
    }

    /** Fills in the server copies of [playable] once found; never delays or changes playback. */
    private fun findCopies(playable: PlayableMedia) {
        if (!locator.hasServers) return
        scope.launch {
            val copies = runCatching { locator.copiesOf(playable) }.getOrElse { return@launch }
            knownPlayables[playable.fileName]?.takeIf { it.playable.url == playable.url }?.let {
                knownPlayables[playable.fileName] = it.copy(copies = copies)
            }
            _nowPlaying.update { np -> if (np?.url == playable.url) np.copy(copies = copies) else np }
        }
    }

    private fun Known.toNowPlaying() = playable.toNowPlaying(copies)
    private fun PlayableMedia.toNowPlaying(copies: List<ServerCopy> = MediaLocator.ownCopy(this)) =
        NowPlaying(title, fileName, sizeBytes, durationSeconds, url, itemId, copies, episode = episode ?: episodeFromFile(fileName))
    private fun LocalFile.toPlayable() = PlayableMedia(
        itemId = uri, url = uri, fileName = name, sizeBytes = sizeBytes, durationSeconds = 0.0, title = name,
        episode = episodeFromFile(name, directory),
    )

    companion object {
        private const val TAG = "PlaylistController"
        /** Lets the selected entry start opening before the next one is looked up. */
        private const val PREPARE_DELAY_MS = 1_500L
        /** A lookup this old is done again: the servers' libraries may have changed. */
        private const val PREPARED_MAX_AGE_MS = 30 * 60 * 1000L
        /** How long a solo library play waits for the relay list to name its file. */
        private const val RELAY_LIST_WAIT_MS = 2_000L

        /** [searchableEntry] for a [status], the [room] and the file loaded here ([playingFileName], null when none). */
        fun searchableEntry(status: PlaylistStatus, room: RoomState, playingFileName: String?): String? {
            (status as? PlaylistStatus.NotFound)?.let { return it.fileName }
            if (status != PlaylistStatus.Idle || room.status != ConnectionStatus.CONNECTED) return null
            val name = room.currentPlaylistFile?.takeIf { it.isNotBlank() && !Filenames.isUrl(it) } ?: return null
            return name.takeUnless { playingFileName != null && Filenames.same(playingFileName, it) }
        }

        /** Next/previous among [size] entries from [index]; with [loop] the ends wrap around. Nothing selected yet: the first. */
        fun skipTarget(size: Int, index: Int?, forward: Boolean, loop: Boolean): Int? = when {
            size == 0 -> null
            index == null -> if (forward) 0 else null
            forward && index + 1 < size -> index + 1
            !forward && index > 0 -> index - 1
            loop && size > 1 -> if (forward) 0 else size - 1
            else -> null
        }

        /**
         * Slices [seasonEpisodes] from [anchor] to the end of the season. Falls back to [anchor] alone
         * if [seasonEpisodes] is empty and [includeAnchor] is true.
         */
        fun selectRestOfSeason(
            seasonEpisodes: List<PlayableMedia>,
            anchor: PlayableMedia,
            includeAnchor: Boolean,
        ): List<PlayableMedia> {
            if (seasonEpisodes.isEmpty()) return if (includeAnchor) listOf(anchor) else emptyList()
            val idx = seasonEpisodes.indexOfFirst { it.itemId == anchor.itemId || Filenames.same(it.fileName, anchor.fileName) }
            if (idx >= 0) {
                val start = if (includeAnchor) idx else idx + 1
                return if (start < seasonEpisodes.size) seasonEpisodes.subList(start, seasonEpisodes.size) else emptyList()
            }
            val anchorEp = anchor.episode?.episode ?: return if (includeAnchor) listOf(anchor) else emptyList()
            return seasonEpisodes.filter { ep ->
                val n = ep.episode?.episode ?: return@filter false
                if (includeAnchor) n >= anchorEp else n > anchorEp
            }
        }

        /** Finds sibling files in [allFiles] belonging to the same folder, series, and season at or after [anchorName]. */
        fun localRestOfSeason(
            anchorName: String,
            anchorDirectory: String?,
            allFiles: List<LocalFile>,
            includeSelf: Boolean,
        ): List<String> {
            val parsed = FileNames.parseEpisode(anchorName, anchorDirectory) ?: return if (includeSelf) listOf(anchorName) else emptyList()
            val anchorEp = parsed.episode ?: return if (includeSelf) listOf(anchorName) else emptyList()
            val anchorKey = FileNames.normalize(parsed.title)
            val siblings = allFiles.mapNotNull { file ->
                if (anchorDirectory != null && file.directory != anchorDirectory) return@mapNotNull null
                val ep = FileNames.parseEpisode(file.name, file.directory) ?: return@mapNotNull null
                val epNum = ep.episode ?: return@mapNotNull null
                if (FileNames.normalize(ep.title) != anchorKey) return@mapNotNull null
                if (parsed.season != null && ep.season != null && ep.season != parsed.season) return@mapNotNull null
                if (includeSelf) {
                    if (epNum < anchorEp) return@mapNotNull null
                } else {
                    if (epNum <= anchorEp) return@mapNotNull null
                }
                epNum to file.name
            }.sortedBy { it.first }.map { it.second }.distinctBy { it.lowercase() }
            return siblings
        }

        /** Picks the first episode from [remaining] not already present in [existingPlaylist], or null if all are queued. */
        fun pickNextEpisode(remaining: List<String>, existingPlaylist: List<String>): String? =
            remaining.firstOrNull { candidate -> existingPlaylist.none { Filenames.same(it, candidate) } }
    }
}
