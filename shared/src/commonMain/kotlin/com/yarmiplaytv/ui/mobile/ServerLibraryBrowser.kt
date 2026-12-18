package com.yarmiplaytv.ui.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.libraries.LibraryActionResult
import com.yarmiplaytv.libraries.collectAudioTracks
import com.yarmiplaytv.libraries.toSoloTrack
import com.yarmiplaytv.libraries.LibraryProgress
import com.yarmiplaytv.libraries.SERVER_LIBRARY_ADDED
import com.yarmiplaytv.libraries.SERVER_LIBRARY_ERROR
import com.yarmiplaytv.libraries.SERVER_LIBRARY_FINDING
import com.yarmiplaytv.sync.skipsItemChoices
import com.yarmiplaytv.libraries.ServerLibrary
import com.yarmiplaytv.libraries.ServerLibraryActions
import com.yarmiplaytv.libraries.ServerLibraryOrigin
import com.yarmiplaytv.libraries.ServerLibraryApi
import com.yarmiplaytv.libraries.ServerLibraryClient
import com.yarmiplaytv.libraries.ServerLibraryException
import com.yarmiplaytv.libraries.ServerLibraryItem
import com.yarmiplaytv.libraries.ServerLibraryKind
import com.yarmiplaytv.libraries.ServerLibraryPage
import com.yarmiplaytv.libraries.ServerLibraryPrep
import com.yarmiplaytv.libraries.ServerLibraryStyle
import com.yarmiplaytv.media.catchingLoad
import com.yarmiplaytv.libraries.continueWatchingFromFolder
import com.yarmiplaytv.libraries.continueWatchingPlan
import com.yarmiplaytv.libraries.ContinueWatchingSource
import com.yarmiplaytv.libraries.inferLibraryStyle
import com.yarmiplaytv.libraries.libraryPage
import com.yarmiplaytv.ui.nav.Screen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The presentation to draw. A style already chosen (the server's `style`, or the store) is kept inside a folder.
 * A list with no style yet is decided from [items], so an older server that omits `style` still opens a grid.
 */
fun Screen.ServerLibraries.resolvedStyle(items: List<ServerLibraryItem> = emptyList()): ServerLibraryStyle {
    if (!inferStyle || style != ServerLibraryStyle.LIST) return style
    if (libraryId == null || items.isEmpty()) return ServerLibraryStyle.LIST
    return inferLibraryStyle(items)
}

/**
 * A video row in a server library. Folders are not passed here: they still open their listing.
 * With instant add on, and a room to add to, the choices sheet is skipped.
 */
fun chooseServerLibraryVideo(
    inRoom: Boolean,
    instantAdd: Boolean,
    libraryId: String?,
    add: () -> Unit,
    openChoices: () -> Unit,
) {
    if (!libraryId.isNullOrEmpty() && skipsItemChoices(inRoom, instantAdd)) add() else openChoices()
}

class ServerLibraryBrowserState(
    val libraries: List<ServerLibrary>,
    val items: List<ServerLibraryItem>,
    val live: List<ServerLibraryItem>,
    val loading: Boolean,
    val refreshing: Boolean,
    val loadingMore: Boolean,
    val error: String?,
    val hasMore: Boolean,
    val query: String,
    val setQuery: (String) -> Unit,
    val loadMore: () -> Unit,
    val retry: () -> Unit,
    val actions: ServerLibraryActions,
    /** Continue watching at the library root. Empty when this page is not that root. */
    val watching: List<ServerLibraryItem>,
    /**
     * Open a folder: [push] shows its page, or, for a channel holding a single video, [onVideo] goes straight to that
     * video's actions instead of a page with one card on it.
     */
    val openFolder: (folder: ServerLibraryItem, push: () -> Unit, onVideo: (ServerLibraryItem) -> Unit) -> Unit,
)

/** The one video a folder holds, or null when it holds anything else (several items, a folder, more pages). */
fun onlyVideo(page: ServerLibraryPage): ServerLibraryItem? =
    page.items.singleOrNull()?.takeIf { it.kind == ServerLibraryKind.VIDEO && page.nextCursor == null }

/**
 * A folder's only video, shown under the folder's name (a live channel's stream is often just titled "Live"). The
 * video's own title and subtitle move to the subtitle, without repeats. The folder's picture and overview fill in
 * where the video has none of its own.
 */
fun ServerLibraryItem.inFolder(folder: ServerLibraryItem): ServerLibraryItem {
    val channel = folder.title.trim()
    if (channel.isEmpty()) {
        return copy(
            imageUrl = imageUrl ?: folder.imageUrl,
            overview = overview ?: folder.overview,
            audioOnly = audioOnly || folder.audioOnly,
            liveImageUrl = liveImageUrl ?: folder.liveImageUrl,
        )
    }
    val detail = listOfNotNull(title, subtitle)
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.equals(channel, ignoreCase = true) }
        .distinctBy { it.lowercase() }
        .joinToString(" · ")
    return copy(
        title = channel,
        subtitle = detail.ifEmpty { null },
        imageUrl = imageUrl ?: folder.imageUrl,
        overview = overview ?: folder.overview,
        audioOnly = audioOnly || folder.audioOnly,
        liveImageUrl = liveImageUrl ?: folder.liveImageUrl,
    )
}

