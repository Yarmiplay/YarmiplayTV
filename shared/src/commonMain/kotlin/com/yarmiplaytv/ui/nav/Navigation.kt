package com.yarmiplaytv.ui.nav

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.yarmiplaytv.libraries.ServerLibraryStyle
import com.yarmiplaytv.media.MediaItem

sealed interface Screen {
    val key: String

    data object Home : Screen { override val key = "home" }
    data object SyncplayConnect : Screen { override val key = "syncplay" }
    data object Room : Screen { override val key = "room" }
    /** Desktop side list: the room's shared playlist, while in a room and the Room items are split. */
    data object RoomPlaylist : Screen { override val key = "room-playlist" }
    /** Desktop side list: the room's chat, while in a room and the Room items are split. */
    data object RoomChat : Screen { override val key = "room-chat" }
    data object JellyfinLogin : Screen { override val key = "jellyfin" }
    data object PlexLogin : Screen { override val key = "plex" }
    data object Servers : Screen { override val key = "servers" }
    data object Player : Screen { override val key = "player" }
    data object Settings : Screen { override val key = "settings" }
    data object LocalFiles : Screen { override val key = "local" }
    /** Saved SMB and FTP shares and their folders. */
    data object NetworkShares : Screen { override val key = "network-shares" }
    data object Licenses : Screen { override val key = "licenses" }

    /**
     * Media libraries from the connected servers (Jellyfin, Plex).
     * [libraryKey] opens one library, the way Home's "See all" does; null shows every library's items.
     */
    data class Library(val libraryKey: String? = null) : Screen {
        override val key = "library"
    }
    data class Browse(val item: MediaItem) : Screen { override val key = "browse/${item.uniqueKey}" }
    /** MyAnimeList and AniList side by side, where Home's one Anime lists card leads when both are available. */
    data object AnimeLists : Screen { override val key = "anime-lists" }
    data object MalLogin : Screen { override val key = "mal-login" }
    /** MyAnimeList: the account, your list, matches and settings. */
    data object Mal : Screen { override val key = "mal" }
    /** The patch notes of this version and the ones before it. */
    data object WhatsNew : Screen { override val key = "whats-new" }
    /** A show from the library on MyAnimeList. */
    data class MalEntry(val item: MediaItem) : Screen { override val key = "mal/${item.uniqueKey}" }
    data object AniListLogin : Screen { override val key = "anilist-login" }
    /** AniList: the account, your list, matches and settings. */
    data object AniList : Screen { override val key = "anilist" }
    /** A show from the library on AniList. */
    data class AniListEntry(val item: MediaItem) : Screen { override val key = "anilist/${item.uniqueKey}" }

    /** [pickFor] is set when the user is choosing a substitute for a playlist entry that wasn't found. */
    data class Search(val initialQuery: String = "", val pickFor: String? = null) : Screen {
        override val key = "search/$pickFor"
    }

    /**
     * Libraries the connected server advertised. [libraryId] null lists them; otherwise one library,
     * or the folder [parentId] inside it.
     */
    data class ServerLibraries(
        val libraryId: String? = null,
        val libraryName: String = "Libraries",
        val parentId: String? = null,
        val searchable: Boolean = false,
        /** Poster grid, live-channel grid, or a text list. The server's `style`, or what the items imply. */
        val style: ServerLibraryStyle = ServerLibraryStyle.LIST,
        /**
         * True when the server omitted `style`, so a text list may still become a grid once its items arrive.
         * An explicit `list` stays a list, including a library whose items play as audio.
         */
        val inferStyle: Boolean = false,
        /** Shown on a series page when the server sent them. */
        val overview: String? = null,
        val year: Int? = null,
        /** This library plays as audio. An item can say so on its own as well. */
        val audioOnly: Boolean = false,
        /** Hint for the search box, from the server's `search_placeholder`. Null keeps the client's own hint. */
        val searchPlaceholder: String? = null,
    ) : Screen {
        override val key = "server-libraries/${libraryId.orEmpty()}/${parentId.orEmpty()}"
    }
}

class Navigator(private val stack: SnapshotStateList<Screen>, private val onRemoved: (Screen) -> Unit = {}) {
    val current: Screen get() = stack.lastOrNull() ?: Screen.Home

    /** Playable item whose action sheet (play in room / play here / add to playlist) is open. */
    var actionItem by mutableStateOf<MediaItem?>(null)
    val canGoBack: Boolean get() = stack.size > 1

    fun push(screen: Screen) {
        if (current == screen) return
        if (screen == Screen.Player && stack.remove(Screen.Player)) onRemoved(Screen.Player)
        stack.add(screen)
    }

    fun back() {
        if (stack.size > 1) onRemoved(stack.removeAt(stack.lastIndex))
    }

    fun popTo(screen: Screen) {
        while (stack.size > 1 && current != screen) onRemoved(stack.removeAt(stack.lastIndex))
    }

    /** Switches to a top-level destination (bottom bar / rail), dropping everything above Home. */
    fun switchTab(screen: Screen) {
        popTo(Screen.Home)
        if (screen != Screen.Home) push(screen)
    }
}
