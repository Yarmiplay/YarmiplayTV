package com.yarmiplaytv.ui.shared

import com.yarmiplaytv.media.MediaSource
import com.yarmiplaytv.media.jellyfin.JellyfinSource
import com.yarmiplaytv.media.plex.PlexServer
import com.yarmiplaytv.media.plex.PlexSource

/** "Jellyfin" or "Plex" for a [MediaSource.kind]. */
fun kindName(kind: String): String = when (kind) {
    JellyfinSource.KIND -> "Jellyfin"
    PlexSource.KIND -> "Plex"
    else -> "Media server"
}

/**
 * Who is signed in and where, e.g. "Jellyfin · sam · http://192.168.1.20:8096"; without [withKind] when it's already
 * under a Jellyfin or Plex heading.
 */
fun serverDetail(source: MediaSource, withKind: Boolean = true): String {
    val (user, url) = when (source) {
        is JellyfinSource -> source.session.userName to source.session.serverUrl
        is PlexSource -> source.session.userName to source.session.serverUrl
        else -> "" to ""
    }
    val shared = (source as? JellyfinSource)?.session?.let { s ->
        when {
            s.noLongerShared -> "No longer shared, remove it"
            s.isShared -> "Shared by the Syncplay host at ${s.sharedBy}"
            else -> ""
        }
    }.orEmpty()
    return listOf(if (withKind) kindName(source.kind) else "", user, url, shared).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** A Jellyfin a Syncplay host shares: removing it just forgets it (its guest account isn't ours). */
fun isSharedServer(source: MediaSource): Boolean = (source as? JellyfinSource)?.session?.isShared == true

/** A server's name with its backend, for lists that mix both, e.g. "Living Room (Jellyfin)". */
fun serverLabel(source: MediaSource): String = "${source.displayName} (${kindName(source.kind)})"

/** Test tag suffix for a server key (keys contain ':', which UiAutomator resource names don't like). */
fun serverTag(key: String): String = key.replace(':', '_')

fun plexServerLabel(server: PlexServer, added: Boolean): String = buildString {
    append(server.name)
    if (!server.owned) append(" (shared)")
    if (added) append(" · added")
}

/**
 * Home's Media servers card, one backend per part: "Jellyfin: Living Room · Plex: 2 servers". Empty when nothing is
 * added yet.
 */
fun mediaServersSummary(jellyfin: List<MediaSource>, plex: List<MediaSource>): String =
    listOf(JellyfinSource.KIND to jellyfin, PlexSource.KIND to plex)
        .filter { it.second.isNotEmpty() }
        .joinToString(" · ") { (kind, servers) -> "${kindName(kind)}: ${serverCount(servers)}" }

/** One server's name, or how many there are: "Living Room", "2 servers". */
fun serverCount(servers: List<MediaSource>): String =
    if (servers.size == 1) servers.single().displayName else "${servers.size} servers"

/** The server that streams a room's file when several have it: the saved one, else the first. */
fun preferredOf(servers: List<MediaSource>, preferredKey: String): MediaSource? =
    servers.firstOrNull { it.key == preferredKey } ?: servers.firstOrNull()

/** The server after the preferred one, for a setting that cycles through them. */
fun nextPreferred(servers: List<MediaSource>, preferredKey: String): String {
    val i = servers.indexOfFirst { it.key == preferredKey }.coerceAtLeast(0)
    return servers[(i + 1) % servers.size].key
}
