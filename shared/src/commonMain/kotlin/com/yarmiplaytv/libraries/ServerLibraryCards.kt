package com.yarmiplaytv.libraries

/** One poster. Built only from fields the server sent. */
data class LibraryPoster(
    val key: String,
    val title: String,
    val subtitle: String?,
    val imageUrl: String?,
    val badge: String?,
    /** LIVE is drawn in the warning colour. Watched matches the Jellyfin badge. */
    val badgeLive: Boolean,
    val chip: String?,
    val aspect: Float,
    val round: Boolean,
)

/**
 * The Libraries tile shows until every library the server listed has its own card.
 * [shown] is how many of those cards are on screen. Before the list arrives, [libraries] is null and the tile stays.
 */
fun librariesFallbackTile(serverVisible: Boolean, libraries: List<ServerLibrary>?, shown: Int = libraries?.size ?: 0): Boolean {
    if (!serverVisible) return false
    if (libraries == null) return true
    return shown < libraries.size
}

/** `5/12` when both counts are known, otherwise the watched count when it is set. */
fun malProgressText(watched: Int?, count: Int?): String? {
    if (watched == null || watched < 0) return null
    if (count != null && count > 0) return "$watched/$count"
    return if (watched > 0) watched.toString() else null
}

/** A score of 0 is unset. */
fun malScoreText(score: Int?): String? = score?.takeIf { it in 1..10 }?.let { "$it/10" }

/** Watching titles, in the server's order. */
fun continueWatching(items: List<ServerLibraryItem>): List<ServerLibraryItem> =
    items.filter { it.malStatus == MalListStatus.WATCHING }

/**
 * Where Continue watching comes from.
 * [Rows] is the older flat library: the root already lists series with a watching status.
 * [Folder] is a library whose root groups those series into a list folder, so the series have to be loaded.
 */
sealed class ContinueWatchingSource {
    data class Rows(val items: List<ServerLibraryItem>) : ContinueWatchingSource()
    data class Folder(val id: String) : ContinueWatchingSource()
    data object None : ContinueWatchingSource()
}

/**
 * Root series win. A watching-list folder is used only when the root has none,
 * so an older server that already lists those series is left as it was.
 */
fun continueWatchingPlan(items: List<ServerLibraryItem>): ContinueWatchingSource {
    val series = continueWatching(items).filterNot { isWatchingListFolder(it) }
    if (series.isNotEmpty()) return ContinueWatchingSource.Rows(series)
    val folder = watchingListFolder(items) ?: return ContinueWatchingSource.None
    return ContinueWatchingSource.Folder(folder.id)
}

/** The folder for the watching list, matched on the id, title, or count the server sends. */
fun watchingListFolder(items: List<ServerLibraryItem>): ServerLibraryItem? =
    items.firstOrNull { isWatchingListFolder(it) }

/**
 * Series inside the watching-list folder. In-progress titles come first.
 * Within each group the server's order stands, which is most recently updated first.
 * Cards stay the watching series the folder returned.
 */
fun continueWatchingFromFolder(items: List<ServerLibraryItem>): List<ServerLibraryItem> {
    val marked = continueWatching(items).filterNot { isWatchingListFolder(it) }
    val rows = marked.ifEmpty { items.filterNot { isWatchingListFolder(it) } }
    return rows.sortedWith(compareByDescending { it.isInProgress() })
}

/** `list:watching`, including a library prefix the server may put on the id. */
private fun isWatchingListId(id: String): Boolean {
    val key = id.trim().lowercase().substringAfterLast('/')
    if (key == "list:watching") return true
    val head = key.substringBeforeLast(':', "")
    val tail = key.substringAfterLast(':', "")
    return tail == MalListStatus.WATCHING.wire && (head == "list" || head.endsWith(".list"))
}

private val LIST_SHOW_COUNT = Regex("""\d+\s+shows?""", RegexOption.IGNORE_CASE)

/**
 * A list folder, not a series that happens to be on the list.
 * The server sends `list:watching` and the title Watching with a "N shows" subtitle, and no list status.
 * A status on the folder still counts when the row is a list (a show count, no episode progress).
 */
private fun isWatchingListFolder(item: ServerLibraryItem): Boolean {
    if (item.kind != ServerLibraryKind.FOLDER) return false
    if (isWatchingListId(item.id)) return true
    val titled = item.title.trim().equals(MalListStatus.WATCHING.label, ignoreCase = true)
    val listed = item.id.trim().lowercase().substringAfterLast('/').startsWith("list:")
    val count = item.subtitle?.trim()?.let { LIST_SHOW_COUNT.matches(it) } == true
    if (titled && (listed || count)) return true
    return item.malStatus == MalListStatus.WATCHING &&
        count &&
        item.malEpisodesWatched == null &&
        item.episodeCount == null
}

/** Started, and not already at the episode count when the server sent one. */
private fun ServerLibraryItem.isInProgress(): Boolean {
    val watched = malEpisodesWatched ?: return false
    if (watched <= 0) return false
    val total = episodeCount
    return total == null || total <= 0 || watched < total
}

/**
 * The next episode after [current] in [items]: the next episode number, or the next video when numbers are absent.
 * Items stay in the server's order.
 */
/** The episode to resolve ahead of Play: the first video the server has not marked played. */
fun nextEpisodeToWarm(items: List<ServerLibraryItem>): ServerLibraryItem? =
    items.firstOrNull { it.kind == ServerLibraryKind.VIDEO && !it.played }

