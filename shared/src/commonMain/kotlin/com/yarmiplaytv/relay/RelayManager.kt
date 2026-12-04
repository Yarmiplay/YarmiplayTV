package com.yarmiplaytv.relay

import com.yarmiplaytv.Logger
import com.yarmiplaytv.local.LocalLibrary
import com.yarmiplaytv.media.FileNames
import com.yarmiplaytv.player.Player
import com.yarmiplaytv.sync.SyncController
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.RelayFile
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.syncplay.RoomUser
import com.yarmiplaytv.syncplay.SyncplayEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

/** What the relay is doing for the file that's playing, for the UI. */
data class RelayStatus(
    val fileName: String,
    /** Viewers who have the file loaded and can seed it. */
    val seeders: List<String>,
    val downloading: Boolean,
    val haveBytes: Long,
    val size: Long,
    val bytesPerSecond: Double?,
    val etaSeconds: Double?,
    /** Marked not ready until enough of the file is here to play through. */
    val waitingToPlay: Boolean,
    val complete: Boolean,
    val error: String?,
    /** A copy is being saved: the whole file downloads, then it's written where the user picked. */
    val saving: Boolean = false,
    /** The server is still writing the file ([com.yarmiplaytv.syncplay.GrowingMedia]): it streams, and its end grows. */
    val growing: Boolean = false,
    /** Growing with no known end: a live recording. */
    val live: Boolean = false,
) {
    /** Share of the file already in the cache, for the download bar. */
    val fraction: Float
        get() = if (size <= 0L) 0f else (haveBytes.toDouble() / size).toFloat().coerceIn(0f, 1f)

    /**
     * What to put on the player. Streaming replaces the loading card immediately, including before the file
     * opens, so a relayed file is not stuck on "Loading…". The download bar only shows until the file opens,
     * and once the video is loaded the status shares the controls bar instead of covering the video.
     */
    fun playbackHint(fileLoaded: Boolean): RelayHint = when {
        complete -> RelayHint.None
        downloading && !fileLoaded -> RelayHint.Downloading
        else -> RelayHint.Streaming
    }

    /**
     * The streaming line shares the controls. Before the file opens it stays up either way, so that wait is not a
     * blank screen; once the picture is playing it shows and hides with the controls.
     */
    fun streamingLineVisible(controlsVisible: Boolean, fileLoaded: Boolean): Boolean =
        playbackHint(fileLoaded) == RelayHint.Streaming && (controlsVisible || !fileLoaded)

    /** Short line for the player chip and the room list. Names the peer when we know who has the file. */
    val text: String
        get() {
            val via = seeders.takeIf { it.isNotEmpty() }?.joinToString(", ")?.let { "via $it" }
            return when {
                complete -> via?.let { "Relayed $it" } ?: "Relayed"
                live -> "Live"
                downloading -> buildString {
                    append(via?.let { "Downloading $it" } ?: "Downloading")
                    append(" · ${(haveBytes * 100 / size.coerceAtLeast(1))}%")
                    etaSeconds?.let { append(" · ${RelayPolicy.formatEta(it)} left") }
                }
                else -> via?.let { "Streaming $it" } ?: "Streaming"
            }
        }
}

enum class RelayHint { None, Streaming, Downloading }

/**
 * Where a saved copy of a relayed file goes. It's picked when the user asks, before the rest of the file is here;
 * [open] runs once it is, and [discard] removes what a failed save left behind. [label] names the copy in the feed.
 */
class SaveTarget(val label: String, val open: () -> OutputStream, val discard: () -> Unit = {})

/** When to stream, when to download, and when a download is far enough along to play. */
object RelayPolicy {
    /** Download when throughput is below this × the file's bitrate. */
    const val DOWNLOAD_BELOW = 1.3
    /** Go back to streaming when throughput is above this × the bitrate. */
    const val STREAM_ABOVE = 2.0
    const val MARGIN = 0.8

    /** Bytes per second the file plays at, or null without a duration. */
    fun bitrate(size: Long, duration: Double): Double? = if (size > 0 && duration > 0) size / duration else null

    /** [rate] is the measured bytes per second, null when the fetches idled (the network keeps up). */
    fun shouldDownload(rate: Double?, size: Long, duration: Double): Boolean {
        val bitrate = bitrate(size, duration) ?: return false
        return rate != null && rate < DOWNLOAD_BELOW * bitrate
    }

