package com.yarmiplaytv.ui.shared

import com.yarmiplaytv.libraries.ServerLibrary
import com.yarmiplaytv.libraries.ServerLibraryApi
import com.yarmiplaytv.libraries.ServerLibraryClient
import com.yarmiplaytv.libraries.ServerLibraryImageFreshness
import com.yarmiplaytv.libraries.ServerLibraryItem
import com.yarmiplaytv.libraries.ServerLibraryPage
import com.yarmiplaytv.libraries.ServerLibraryStyle
import com.yarmiplaytv.libraries.inferLibraryStyle
import com.yarmiplaytv.libraries.librariesFallbackTile
import com.yarmiplaytv.libraries.serverLibrariesVisible
import com.yarmiplaytv.media.catchingLoad
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.syncplay.YarmiplaySession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap

/** Where a library grid was last left: the first visible row, its pixel offset, and that row's id when it has one. */
data class LibraryScroll(val index: Int = 0, val offset: Int = 0, val anchorId: String? = null)

/**
 * Every page of one library folder already loaded, plus where the grid was scrolled.
 * [parentId] null is the library root. Keyed with the server so a different server does not reuse it.
 */
data class LibraryBrowse(
    val items: List<ServerLibraryItem>,
    val nextCursor: String?,
    val total: Int?,
    val scroll: LibraryScroll = LibraryScroll(),
) {
    fun toPage(): ServerLibraryPage = ServerLibraryPage(items, nextCursor, total)
}

/**
 * How many folder listings to keep. Each one can be a long list the user already paged through; the least recently
 * opened folder is dropped first.
 */
internal const val LIBRARY_BROWSE_CACHE_CAP = 24

/**
 * The list to refresh. A screen full of search hits is not the folder, so the folder already kept wins.
 * A screen that has paged further than the cache wins the other way, and its scroll is the newer one.
 */
fun libraryBrowseBase(cached: LibraryBrowse?, onScreen: LibraryBrowse): LibraryBrowse {
    if (cached == null || onScreen.items.isEmpty()) return cached ?: onScreen
    val screenIsPrefix = cached.items.size >= onScreen.items.size && cached.items.take(onScreen.items.size) == onScreen.items
    val cacheIsPrefix = onScreen.items.size >= cached.items.size && onScreen.items.take(cached.items.size) == cached.items
    return when {
        screenIsPrefix -> cached.copy(scroll = onScreen.scroll)
        cacheIsPrefix -> onScreen
        else -> cached
    }
}

/**
 * A fresh first page against pages already loaded.
 * When that page is still the head of the list, the pages after it and the scroll position stay.
 * When the head changed, the viewport follows the same row if it is still there, instead of jumping to the top.
 */
fun mergeLibraryBrowse(current: LibraryBrowse, fresh: ServerLibraryPage): LibraryBrowse {
    val sameHead = fresh.items.isNotEmpty() &&
        fresh.items.size <= current.items.size &&
        current.items.take(fresh.items.size) == fresh.items
    if (sameHead) {
        val cursor = if (current.items.size > fresh.items.size) current.nextCursor else fresh.nextCursor
        return current.copy(nextCursor = cursor, total = fresh.total ?: current.total)
    }
    val anchor = current.scroll.anchorId
    val found = anchor?.let { id -> fresh.items.indexOfFirst { it.id == id }.takeIf { it >= 0 } }
    val index = found ?: current.scroll.index.coerceIn(0, (fresh.items.size - 1).coerceAtLeast(0))
    val sameSpot = index == current.scroll.index && (anchor == null || fresh.items.getOrNull(index)?.id == anchor)
    return LibraryBrowse(
        items = fresh.items,
        nextCursor = fresh.nextCursor,
        total = fresh.total,
        scroll = LibraryScroll(
            index = index,
            offset = if (sameSpot) current.scroll.offset else 0,
            anchorId = fresh.items.getOrNull(index)?.id,
        ),
    )
}

/**
 * The server's poster libraries for the whole app, not one screen: loaded as soon as the server advertises them and
 * kept while the app runs. Coming back to the home screen shows them at once; a stale list is refreshed in the
 * background without taking the cards off screen. Each library's first page (and its live channels) are kept too, so
 * opening a library shows its posters at once while the screen refreshes them.
 *
 * Pages the user has already loaded, in a library or in a folder, are kept as well, with the scroll position, so
 * Back returns to the same row. A different server (or protocol) starts empty. A dropped connection only hides
 * the cards; the same server coming back shows them again before the refresh lands.
 *
 * A card uses the picture the server sends on the library. When that field is missing, it uses the first
 * item's picture, which is what an older server leaves the client to do. The picture is kept for the time
 * the server's `Cache-Control` allows; the next refresh after that loads it again.
 */