fun nextQueueEpisode(items: List<ServerLibraryItem>, current: ServerLibraryItem): ServerLibraryItem? {
    if (current.kind != ServerLibraryKind.VIDEO) return null
    val number = current.episodeNumber
    if (number != null) {
        return items
            .filter { it.kind == ServerLibraryKind.VIDEO && it.id != current.id && (it.episodeNumber ?: -1) > number }
            .minByOrNull { it.episodeNumber ?: Int.MAX_VALUE }
    }
    val index = items.indexOfFirst { it.id == current.id }
    if (index < 0) return null
    return items.drop(index + 1).firstOrNull { it.kind == ServerLibraryKind.VIDEO }
}

enum class LibraryMenuAction { PLAY, ADD, QUEUE_NEXT }

/** Play, and, in a room, add to the room playlist and queue the next episode when there is one. */
fun libraryMenuActions(inRoom: Boolean, canQueueNext: Boolean): List<LibraryMenuAction> = if (inRoom) {
    buildList {
        add(LibraryMenuAction.PLAY)
        add(LibraryMenuAction.ADD)
        if (canQueueNext) add(LibraryMenuAction.QUEUE_NEXT)
    }
} else {
    listOf(LibraryMenuAction.PLAY)
}

fun libraryPoster(item: ServerLibraryItem, style: ServerLibraryStyle): LibraryPoster {
    val (badge, live) = posterBadge(item, style)
    return when (style) {
        ServerLibraryStyle.CHANNELS -> LibraryPoster(
            key = item.id,
            title = item.title,
            subtitle = channelSubtitle(item),
            imageUrl = item.imageUrl,
            badge = badge,
            badgeLive = live,
            chip = null,
            aspect = 1f,
            round = true,
        )
        ServerLibraryStyle.ANIME -> if (item.kind == ServerLibraryKind.FOLDER) {
            LibraryPoster(
                key = item.id,
                title = item.title,
                subtitle = seriesSubtitle(item),
                imageUrl = item.imageUrl,
                badge = null,
                badgeLive = false,
                chip = item.malStatus?.label,
                aspect = 2f / 3f,
                round = false,
            )
        } else {
            LibraryPoster(
                key = item.id,
                title = item.title,
                subtitle = episodeSubtitle(item),
                imageUrl = item.imageUrl,
                badge = badge,
                badgeLive = live,
                chip = null,
                aspect = 16f / 9f,
                round = false,
            )
        }
        ServerLibraryStyle.LIST -> LibraryPoster(
            key = item.id,
            title = item.title,
            subtitle = listLine(item),
            imageUrl = item.imageUrl,
            badge = badge,
            badgeLive = live,
            chip = null,
            aspect = 16f / 9f,
            round = false,
        )
    }
}

/** The Live now row: the stream preview, its title and the game. */
fun liveNowPoster(item: ServerLibraryItem): LibraryPoster = LibraryPoster(
    key = item.id,
    title = item.liveTitle?.takeIf { it.isNotBlank() } ?: item.title,
    subtitle = item.liveGame?.takeIf { it.isNotBlank() },
    imageUrl = item.liveImageUrl ?: item.imageUrl,
    badge = "LIVE",
    badgeLive = true,
    chip = null,
    aspect = 16f / 9f,
    round = false,
)

fun libraryDetail(item: ServerLibraryItem, style: ServerLibraryStyle): String? = when (style) {
    ServerLibraryStyle.ANIME -> if (item.kind == ServerLibraryKind.FOLDER) seriesSubtitle(item) else episodeSubtitle(item)
    ServerLibraryStyle.CHANNELS -> channelSubtitle(item)
    ServerLibraryStyle.LIST -> listLine(item)
}

/** Title line under a list row: the server's subtitle (an artist, when there is one) and the duration. */
private fun listLine(item: ServerLibraryItem): String? {
    val parts = listOfNotNull(item.subtitle?.takeIf { it.isNotBlank() }, durationText(item.durationSeconds))
    return parts.joinToString(" · ").ifBlank { null }
}

private fun posterBadge(item: ServerLibraryItem, style: ServerLibraryStyle): Pair<String?, Boolean> = when {
    style == ServerLibraryStyle.CHANNELS && item.live -> "LIVE" to true
    item.kind == ServerLibraryKind.VIDEO && item.played -> "Watched" to false
    else -> null to false
}

private fun seriesSubtitle(item: ServerLibraryItem): String? {
    val progress = listOfNotNull(
        malProgressText(item.malEpisodesWatched, item.episodeCount),
        malScoreText(item.malScore),
    ).joinToString(" · ")
    if (progress.isNotBlank()) return progress
    return item.year?.toString() ?: item.subtitle?.takeIf { it.isNotBlank() }
}

private fun episodeSubtitle(item: ServerLibraryItem): String? {
    val parts = listOfNotNull(
        item.episodeNumber?.let { "Episode $it" },
        item.subtitle?.takeIf { it.isNotBlank() },
        durationText(item.durationSeconds),
    )
    return parts.distinct().joinToString(" · ").ifBlank { null }
}

private fun channelSubtitle(item: ServerLibraryItem): String? {
    val live = listOfNotNull(item.liveTitle?.takeIf { it.isNotBlank() }, item.liveGame?.takeIf { it.isNotBlank() })
        .joinToString(" · ")
    if (live.isNotBlank()) return live
    return item.subtitle?.takeIf { it.isNotBlank() }
}

private fun durationText(seconds: Double?): String? {
    val length = seconds?.takeIf { it > 0 } ?: return null
    val minutes = (length / 60).toInt()
    return if (minutes < 1) "< 1 min" else "$minutes min"
}
