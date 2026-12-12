package com.yarmiplaytv.libraries

import com.yarmiplaytv.media.EpisodeInfo
import com.yarmiplaytv.media.FileNames
import java.util.concurrent.ConcurrentHashMap

/** Where a video from one of the server's libraries (a ghost library) sits: its folder and its own id. */
data class ServerLibraryOrigin(val libraryId: String, val parentId: String?, val itemId: String)

/** The episodes that follow the one playing, in one server library folder, for the server to add to the room. */
data class ServerLibraryFollowing(val libraryId: String, val episodes: List<ServerLibraryItem>)

/**
 * Finds the episodes after the one playing in the server's libraries, so Next episode and Rest of season work for
 * a video from a ghost library too, not only Jellyfin, Plex and local folders.
 *
 * A video played from a library here is remembered with its folder. Any other (someone else added it, or the room
 * picked it) is looked up by its show's name in the searchable libraries, and its episode number within the folder.
 */
class ServerLibraryEpisodes(
    private val api: ServerLibraryApi,
    private val maxPages: Int = 20,
) {
    private val origins = ConcurrentHashMap<String, ServerLibraryOrigin>()

    /** [fileName] was resolved from [origin]: it is the file the server named for that item. */
    fun remember(fileName: String, origin: ServerLibraryOrigin) {
        origins[FileNames.normalize(fileName)] = origin
    }

    fun originOf(fileName: String): ServerLibraryOrigin? = origins[FileNames.normalize(fileName)]

    /** The episodes after [fileName] in its library folder, or null when no library has it. */
    suspend fun following(fileName: String, episode: EpisodeInfo?): ServerLibraryFollowing? {
        originOf(fileName)?.let { origin ->
            val items = listAll(origin.libraryId, origin.parentId)
            val anchor = items.firstOrNull { it.id == origin.itemId }
                ?: episode?.episode?.let { n -> items.firstOrNull { it.kind == ServerLibraryKind.VIDEO && it.episodeNumber == n } }
            if (anchor != null) return ServerLibraryFollowing(origin.libraryId, episodesAfter(items, anchor))
        }
        val number = episode?.episode ?: return null
        val show = episode.seriesName.takeIf { it.isNotBlank() } ?: return null
        val libraries = runCatching { api.libraries() }.getOrDefault(emptyList())
            .filter { it.searchable && it.style != ServerLibraryStyle.CHANNELS && it.audioOnly != true }
        for (library in libraries) {
            val found = runCatching { api.items(library.id, null, show, null).items }.getOrDefault(emptyList())
            val folder = bestShowFolder(found, show) ?: continue
            val items = listAll(library.id, folder.id)
            val anchor = items.firstOrNull { it.kind == ServerLibraryKind.VIDEO && it.episodeNumber == number } ?: continue
            return ServerLibraryFollowing(library.id, episodesAfter(items, anchor))
        }
        return null
    }

    private suspend fun listAll(libraryId: String, parentId: String?): List<ServerLibraryItem> {
        val all = ArrayList<ServerLibraryItem>()
        var cursor: String? = null
        repeat(maxPages) {
            val page = runCatching { api.items(libraryId, parentId, null, cursor) }.getOrNull() ?: return all
            all += page.items
            cursor = page.nextCursor ?: return all
        }
        return all
    }
}

/** The videos after [anchor]: by episode number when the server numbers them, else in the server's order. */
fun episodesAfter(items: List<ServerLibraryItem>, anchor: ServerLibraryItem): List<ServerLibraryItem> {
    val videos = items.filter { it.kind == ServerLibraryKind.VIDEO && it.id != anchor.id }
    val number = anchor.episodeNumber
    if (number != null && videos.any { it.episodeNumber != null }) {
        return videos.filter { (it.episodeNumber ?: -1) > number }.sortedBy { it.episodeNumber }
    }
    val index = items.indexOfFirst { it.id == anchor.id }
    return if (index < 0) emptyList() else items.drop(index + 1).filter { it.kind == ServerLibraryKind.VIDEO }
}

/** The search result that is [show]'s folder: the same name first, then one name containing the other. */
fun bestShowFolder(found: List<ServerLibraryItem>, show: String): ServerLibraryItem? {
    val want = showKey(show)
    if (want.isEmpty()) return null
    val folders = found.filter { it.kind == ServerLibraryKind.FOLDER }
    return folders.firstOrNull { showKey(it.title) == want }
        ?: folders.firstOrNull { val have = showKey(it.title); have.isNotEmpty() && (have.contains(want) || want.contains(have)) }
}

private fun showKey(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }

/**
 * Of [episodes], those not already in [playlist]: an entry of the same show (by [show]'s name) with the same
 * episode number counts as queued, since the server picks the file name.
 */
fun notYetQueued(episodes: List<ServerLibraryItem>, playlist: List<String>, show: String?, parse: (String) -> EpisodeInfo?): List<ServerLibraryItem> {
    if (show.isNullOrBlank()) return episodes
    val want = showKey(show)
    val queued = playlist.mapNotNull { name -> parse(name)?.takeIf { showKey(it.seriesName) == want }?.episode }.toSet()
    return episodes.filter { it.episodeNumber == null || it.episodeNumber !in queued }
}
