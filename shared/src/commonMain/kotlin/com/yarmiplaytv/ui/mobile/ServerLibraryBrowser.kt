package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import com.yarmiplaytv.libraries.libraryPageLimit
import com.yarmiplaytv.libraries.shouldPrefetchNextPage
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.shared.LibraryBrowse
import com.yarmiplaytv.ui.shared.LibraryScroll
import com.yarmiplaytv.ui.shared.libraryBrowseBase
import com.yarmiplaytv.ui.shared.mergeLibraryBrowse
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
    /** The server's count of this list, when it sent one. */
    val total: Int?,
    /**
     * True while a search inside a folder should stay in that folder. False searches the whole library.
     * Hidden, and ignored, when this screen is not inside a folder.
     */
    val searchInFolder: Boolean,
    val setSearchInFolder: (Boolean) -> Unit,
    /** Scroll memory for the grids on this screen. Null is not used; every browser has one. */
    val viewport: LibraryViewport,
    /**
     * Open a folder: [push] shows its page, or, for a channel holding a single video, [onVideo] goes straight to that
     * video's actions instead of a page with one card on it.
     */
    val openFolder: (folder: ServerLibraryItem, push: () -> Unit, onVideo: (ServerLibraryItem) -> Unit) -> Unit,
)

/**
 * Where a library grid should open, and where to put it again after a refresh moves the same row.
 * [resetKey] changes when a typed search should go back to the top. [searching] is that search.
 */
class LibraryViewport(
    val initialIndex: Int,
    val initialOffset: Int,
    val revision: Int,
    val targetIndex: Int,
    val targetOffset: Int,
    val resetKey: Any,
    val searching: Boolean,
    val note: (index: Int, offset: Int, anchorId: String?) -> Unit,
    val place: () -> LibraryScroll,
)

