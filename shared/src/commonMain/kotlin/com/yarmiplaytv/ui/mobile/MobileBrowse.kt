package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.media.FileNames
import com.yarmiplaytv.media.LoadEpoch
import com.yarmiplaytv.media.MediaItem
import com.yarmiplaytv.media.MediaItemType
import com.yarmiplaytv.media.catchingLoad
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.ManagedRooms
import com.yarmiplaytv.ui.browse.aspectFor
import com.yarmiplaytv.libraries.ServerLibraryClient
import com.yarmiplaytv.search.SEARCH_MIN_QUERY
import com.yarmiplaytv.search.SearchHit
import com.yarmiplaytv.search.SearchSection
import com.yarmiplaytv.search.gatherSearch
import com.yarmiplaytv.ui.browse.openItem
import com.yarmiplaytv.ui.browse.serverNameOf
import com.yarmiplaytv.ui.search.openSearchHit
import com.yarmiplaytv.ui.browse.subtitleFor
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.shared.AnimeListIcons
import com.yarmiplaytv.ui.shared.malInfo
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.SurfaceInk
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobileTopBar(
    title: String,
    nav: Navigator,
    subtitle: String? = null,
    showBack: Boolean = nav.canGoBack,
    onBack: () -> Unit = nav::back,
    actions: @Composable () -> Unit = {},
) {
    TopAppBar(
        title = {
            Column {
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelMedium, color = AppColors.TextDim, maxLines = 1)
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        navigationIcon = {
            if (showBack) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        },
        actions = { actions() },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = AppColors.Background),
        // MobileScaffold already pads its content below the status bar.
        windowInsets = WindowInsets(0),
    )
}

@Composable
internal fun MobileItemGrid(container: AppContainer, items: List<MediaItem>, kind: DeviceKind, showServer: Boolean = false, onClick: (MediaItem) -> Unit) {
    val source by container.mediaSource.collectAsStateWithLifecycle()
    val aspect = aspectFor(items)
    val min = when {
        aspect < 1f && kind.isLarge -> 150.dp
        aspect < 1f -> 110.dp
        kind.isLarge -> 240.dp
        else -> 170.dp
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(min),
        modifier = Modifier.fillMaxSize().testTag("grid"),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(items, key = { it.uniqueKey }) { item ->
            PosterTile(
                title = if (item.type == MediaItemType.EPISODE) item.displayTitle else item.name,
                subtitle = subtitleFor(item, if (showServer) serverNameOf(source, item) else null),
                imageUrl = source?.imageUrl(item, if (aspect < 1f) 300 else 480),
                aspectRatio = aspect,
                placeholder = when (item.type) {
                    MediaItemType.SERIES, MediaItemType.SEASON, MediaItemType.EPISODE -> Icons.Filled.Tv
                    MediaItemType.MOVIE, MediaItemType.VIDEO -> Icons.Filled.Movie
                    MediaItemType.ARTIST -> Icons.Filled.Groups
                    MediaItemType.ALBUM, MediaItemType.TRACK -> Icons.Filled.Audiotrack
                    else -> Icons.Filled.Folder
                },
                badge = if (item.played) "Watched" else null,
                onClick = { onClick(item) },
            )
        }
    }
}

