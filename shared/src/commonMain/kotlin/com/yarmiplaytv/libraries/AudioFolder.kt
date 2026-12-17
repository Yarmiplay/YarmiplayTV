package com.yarmiplaytv.libraries

/**
 * An audio-only folder page: the server marked the library or the open folder with `audio_only`,
 * and the page lists tracks rather than a live-channel grid.
 * A channel grid at the library root is not a folder of tracks.
 */
fun showAudioFolderActions(
    audioOnly: Boolean,
    parentId: String?,
    style: ServerLibraryStyle,
    items: List<ServerLibraryItem>,
): Boolean {
    if (!audioOnly) return false
    if (parentId == null && style == ServerLibraryStyle.CHANNELS) return false
    return items.any { it.kind != ServerLibraryKind.FOLDER }
}

/** Tracks on an audio folder page, in the server's order. Nested folders are not tracks. */
fun audioFolderTracks(items: List<ServerLibraryItem>): List<ServerLibraryItem> =
    items.filter { it.kind != ServerLibraryKind.FOLDER }

/**
 * Every track in the folder, following [ServerLibraryApi.items] pages.
 * [parentId] is the folder; null is the library root.
 */
suspend fun collectAudioTracks(
    api: ServerLibraryApi,
    libraryId: String,
    parentId: String?,
    maxPages: Int = 20,
): List<ServerLibraryItem> {
    val all = ArrayList<ServerLibraryItem>()
    var cursor: String? = null
    repeat(maxPages) {
        val page = api.items(libraryId, parentId, null, cursor)
        all += page.items
        cursor = page.nextCursor ?: return audioFolderTracks(all)
    }
    return audioFolderTracks(all)
}

/** One track waiting to play on this device after the one that is already playing. */
data class SoloLibraryTrack(
    val libraryId: String,
    val parentId: String?,
    val itemId: String,
    val title: String,
    val audioOnly: Boolean,
    val artworkUrl: String?,
)

fun ServerLibraryItem.toSoloTrack(libraryId: String, parentId: String?, pageAudioOnly: Boolean) = SoloLibraryTrack(
    libraryId = libraryId,
    parentId = parentId,
    itemId = id,
    title = title,
    audioOnly = audioOnly || pageAudioOnly,
    artworkUrl = imageUrl ?: liveImageUrl,
)

/**
 * Tracks waiting to play on this device, in order.
 * A load that is not this queue's own advance drops whatever is still waiting.
 */
class SoloLibraryQueue {
    private val pending = ArrayDeque<SoloLibraryTrack>()

    val size: Int get() = pending.size

    fun isEmpty(): Boolean = pending.isEmpty()

    fun replace(tracks: List<SoloLibraryTrack>) {
        pending.clear()
        pending.addAll(tracks)
    }

    fun clear() {
        pending.clear()
    }

    fun poll(): SoloLibraryTrack? = pending.removeFirstOrNull()

    /** [keep] is true only for the play that continues this queue. */
    fun onLoad(keep: Boolean) {
        if (!keep) clear()
    }
}
