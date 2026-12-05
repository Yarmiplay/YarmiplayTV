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

/** The Libraries tile stays when Anime and Channels are not both taking its place. */
fun librariesFallbackTile(serverVisible: Boolean, libraries: List<ServerLibrary>?): Boolean {
    if (!serverVisible) return false
    if (libraries == null) return true
    val posters = libraries.count { serverLibraryStyle(it) != ServerLibraryStyle.LIST }
    if (posters == 0) return true
    return posters < libraries.size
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
            subtitle = item.subtitle,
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
    ServerLibraryStyle.LIST -> item.subtitle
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
