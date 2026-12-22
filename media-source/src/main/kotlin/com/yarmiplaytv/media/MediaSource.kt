package com.yarmiplaytv.media

/**
 * A browsable library of video files (Jellyfin, Plex). All methods are safe to call from any
 * coroutine context.
 */
interface MediaSource {
    /** Identifies one server (e.g. "jellyfin:<server id>"); items and playables carry it as their `sourceKey`. */
    val key: String
    /** The backend: "jellyfin", "plex", or "all" for several servers browsed as one. */
    val kind: String
    val displayName: String

    /** Top-level entry points (libraries / views). */
    suspend fun libraries(): List<MediaItem>

    /** Direct children of a folder-like item (library, series, season, folder). */
    suspend fun children(parent: MediaItem): List<MediaItem>

    suspend fun search(query: String, limit: Int = 60): List<MediaItem>

    /** Continue-watching / recently added style shortcuts for the home screen. */
    suspend fun recent(limit: Int = 24): List<MediaItem>

    /** Resolves a playable stream (URL plus the real file name/size used for Syncplay matching). */
    suspend fun playable(item: MediaItem): PlayableMedia

    /**
     * Finds the library item whose underlying file matches [fileName] (as it appears in a
     * Syncplay shared playlist). Equivalent to the desktop client's media-directory lookup.
     */
    suspend fun resolveByFilename(fileName: String): ResolveResult

    /**
     * The item whose file is named exactly [fileName] (case-insensitive), from the filename index
     * only: never a title search, never a stream. Null when there's no such file.
     */
    suspend fun findExact(fileName: String): ResolveResult.Found?

    /** Tells the server how far playback of one of its items got; failures throw [MediaSourceException]. */
    suspend fun reportPlayback(report: PlaybackReport) {}

    /**
     * Where item [itemId]'s opening and ending are, as the server marked them (Jellyfin's media segments, Plex's
     * intro and credits markers); empty when it has none. Failures throw [MediaSourceException].
     */
    suspend fun skipSegments(itemId: String): List<SkipSegment> = emptyList()

    /**
     * The episodes of the season episode [itemId] is in, [itemId] too, ready to stream (for comparing their sound to
     * find the opening and ending); empty when it isn't an episode or the server can't say. Failures throw
     * [MediaSourceException].
     */
    suspend fun seasonEpisodes(itemId: String): List<PlayableMedia> = emptyList()

    /**
     * Frames the server stored for the seek bar (Jellyfin trickplay, Plex preview indexes). Null when it hasn't
     * generated any, so the player decodes a frame from the file instead.
     */
    suspend fun storedSeekFrames(itemId: String): StoredSeekFrames? = null

    /** Subtitle files the server keeps beside [itemId], not the tracks inside the video. */
    suspend fun externalSubtitles(itemId: String): List<ExternalSubtitle> = emptyList()

    fun imageUrl(item: MediaItem, maxWidth: Int = 400): String?
}

enum class ReportState { STARTED, PLAYING, PAUSED, STOPPED }

data class PlaybackReport(
    val itemId: String,
    /** One per playback; Plex's X-Plex-Session-Identifier, Jellyfin's PlaySessionId. */
    val sessionId: String,
    val state: ReportState,
    val positionSeconds: Double,
    val durationSeconds: Double,
    val markWatched: Boolean = false,
)

enum class MediaItemType { LIBRARY, FOLDER, SERIES, SEASON, EPISODE, MOVIE, VIDEO, ARTIST, ALBUM, TRACK, OTHER }

/** Between parts of a file or episode title: "Show - S01E01 - Name". */
const val TITLE_SEPARATOR = " - "

data class MediaItem(
    val id: String,
    val name: String,
    val type: MediaItemType,
    val isFolder: Boolean,
    val collectionType: String? = null,
    val overview: String? = null,
    val year: Int? = null,
    val indexNumber: Int? = null,
    val parentIndexNumber: Int? = null,
    val seriesName: String? = null,
    val seriesId: String? = null,
    val artistName: String? = null,
    val albumName: String? = null,
    val albumId: String? = null,
    val durationSeconds: Double? = null,
    val path: String? = null,
    val imageTag: String? = null,
    val played: Boolean = false,
    val resumeSeconds: Double = 0.0,
    val sourceKey: String = "",
) {
    /** Unique across servers (ids alone may collide between Jellyfin and Plex). */
    val uniqueKey: String get() = "$sourceKey/$id"

    val isPlayable: Boolean get() = !isFolder && type in setOf(MediaItemType.EPISODE, MediaItemType.MOVIE, MediaItemType.VIDEO, MediaItemType.TRACK)

    /** Display title, e.g. "S01E01 - The Goddess (Neptune) Of Planeptune". */
    val displayTitle: String
        get() = if (type == MediaItemType.EPISODE && indexNumber != null) {
            val s = parentIndexNumber?.let { "S%02d".format(it) } ?: ""
            "${s}E%02d$TITLE_SEPARATOR$name".format(indexNumber)
        } else name

    val fileName: String? get() = path?.let(FileNames::baseName)
}

data class PlayableMedia(
    val itemId: String,
    val url: String,
    /** File name exactly as on disk; this is what Syncplay peers compare against. */
    val fileName: String,
    val sizeBytes: Long,
    val durationSeconds: Double,
    val title: String,
    /** The [MediaSource.key] this comes from; empty for local files. */
    val sourceKey: String = "",
    /** Which episode of which show this is, when known (for list tracking such as MyAnimeList). */
    val episode: EpisodeInfo? = null,
)

/**
 * An episode as the library (or its file name) describes it. [episode] may be counted from the start of the show
 * ("absolute") or from the start of [season]; matching decides which.
 */
data class EpisodeInfo(
    val seriesName: String,
    val season: Int?,
    val episode: Int?,
    val year: Int? = null,
    /** Identifies the show across its episodes: the server's series id, or the normalized title for files. */
    val seriesKey: String,
    /** The MyAnimeList id when the media server knows it (anime metadata plugins). */
    val malId: Int? = null,
)

sealed interface ResolveResult {
    data class Found(val item: MediaItem, val playable: PlayableMedia, val matchedBy: MatchKind) : ResolveResult
    data class NotFound(val fileName: String, val reason: String) : ResolveResult
}

enum class MatchKind { EXACT_FILENAME, NORMALIZED_FILENAME, PARSED_SEARCH }

open class MediaSourceException(message: String, val httpCode: Int? = null, cause: Throwable? = null) : Exception(message, cause)

/**
 * A saved server's address is answered by another server (or something that isn't a media server), found without
 * sending the saved token. Callers treat it like the server being unreachable, never like a revoked sign-in.
 */
class ServerMismatchException(message: String, cause: Throwable? = null) : MediaSourceException(message, cause = cause)

/** The server [key] inside a combined library, or this source when it is that server. */
fun MediaSource.server(key: String): MediaSource? = when (this) {
    is CompositeMediaSource -> sources.firstOrNull { it.key == key }
    else -> takeIf { this.key == key }
}