/** Pages and scroll for one folder, held beside Compose state so leaving the screen can still save them. */
private class BrowseMemory(initial: LibraryScroll) {
    var scroll: LibraryScroll = initial
    val initialIndex: Int = initial.index
    val initialOffset: Int = initial.offset
    var armed: Boolean = false
    var query: String = ""
    var page: ServerLibraryPage = ServerLibraryPage(emptyList(), null)
}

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
    // The app keeps each poster library's first page, and every page of a folder the user has already opened, so
    // coming back shows them at once while this screen refreshes. A screen given its own api (tests) starts empty.
    val kept = container.ghostLibraries.takeIf { api == null }
    val rootId = screen.libraryId?.takeIf { screen.parentId == null }
    val pageLimit = remember(container.deviceKind) { libraryPageLimit(container.deviceKind) }
    var libraries by remember { mutableStateOf<List<ServerLibrary>>(emptyList()) }
    var query by rememberSaveable { mutableStateOf("") }
    // Inside a folder, search starts on that folder. The whole library is the other choice.
    var searchInFolder by rememberSaveable { mutableStateOf(true) }
    val memory = remember {
        val id = screen.libraryId
        val restored = if (id != null) kept?.cachedBrowse(id, screen.parentId) else null
        val visible = if (query.isBlank()) restored else null
        BrowseMemory(restored?.scroll ?: LibraryScroll()).also { slot ->
            slot.page = visible?.toPage()
                ?: if (query.isBlank()) rootId?.let { kept?.cachedPage(it) } ?: ServerLibraryPage(emptyList(), null)
                else ServerLibraryPage(emptyList(), null)
        }
    }
    var page by remember { mutableStateOf(memory.page) }
    var scrollTarget by remember { mutableStateOf(memory.scroll) }
    var scrollRevision by remember { mutableIntStateOf(0) }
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
    var reload by remember { mutableIntStateOf(0) }
    var moreTick by remember { mutableIntStateOf(0) }
    memory.query = query
    memory.page = page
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

    fun publish(next: ServerLibraryPage, scroll: LibraryScroll, move: Boolean) {
        page = next
        memory.page = next
        memory.scroll = scroll
        if (move) {
            scrollTarget = scroll
            scrollRevision++
        }
        val id = screen.libraryId ?: return
        if (query.isNotBlank()) return
        kept?.storeBrowse(id, screen.parentId, LibraryBrowse(next.items, next.nextCursor, next.total, scroll))
    }

    LaunchedEffect(screen.libraryId, screen.parentId, query, searchInFolder, reload) {
        if (query.isNotBlank()) delay(400)
        val ticket = ++tickets[0]
        if (query.isBlank()) {
            val cached = screen.libraryId?.let { kept?.cachedBrowse(it, screen.parentId) }
            val base = libraryBrowseBase(cached, LibraryBrowse(page.items, page.nextCursor, page.total, memory.scroll))
            if (base.items != page.items || base.nextCursor != page.nextCursor || base.total != page.total) {
                publish(base.toPage(), base.scroll, base.scroll != memory.scroll || base.items != page.items)
            }
        }
        val before = LibraryBrowse(page.items, page.nextCursor, page.total, memory.scroll)
        val hadRows = page.items.isNotEmpty() || libraries.isNotEmpty()
        if (hadRows) refreshing = true else loading = true
        error = null
        val result = catchingLoad {
            val id = screen.libraryId
            if (id == null) {
                client.libraries() to null
            } else {
                null to client.libraryPage(id, screen.parentId, query, screen.searchable, null, pageLimit, searchInFolder)
            }
        }
        if (ticket != tickets[0]) return@LaunchedEffect
        loading = false
        refreshing = false
        result.onSuccess { (libs, next) ->
            if (libs != null) libraries = libs
            if (next != null) {
                val id = screen.libraryId
                if (query.isBlank()) {
                    val merged = mergeLibraryBrowse(before, next)
                    publish(merged.toPage(), merged.scroll, merged.scroll != before.scroll)
                    if (id != null && screen.parentId == null) kept?.storePage(id, next)
                } else {
                    page = next
                    memory.page = next
                }
            }
        }.onFailure { failure ->
            val message = (failure as? ServerLibraryException)?.message ?: SERVER_LIBRARY_ERROR
            val missing = (failure as? ServerLibraryException)?.httpCode == 404
            if (missing || (page.items.isEmpty() && libraries.isEmpty())) {
                if (missing) {
                    page = ServerLibraryPage(emptyList(), null)
                    memory.page = page
                    if (query.isBlank()) screen.libraryId?.let { kept?.storeBrowse(it, screen.parentId, LibraryBrowse(emptyList(), null, 0, memory.scroll)) }
                }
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
            val result = catchingLoad {
                client.libraryPage(id, screen.parentId, query, screen.searchable, cursor, pageLimit, searchInFolder)
            }
            if (ticket != tickets[0]) return@LaunchedEffect
            result.onSuccess { next ->
                val combined = ServerLibraryPage(page.items + next.items, next.nextCursor, next.total ?: page.total)
                if (query.isBlank()) publish(combined, memory.scroll, false) else {
                    page = combined
                    memory.page = combined
                }
            }.onFailure { refreshError = (it as? ServerLibraryException)?.message ?: SERVER_LIBRARY_ERROR }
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
    val noteScroll: (Int, Int, String?) -> Unit = note@{ index, offset, anchor ->
        val id = screen.libraryId ?: return@note
        if (query.isNotBlank()) return@note
        if (!memory.armed) {
            memory.armed = true
            // The grid reports the top once before a restored index is applied. Keep the saved place.
            if (index == 0 && offset == 0 && memory.scroll.index > 0) return@note
        }
        val next = LibraryScroll(index, offset, anchor)
        if (next == memory.scroll) return@note
        memory.scroll = next
        val current = page
        if (current.items.isEmpty() && current.nextCursor == null) return@note
        kept?.storeBrowse(id, screen.parentId, LibraryBrowse(current.items, current.nextCursor, current.total, next))
    }
    DisposableEffect(screen.libraryId, screen.parentId) {
        onDispose {
            val id = screen.libraryId ?: return@onDispose
            if (memory.query.isNotBlank()) return@onDispose
            val current = memory.page
            if (current.items.isEmpty() && current.nextCursor == null) return@onDispose
            kept?.storeBrowse(id, screen.parentId, LibraryBrowse(current.items, current.nextCursor, current.total, memory.scroll))
        }
    }
    val viewport = LibraryViewport(
        initialIndex = memory.initialIndex,
        initialOffset = memory.initialOffset,
        revision = scrollRevision,
        targetIndex = scrollTarget.index,
        targetOffset = scrollTarget.offset,
        resetKey = query to searchInFolder,
        searching = query.isNotBlank(),
        note = noteScroll,
        place = { memory.scroll },
    )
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
        total = page.total,
        searchInFolder = searchInFolder,
        setSearchInFolder = { searchInFolder = it },
        viewport = viewport,
        openFolder = openFolder,
    )
}

@Composable
fun rememberLibraryLazyGridState(viewport: LibraryViewport?): LazyGridState {
    val gridState = rememberLazyGridState(viewport?.initialIndex ?: 0, viewport?.initialOffset ?: 0)
    TrackLibraryViewport(viewport, gridState)
    return gridState
}

/** Keeps [gridState] in step with [viewport]. A grid that sets its own cache window calls this itself. */
@Composable
fun TrackLibraryViewport(viewport: LibraryViewport?, gridState: LazyGridState) {
    BindLibraryViewport(
        viewport,
        index = { gridState.firstVisibleItemIndex },
        offset = { gridState.firstVisibleItemScrollOffset },
        anchor = {
            val at = gridState.firstVisibleItemIndex
            gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == at }?.key as? String
        },
        scrollTo = { index, offset -> gridState.scrollToItem(index, offset) },
    )
}

