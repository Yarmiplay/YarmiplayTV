package com.yarmiplaytv.ui.browse

import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.media.CompositeMediaSource
import com.yarmiplaytv.media.MediaItem
import com.yarmiplaytv.media.MediaItemType
import com.yarmiplaytv.media.MediaSource
import com.yarmiplaytv.sync.skipsItemChoices
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen

fun openItem(container: AppContainer, nav: Navigator, item: MediaItem) {
    if (!item.isPlayable) {
        nav.push(Screen.Browse(item))
        return
    }
    val inRoom = container.sync.room.value.status == ConnectionStatus.CONNECTED
    if (skipsItemChoices(inRoom, container.settings.value.instantAddToPlaylist)) {
        container.playlist.addToRoomPlaylist(item)
    } else {
        nav.actionItem = item
    }
}

fun aspectFor(items: List<MediaItem>): Float {
    val music = items.count { it.type in setOf(MediaItemType.ARTIST, MediaItemType.ALBUM, MediaItemType.TRACK) }
    if (music > items.size / 2) return 1f
    val posters = items.count { it.type in setOf(MediaItemType.SERIES, MediaItemType.MOVIE, MediaItemType.SEASON) }
    return if (posters > items.size / 2) 2f / 3f else 16f / 9f
}

/** [server] is the item's server name, given where items from several servers are mixed (search). */
fun subtitleFor(item: MediaItem, server: String? = null): String? {
    val detail = when (item.type) {
        MediaItemType.EPISODE -> listOfNotNull(item.seriesName, item.durationSeconds?.let { "${(it / 60).toInt()} min" }).joinToString(" · ")
        MediaItemType.MOVIE -> item.year?.toString()
        MediaItemType.SERIES -> item.year?.toString()
        MediaItemType.VIDEO -> item.fileName
        MediaItemType.ARTIST -> "Artist"
        MediaItemType.ALBUM -> listOfNotNull(item.artistName, item.year?.toString()).joinToString(" · ")
        MediaItemType.TRACK -> listOfNotNull(item.artistName, item.albumName, item.durationSeconds?.let { "${(it / 60).toInt()}:${((it % 60).toInt()).toString().padStart(2, '0')}" }).joinToString(" · ")
        else -> null
    }
    if (server == null) return detail
    return listOfNotNull(detail?.takeIf { it.isNotEmpty() }, server).joinToString(" · ")
}

/** The name of [item]'s server when [source] browses several servers, else null. */
fun serverNameOf(source: MediaSource?, item: MediaItem): String? = (source as? CompositeMediaSource)?.sourceOf(item)?.displayName