    fun shouldStream(rate: Double?, size: Long, duration: Double): Boolean {
        val bitrate = bitrate(size, duration) ?: return true
        return rate != null && rate > STREAM_ABOVE * bitrate
    }

    /** `(size - have) / rate <= (duration - position) * 0.8`: the rest arrives before playback gets there. */
    fun canPlayThrough(size: Long, have: Long, rate: Double?, duration: Double, position: Double): Boolean {
        val remaining = size - have
        if (remaining <= 0) return true
        if (rate == null || rate <= 0 || duration <= 0) return false
        return remaining / rate <= (duration - position) * MARGIN
    }

    fun eta(size: Long, have: Long, rate: Double?): Double? =
        rate?.takeIf { it > 0 }?.let { (size - have).coerceAtLeast(0) / it }

    /** How much of the start of the playlist's next file to fetch ahead: about [PREFETCH_SECONDS] of it. */
    fun prefetchBytes(size: Long, duration: Double): Long {
        val wanted = bitrate(size, duration)?.let { (it * PREFETCH_SECONDS).toLong() } ?: PREFETCH_DEFAULT
        return wanted.coerceIn(PREFETCH_MIN, PREFETCH_MAX).coerceAtMost(size)
    }

    const val PREFETCH_SECONDS = 60
    const val PREFETCH_MIN = 16L shl 20
    const val PREFETCH_MAX = 96L shl 20
    private const val PREFETCH_DEFAULT = 32L shl 20
    /** The end of the file too: players read an index there (Matroska cues, an MP4 moov written last) when opening. */
    const val PREFETCH_TAIL = 4L shl 20

    fun formatEta(seconds: Double): String = when {
        seconds < 60 -> "less than a minute"
        seconds < 3600 -> "about ${(seconds / 60).toInt() + 1} min"
        else -> "about ${(seconds / 3600).toInt()} h ${((seconds % 3600) / 60).toInt()} min"
    }
}

/**
 * The room's file relay on a YarmiplayServerTV: offers and serves this device's copies of playlist files, and
 * plays files only other viewers have through a local cache. Idle on other servers (the room never has a session).
 */
