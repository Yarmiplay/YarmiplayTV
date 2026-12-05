package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.libraries.LibraryMenuAction
import com.yarmiplaytv.libraries.LibraryPoster
import com.yarmiplaytv.libraries.LibraryProgress
import com.yarmiplaytv.libraries.SERVER_LIBRARY_ERROR
import com.yarmiplaytv.libraries.ServerLibrary
import com.yarmiplaytv.libraries.libraryWaitLabel
import com.yarmiplaytv.libraries.nextEpisodeToWarm
import com.yarmiplaytv.libraries.ServerLibraryApi
import com.yarmiplaytv.libraries.ServerLibraryItem
import com.yarmiplaytv.libraries.ServerLibraryKind
import com.yarmiplaytv.libraries.ServerLibraryStyle
import com.yarmiplaytv.libraries.continueWatching
import com.yarmiplaytv.libraries.libraryDetail
import com.yarmiplaytv.libraries.libraryMenuActions
import com.yarmiplaytv.libraries.libraryPoster
import com.yarmiplaytv.libraries.liveNowPoster
import com.yarmiplaytv.libraries.nextQueueEpisode
import com.yarmiplaytv.libraries.serverLibraryStyle
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.SurfaceInk

/**
 * Libraries the connected server advertised. Anime and Channels use the same poster grid as a media library.
 * Anything else, including an older server, stays a text list. MyAnimeList numbers on a card are the server's.
 */
@Composable
fun ServerLibrariesScreen(
    container: AppContainer,
    nav: Navigator,
    screen: Screen.ServerLibraries,
    kind: DeviceKind = DeviceKind.PHONE,
    api: ServerLibraryApi? = null,
) {
    val state = rememberServerLibraryBrowser(container, screen, api)
    val runner = rememberLibraryActionRunner(container, state.actions)
    val style = screen.resolvedStyle()
    var selected by remember { mutableStateOf<ServerLibraryItem?>(null) }
    LaunchedEffect(runner.playedToken) { if (runner.playedToken > 0) selected = null }
    LaunchedEffect(screen.libraryId, style, state.items) {
        val libraryId = screen.libraryId ?: return@LaunchedEffect
        if (style != ServerLibraryStyle.ANIME) return@LaunchedEffect
        nextEpisodeToWarm(state.items)?.let { runner.warm(libraryId, it) }
    }
    LaunchedEffect(selected?.id) {
        val item = selected ?: return@LaunchedEffect
        val libraryId = screen.libraryId ?: return@LaunchedEffect
        if (style == ServerLibraryStyle.ANIME) runner.warm(libraryId, item)
    }

    if (selected != null) {
        val item = selected!!
        val next = if (style == ServerLibraryStyle.ANIME) nextQueueEpisode(state.items, item) else null
        ServerLibraryActionSheet(
            container,
            item,
            style,
            runner,
            canQueueNext = next != null,
            onDismiss = {
                runner.cancel()
                selected = null
            },
            onQueueNext = {
                val libraryId = screen.libraryId ?: return@ServerLibraryActionSheet
                val episode = next ?: return@ServerLibraryActionSheet
                runner.queueNext(libraryId, episode)
            },
            onPlay = {
                val libraryId = screen.libraryId ?: return@ServerLibraryActionSheet
                runner.play(libraryId, item)
            },
            onAdd = {
                val libraryId = screen.libraryId ?: return@ServerLibraryActionSheet
                runner.add(libraryId, item)
            },
        )
    }

    Column(Modifier.fillMaxSize().testTag("server_libraries")) {
        MobileTopBar(screen.libraryName, nav, showBack = nav.canGoBack, actions = {
            if (state.refreshing || state.loadingMore) {
                CircularProgressIndicator(Modifier.padding(end = 12.dp).size(18.dp).testTag("library_refresh"))
            }
        })
        if (screen.searchable && screen.libraryId != null) {
            OutlinedTextField(
                state.query,
                state.setQuery,
                label = { Text("Search") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("library_search"),
            )
        }
        SeriesHeading(screen.year, screen.overview)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                screen.libraryId == null && state.loading -> EmptyMessage("Loading…")
                screen.libraryId == null && state.error != null && state.libraries.isEmpty() -> LibraryError(state.error, state.retry)
                screen.libraryId == null && state.libraries.isEmpty() -> EmptyMessage("No libraries")
                screen.libraryId == null -> LibraryList(state.libraries) { library ->
                    nav.push(
                        Screen.ServerLibraries(
                            library.id,
                            library.name,
                            searchable = library.searchable,
                            style = serverLibraryStyle(library),
                        ),
                    )
                }
                style == ServerLibraryStyle.LIST -> TextItemList(state, screen, nav) { selected = it }
                else -> PosterLibrary(state, screen, style, kind, nav) { selected = it }
            }
        }
    }
}

