package com.yarmiplaytv.search

import com.yarmiplaytv.libraries.ServerLibrary
import com.yarmiplaytv.libraries.ServerLibraryApi
import com.yarmiplaytv.libraries.ServerLibraryItem
import com.yarmiplaytv.libraries.ServerLibraryKind
import com.yarmiplaytv.libraries.ServerLibraryStyle
import com.yarmiplaytv.local.LocalFile
import com.yarmiplaytv.local.LocalMatcher
import com.yarmiplaytv.media.CompositeMediaSource
import com.yarmiplaytv.media.MediaItem
import com.yarmiplaytv.media.MediaItemType
import com.yarmiplaytv.media.MediaSource
import com.yarmiplaytv.network.NetworkEntry
import com.yarmiplaytv.network.NetworkLibrary
import com.yarmiplaytv.network.NetworkLocations
import com.yarmiplaytv.network.NetworkUris

/** A search box needs at least this many characters before any source is asked. */
const val SEARCH_MIN_QUERY = 2

private const val SEARCH_LIMIT = 40
private const val NETWORK_SEARCH_DIRS = 8
private const val NETWORK_SEARCH_LIST_CAP = 200

/** One row in global search. [subtitle] is the extra line under [title]. */
sealed interface SearchHit {
    val key: String
    val title: String
    val subtitle: String?

    data class Media(val item: MediaItem, override val subtitle: String?) : SearchHit {
        override val key: String = "media:${item.uniqueKey}"
        override val title: String = if (item.type == MediaItemType.EPISODE) item.displayTitle else item.name
    }

    data class Library(
        val libraryId: String,
        val libraryName: String,
        val item: ServerLibraryItem,
        val audioOnly: Boolean,
        val searchable: Boolean,
        val style: ServerLibraryStyle,
        val searchPlaceholder: String?,
    ) : SearchHit {
        override val key: String = "library:$libraryId/${item.id}"
        override val title: String = item.title
        override val subtitle: String? = item.subtitle
    }

    data class Device(val file: LocalFile) : SearchHit {
        override val key: String = "device:${file.uri}"
        override val title: String = file.name
        override val subtitle: String? = file.directory.ifBlank { file.folder }.ifBlank { null }
    }

    data class Network(val uri: String, val name: String, val place: String) : SearchHit {
        override val key: String = "network:$uri"
        override val title: String = name
        override val subtitle: String = place
    }
}

data class SearchSection(val title: String, val hits: List<SearchHit>)

fun searchQuery(raw: String): String? = raw.trim().takeIf { it.length >= SEARCH_MIN_QUERY }

fun textMatches(query: String, vararg fields: String?): Boolean {
    val q = searchQuery(query) ?: return false
    return fields.any { field -> !field.isNullOrBlank() && field.contains(q, ignoreCase = true) }
}

/** Media-server hits, grouped by the server's own name when several servers are connected. */
fun mediaSearchSections(source: MediaSource?, items: List<MediaItem>): List<SearchSection> {
    if (items.isEmpty()) return emptyList()
    val composite = source as? CompositeMediaSource
    val groups = if (composite == null) {
        listOf("Media servers" to items)
    } else {
        items.groupBy { composite.sourceOf(it)?.displayName?.ifBlank { null } ?: "Media servers" }
            .map { (name, group) -> name to group }
    }
    return groups.map { (name, group) ->
        SearchSection(
            name,
            group.take(SEARCH_LIMIT).map { item ->
                SearchHit.Media(item, mediaSubtitle(item))
            },
        )
    }
}

private fun mediaSubtitle(item: MediaItem): String? = when (item.type) {
    MediaItemType.EPISODE -> item.seriesName
    MediaItemType.MOVIE, MediaItemType.SERIES -> item.year?.toString()
    MediaItemType.TRACK -> listOfNotNull(item.artistName, item.albumName).joinToString(" · ").ifBlank { null }
    MediaItemType.ALBUM -> item.artistName
    else -> item.fileName
}

