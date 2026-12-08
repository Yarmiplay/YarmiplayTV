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
                icon = if (poster.style == ServerLibraryStyle.CHANNELS) HomeLibraryIcon.CHANNEL else HomeLibraryIcon.ANIME,
                onClick = { openGhost(poster) },
            ),
        )
    }
}

fun openGhostLibrary(nav: Navigator, poster: GhostLibraryPoster) {
    nav.push(
        Screen.ServerLibraries(
            libraryId = poster.library.id,
            libraryName = poster.library.name,
            searchable = poster.library.searchable,
            style = poster.style,
        ),
    )
}