class GhostLibraryStore(
    private val scope: CoroutineScope,
    roomView: StateFlow<RoomState>,
    session: StateFlow<YarmiplaySession?>,
    private val api: ServerLibraryApi = ServerLibraryClient({ session.value }),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private data class Target(val visible: Boolean, val server: String?)

    private data class Cache(val server: String, val libraries: List<ServerLibrary>?, val posters: List<GhostLibraryPoster>)

    private val cache = MutableStateFlow<Cache?>(null)
    private val target = MutableStateFlow(Target(false, null))
    private val pages = ConcurrentHashMap<String, ServerLibraryPage>()
    private val lives = ConcurrentHashMap<String, List<ServerLibraryItem>>()
    /** Access order: reading or writing a folder moves it to the newest end. Least recently used is dropped past the cap. */
    private val browses = object : LinkedHashMap<String, LibraryBrowse>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LibraryBrowse>?) = size > LIBRARY_BROWSE_CACHE_CAP
    }
    private val browseLock = Any()
    private var job: Job? = null
    private var loadedAt = 0L

    /** What the home screen shows: the same values [rememberGhostLibraries] computed per screen before. */
    val home: StateFlow<GhostLibraryHome> = combine(target, cache) { t, c -> homeFor(t, c) }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, homeFor(target.value, cache.value))

    /** Every library the connected server listed, in the server's order. Empty when none are offered. */
    val serverLibraries: StateFlow<List<ServerLibrary>> = combine(target, cache) { t, c ->
        if (!t.visible || c == null || c.server != t.server) emptyList() else c.libraries.orEmpty()
    }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    init {
        scope.launch {
            combine(roomView, session) { room, s ->
                Target(serverLibrariesVisible(room), s?.let { "${it.baseUrl}#${it.protocol}" })
            }.distinctUntilChanged().collect(::retarget)
        }
    }

    /** Loads again when the list is older than [maxAgeMs] and no load is running. The cards stay meanwhile. */
    fun refresh(maxAgeMs: Long = REFRESH_AFTER_MS) {
        val t = target.value
        val server = t.server ?: return
        if (!t.visible || job?.isActive == true) return
        if (cache.value?.server == server && now() - loadedAt < maxAgeMs) return
        load(server)
    }

    /** The first page of [libraryId] (root, no search) last loaded from the current server. */
    fun cachedPage(libraryId: String): ServerLibraryPage? = target.value.server?.let { pages[keyOf(it, libraryId)] }

    /**
     * Every page already loaded for [libraryId] under [parentId] (null is the root), with the scroll position.
     * Null when this server has not opened that folder yet.
     */
    fun cachedBrowse(libraryId: String, parentId: String?): LibraryBrowse? {
        val server = target.value.server ?: return null
        synchronized(browseLock) { return browses[browseKey(server, libraryId, parentId)] }
    }

    /**
     * Remember [browse] for this server. Replaces any pages already kept for the same library and folder.
     * An empty confirmed listing is kept too, so a folder that is now empty does not show the old rows.
     */
    fun storeBrowse(libraryId: String, parentId: String?, browse: LibraryBrowse) {
        val server = target.value.server ?: return
        synchronized(browseLock) { browses[browseKey(server, libraryId, parentId)] = browse }
    }

    /** Items already loaded for [libraryId] on the current server, for a search that the server itself does not offer. */
    fun browsedItems(libraryId: String): List<ServerLibraryItem> =
        cachedBrowse(libraryId, null)?.items?.takeIf { it.isNotEmpty() } ?: cachedPage(libraryId)?.items.orEmpty()

    /** The live channels of [libraryId] last loaded from the current server. */
    fun cachedLive(libraryId: String): List<ServerLibraryItem>? = target.value.server?.let { lives[keyOf(it, libraryId)] }

    /** The card for [libraryId] once this server's list has been drawn, including how it is presented. */
    fun posterFor(libraryId: String): GhostLibraryPoster? =
        cache.value?.takeIf { it.server == target.value.server }?.posters?.firstOrNull { it.library.id == libraryId }

    /** A library screen loaded [libraryId]'s first page: the next visit starts from it. */
    fun storePage(libraryId: String, page: ServerLibraryPage) {
        target.value.server?.let { pages[keyOf(it, libraryId)] = page }
    }

    fun storeLive(libraryId: String, live: List<ServerLibraryItem>) {
        target.value.server?.let { lives[keyOf(it, libraryId)] = live }
    }

    private fun retarget(next: Target) {
        val previous = target.value
        if (next.server != previous.server) {
            job?.cancel()
            job = null
            pages.clear()
            lives.clear()
            synchronized(browseLock) { browses.clear() }
            cache.value = null
            loadedAt = 0L
        }
        target.value = next
        val server = next.server ?: return
        // Visible again (or for the first time): show what's kept and refresh it behind the cards.
        if (next.visible && (!previous.visible || next.server != previous.server)) load(server)
    }

    private fun load(server: String) {
        job?.cancel()
        job = scope.launch {
            val loaded = catchingLoad { api.libraries() }.getOrNull() ?: return@launch
            if (target.value.server != server) return@launch
            val known = cache.value?.takeIf { it.server == server }?.posters.orEmpty().associate { it.library.id to it.imageUrl }
            // Every library the server listed, in its order, before the first page arrives.
            // A missing `style` starts as a list and is replaced once the items say what it is.
            cache.value = Cache(server, loaded, loaded.map { library -> provisionalPoster(library, known[library.id]) })
            loadedAt = now()
            val posters = coroutineScope {
                loaded.map { library ->
                    async { classify(server, library, known[library.id]) }
                }.awaitAll()
            }
            if (target.value.server == server) cache.value = Cache(server, loaded, posters)
        }
    }

    private fun provisionalPoster(library: ServerLibrary, known: String?) = GhostLibraryPoster(
        library,
        library.style ?: ServerLibraryStyle.LIST,
        cardImage(library, null, known),
        audioOnly = library.audioOnly == true,
    )

    /**
     * The server's `style` wins. Otherwise the items decide. A library that still looks like a plain list
     * is checked on its live route: only items that say they are live (or audio) promote it to the channel grid.
     * A missing route leaves it a list.
     */
    private suspend fun classify(server: String, library: ServerLibrary, known: String?): GhostLibraryPoster {
        val page = catchingLoad { api.items(library.id, null, null, null) }.getOrNull()
        if (page != null && target.value.server == server) pages[keyOf(server, library.id)] = page
        var style = library.style ?: inferLibraryStyle(page?.items.orEmpty())
        val probe = library.style == null && style == ServerLibraryStyle.LIST
        var liveItems: List<ServerLibraryItem>? = null
        if (style == ServerLibraryStyle.CHANNELS || probe) {
            val live = catchingLoad { api.liveChannels(library.id).items }.getOrNull()
            if (style == ServerLibraryStyle.CHANNELS) {
                liveItems = live
            } else if (live != null && live.any { it.live || it.audioOnly || it.liveDeclared }) {
                style = ServerLibraryStyle.CHANNELS
                liveItems = live
            }
        }
        if (liveItems != null && target.value.server == server) lives[keyOf(server, library.id)] = liveItems
        val audio = library.audioOnly == true ||
            page?.items?.any { it.audioOnly } == true ||
            liveItems?.any { it.audioOnly } == true
        return GhostLibraryPoster(library, style, cardImage(library, page, known), audioOnly = audio)
    }

    /**
     * The server's picture when it sent one. Otherwise the first item's picture, then the picture already
     * on screen. [ServerLibraryImageFreshness.displayUrl] keeps that URL while the server's cache lifetime
     * covers it, and changes it once the lifetime has passed.
     */
    private fun cardImage(library: ServerLibrary, page: ServerLibraryPage?, known: String?): String? {
        val raw = library.imageUrl
            ?: page?.items?.firstNotNullOfOrNull { it.imageUrl }
            ?: known?.let(ServerLibraryImageFreshness::canonicalUrl)
        return raw?.let { ServerLibraryImageFreshness.displayUrl(it, now()) }
    }

    private companion object {
        /** Coming back home after this long reloads the list behind the cards. */
        const val REFRESH_AFTER_MS = 30_000L

        fun keyOf(server: String, libraryId: String) = "$server|$libraryId"

        fun browseKey(server: String, libraryId: String, parentId: String?) =
            "$server|$libraryId|${parentId?.trim().orEmpty()}"

        fun homeFor(t: Target, c: Cache?): GhostLibraryHome {
            if (!t.visible) return GhostLibraryHome(emptyList(), librariesFallbackTile(false, emptyList()))
            val kept = c?.takeIf { it.server == t.server }
            val shown = kept?.posters?.size ?: 0
            return GhostLibraryHome(kept?.posters.orEmpty(), librariesFallbackTile(true, kept?.libraries, shown))
        }
    }
}