@Composable
fun rememberLibraryLazyListState(viewport: LibraryViewport?): LazyListState {
    val listState = rememberLazyListState(viewport?.initialIndex ?: 0, viewport?.initialOffset ?: 0)
    BindLibraryViewport(
        viewport,
        index = { listState.firstVisibleItemIndex },
        offset = { listState.firstVisibleItemScrollOffset },
        anchor = {
            val at = listState.firstVisibleItemIndex
            listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == at }?.key as? String
        },
        scrollTo = { index, offset -> listState.scrollToItem(index, offset) },
    )
    return listState
}

@Composable
private fun BindLibraryViewport(
    viewport: LibraryViewport?,
    index: () -> Int,
    offset: () -> Int,
    anchor: () -> String?,
    scrollTo: suspend (Int, Int) -> Unit,
) {
    val note by rememberUpdatedState(viewport?.note)
    val readIndex by rememberUpdatedState(index)
    val readOffset by rememberUpdatedState(offset)
    val readAnchor by rememberUpdatedState(anchor)
    LaunchedEffect(viewport != null) {
        val report = note ?: return@LaunchedEffect
        snapshotFlow { Triple(readIndex(), readOffset(), readAnchor()) }
            .collect { (at, pixels, id) -> report(at, pixels, id) }
    }
    val revision = viewport?.revision ?: 0
    val targetIndex = viewport?.targetIndex ?: 0
    val targetOffset = viewport?.targetOffset ?: 0
    LaunchedEffect(revision) {
        if (viewport == null || revision == 0) return@LaunchedEffect
        scrollTo(targetIndex, targetOffset)
    }
    val resetKey = viewport?.resetKey
    val searching = viewport?.searching == true
    var seen by remember { mutableStateOf(false) }
    LaunchedEffect(resetKey) {
        if (viewport == null) return@LaunchedEffect
        if (!seen) {
            seen = true
            return@LaunchedEffect
        }
        // A typed search starts at the top. Clearing it is handled by the restored pages, which scroll themselves.
        if (searching) scrollTo(0, 0)
    }
}

/** Asks for the next page once the last visible row is close to the end, or the loaded rows already fit. */
@Composable
fun LoadLibraryPageNearEnd(
    distance: Int,
    onNearEnd: () -> Unit,
    lastVisibleIndex: () -> Int,
    itemCount: () -> Int,
    canScrollForward: () -> Boolean,
) {
    val load by rememberUpdatedState(onNearEnd)
    val last by rememberUpdatedState(lastVisibleIndex)
    val count by rememberUpdatedState(itemCount)
    val more by rememberUpdatedState(canScrollForward)
    LaunchedEffect(distance) {
        snapshotFlow { shouldPrefetchNextPage(last(), count(), more(), distance) }
            .collect { if (it) load() }
    }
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
    suspend fun startSolo(libraryId: String, item: ServerLibraryItem, announceFailure: Boolean, startPlaying: Boolean = false) {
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
                    startPlaying = startPlaying,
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
                            startSolo(libraryId, item, announceFailure = true, startPlaying = true)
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