@Composable
private fun SeriesHeading(year: Int?, overview: String?) {
    if (year == null && overview.isNullOrBlank()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("library_series")) {
        year?.let { Text(it.toString(), color = AppColors.TextDim, style = MaterialTheme.typography.labelLarge) }
        overview?.takeIf { it.isNotBlank() }?.let {
            Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PosterLibrary(
    state: ServerLibraryBrowserState,
    screen: Screen.ServerLibraries,
    style: ServerLibraryStyle,
    kind: DeviceKind,
    nav: Navigator,
    onVideo: (ServerLibraryItem) -> Unit,
) {
    val atRoot = screen.parentId == null && state.query.isBlank()
    val watching = if (style == ServerLibraryStyle.ANIME && atRoot) continueWatching(state.items) else emptyList()
    val live = if (style == ServerLibraryStyle.CHANNELS && atRoot) state.live else emptyList()
    Column(Modifier.fillMaxSize()) {
        if (watching.isNotEmpty()) {
            PosterStrip("Continue watching", "library_continue", watching.map { libraryPoster(it, style) }, kind) { id ->
                openLibraryItem(state.items, id, screen, style, nav, onVideo)
            }
        }
        if (live.isNotEmpty()) {
            PosterStrip("Live now", "library_live", live.map { liveNowPoster(it) }, kind, wide = true) { id ->
                openLibraryItem(live, id, screen, style, nav, onVideo)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.loading && state.items.isEmpty() -> LibraryPosterSkeleton(kind, if (style == ServerLibraryStyle.CHANNELS) 1f else 2f / 3f, style == ServerLibraryStyle.CHANNELS)
                state.error != null && state.items.isEmpty() -> LibraryError(state.error, state.retry)
                state.items.isEmpty() -> EmptyMessage(if (state.query.isBlank()) "Nothing here" else "No results")
                else -> LibraryPosterGrid(
                    state.items.map { libraryPoster(it, style) },
                    kind,
                    state.loadMore,
                ) { id -> openLibraryItem(state.items, id, screen, style, nav, onVideo) }
            }
        }
    }
}

private fun openLibraryItem(
    items: List<ServerLibraryItem>,
    id: String,
    screen: Screen.ServerLibraries,
    style: ServerLibraryStyle,
    nav: Navigator,
    onVideo: (ServerLibraryItem) -> Unit,
) {
    val item = items.firstOrNull { it.id == id } ?: return
    if (item.kind == ServerLibraryKind.FOLDER) {
        nav.push(
            Screen.ServerLibraries(
                libraryId = screen.libraryId,
                libraryName = item.title,
                parentId = item.id,
                searchable = screen.searchable,
                style = style,
                overview = item.overview,
                year = item.year,
            ),
        )
    } else {
        onVideo(item)
    }
}

@Composable
private fun PosterStrip(
    title: String,
    tag: String,
    posters: List<LibraryPoster>,
    kind: DeviceKind,
    wide: Boolean = false,
    onClick: (String) -> Unit,
) {
    val width = if (kind.isLarge) 200.dp else 148.dp
    Column(Modifier.testTag(tag)) {
        SectionHeader(title)
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(posters, key = { it.key }) { poster ->
                val cardWidth = if (wide) width else if (poster.round) 120.dp else width
                LibraryPosterTile(poster, Modifier.width(cardWidth), onClick)
            }
        }
    }
}

@Composable
internal fun LibraryPosterGrid(posters: List<LibraryPoster>, kind: DeviceKind, onNearEnd: () -> Unit, onClick: (String) -> Unit) {
    val aspect = posters.firstOrNull()?.aspect ?: (2f / 3f)
    val min = when {
        aspect < 1f && kind.isLarge -> 150.dp
        aspect < 1f -> 110.dp
        aspect == 1f && kind.isLarge -> 140.dp
        aspect == 1f -> 108.dp
        kind.isLarge -> 240.dp
        else -> 170.dp
    }
    val gridState = rememberLazyGridState()
    val loadMore by rememberUpdatedState(onNearEnd)
    LaunchedEffect(gridState, posters.size) {
        snapshotFlow {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            posters.isNotEmpty() && last >= posters.size - 6
        }.collect { if (it) loadMore() }
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(min),
        state = gridState,
        modifier = Modifier.fillMaxSize().testTag("library_posters"),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(posters, key = { it.key }) { poster ->
            LibraryPosterTile(poster, Modifier.testTag("library_card_${poster.key}"), onClick)
        }
    }
}

@Composable
private fun LibraryPosterTile(poster: LibraryPoster, modifier: Modifier, onClick: (String) -> Unit) {
    PosterTile(
        title = poster.title,
        subtitle = poster.subtitle,
        imageUrl = poster.imageUrl,
        aspectRatio = poster.aspect,
        placeholder = if (poster.round) Icons.Filled.PlayArrow else if (poster.aspect < 1f) Icons.Filled.Tv else Icons.Filled.PlayArrow,
        onClick = { onClick(poster.key) },
        modifier = modifier,
        badge = poster.badge,
        badgeLive = poster.badgeLive,
        chip = poster.chip,
        circular = poster.round,
    )
}

@Composable
private fun LibraryPosterSkeleton(kind: DeviceKind, aspect: Float, round: Boolean) {
    val min = if (aspect < 1f) { if (kind.isLarge) 150.dp else 110.dp } else { if (kind.isLarge) 140.dp else 108.dp }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(min),
        modifier = Modifier.fillMaxSize().testTag("library_skeleton"),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        userScrollEnabled = false,
    ) {
        items(8) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspect)
                    .clip(if (round) CircleShape else RoundedCornerShape(12.dp))
                    .background(AppColors.SurfaceHigh)
                    .testTag("library_skeleton_card"),
            )
        }
    }
}