class RelayManager(
    private val scope: CoroutineScope,
    private val sync: SyncController,
    private val player: Player,
    local: LocalLibrary,
    cacheDir: File,
    /** Whether this device offers its files to the room; viewing relayed files works either way. */
    sharing: Flow<Boolean> = flowOf(true),
    /** Max cache bytes (e.g. from Settings > Media pre-download cache limit), clamped to half of usable free space. */
    cacheLimitBytes: () -> Long = { RelayCache.defaultCap(File(cacheDir, "relay")) },
) {
    private val http = relayHttpClient()
    private val cache by lazy {
        val dir = File(cacheDir, "relay")
        RelayCache(dir, capBytes = {
            minOf(cacheLimitBytes(), (dir.usableSpace / 2).coerceAtLeast(256L shl 20))
        })
    }
    private val proxy = RelayProxy(scope)
    private val offers = RelayOffers(scope, sync, local, sharing)
    private val uploader = RelayUploader(scope, sync, local, offers, http)

    private val transfers = ConcurrentHashMap<String, RelayTransfer>()
    private val stateLock = Any()
    @Volatile private var current: RelayTransfer? = null
    @Volatile private var currentEntry: RelayFile? = null
    @Volatile private var currentUrl: String? = null
    private var notReadyByUs = false
    private var lastRoom: String? = null
    /** Refreshes the download bar as blocks land. The stream-or-download choice stays on [tick]. */
    private var progressJob: Job? = null
    /** The playlist's next file, fetched ahead of time ([prefetch]). */
    @Volatile private var prefetching: RelayTransfer? = null
    /** The transfer being saved; it downloads in full whatever the network speed. */
    @Volatile private var saving: RelayTransfer? = null
    private var saveJob: Job? = null

    private val _status = MutableStateFlow<RelayStatus?>(null)
    val status: StateFlow<RelayStatus?> = _status.asStateFlow()

    /** The room's relay list; changes when seeders come and go. */
    val files: Flow<List<RelayFile>> = sync.room.map { it.yarmiplay.relayFiles }.distinctUntilChanged()

    init {
        offers.start()
        uploader.start()
        scope.launch(Dispatchers.IO) { cache.trim() }
        scope.launch {
            sync.room.map { Triple(it.room, it.playlist, it.status) }.distinctUntilChanged().collect { (room, playlist, status) ->
                cleanup(room.takeIf { status != ConnectionStatus.DISCONNECTED }, playlist)
            }
        }
        scope.launch {
            player.state.map { it.url }.distinctUntilChanged().collect { url ->
                if (current != null && url != null && url != currentUrl) detach()
            }
        }
        scope.launch {
            sync.events.collect { event ->
                when (event) {
                    is SyncplayEvent.SessionEnded -> current?.let { t -> t.stop(); update() }
                    is SyncplayEvent.SessionStarted -> current?.let { t ->
                        if (!t.cache.complete || t.growing != null) t.start()
                        update()
                    }
                    else -> Unit
                }
            }
        }
        // A growing file's length (and whether it still grows) comes with each new list.
        scope.launch {
            files.collect { list ->
                for (entry in list) {
                    val media = entry.media ?: continue
                    transfers["${entry.quickHash}-${entry.size}"]?.growing?.update(media)
                }
            }
        }
        scope.launch {
            while (isActive) {
                delay(TICK_MS)
                tick()
            }
        }
    }

    /**
     * The relay entry for the room file [fileName]: same name, the size the room reports for it (if any), and
     * readable (someone seeds it or the server has all of it).
     */
    fun find(fileName: String): RelayFile? {
        val room = sync.room.value
        val users = room.users
        val files = room.yarmiplay.relayFiles
        val active = room.yarmiplay.relayActive
        // The room changes every second (positions), the users and relay files far less: answers stay good until
        // either list is replaced.
        synchronized(found) {
            if (found.users !== users || found.files !== files || found.active != active) {
                found.users = users
                found.files = files
                found.active = active
                found.answers.clear()
            }
            if (fileName in found.answers) return found.answers[fileName]
        }
        val answer = find(room, fileName)
        synchronized(found) {
            if (found.users === users && found.files === files && found.active == active) {
                if (found.answers.size >= MAX_FOUND) found.answers.clear()
                found.answers[fileName] = answer
            }
        }
        return answer
    }

    /** [find]'s answers for the room's current users and relay files. */
    private class Found {
        var users: List<RoomUser>? = null
        var files: List<RelayFile>? = null
        var active = false
        val answers = HashMap<String, RelayFile?>()
    }

    private val found = Found()

    /** Starts fetching [entry] and returns the URL the player opens. */
    suspend fun open(entry: RelayFile): String {
        Logger.i(TAG, "Opening ${entry.name}: ${entry.size} bytes, ${entry.sources} source(s), server has ${entry.cachedBytes}")
        val transfer = transferFor(entry)
        // Playing it now: the player's own reads come first.
        synchronized(stateLock) {
            transfer.stopPrefetch()
            if (prefetching === transfer) prefetching = null
            if (current !== transfer) detach()
            current = transfer
            currentEntry = entry
        }
        transfer.demand(0)
        transfer.start()
        val url = withContext(Dispatchers.IO) { proxy.url(transfer) }
        currentUrl = url
        watch(transfer)
        update()
        return url
    }

    /**
     * Plays a relay file the room list does not have, through the same local proxy as [open].
     * [sizeBytes] is the length already read from `/yarmiplay/files/<fileId>`.
     * [fileId] must be a single safe path segment; the existing file URL inserts it as-is.
     */
    suspend fun openDirect(fileId: String, name: String, sizeBytes: Long): String {
        if (sizeBytes <= 0) throw IOException("The server couldn't play that")
        val session = sync.session.value ?: throw IOException("The server isn't available")
        val entry = RelayFile(
            id = fileId,
            name = name.ifBlank { "video" },
            size = sizeBytes,
            duration = 0.0,
            quickHash = "",
            sources = 1,
            cachedBytes = 0,
            rate = 0,
        )
        val transfer = transferFor(entry, RelaySource(session, fileId))
        synchronized(stateLock) {
            transfer.stopPrefetch()
            if (prefetching === transfer) prefetching = null
            if (current !== transfer) detach()
            current = transfer
            currentEntry = entry
        }
        transfer.demand(0)
        transfer.start()
        val url = withContext(Dispatchers.IO) { proxy.url(transfer) }
        currentUrl = url
        watch(transfer)
        update()
        return url
    }

    /**
     * Fetches the start of [entry] (about a minute of it) and its last few MB into the cache ahead of time, so it opens
     * at once when the playlist gets to it. With [fullFile] = true, continues downloading the rest of the file at
     * lowest priority (`mode=prefetch&order=[order]`) so upcoming playlist entries are ready offline.
     */
    suspend fun prefetch(entry: RelayFile, order: Int = 1, fullFile: Boolean = false) {
        val transfer = transferFor(entry)
        val media = entry.media
        val ranges = if (media != null) {
            // Only the start of what exists (in whole blocks): a growing file has no end to read an index from.
            val head = RelayPolicy.prefetchBytes(media.length, 0.0)
            listOf(0L until head / RelayCache.BLOCK * RelayCache.BLOCK)
        } else {
            val head = RelayPolicy.prefetchBytes(entry.size, entry.duration)
            val tail = maxOf(head, entry.size - RelayPolicy.PREFETCH_TAIL)
            if (fullFile && head < tail) {
                listOf(0L until head, tail until entry.size, head until tail)
            } else {
                listOf(0L until head, tail until entry.size)
            }
        }
        val mode = if (sync.room.value.yarmiplay.capabilities.prefetch) "prefetch" else "download"
        synchronized(stateLock) {
            if (transfer === current) return
            if (transfer === prefetching && (!fullFile || transfer.cache.complete)) return
            prefetching?.stopPrefetch()
            prefetching = transfer
            Logger.i(TAG, "Prefetching ${entry.name} (order=$order, full=$fullFile): $ranges ($mode)")
            transfer.prefetch(ranges, mode, order = order)
        }
    }

    /** Pauses active background prefetching without deleting already-cached blocks. */
    fun pausePrefetch() {
        synchronized(stateLock) {
            prefetching?.stopPrefetch()
            prefetching = null
        }
    }

    /** True when the currently playing relay file is still incomplete and needs priority. */
    fun isCurrentIncomplete(): Boolean {
        val cur = current ?: return false
        return !cur.cache.complete
    }

    /** Cached fraction (`0f..1f`) of [entry], or null if not yet in cache. */
    fun cachedFraction(entry: RelayFile): Float? {
        val key = "${entry.quickHash}-${entry.size}"
        val cached = cache.get(key) ?: return null
        if (entry.size <= 0L) return null
        return if (cached.complete) 1f else (cached.cachedBytes.toDouble() / entry.size).toFloat().coerceIn(0f, 1f)
    }

    /** Total bytes currently held in the relay disk cache. */
    fun cachedBytes(): Long = cache.totalBytes()

    private suspend fun transferFor(entry: RelayFile, direct: RelaySource? = null): RelayTransfer {
        val key = if (direct != null) "direct:${entry.id}:${entry.size}" else "${entry.quickHash}-${entry.size}"
        val media = entry.media
        transfers[key]?.takeIf { !it.cache.isDeleted && (it.growing != null) == (media != null) }?.let { t ->
            media?.let { t.growing?.update(it) }
            return t
        }
        val created = withContext(Dispatchers.IO) {
            val source = { direct ?: sourceFor(entry.quickHash, entry.size) }
            val index = media?.let { GrowingIndex(it, http, source) }
            RelayTransfer(key, entry.name, entry.size, cache.open(key, entry.size, partialBlocks = media != null), http, scope, index, source)
        }
        return synchronized(stateLock) {
            transfers[key]?.takeIf { !it.cache.isDeleted && (it.growing != null) == (media != null) }?.let { existing ->
                media?.let { existing.growing?.update(it) }
                existing
            } ?: created.also { transfers[key] = it }
        }
    }

    /** Moves the download bar as each block lands. The stream-or-download choice stays on [tick]. */
    private fun watch(transfer: RelayTransfer) {
        progressJob?.cancel()
        progressJob = scope.launch {
            transfer.cache.version.collect {
                if (current === transfer) update()
            }
        }
    }

    fun isRelayUrl(url: String?): Boolean = proxy.isProxyUrl(url)

    /** The finished cache file for a relay URL, so a seek preview can read it as a local file. */
    fun completeFile(url: String): String? = proxy.cachedPath(url)

    /** Withdraws a broken/incomplete local file from our relay offers. */
    fun markLocalUnreliable(uri: String) = offers.markUnreliable(uri)

    /**
     * Saves a copy of [fileName], the file that's playing, to [target]: downloads the rest of it, then copies it out
     * of the cache. Says in the room's feed how it went. Stops when another file starts playing.
     */
    fun save(fileName: String, target: SaveTarget) {
        val t = current?.takeIf { currentEntry?.name == fileName } ?: run {
            scope.launch(Dispatchers.IO) { runCatching { target.discard() } }
            sync.postLocal("Couldn't save $fileName: it stopped playing", isError = true)
            return
        }
        if (t.growing != null) {
            scope.launch(Dispatchers.IO) { runCatching { target.discard() } }
            sync.postLocal("Couldn't save $fileName: the server is still writing it", isError = true)
            return
        }
        saveJob?.cancel()
        saving = t
        t.setDownload(true)
        update()
        saveJob = scope.launch {
            val error = try {
                while (!t.cache.complete) {
                    if (current !== t || t.cache.isDeleted) throw IOException("it stopped playing")
                    withTimeoutOrNull(1_000) { t.cache.version.first { t.cache.complete || t.cache.isDeleted } }
                }
                withContext(Dispatchers.IO) { target.open().use { t.cache.copyTo(it) } }
                null
            } catch (e: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) { runCatching { target.discard() } }
                throw e
            } catch (e: IOException) {
                e.message ?: "couldn't write the file"
            } catch (e: SecurityException) {
                "no permission to write there"
            } finally {
                if (saving === t) {
                    saving = null
                    update()
                }
            }
            if (error == null) {
                Logger.i(TAG, "Saved $fileName as ${target.label}")
                sync.postLocal("Saved a copy of $fileName as ${target.label}")
            } else {
                Logger.w(TAG, "Saving $fileName failed: $error")
                withContext(Dispatchers.IO) { runCatching { target.discard() } }
                sync.postLocal("Couldn't save $fileName: $error", isError = true)
            }
        }
    }

    /** Stops saving; the file goes back to streaming when the network keeps up. */
    fun cancelSave() {
        val t = saving ?: return
        saveJob?.cancel()
        saveJob = null
        saving = null
        sync.postLocal("Stopped saving ${currentEntry?.name ?: t.name}")
        update()
    }

    fun close() {
        progressJob?.cancel()
        progressJob = null
        transfers.values.forEach { it.stop() }
        uploader.cancelAll()
        proxy.close()
    }

    private fun sourceFor(quickHash: String, size: Long): RelaySource? {
        val session = sync.session.value ?: return null
        val file = sync.room.value.yarmiplay.relayFiles.firstOrNull { it.quickHash == quickHash && it.size == size } ?: return null
        return RelaySource(session, file.id)
    }

    private fun detach() {
        progressJob?.cancel()
        progressJob = null
        current?.stop()
        current = null
        currentEntry = null
        currentUrl = null
        notReadyByUs = false
        _status.value = null
    }

    private fun tick() {
        val t = current ?: return
        val entry = currentEntry ?: return
        val room = sync.room.value
        if (notReadyByUs && room.isReady == true) notReadyByUs = false
        if (t.growing != null) {
            // Its size is only a bound and its end grows: nothing to decide from throughput. The player waits at the
            // end of what exists like it does in any growing stream.
            readyAgain()
            val keep = setOfNotNull(t.key, prefetching?.key)
            scope.launch(Dispatchers.IO) { cache.trim(keep) }
            update()
            return
        }
        val duration = entry.duration.takeIf { it > 0 } ?: player.duration
        val own = t.rate()
        if (t.cache.complete) {
            if (t.downloading) t.setDownload(false)
            readyAgain()
        } else if (!t.downloading) {
            if (RelayPolicy.shouldDownload(own, entry.size, duration)) {
                t.setDownload(true)
                val rate = own ?: listRate(t)
                if (room.isReady == true && !RelayPolicy.canPlayThrough(entry.size, t.cache.cachedBytes, rate, duration, player.currentPosition())) {
                    sync.setReady(false, manuallyInitiated = false)
                    notReadyByUs = true
                }
            }
        } else {
            val rate = own ?: listRate(t)
            if (notReadyByUs && RelayPolicy.canPlayThrough(entry.size, t.cache.cachedBytes, rate, duration, player.currentPosition())) {
                readyAgain()
            }
            if (t !== saving && RelayPolicy.shouldStream(own, entry.size, duration)) {
                t.setDownload(false)
                readyAgain()
            }
        }
        val keep = setOfNotNull(t.key, prefetching?.key)
        scope.launch(Dispatchers.IO) { cache.trim(keep) }
        update()
    }

    private fun readyAgain() {
        if (!notReadyByUs) return
        notReadyByUs = false
        if (sync.room.value.isReady == false) sync.setReady(true, manuallyInitiated = false)
    }

    private fun listRate(t: RelayTransfer): Double? =
        sync.room.value.yarmiplay.relayFiles.firstOrNull { "${it.quickHash}-${it.size}" == t.key }?.rate?.takeIf { it > 0 }?.toDouble()

    private fun update() {
        val t = current ?: return
        val entry = currentEntry ?: return
        val room = sync.room.value
        val rate = t.rate() ?: listRate(t)
        val growing = t.growing?.state?.value
        if (growing != null) {
            val have = t.cache.availableFrom(0).coerceAtMost(growing.length)
            _status.value = RelayStatus(
                fileName = entry.name,
                seeders = emptyList(),
                downloading = false,
                haveBytes = have,
                size = growing.length,
                bytesPerSecond = rate,
                etaSeconds = null,
                waitingToPlay = false,
                complete = growing.final && have >= growing.length,
                error = t.lastError,
                growing = growing.growing,
                live = growing.live && growing.growing,
            )
            return
        }
        val have = t.cache.cachedBytes
        _status.value = RelayStatus(
            fileName = entry.name,
            seeders = room.users.filter {
                it.yarmiplay && it.name != room.username &&
                    it.file?.let { f -> com.yarmiplaytv.syncplay.Filenames.same(f.name, entry.name) && (f.size <= 0 || f.size == entry.size) } == true
            }.map { it.name },
            downloading = t.downloading,
            haveBytes = have,
            size = entry.size,
            bytesPerSecond = rate,
            etaSeconds = if (t.downloading) RelayPolicy.eta(entry.size, have, rate) else null,
            waitingToPlay = notReadyByUs,
            complete = t.cache.complete,
            error = t.lastError.takeIf { !t.cache.complete },
            saving = t === saving,
        )
    }

    /**
     * Drops cached files when leaving the room, and files the playlist no longer has; the one playing stays
     * (it can keep playing from what's cached).
     */
    private fun cleanup(room: String?, playlist: List<String>) {
        val drop = synchronized(stateLock) {
            val roomChanged = room != lastRoom
            lastRoom = room
            val names = playlist.map { FileNames.baseName(it) }.toSet()
            val toDrop = transfers.entries.filter { (_, t) -> t !== current && (roomChanged || t.name !in names) }
                .associate { it.key to it.value }
            for ((key, t) in toDrop) {
                if (t === prefetching) prefetching = null
                t.stop()
                proxy.remove(t)
                transfers.remove(key, t)
            }
            toDrop
        }
        if (drop.isNotEmpty()) scope.launch(Dispatchers.IO) { drop.keys.forEach(cache::delete) }
    }

    companion object {
        private const val TAG = "RelayManager"
        private const val TICK_MS = 2_000L
        private const val MAX_FOUND = 256

        fun find(room: RoomState, fileName: String): RelayFile? {
            if (!room.yarmiplay.relayActive) return null
            val name = FileNames.baseName(fileName)
            val reportedSize = room.users.mapNotNull { u ->
                u.file?.takeIf { com.yarmiplaytv.syncplay.Filenames.same(it.name, name) && it.size > 0 }?.size
            }.maxOrNull()
            return room.yarmiplay.relayFiles
                .filter { com.yarmiplaytv.syncplay.Filenames.same(it.name, name) && it.readable && (reportedSize == null || it.size >= reportedSize) }
                .maxByOrNull { it.size }
        }
    }
}