@Composable
fun MobileBrowseScreen(container: AppContainer, nav: Navigator, parent: MediaItem, kind: DeviceKind) {
    val source by container.mediaSource.collectAsStateWithLifecycle()
    var items by remember { mutableStateOf<List<MediaItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val loads = remember { LoadEpoch() }
    LaunchedEffect(parent.id, source) {
        val ticket = loads.open()
        val s = source ?: return@LaunchedEffect
        val loaded = catchingLoad { s.children(parent) }
        if (!loads.isCurrent(ticket)) return@LaunchedEffect
        loaded.onSuccess { items = it }.onFailure { error = it.message }
    }
    Column(Modifier.fillMaxSize()) {
        MobileTopBar(parent.name, nav, subtitle = parent.seriesName?.takeIf { parent.type == MediaItemType.SEASON }) {
            if (parent.type == MediaItemType.SEASON) {
                val episodes = items.orEmpty().filter { it.isPlayable }
                if (kind.isLarge) {
                    FilledTonalButton(
                        { container.playlist.addToRoomPlaylist(episodes) },
                        enabled = episodes.isNotEmpty(),
                        modifier = Modifier.testTag("browse_add_all"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null)
                        Text(" Add all to playlist")
                    }
                } else {
                    IconButton(
                        { container.playlist.addToRoomPlaylist(episodes) },
                        enabled = episodes.isNotEmpty(),
                        modifier = Modifier.testTag("browse_add_all"),
                    ) { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "Add all to playlist") }
                }
            }
            if (container.mal.client.configured && parent.malInfo() != null) {
                IconButton(onClick = { nav.push(Screen.MalEntry(parent)) }, Modifier.testTag("browse_mal")) { Icon(AnimeListIcons.MyAnimeList, contentDescription = "MyAnimeList") }
            }
            if (container.anilist.client.configured && parent.malInfo() != null) {
                IconButton(onClick = { nav.push(Screen.AniListEntry(parent)) }, Modifier.testTag("browse_anilist")) { Icon(AnimeListIcons.AniList, contentDescription = "AniList") }
            }
            IconButton(onClick = { nav.push(Screen.Search()) }) { Icon(Icons.Filled.Search, contentDescription = "Search") }
        }
        when {
            error != null -> EmptyMessage("Couldn't load: $error")
            items == null -> EmptyMessage("Loading…")
            items!!.isEmpty() -> EmptyMessage("Nothing here")
            else -> MobileItemGrid(container, items!!, kind) { openItem(container, nav, it) }
        }
    }
}

/** Bumped when Search is opened or asked for again, so the field can take focus. */
internal val LocalSearchFocusRequest = staticCompositionLocalOf { 0 }

@Composable
fun MobileSearchScreen(container: AppContainer, nav: Navigator, initialQuery: String, pickFor: String?, kind: DeviceKind) {
    val source by container.mediaSource.collectAsStateWithLifecycle()
    val serverLibraries by container.ghostLibraries.serverLibraries.collectAsStateWithLifecycle()
    val deviceFiles by container.local.files.collectAsStateWithLifecycle()
    val openedFiles by container.local.opened.collectAsStateWithLifecycle()
    val shareCount by container.shares.locations.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf(initialQuery.ifEmpty { pickFor?.let { FileNames.parse(it).title } ?: "" }) }
    var sections by remember { mutableStateOf<List<SearchSection>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    val searches = remember { LoadEpoch() }
    val scope = rememberCoroutineScope()
    val api = remember(container) { ServerLibraryClient({ container.sync.session.value }) }
    val fieldFocus = remember { FocusRequester() }
    val focusRequest = LocalSearchFocusRequest.current
    LaunchedEffect(focusRequest) { runCatching { fieldFocus.requestFocus() } }
    LaunchedEffect(query, source, serverLibraries, deviceFiles, openedFiles, shareCount) {
        val ticket = searches.open()
        if (query.length < SEARCH_MIN_QUERY) {
            if (searches.isCurrent(ticket)) sections = emptyList()
            return@LaunchedEffect
        }
        delay(400)
        if (searches.isCurrent(ticket)) searching = true
        val files = (deviceFiles + openedFiles).distinctBy { it.uri }
        val found = catchingLoad {
            gatherSearch(query, source, serverLibraries, container.ghostLibraries::browsedItems, api, files, container.shares)
        }
        if (!searches.isCurrent(ticket)) return@LaunchedEffect
        sections = found.getOrElse { emptyList() }
        searching = false
    }
    Column(Modifier.fillMaxSize().testTag("search")) {
        MobileTopBar(if (pickFor != null) "Pick the item to play" else "Search", nav, subtitle = pickFor, showBack = nav.canGoBack)
        OutlinedTextField(
            query, { query = it },
            label = { Text("Title") },
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (kind.isLarge) 24.dp else 16.dp)
                .focusRequester(fieldFocus)
                .testTag("search_field"),
        )
        when {
            searching && sections.isEmpty() -> EmptyMessage("Searching…")
            query.length >= SEARCH_MIN_QUERY && sections.isEmpty() -> EmptyMessage("No results")
            else -> SearchResultList(sections) { openSearchHit(scope, container, nav, it, pickFor) }
        }
    }
}