@Composable
private fun TextItemList(
    state: ServerLibraryBrowserState,
    screen: Screen.ServerLibraries,
    nav: Navigator,
    onVideo: (ServerLibraryItem) -> Unit,
) {
    when {
        state.loading && state.items.isEmpty() -> EmptyMessage("Loading…")
        state.error != null && state.items.isEmpty() -> LibraryError(state.error, state.retry)
        state.items.isEmpty() -> EmptyMessage(if (state.query.isBlank()) "Nothing here" else "No results")
        else -> {
            val listState = rememberLazyListState()
            LazyColumn(Modifier.fillMaxSize().testTag("library_items"), state = listState) {
                items(state.items, key = { it.id }) { item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (item.kind == ServerLibraryKind.FOLDER) {
                                    nav.push(
                                        Screen.ServerLibraries(
                                            libraryId = screen.libraryId,
                                            libraryName = item.title,
                                            parentId = item.id,
                                            searchable = screen.searchable,
                                            style = ServerLibraryStyle.LIST,
                                        ),
                                    )
                                } else {
                                    onVideo(item)
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("library_row_${item.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (item.kind == ServerLibraryKind.FOLDER) Icons.Filled.Folder else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = AppColors.TextDim,
                        )
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            itemDetail(item)?.let {
                                Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                if (state.hasMore) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            if (state.loadingMore) {
                                CircularProgressIndicator(Modifier.size(24.dp))
                            } else {
                                TextButton(state.loadMore, Modifier.testTag("library_more")) { Text("More") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryList(libraries: List<ServerLibrary>, onOpen: (ServerLibrary) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().testTag("library_list")) {
        items(libraries, key = { it.id }) { library ->
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(library) }.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Folder, contentDescription = null, tint = AppColors.TextDim)
                Text(library.name, modifier = Modifier.padding(start = 12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun LibraryError(message: String, onRetry: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        EmptyMessage(message.ifBlank { SERVER_LIBRARY_ERROR })
        TextButton(onRetry, Modifier.testTag("library_retry")) { Text("Try again") }
    }
}

@Composable
fun LibraryWait(progress: LibraryProgress?, modifier: Modifier = Modifier) {
    val fraction = progress?.fraction
    Column(modifier.testTag("library_wait"), horizontalAlignment = Alignment.CenterHorizontally) {
        if (fraction != null) {
            CircularProgressIndicator(progress = { fraction })
        } else {
            CircularProgressIndicator()
        }
        Text(libraryWaitLabel(progress), modifier = Modifier.padding(top = 12.dp))
    }
}

private fun itemDetail(item: ServerLibraryItem): String? {
    val length = item.durationSeconds?.takeIf { it > 0 }?.let { seconds ->
        val minutes = (seconds / 60).toInt()
        if (minutes < 1) "< 1 min" else "$minutes min"
    }
    return listOfNotNull(item.subtitle?.takeIf { it.isNotBlank() }, length).joinToString(" · ").ifBlank { null }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerLibraryActionSheet(
    container: AppContainer,
    item: ServerLibraryItem,
    style: ServerLibraryStyle,
    runner: LibraryActionRunner,
    canQueueNext: Boolean,
    onDismiss: () -> Unit,
    onQueueNext: () -> Unit,
    onPlay: () -> Unit,
    onAdd: () -> Unit,
) {
    val room by container.sync.roomView.collectAsStateWithLifecycle()
    val inRoom = room.status == ConnectionStatus.CONNECTED
    val actions = libraryMenuActions(inRoom, canQueueNext)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = AppColors.Surface,
        contentColor = AppColors.OnSurface,
        modifier = Modifier.exposeTestTags(),
    ) {
        SurfaceInk {
            Column(
                Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp).testTag("library_actions"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(item.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                libraryDetail(item, style)?.let { Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.bodyMedium) }
                item.overview?.takeIf { it.isNotBlank() && style == ServerLibraryStyle.ANIME }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                if (runner.note != null) Text(runner.note, color = AppColors.Ready)
                if (runner.error != null) Text(runner.error, color = AppColors.Error, modifier = Modifier.testTag("library_error"))
                if (runner.busy) {
                    LibraryWait(runner.progress, Modifier.fillMaxWidth().padding(vertical = 12.dp))
                } else {
                    actions.forEach { action ->
                        when (action) {
                            LibraryMenuAction.PLAY -> Button(onPlay, Modifier.fillMaxWidth().testTag("library_play")) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                                Text(if (inRoom) "  Play only on this device" else "  Play")
                            }
                            LibraryMenuAction.ADD -> FilledTonalButton(onAdd, Modifier.fillMaxWidth().testTag("library_add")) {
                                Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null)
                                Text("  Add to room playlist")
                            }
                            LibraryMenuAction.QUEUE_NEXT -> FilledTonalButton(onQueueNext, Modifier.fillMaxWidth().testTag("library_queue_next")) {
                                Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null)
                                Text("  Queue next episode")
                            }
                        }
                    }
                    if (!inRoom) Text("Join a Syncplay room to watch together.", color = AppColors.TextDim)
                }
            }
        }
    }
}
