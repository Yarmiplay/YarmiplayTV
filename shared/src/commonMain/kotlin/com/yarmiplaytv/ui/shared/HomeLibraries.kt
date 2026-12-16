package com.yarmiplaytv.ui.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.libraries.ServerLibrary
import com.yarmiplaytv.libraries.ServerLibraryStyle
import com.yarmiplaytv.media.CompositeMediaSource
import com.yarmiplaytv.media.MediaItem
import com.yarmiplaytv.media.MediaSource
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen

/** A show library or a live-channel library, shown as a poster beside the Jellyfin libraries. */
data class GhostLibraryPoster(
    val library: ServerLibrary,
    val style: ServerLibraryStyle,
    val imageUrl: String?,
    /** The library, or one of its items, plays as audio. */
    val audioOnly: Boolean = false,
)

/** Posters for the home row, and whether the single Libraries tile is still the way in. */
data class GhostLibraryHome(
    val posters: List<GhostLibraryPoster> = emptyList(),
    val showTile: Boolean = true,
)

/**
 * The poster libraries for the home row, from the app-wide [GhostLibraryStore]: shown at once from what is kept, and
 * refreshed behind the cards when the list is old. Until the list arrives, or when it has other libraries too,
 * [GhostLibraryHome.showTile] keeps the plain Libraries tile.
 */
@Composable
fun rememberGhostLibraries(container: AppContainer): GhostLibraryHome {
    val store = container.ghostLibraries
    val home by store.home.collectAsStateWithLifecycle()
    LaunchedEffect(store) { store.refresh() }
    return home
}

enum class HomeLibraryIcon { FOLDER, TV, MOVIE, ANIME, CHANNEL }

class HomeLibraryCard(
    val key: String,
    val title: String,
    val subtitle: String?,
    val imageUrl: String?,
    val icon: HomeLibraryIcon,
    val onClick: () -> Unit,
)

/** Jellyfin libraries, then the server's poster libraries, in the server's order. */
fun homeLibraryCards(
    jellyfin: List<MediaItem>,
    source: MediaSource?,
    ghost: GhostLibraryHome,
    openJellyfin: (MediaItem) -> Unit,
    openGhost: (GhostLibraryPoster) -> Unit,
): List<HomeLibraryCard> = buildList {
    jellyfin.forEach { library ->
        add(
            HomeLibraryCard(
                key = library.uniqueKey,
                title = library.name,
                subtitle = (source as? CompositeMediaSource)?.sourceOf(library)?.displayName,
                imageUrl = source?.imageUrl(library, 360),
                icon = when (library.collectionType) {
                    "tvshows" -> HomeLibraryIcon.TV
                    "movies" -> HomeLibraryIcon.MOVIE
                    else -> HomeLibraryIcon.FOLDER
                },
                onClick = { openJellyfin(library) },
            ),
        )
    }
    ghost.posters.forEach { poster ->
        add(
            HomeLibraryCard(
                key = "ghost_${poster.library.id}",
                title = poster.library.name,
                subtitle = null,
                imageUrl = poster.imageUrl,
                icon = when (poster.style) {
                    ServerLibraryStyle.CHANNELS -> HomeLibraryIcon.CHANNEL
                    ServerLibraryStyle.ANIME -> HomeLibraryIcon.ANIME
                    ServerLibraryStyle.LIST -> HomeLibraryIcon.FOLDER
                },
                onClick = { openGhost(poster) },
            ),
        )
    }
}

fun openGhostLibrary(nav: Navigator, poster: GhostLibraryPoster) {
    nav.push(libraryScreen(poster.library, poster.style, poster.audioOnly))
}

/** A library from the full list, using the card's presentation once the store has classified it. */
fun openListedLibrary(store: GhostLibraryStore, nav: Navigator, library: ServerLibrary) {
    val poster = store.posterFor(library.id)
    nav.push(
        libraryScreen(
            library,
            poster?.style ?: library.style ?: ServerLibraryStyle.LIST,
            poster?.audioOnly == true || library.audioOnly == true,
        ),
    )
}

/** The presentation already decided for [library], or the server's `style`, or a text list. */
fun listedLibraryStyle(store: GhostLibraryStore, library: ServerLibrary): ServerLibraryStyle =
    store.posterFor(library.id)?.style ?: library.style ?: ServerLibraryStyle.LIST

internal fun libraryScreen(library: ServerLibrary, style: ServerLibraryStyle, audioOnly: Boolean) =
    Screen.ServerLibraries(
        libraryId = library.id,
        libraryName = library.name,
        searchable = library.searchable,
        style = style,
        inferStyle = library.style == null,
        audioOnly = audioOnly,
        searchPlaceholder = library.searchPlaceholder,
    )