@Composable
private fun SearchResultList(sections: List<SearchSection>, onClick: (SearchHit) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().testTag("search_results"), contentPadding = PaddingValues(bottom = 24.dp)) {
        sections.forEachIndexed { index, section ->
            item(key = "section:$index:${section.title}") {
                Text(
                    section.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = AppColors.TextDim,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 4.dp).testTag("search_section"),
                )
            }
            items(section.hits, key = { it.key }) { hit ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onClick(hit) }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("search_hit"),
                ) {
                    Text(hit.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    hit.subtitle?.let {
                        Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobileItemActionsSheet(container: AppContainer, item: MediaItem, onDismiss: () -> Unit, onMal: (() -> Unit)? = null) {
    val room by container.sync.roomView.collectAsStateWithLifecycle()
    val inRoom = room.status == ConnectionStatus.CONNECTED
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = AppColors.Surface, contentColor = AppColors.OnSurface, modifier = Modifier.exposeTestTags()) {
        SurfaceInk {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item.seriesName?.let { Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.titleSmall) }
            Text(item.displayTitle, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            item.fileName?.let { Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            item.overview?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis) }
            androidx.compose.foundation.layout.Spacer(Modifier.height(2.dp))
            if (inRoom) {
                Button({ container.playlist.playInRoom(item); onDismiss() }, Modifier.fillMaxWidth().testTag("action_play_room")) {
                    Icon(Icons.Filled.Groups, contentDescription = null); Text("  Play for everyone in '${ManagedRooms.label(room.room)}'")
                }
                if (item.type == MediaItemType.EPISODE && !room.followsOperators) {
                    FilledTonalButton({ container.playlist.queueRestOfSeason(item, playAnchor = true); onDismiss() }, Modifier.fillMaxWidth().testTag("action_play_queue_season")) {
                        Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null); Text("  Play & queue rest of season")
                    }
                    FilledTonalButton({ container.playlist.queueNextEpisode(item); onDismiss() }, Modifier.fillMaxWidth().testTag("action_queue_next")) {
                        Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null); Text("  Queue next episode")
                    }
                    FilledTonalButton({ container.playlist.queueRestOfSeason(item, playAnchor = false); onDismiss() }, Modifier.fillMaxWidth().testTag("action_queue_season")) {
                        Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null); Text("  Queue rest of season")
                    }
                }
                FilledTonalButton({ container.playlist.addToRoomPlaylist(item); onDismiss() }, Modifier.fillMaxWidth()) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null); Text("  Add to room playlist")
                }
                FilledTonalButton({ container.playlist.playHere(item); onDismiss() }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null); Text("  Play only on this device")
                }
            } else {
                Button({ container.playlist.playHere(item); onDismiss() }, Modifier.fillMaxWidth().testTag("action_play")) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null); Text("  Play")
                }
                Text("Join a Syncplay room to watch together.", color = AppColors.TextDim)
            }
            if (onMal != null && container.mal.client.configured && item.malInfo() != null) {
                OutlinedButton({ onDismiss(); onMal() }, Modifier.fillMaxWidth().testTag("action_mal")) {
                    Icon(AnimeListIcons.MyAnimeList, contentDescription = null); Text("  MyAnimeList…")
                }
            }
        }
        }
    }
}

@Composable
internal fun Spaced(content: @Composable () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
