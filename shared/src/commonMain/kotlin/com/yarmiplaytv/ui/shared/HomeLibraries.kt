package com.yarmiplaytv.ui.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.libraries.ServerLibrary
import com.yarmiplaytv.libraries.ServerLibraryClient
import com.yarmiplaytv.libraries.ServerLibraryStyle
import com.yarmiplaytv.libraries.librariesFallbackTile
import com.yarmiplaytv.libraries.serverLibrariesVisible
import com.yarmiplaytv.libraries.serverLibraryStyle
import com.yarmiplaytv.media.CompositeMediaSource
import com.yarmiplaytv.media.LoadEpoch
import com.yarmiplaytv.media.MediaItem
import com.yarmiplaytv.media.MediaSource
import com.yarmiplaytv.media.catchingLoad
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
 * Loads poster libraries once the server has advertised them. A library that is not in that list has no card.
 * Until the list arrives, or when it has other libraries too, [GhostLibraryHome.showTile] keeps the plain Libraries tile.
 */
@Composable
fun rememberGhostLibraries(container: AppContainer): GhostLibraryHome {
    val room by container.sync.roomView.collectAsStateWithLifecycle()
    val session by container.sync.session.collectAsStateWithLifecycle()
    val visible = serverLibrariesVisible(room)
    val loads = remember { LoadEpoch() }
    var libraries by remember { mutableStateOf<List<ServerLibrary>?>(null) }
    var posters by remember { mutableStateOf<List<GhostLibraryPoster>>(emptyList()) }
    LaunchedEffect(visible, session?.baseUrl, session?.protocol) {
        val ticket = loads.open()
        if (!visible) {
            if (loads.isCurrent(ticket)) {
                libraries = emptyList()
                posters = emptyList()
            }
            return@LaunchedEffect
        }
        if (loads.isCurrent(ticket)) {
            libraries = null
            posters = emptyList()
        }
        val client = ServerLibraryClient({ container.sync.session.value })
        val loaded = catchingLoad { client.libraries() }.getOrNull()
        if (!loads.isCurrent(ticket)) return@LaunchedEffect
        libraries = loaded
        if (loaded == null) return@LaunchedEffect
        val next = loaded.mapNotNull { library ->
            val style = serverLibraryStyle(library)
            if (style == ServerLibraryStyle.LIST) return@mapNotNull null
            val image = catchingLoad {
                client.items(library.id, null, null, null).items.firstNotNullOfOrNull { it.imageUrl }
            }.getOrNull()
            GhostLibraryPoster(library, style, image)
        }
        if (!loads.isCurrent(ticket)) return@LaunchedEffect
        posters = next
    }
    return GhostLibraryHome(posters, librariesFallbackTile(visible, if (visible) libraries else emptyList()))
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
