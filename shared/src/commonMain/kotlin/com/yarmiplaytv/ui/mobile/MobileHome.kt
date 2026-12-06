package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.media.CompositeMediaSource
import com.yarmiplaytv.media.LoadEpoch
import com.yarmiplaytv.media.MediaItem
import com.yarmiplaytv.media.MediaItemType
import com.yarmiplaytv.media.MediaSource
import com.yarmiplaytv.media.catchingLoad
import com.yarmiplaytv.media.jellyfin.JellyfinSource
import com.yarmiplaytv.media.plex.PlexSource
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.ManagedRooms
import com.yarmiplaytv.ui.browse.openItem
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.shared.ServerRecent
import com.yarmiplaytv.ui.shared.recentByServer
import com.yarmiplaytv.ui.shared.savedRoomLabel
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.shared.HomeLibraryCard
import com.yarmiplaytv.ui.shared.HomeLibraryIcon
import com.yarmiplaytv.ui.shared.homeCards
import com.yarmiplaytv.ui.shared.homeLibraryCards
import com.yarmiplaytv.ui.shared.openGhostLibrary
import com.yarmiplaytv.ui.shared.rememberGhostLibraries
import kotlinx.coroutines.flow.map

@Composable
fun MobileHomeScreen(container: AppContainer, nav: Navigator, kind: DeviceKind) {
    if (kind == DeviceKind.DESKTOP) {
        DesktopHomeScreen(container, nav)
        return
    }
    val room by container.sync.roomView.collectAsStateWithLifecycle()
    val source by container.mediaSource.collectAsStateWithLifecycle()
    val jellyfin by container.jellyfinServers.collectAsStateWithLifecycle()
    val plex by container.plexServers.collectAsStateWithLifecycle()
    val nowPlaying by container.playlist.nowPlaying.collectAsStateWithLifecycle()
    val localFiles by container.local.files.collectAsStateWithLifecycle()
    val folders by container.local.folders.collectAsStateWithLifecycle()
    var recent by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var serverRecents by remember { mutableStateOf<List<ServerRecent>>(emptyList()) }
    val ghostLibraries = rememberGhostLibraries(container)
    val loads = remember { LoadEpoch() }

    // Jellyfin libraries stay on the Library tab. Server libraries are the only library posters on this Home.
    LaunchedEffect(source) {
        val ticket = loads.open()
        val s = source ?: run {
            if (loads.isCurrent(ticket)) {
                recent = emptyList(); serverRecents = emptyList()
            }
            return@LaunchedEffect
        }
        if (s is CompositeMediaSource) {
            val rows = catchingLoad { recentByServer(s.sources) }
            if (!loads.isCurrent(ticket)) return@LaunchedEffect
            recent = emptyList()
            serverRecents = rows.getOrElse { emptyList() }
        } else {
            val latest = catchingLoad { s.recent() }
            if (!loads.isCurrent(ticket)) return@LaunchedEffect
            serverRecents = emptyList()
            latest.onSuccess { recent = it }
        }
    }

    val cardWidth = if (kind.isLarge) 260.dp else 200.dp
    LazyColumn(Modifier.fillMaxSize().testTag("home"), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            // Desktop has the app's name at the top of its side list; there Home is titled like the other sections.
            if (kind == DeviceKind.DESKTOP) {
                MobileTopBar("Home", nav, showBack = false, actions = {
                    TopSearchButton(onClick = { nav.push(Screen.Search()) })
                    IconButton(onClick = { container.exitApp() }, modifier = Modifier.testTag("home_exit_app")) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Exit YarmiplayTV", tint = AppColors.TextDim)
                    }
                })
            } else {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppMark(32.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("YarmiplayTV", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.weight(1f))
                    TopSearchButton(onClick = { nav.push(Screen.Search()) })
                    IconButton(onClick = { container.exitApp() }, modifier = Modifier.testTag("home_exit_app")) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Exit YarmiplayTV", tint = AppColors.TextDim)
                    }
                }
            }
        }
        item { UpdateBanner(container, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) }
        item { WhatsNewCard(container, nav, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) }
        item {
            CardGrid(multiColumn = kind != DeviceKind.PHONE, modifier = Modifier.padding(horizontal = 16.dp)) {
                homeCards(container, nav, tv = false, showServerLibraryTile = ghostLibraries.showTile).forEach { card ->
                    StatusCard(card.icon, card.title, card.detail, card.dot, card.onClick, Modifier.fillMaxWidth().testTag(card.kind.tag))
                }
            }
        }
        val libraryCards = homeLibraryCards(emptyList(), source, ghostLibraries, { nav.push(Screen.Browse(it)) }) { openGhostLibrary(nav, it) }
        if (libraryCards.isNotEmpty()) {
            item { HomeLibraryPosterRow(libraryCards, if (kind.isLarge) 200.dp else 168.dp) }
        }
        if (recent.isNotEmpty()) {
            item { RecentRow(container, nav, "Continue watching & recently added", recent, source, cardWidth, wrap = kind == DeviceKind.DESKTOP) }
        }
        serverRecents.forEach { row ->
            if (row.items.isNotEmpty()) {
                item(key = "recent_${row.server.key}") { RecentRow(container, nav, row.title, row.items, row.server, cardWidth, wrap = kind == DeviceKind.DESKTOP) }
            } else if (row.error != null) {
                item(key = "recent_${row.server.key}") {
                    Text("Couldn't load ${row.server.displayName}: ${row.error}", color = AppColors.Error, modifier = Modifier.padding(16.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecentRow(
    container: AppContainer,
    nav: Navigator,
    title: String,
    items: List<MediaItem>,
    source: MediaSource?,
    cardWidth: Dp,
    wrap: Boolean = false,
) {
    SectionHeader(title, Modifier.padding(top = 12.dp))
    if (wrap) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items.forEach { item ->
                key(item.uniqueKey) {
                    PosterTile(
                        title = item.seriesName ?: item.name,
                        subtitle = if (item.type == MediaItemType.EPISODE) item.displayTitle else item.year?.toString(),
                        imageUrl = source?.imageUrl(item, 480),
                        aspectRatio = 16f / 9f,
                        placeholder = Icons.Filled.Movie,
                        onClick = { openItem(container, nav, item) },
                        modifier = Modifier.width(cardWidth),
                        titleLines = Int.MAX_VALUE,
                        subtitleLines = Int.MAX_VALUE,
                    )
                }
            }
        }
    } else {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(items, key = { it.uniqueKey }) { item ->
                PosterTile(
                    title = item.seriesName ?: item.name,
                    subtitle = if (item.type == MediaItemType.EPISODE) item.displayTitle else item.year?.toString(),
                    imageUrl = source?.imageUrl(item, 480),
                    aspectRatio = 16f / 9f,
                    placeholder = Icons.Filled.Movie,
                    onClick = { openItem(container, nav, item) },
                    modifier = Modifier.width(cardWidth),
                    titleLines = Int.MAX_VALUE,
                    subtitleLines = Int.MAX_VALUE,
                )
            }
        }
    }
}

/** Anime and Channels on phone and desktop Home. A TV puts the Jellyfin libraries in the same row. */
@Composable
fun HomeLibraryPosterRow(cards: List<HomeLibraryCard>, cardWidth: Dp) {
    SectionHeader("Libraries")
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.testTag("home_libraries")) {
        items(cards, key = { it.key }) { card ->
            PosterTile(
                title = card.title,
                subtitle = card.subtitle,
                imageUrl = card.imageUrl,
                aspectRatio = 16f / 9f,
                placeholder = when (card.icon) {
                    HomeLibraryIcon.TV, HomeLibraryIcon.ANIME -> Icons.Filled.Tv
                    HomeLibraryIcon.MOVIE -> Icons.Filled.Movie
                    HomeLibraryIcon.CHANNEL -> Icons.Filled.PlayArrow
                    HomeLibraryIcon.FOLDER -> Icons.Filled.Folder
                },
                onClick = card.onClick,
                modifier = Modifier.width(cardWidth).testTag("home_library_${card.key}"),
                titleLines = Int.MAX_VALUE,
                subtitleLines = Int.MAX_VALUE,
            )
        }
    }
}

private val MinCardWidth = 280.dp

/**
 * One column on phones; on wider screens as many equal columns of at least [MinCardWidth] as fit. The cards of a
 * row are as tall as the one with the most text.
 */
@Composable
private fun CardGrid(multiColumn: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gap = HomeCardGap.roundToPx()
        val width = constraints.maxWidth
        val columns = if (multiColumn) ((width + gap) / (MinCardWidth.roundToPx() + gap)).coerceIn(1, measurables.size.coerceAtLeast(1)) else 1
        val cellWidth = (width - gap * (columns - 1)) / columns
        val rows = measurables.chunked(columns).map { row ->
            val height = row.maxOf { it.minIntrinsicHeight(cellWidth) }
            row.map { it.measure(Constraints.fixed(cellWidth, height)) }
        }
        val rowHeights = rows.map { row -> row.maxOf { it.height } }
        val height = rowHeights.sum() + gap * (rows.size - 1).coerceAtLeast(0)
        layout(width, height) {
            var y = 0
            rows.forEachIndexed { i, row ->
                row.forEachIndexed { j, placeable -> placeable.placeRelative(j * (cellWidth + gap), y) }
                y += rowHeights[i] + gap
            }
        }
    }
}