/** Rows from one server library. [filter] is for items already on screen; a search response is used as-is. */
fun librarySearchHits(
    library: ServerLibrary,
    items: List<ServerLibraryItem>,
    query: String,
    filter: Boolean,
): List<SearchHit.Library> {
    val matched = if (filter) items.filter { textMatches(query, it.title, it.subtitle) } else items
    return matched.take(SEARCH_LIMIT).map { item ->
        SearchHit.Library(
            libraryId = library.id,
            libraryName = library.name.ifBlank { "Library" },
            item = item,
            audioOnly = library.audioOnly == true || item.audioOnly,
            searchable = library.searchable,
            style = library.style ?: ServerLibraryStyle.LIST,
            searchPlaceholder = library.searchPlaceholder,
        )
    }
}

fun deviceSearchHits(files: List<LocalFile>, query: String): List<SearchHit.Device> =
    files.filter { textMatches(query, it.name, it.directory, it.folder) }
        .distinctBy { it.uri }
        .take(SEARCH_LIMIT)
        .map { SearchHit.Device(it) }

/** Files in one listed directory whose names match [query]. Directories are returned separately so a walk can open them. */
fun networkSearchPage(
    placeId: String,
    placeName: String,
    directory: String,
    entries: List<NetworkEntry>,
    query: String,
): Pair<List<SearchHit.Network>, List<String>> {
    val hits = ArrayList<SearchHit.Network>()
    val folders = ArrayList<String>()
    for (entry in entries.take(NETWORK_SEARCH_LIST_CAP)) {
        val child = NetworkLocations.childPath(directory, entry.name) ?: continue
        if (entry.directory) {
            folders += child
        } else if (LocalMatcher.isMedia(entry.name, null) && textMatches(query, entry.name)) {
            hits += SearchHit.Network(NetworkUris.of(placeId, child), entry.name, placeName)
        }
    }
    return hits to folders
}

/**
 * Files on saved network places whose names match [query].
 * Each place is listed at its start folder and one level down, and only the first folders, so a large share is not walked in full.
 */
suspend fun searchNetworkShares(library: NetworkLibrary, query: String, limit: Int = 30): List<SearchHit.Network> {
    if (searchQuery(query) == null) return emptyList()
    val hits = ArrayList<SearchHit.Network>()
    for (place in library.locations.value) {
        if (hits.size >= limit) break
        val root = runCatching { library.list(place.id, place.startPath) }.getOrNull() ?: continue
        val (found, folders) = networkSearchPage(place.id, place.name, place.startPath, root, query)
        hits += found
        var opened = 0
        for (folder in folders) {
            if (hits.size >= limit || opened >= NETWORK_SEARCH_DIRS) break
            opened++
            val nested = runCatching { library.list(place.id, folder) }.getOrNull() ?: continue
            val (more, _) = networkSearchPage(place.id, place.name, folder, nested, query)
            hits += more
        }
    }
    return hits.take(limit)
}

/**
 * Searches every source that is available and groups the hits by where they came from.
 * A server library uses its search route when the server says it is searchable, and otherwise the items already loaded.
 * Network places are listed only at the folder they open and one level down.
 */
suspend fun gatherSearch(
    query: String,
    source: MediaSource?,
    libraries: List<ServerLibrary>,
    browsed: (String) -> List<ServerLibraryItem>,
    api: ServerLibraryApi?,
    deviceFiles: List<LocalFile>,
    network: NetworkLibrary?,
): List<SearchSection> {
    val q = searchQuery(query) ?: return emptyList()
    val media = if (source == null) emptyList() else runCatching { source.search(q) }.getOrDefault(emptyList())
    val librarySections = libraries.map { library ->
        val remote = if (library.searchable && api != null) runCatching { api.search(library.id, q).items }.getOrNull() else null
        val hits = if (remote != null) {
            librarySearchHits(library, remote, q, filter = false)
        } else {
            librarySearchHits(library, browsed(library.id), q, filter = true)
        }
        SearchSection(library.name.ifBlank { "Library" }, hits)
    }
    val shares = if (network == null) emptyList() else runCatching { searchNetworkShares(network, q) }.getOrDefault(emptyList())
    return assembleSearch(
        mediaSearchSections(source, media) +
            librarySections +
            SearchSection("On this device", deviceSearchHits(deviceFiles, q)) +
            SearchSection("Network shares", shares),
    )
}

/** Drops empty groups and keeps [sections] in the order they were given. */
fun assembleSearch(sections: List<SearchSection>): List<SearchSection> =
    sections.filter { it.hits.isNotEmpty() }

/** A folder opens its page. Anything else plays. */
fun SearchHit.Library.opensFolder(): Boolean = item.kind == ServerLibraryKind.FOLDER