/** How long a channel folder may take to list before it opens as a page anyway. */
private const val FOLDER_PEEK_MS = 2_500L

/**
 * Loads one server library. A refresh keeps the rows that are already on screen.
 * The first load has no rows, so the screen shows a skeleton instead.
 */
@Composable
fun rememberServerLibraryBrowser(
    container: AppContainer,
    screen: Screen.ServerLibraries,
    api: ServerLibraryApi? = null,
): ServerLibraryBrowserState {
    val client = remember(container, api) { api ?: ServerLibraryClient({ container.sync.session.value }) }
    val actions = remember(client) { ServerLibraryActions(client) }
    val scope = rememberCoroutineScope()
    // The app keeps each poster library's first page: a library opened again (or from home) shows it at once while
    // this screen refreshes it. A screen given its own api (tests) starts empty.
    val kept = container.ghostLibraries.takeIf { api == null }
    val rootId = screen.libraryId?.takeIf { screen.parentId == null }
    var libraries by remember { mutableStateOf<List<ServerLibrary>>(emptyList()) }
    var page by remember {
        mutableStateOf(rootId?.let { kept?.cachedPage(it) } ?: ServerLibraryPage(emptyList(), null))
    }
    val style = screen.resolvedStyle(page.items)
    var live by remember {
        mutableStateOf(rootId?.takeIf { screen.resolvedStyle(page.items) == ServerLibraryStyle.CHANNELS }?.let { kept?.cachedLive(it) }.orEmpty())
    }
    var folderWatchingId by remember { mutableStateOf<String?>(null) }
    var folderWatching by remember { mutableStateOf<List<ServerLibraryItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshError by remember { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    var moreTick by remember { mutableIntStateOf(0) }
    val tickets = remember { intArrayOf(0) }
    val folderTickets = remember { intArrayOf(0) }
    // Channels known to hold more than one video open their page at once. A single video is asked again each time:
    // a live channel's stream changes.
    val severalVideos = remember(screen.libraryId) { mutableSetOf<String>() }
    var peeking by remember { mutableStateOf(false) }

    LaunchedEffect(refreshError) {
        val message = refreshError ?: return@LaunchedEffect
        container.sync.postLocal(message, isError = true)
        refreshError = null
    }

    LaunchedEffect(screen.libraryId, screen.parentId, query, reload) {
        if (query.isNotBlank()) delay(400)
        val ticket = ++tickets[0]
        val hadRows = page.items.isNotEmpty() || libraries.isNotEmpty()
        if (hadRows) refreshing = true else loading = true
        error = null
        val result = catchingLoad {
            val id = screen.libraryId
            if (id == null) {
                client.libraries() to null
            } else {
                null to client.libraryPage(id, screen.parentId, query, screen.searchable, null)
            }
        }
        if (ticket != tickets[0]) return@LaunchedEffect
        loading = false
        refreshing = false
        result.onSuccess { (libs, next) ->
            if (libs != null) libraries = libs
            if (next != null) {
                page = next
                val id = screen.libraryId
                if (id != null && screen.parentId == null && query.isBlank()) kept?.storePage(id, next)
            }
        }.onFailure { failure ->
            val message = (failure as? ServerLibraryException)?.message ?: SERVER_LIBRARY_ERROR
            val missing = (failure as? ServerLibraryException)?.httpCode == 404
            if (missing || (page.items.isEmpty() && libraries.isEmpty())) {
                if (missing) page = ServerLibraryPage(emptyList(), null)
                error = message
            } else {
                refreshError = message
            }
        }
    }

    val atRoot = screen.parentId == null && query.isBlank()
    val watchingSource = if (style == ServerLibraryStyle.ANIME && atRoot && screen.libraryId != null) {
        continueWatchingPlan(page.items)
    } else {
        ContinueWatchingSource.None
    }
    LaunchedEffect(screen.libraryId, screen.parentId, query, page.items, style) {
        val ticket = ++folderTickets[0]
        val source = watchingSource
        if (source !is ContinueWatchingSource.Folder) {
            if (ticket == folderTickets[0]) {
                folderWatchingId = null
                folderWatching = emptyList()
            }
            return@LaunchedEffect
        }
        val id = screen.libraryId ?: return@LaunchedEffect
        val loaded = catchingLoad { client.items(id, source.id, null, null).items }.getOrElse { emptyList() }
        if (ticket != folderTickets[0]) return@LaunchedEffect
        folderWatchingId = source.id
        folderWatching = continueWatchingFromFolder(loaded)
    }
    val watching = when (val source = watchingSource) {
        is ContinueWatchingSource.Rows -> source.items
        is ContinueWatchingSource.Folder -> if (folderWatchingId == source.id) folderWatching else emptyList()
        ContinueWatchingSource.None -> emptyList()
    }

    LaunchedEffect(screen.libraryId, style, screen.parentId) {
        if (style != ServerLibraryStyle.CHANNELS || screen.libraryId == null || screen.parentId != null) {
            live = emptyList()
            return@LaunchedEffect
        }
        val id = screen.libraryId ?: return@LaunchedEffect
        val loaded = catchingLoad { client.liveChannels(id).items }.getOrNull()
        if (loaded != null) {
            live = loaded
            kept?.storeLive(id, loaded)
        } else if (kept?.cachedLive(id) == null) {
            live = emptyList()
        }
    }

    LaunchedEffect(moreTick) {
        if (moreTick == 0) return@LaunchedEffect
        val id = screen.libraryId
        val cursor = page.nextCursor
        if (id == null || cursor == null) {
            loadingMore = false
            return@LaunchedEffect
        }
        val ticket = tickets[0]
        try {
            val result = catchingLoad { client.libraryPage(id, screen.parentId, query, screen.searchable, cursor) }
            if (ticket != tickets[0]) return@LaunchedEffect
            result.onSuccess { next -> page = ServerLibraryPage(page.items + next.items, next.nextCursor) }
                .onFailure { refreshError = (it as? ServerLibraryException)?.message ?: SERVER_LIBRARY_ERROR }
        } finally {
            if (ticket == tickets[0]) loadingMore = false
        }
    }

    val loadMore = {
        if (!loadingMore && !loading && !refreshing && page.nextCursor != null && screen.libraryId != null) {
            loadingMore = true
            moreTick++
        }
    }
    val openFolder: (ServerLibraryItem, () -> Unit, (ServerLibraryItem) -> Unit) -> Unit = open@{ folder, push, onVideo ->
        val id = screen.libraryId
        if (id == null || style != ServerLibraryStyle.CHANNELS) return@open push()
        if (folder.id in severalVideos) return@open push()
        if (peeking) return@open
        peeking = true
        scope.launch {
            val listed = try {
                withTimeoutOrNull(FOLDER_PEEK_MS) { catchingLoad { client.items(id, folder.id, null, null) }.getOrNull() }
            } finally {
                peeking = false
            }
            val only = listed?.let(::onlyVideo)
            if (listed != null && only == null) severalVideos += folder.id
            if (only != null) onVideo(only.inFolder(folder)) else push()
        }
    }
    return ServerLibraryBrowserState(
        libraries = libraries,
        items = page.items,
        live = live,
        loading = loading && page.items.isEmpty() && libraries.isEmpty(),
        refreshing = refreshing || peeking || (loading && (page.items.isNotEmpty() || libraries.isNotEmpty())),
        loadingMore = loadingMore,
        error = error,
        hasMore = page.nextCursor != null,
        query = query,
        setQuery = { query = it },
        loadMore = loadMore,
        retry = { reload++ },
        actions = actions,
        watching = watching,
        openFolder = openFolder,
    )
}

class LibraryActionRunner(
    val busy: Boolean,
    val error: String?,
    val note: String?,
    /** Set while [busy], so the sheet can say what the wait is for. */
    val progress: LibraryProgress?,
    /** Bumps after a solo play starts, so the sheet can close. */
    val playedToken: Int,
    val play: (libraryId: String, item: ServerLibraryItem) -> Unit,
    val add: (libraryId: String, item: ServerLibraryItem) -> Unit,
    val queueNext: (libraryId: String, item: ServerLibraryItem) -> Unit,
    /** Resolve a video before Play is pressed. Folders are ignored. Safe to call again. */
    val warm: (libraryId: String, item: ServerLibraryItem) -> Unit,
    val cancel: () -> Unit,
)

@Composable
fun rememberLibraryActionRunner(
    container: AppContainer,
    actions: ServerLibraryActions,
    /** The folder the items are listed in, remembered with a played video so the playlist can queue the next one. */
    parentId: String? = null,
    /** The library plays as audio, so a row that does not say so itself still opens on the audio card. */
    audioOnly: Boolean = false,
): LibraryActionRunner {
    val scope = rememberCoroutineScope()
    val prep = remember(actions) { ServerLibraryPrep(actions, scope) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<LibraryProgress?>(null) }
    var playedToken by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // Dismissing the sheet stops the spinner. The resolve keeps running so the next Play can join it.
    val cancel = {
        job?.cancel()
        job = null
        busy = false
        error = null
        note = null
        progress = null
    }
    fun run(block: suspend () -> Unit) {
        if (busy) return
        error = null
        note = null
        progress = null
        busy = true
        val holder = arrayOfNulls<kotlinx.coroutines.Job>(1)
        val launched = scope.launch {
            try {
                block()
            } finally {
                if (job === holder[0]) job = null
            }
        }
        holder[0] = launched
        job = launched
    }
    // The library's Play: a solo file on this device. Add uses the room request, which does not name a file
    // the client can select, so "start after adding" runs this same Play once the add is accepted.
    suspend fun startSolo(libraryId: String, item: ServerLibraryItem, announceFailure: Boolean) {
        when (val result = prep.play(libraryId, item.id) { progress = it }) {
            is LibraryActionResult.Ready -> {
                container.serverLibraryEpisodes.remember(result.name, ServerLibraryOrigin(libraryId, parentId, item.id))
                container.playlist.playServerLibraryFile(
                    item.title,
                    result.name,
                    result.relayId,
                    result.sizeBytes,
                    artworkUrl = item.imageUrl ?: item.liveImageUrl,
                    audioOnly = item.audioOnly || audioOnly,
                )
                prep.forget(libraryId, item.id)
                busy = false
                progress = null
                note = null
                playedToken++
            }
            is LibraryActionResult.Failed -> {
                busy = false
                progress = null
                error = result.message
                if (announceFailure) container.sync.postLocal(result.message, isError = true)
            }
            LibraryActionResult.Added -> {
                busy = false
                progress = null
            }
        }
    }
    return LibraryActionRunner(
        busy = busy,
        error = error,
        note = note,
        progress = progress,
        playedToken = playedToken,
        play = { libraryId, item -> run { startSolo(libraryId, item, announceFailure = false) } },
        add = { libraryId, item ->
            run {
                when (val result = actions.addToPlaylist(libraryId, item.id)) {
                    LibraryActionResult.Added -> {
                        container.sync.postLocal(SERVER_LIBRARY_ADDED)
                        if (container.settings.value.instantPlayAfterAdd) {
                            container.sync.postLocal(SERVER_LIBRARY_FINDING)
                            startSolo(libraryId, item, announceFailure = true)
                        } else {
                            note = SERVER_LIBRARY_ADDED
                            busy = false
                        }
                    }
                    is LibraryActionResult.Failed -> {
                        busy = false
                        error = result.message
                        container.sync.postLocal(result.message, isError = true)
                    }
                    is LibraryActionResult.Ready -> busy = false
                }
            }
        },
        queueNext = { libraryId, item ->
            run {
                when (val result = actions.addToPlaylist(libraryId, item.id)) {
                    LibraryActionResult.Added -> {
                        busy = false
                        note = SERVER_LIBRARY_ADDED
                        container.sync.postLocal(SERVER_LIBRARY_ADDED)
                    }
                    is LibraryActionResult.Failed -> {
                        busy = false
                        error = result.message
                    }
                    is LibraryActionResult.Ready -> busy = false
                }
            }
        },
        warm = { libraryId, item ->
            if (item.kind == ServerLibraryKind.VIDEO) prep.warm(libraryId, item.id)
        },
        cancel = cancel,
    )
}

class AudioFolderActions(
    val busy: Boolean,
    val playAll: () -> Unit,
    val addAll: () -> Unit,
)

/**
 * Play all and Add all for one audio-only folder.
 * Play starts the first track on this device and queues the rest locally. Add sends each track to the room, in order.
 */
@Composable
fun rememberAudioFolderActions(
    container: AppContainer,
    actions: ServerLibraryActions,
    libraryId: String?,
    parentId: String?,
    audioOnly: Boolean,
): AudioFolderActions {
    val scope = rememberCoroutineScope()
    val client = remember(container) { ServerLibraryClient({ container.sync.session.value }) }
    var busy by remember { mutableStateOf(false) }
    fun launchFolder(block: suspend () -> Unit) {
        if (libraryId.isNullOrBlank() || busy) return
        busy = true
        scope.launch {
            try {
                block()
            } finally {
                busy = false
            }
        }
    }
    suspend fun tracksOf(id: String): List<ServerLibraryItem>? = try {
        collectAudioTracks(client, id, parentId)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        container.sync.postLocal(SERVER_LIBRARY_ERROR, isError = true)
        null
    }
    return AudioFolderActions(
        busy = busy,
        playAll = {
            launchFolder {
                val id = libraryId ?: return@launchFolder
                val tracks = tracksOf(id) ?: return@launchFolder
                val first = tracks.firstOrNull()
                if (first == null) {
                    container.sync.postLocal("Nothing to play")
                    return@launchFolder
                }
                val rest = tracks.drop(1).map { it.toSoloTrack(id, parentId, audioOnly) }
                when (val result = actions.play(id, first.id)) {
                    is LibraryActionResult.Ready -> {
                        container.serverLibraryEpisodes.remember(result.name, ServerLibraryOrigin(id, parentId, first.id))
                        container.playlist.playSoloSequence(
                            first.title,
                            result.name,
                            result.relayId,
                            result.sizeBytes,
                            first.imageUrl ?: first.liveImageUrl,
                            first.audioOnly || audioOnly,
                            rest,
                        )
                        if (rest.isNotEmpty()) container.sync.postLocal("Queued ${rest.size} more")
                    }
                    is LibraryActionResult.Failed -> container.sync.postLocal(result.message, isError = true)
                    LibraryActionResult.Added -> Unit
                }
            }
        },
        addAll = {
            launchFolder {
                val id = libraryId ?: return@launchFolder
                val tracks = tracksOf(id) ?: return@launchFolder
                if (tracks.isEmpty()) {
                    container.sync.postLocal("Nothing to add")
                    return@launchFolder
                }
                container.sync.postLocal(if (tracks.size == 1) "Adding 1 item to the playlist…" else "Adding ${tracks.size} items to the playlist…")
                var added = 0
                for (track in tracks) {
                    when (val result = actions.addToPlaylist(id, track.id)) {
                        is LibraryActionResult.Failed -> {
                            container.sync.postLocal(result.message, isError = true)
                            break
                        }
                        else -> added++
                    }
                }
                if (added > 0) {
                    container.sync.postLocal(
                        if (added == 1) "The server is adding 1 item to the playlist" else "The server is adding $added items to the playlist",
                    )
                }
            }
        },
    )
}
