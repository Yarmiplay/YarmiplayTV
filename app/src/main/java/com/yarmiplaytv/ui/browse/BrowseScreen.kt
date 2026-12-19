package com.yarmiplaytv.ui.browse

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import com.yarmiplaytv.libraries.LIBRARY_PREFETCH_LARGE
import com.yarmiplaytv.ui.mobile.LibraryViewport
import com.yarmiplaytv.ui.mobile.LoadLibraryPageNearEnd
import com.yarmiplaytv.ui.mobile.TrackLibraryViewport
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.media.FileNames
import com.yarmiplaytv.media.LoadEpoch
import com.yarmiplaytv.media.MediaItem
import com.yarmiplaytv.media.MediaItemType
import com.yarmiplaytv.media.catchingLoad
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.ManagedRooms
import com.yarmiplaytv.ui.components.ActionButton
import com.yarmiplaytv.ui.components.EmptyState
import com.yarmiplaytv.ui.components.PosterCard
import com.yarmiplaytv.ui.components.TvTextField
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.shared.AnimeListIcons
import com.yarmiplaytv.ui.shared.malInfo
import com.yarmiplaytv.libraries.ServerLibraryClient
import com.yarmiplaytv.search.SEARCH_MIN_QUERY
import com.yarmiplaytv.search.SearchSection
import com.yarmiplaytv.search.gatherSearch
import com.yarmiplaytv.ui.search.openSearchHit
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.SurfaceInk
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 1080p Android TV is typically ~960dp wide. Adaptive(170.dp) only fit four posters; these mins
 * land six or more, and with the tighter gaps two full rows fit under the browse header.
 */
private val GridMinPortrait = 110.dp
private val GridMinLandscape = 130.dp
private val GridGap = 12.dp
private val GridPadH = 32.dp
private val GridPadV = 8.dp

/** One cell of [ItemGrid]. Jellyfin rows and server-library posters share it. */
internal data class TvPoster(
    val key: String,
    val title: String,
    val subtitle: String?,
    val imageUrl: String?,
    val aspectRatio: Float,
    val placeholderIcon: ImageVector,
    val badge: String? = null,
    val badgeLive: Boolean = false,
    val chip: String? = null,
    val circular: Boolean = false,
)

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ItemGrid(
    container: AppContainer,
    items: List<MediaItem>,
    onClick: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    /** uniqueKey of the poster to focus when this grid appears (Back from a child, or after a dialog). */
    restoreKey: String? = null,
    onFocusedKeyChange: (String) -> Unit = {},
    /** Bumped when focus must be re-applied (e.g. action sheet closed) without changing [restoreKey]. */
    refocusToken: Int = 0,
    showServer: Boolean = false,
) {
    val source by container.mediaSource.collectAsStateWithLifecycle()
    val aspect = aspectFor(items)
    val posters = items.map { item ->
        TvPoster(
            key = item.uniqueKey,
            title = if (item.type == MediaItemType.EPISODE) item.displayTitle else item.name,
            subtitle = subtitleFor(item, if (showServer) serverNameOf(source, item) else null),
            imageUrl = source?.imageUrl(item, if (aspect < 1f) 240 else 360),
            aspectRatio = aspect,
            placeholderIcon = when (item.type) {
                MediaItemType.SERIES, MediaItemType.SEASON, MediaItemType.EPISODE -> Icons.Filled.Tv
                MediaItemType.MOVIE, MediaItemType.VIDEO -> Icons.Filled.Movie
                else -> Icons.Filled.Folder
            },
            badge = if (item.played) "Watched" else null,
        )
    }
    ItemGrid(posters, { poster -> items.firstOrNull { it.uniqueKey == poster.key }?.let(onClick) }, modifier, restoreKey, onFocusedKeyChange, refocusToken)
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun ItemGrid(
    posters: List<TvPoster>,
    onClick: (TvPoster) -> Unit,
    modifier: Modifier = Modifier,
    /** Key of the poster to focus when this grid appears (Back from a child, or after a dialog). */
    restoreKey: String? = null,
    onFocusedKeyChange: (String) -> Unit = {},
    /** Bumped when focus must be re-applied (e.g. action sheet closed) without changing [restoreKey]. */
    refocusToken: Int = 0,
    onNearEnd: (() -> Unit)? = null,
    /** The least width of a card; null is the media library's (by the posters' shape). */
    minCellWidth: Dp? = null,
    /** Pages and scroll kept for a server library. Other grids leave this unset. */
    viewport: LibraryViewport? = null,
    prefetchDistance: Int = LIBRARY_PREFETCH_LARGE,
) {
    val aspect = posters.firstOrNull()?.aspectRatio ?: (2f / 3f)
    val itemKeys = remember(posters) { posters.map { it.key } }
    // Keep the next and previous row composed. A row that is not on screen yet is brought in
    // one cell at a time, and that cell is column 0, so Down would land there.
    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = viewport?.initialIndex ?: 0,
        initialFirstVisibleItemScrollOffset = viewport?.initialOffset ?: 0,
        cacheWindow = LazyLayoutCacheWindow(ahead = 800.dp, behind = 400.dp),
    )
    TrackLibraryViewport(viewport, gridState)
    val scope = rememberCoroutineScope()
    val focus = remember(itemKeys) { ShowGridFocus(posters.size) }
    // After Back (or closing the play sheet), put focus on the poster that was opened — not an empty
    // focusRestorer group (Left/Right/Up then do nothing; only our Down handler could recover).
    LaunchedEffect(itemKeys, restoreKey, refocusToken) {
        if (posters.isEmpty()) return@LaunchedEffect
        val index = restoreFocusIndex(itemKeys, restoreKey)
        ensureItemFullyVisible(gridState, index)
        repeat(12) {
            if (focus.request(index)) {
                ensureItemFullyVisible(gridState, index)
                return@LaunchedEffect
            }
            delay(32)
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minCellWidth ?: if (aspect < 1f) GridMinPortrait else GridMinLandscape),
        state = gridState,
        modifier = modifier.focusRestorer().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val rowsDelta = when (event.key) {
                Key.DirectionDown -> 1
                Key.DirectionUp -> -1
                else -> return@onPreviewKeyEvent false
            }
            val columns = gridState.layoutInfo.maxSpan
            val from = if (focus.landing >= 0) focus.landing else focus.cursor
            val target = sameColumnTarget(from, columns, rowsDelta, posters.size) ?: return@onPreviewKeyEvent false
            if (focus.request(target)) {
                scope.launch { ensureItemFullyVisible(gridState, target) }
                return@onPreviewKeyEvent true
            }
            focus.landing = target
            focus.job?.cancel()
            focus.job = scope.launch {
                val goal = target
                revealRow(gridState, from, goal, columns, rowsDelta)
                repeat(6) {
                    // A Left or Right while this row was scrolling in wins over the queued Down.
                    if (!isActive || focus.landing != goal) return@launch
                    if (focus.request(goal)) {
                        ensureItemFullyVisible(gridState, goal)
                        return@launch
                    }
                    delay(16)
                }
                // Focus may have landed without requestFocus reporting success; still pin the row.
                if (isActive && focus.landing == goal) ensureItemFullyVisible(gridState, goal)
            }
            true
        },
        contentPadding = PaddingValues(horizontal = GridPadH, vertical = GridPadV),
        horizontalArrangement = Arrangement.spacedBy(GridGap),
        verticalArrangement = Arrangement.spacedBy(GridGap),
    ) {
        itemsIndexed(posters, key = { _, poster -> poster.key }) { index, poster ->
            PosterCard(
                title = poster.title,
                subtitle = poster.subtitle,
                imageUrl = poster.imageUrl,
                aspectRatio = poster.aspectRatio,
                placeholderIcon = poster.placeholderIcon,
                badge = poster.badge,
                badgeColor = if (poster.badgeLive) AppColors.Error else AppColors.Accent,
                chip = poster.chip,
                circular = poster.circular,
                onClick = {
                    onFocusedKeyChange(poster.key)
                    onClick(poster)
                },
                modifier = Modifier
                    .focusRequester(focus.requesters[index])
                    .onFocusChanged {
                        if (it.hasFocus) {
                            focus.arrived(index)
                            onFocusedKeyChange(poster.key)
                            scope.launch { ensureItemFullyVisible(gridState, index) }
                        }
                    },
            )
        }
    }
    if (onNearEnd != null) {
        LoadLibraryPageNearEnd(
            distance = prefetchDistance,
            onNearEnd = onNearEnd,
            lastVisibleIndex = { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 },
            itemCount = { gridState.layoutInfo.totalItemsCount.coerceAtLeast(posters.size) },
            canScrollForward = { gridState.canScrollForward },
        )
    }
}

/** Focus bookkeeping for one show grid. Not state: moving focus should not rebuild the grid. */
private class ShowGridFocus(count: Int) {
    val requesters = List(count) { FocusRequester() }
    var cursor = 0
    var landing = -1
    var job: Job? = null

    fun request(index: Int): Boolean {
        val ok = runCatching { requesters[index].requestFocus() }.getOrDefault(false)
        if (ok) arrived(index)
        return ok
    }

    fun arrived(index: Int) {
        cursor = index
        landing = -1
    }
}

/**
 * Compose [target]'s row and scroll so that whole row can sit on screen (not a one-pixel peek).
 * Same-column Down used to reveal only 1px of the next row, so focus looked off-screen.
 */
private suspend fun revealRow(state: LazyGridState, from: Int, target: Int, columns: Int, rowsDelta: Int) {
    val info = state.layoutInfo
    val anchor = info.visibleItemsInfo.firstOrNull { it.index == from }
    val rowStart = target - target.mod(columns)
    if (anchor == null) {
        state.scrollToItem(rowStart)
        return
    }
    val spacing = info.mainAxisItemSpacing
    val stride = anchor.size.height + spacing
    val delta = if (rowsDelta > 0) {
        val nextBottom = anchor.offset.y + anchor.size.height + spacing + anchor.size.height
        nextBottom - info.viewportEndOffset
    } else {
        val nextTop = anchor.offset.y - spacing - anchor.size.height
        info.viewportStartOffset - nextTop
    }
    when {
        delta > 0 -> state.scroll { scrollBy(if (rowsDelta > 0) delta.toFloat() else -delta.toFloat()) }
        // Already enough room; still nudge by a row when the target is not among visible items.
        info.visibleItemsInfo.none { it.index == target } ->
            state.scroll { scrollBy(if (rowsDelta > 0) stride.toFloat() else -stride.toFloat()) }
    }
}

/** Scroll until [index] is fully inside the viewport (accounts for focused scale with a small pad). */
internal suspend fun ensureItemFullyVisible(state: LazyGridState, index: Int) {
    repeat(3) {
        val info = state.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == index }
        if (item == null) {
            val columns = info.maxSpan.coerceAtLeast(1)
            state.scrollToItem(index - index.mod(columns))
            return@repeat
        }
        // ~half the focusedScale(1.06) growth, so the accent border is not clipped.
        val pad = (item.size.height * 0.04f).toInt().coerceAtLeast(4)
        val delta = scrollDeltaToShowFully(
            itemTop = item.offset.y,
            itemHeight = item.size.height,
            viewportStart = info.viewportStartOffset,
            viewportEnd = info.viewportEndOffset,
            edgePadding = pad,
        )
        if (delta == 0) return
        state.scroll { scrollBy(delta.toFloat()) }
    }
}

@Composable
fun BrowseScreen(container: AppContainer, nav: Navigator, parent: MediaItem) {
    val source by container.mediaSource.collectAsStateWithLifecycle()
    var items by remember { mutableStateOf<List<MediaItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val loads = remember { LoadEpoch() }
    // Survives Back via SaveableStateProvider so nested browse (show → season → back) restores the same poster.
    var focusedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var refocusToken by remember { mutableIntStateOf(0) }
    var actionOpen by remember { mutableStateOf(nav.actionItem != null) }
    LaunchedEffect(nav.actionItem) {
        val open = nav.actionItem != null
        if (actionOpen && !open) refocusToken++
        actionOpen = open
    }

    LaunchedEffect(parent.uniqueKey, source) {
        val ticket = loads.open()
        val s = source ?: return@LaunchedEffect
        val loaded = catchingLoad { s.children(parent) }
        if (!loads.isCurrent(ticket)) return@LaunchedEffect
        loaded.onSuccess { items = it }.onFailure { error = it.message }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = GridPadH, top = 28.dp, end = GridPadH), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                parent.seriesName?.takeIf { parent.type == MediaItemType.SEASON }?.let {
                    Text(it, style = MaterialTheme.typography.titleMedium, color = AppColors.TextDim)
                }
                Text(parent.name, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (parent.type == MediaItemType.SEASON) {
                val episodes = items.orEmpty().filter { it.isPlayable }
                ActionButton(
                    "Add all to playlist",
                    { container.playlist.addToRoomPlaylist(episodes) },
                    enabled = episodes.isNotEmpty(),
                    icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                )
                Spacer(Modifier.width(12.dp))
            }
            if (container.mal.client.configured && parent.malInfo() != null) {
                ActionButton("MyAnimeList", { nav.push(Screen.MalEntry(parent)) }, icon = AnimeListIcons.MyAnimeList)
                Spacer(Modifier.width(12.dp))
            }
            if (container.anilist.client.configured && parent.malInfo() != null) {
                ActionButton("AniList", { nav.push(Screen.AniListEntry(parent)) }, icon = AnimeListIcons.AniList)
                Spacer(Modifier.width(12.dp))
            }
            ActionButton("Search", { nav.push(Screen.Search()) }, icon = Icons.Filled.Search)
        }
        parent.overview?.takeIf { parent.type == MediaItemType.SERIES && it.isNotBlank() }?.let {
            Text(it, color = AppColors.TextDim, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = GridPadH, vertical = 6.dp).width(1100.dp))
        }
        when {
            error != null -> EmptyState("Couldn't load: $error")
            items == null -> EmptyState("Loading…")
            items!!.isEmpty() -> EmptyState("Nothing here")
            else -> ItemGrid(
                container, items!!, { openItem(container, nav, it) }, Modifier.fillMaxSize(),
                restoreKey = focusedKey,
                onFocusedKeyChange = { focusedKey = it },
                refocusToken = refocusToken,
            )
        }
    }
}

@Composable
fun SearchScreen(container: AppContainer, nav: Navigator, initialQuery: String, pickFor: String?) {
    val source by container.mediaSource.collectAsStateWithLifecycle()
    val serverLibraries by container.ghostLibraries.serverLibraries.collectAsStateWithLifecycle()
    val deviceFiles by container.local.files.collectAsStateWithLifecycle()
    val openedFiles by container.local.opened.collectAsStateWithLifecycle()
    val shareCount by container.shares.locations.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf(initialQuery.ifEmpty { pickFor?.let { FileNames.parse(it).title } ?: "" }) }
    var sections by remember { mutableStateOf<List<SearchSection>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    val fieldFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val api = remember(container) { ServerLibraryClient({ container.sync.session.value }) }

    val searches = remember { LoadEpoch() }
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
    LaunchedEffect(Unit) { runCatching { fieldFocus.requestFocus() } }

    Column(Modifier.fillMaxSize().testTag("search")) {
        Column(Modifier.padding(start = GridPadH, top = 28.dp, end = GridPadH)) {
            if (pickFor != null) {
                Text("Pick the item to play for", color = AppColors.TextDim)
                Text(pickFor, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            } else {
                Text("Search", style = MaterialTheme.typography.headlineMedium)
            }
            TvTextField(query, { query = it }, "Title", Modifier.fillMaxWidth().padding(top = 12.dp).focusRequester(fieldFocus), placeholder = "Type to search")
        }
        when {
            searching && sections.isEmpty() -> EmptyState("Searching…")
            query.length >= SEARCH_MIN_QUERY && sections.isEmpty() -> EmptyState("No results")
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = GridPadH).testTag("search_results"),
                contentPadding = PaddingValues(bottom = 32.dp),
            ) {
                sections.forEachIndexed { index, section ->
                    item(key = "section:$index:${section.title}") {
                        Text(
                            section.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = AppColors.TextDim,
                            modifier = Modifier.padding(top = 18.dp, bottom = 8.dp).testTag("search_section"),
                        )
                    }
                    items(section.hits, key = { it.key }) { hit ->
                        val label = listOfNotNull(hit.title, hit.subtitle).joinToString(" · ")
                        ActionButton(
                            label,
                            { openSearchHit(scope, container, nav, hit, pickFor) },
                            Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("search_hit"),
                            singleLine = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ItemActionsDialog(container: AppContainer, item: MediaItem, onDismiss: () -> Unit, onMal: (() -> Unit)? = null) {
    val room by container.sync.room.collectAsStateWithLifecycle()
    val inRoom = room.status == ConnectionStatus.CONNECTED
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { delay(50); firstFocus.requestFocus() } }

    Dialog(onDismissRequest = onDismiss) {
        Box(
            Modifier
                .width(720.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(AppColors.Surface)
                .padding(32.dp),
        ) {
            SurfaceInk {
            Column(
                Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item.seriesName?.let { Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.titleMedium) }
                Text(item.displayTitle, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                item.fileName?.let { Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                item.overview?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (inRoom) {
                        ActionButton("Play for everyone in '${ManagedRooms.label(room.room)}'", {
                            container.playlist.playInRoom(item); onDismiss()
                        }, Modifier.fillMaxWidth().focusRequester(firstFocus), icon = Icons.Filled.Groups, primary = true)
                        if (item.type == MediaItemType.EPISODE && !room.followsOperators) {
                            ActionButton("Play & queue rest of season", {
                                container.playlist.queueRestOfSeason(item, playAnchor = true); onDismiss()
                            }, Modifier.fillMaxWidth(), icon = Icons.AutoMirrored.Filled.PlaylistAdd)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                ActionButton("Queue next episode", {
                                    container.playlist.queueNextEpisode(item); onDismiss()
                                }, Modifier.weight(1f), icon = Icons.AutoMirrored.Filled.PlaylistAdd)
                                ActionButton("Queue rest of season", {
                                    container.playlist.queueRestOfSeason(item, playAnchor = false); onDismiss()
                                }, Modifier.weight(1f), icon = Icons.AutoMirrored.Filled.PlaylistAdd)
                            }
                        }
                        ActionButton("Add to room playlist", {
                            container.playlist.addToRoomPlaylist(item); onDismiss()
                        }, Modifier.fillMaxWidth(), icon = Icons.AutoMirrored.Filled.PlaylistAdd)
                        ActionButton("Play only on this TV", {
                            container.playlist.playHere(item); onDismiss()
                        }, Modifier.fillMaxWidth(), icon = Icons.Filled.PlayArrow)
                    } else {
                        ActionButton("Play", {
                            container.playlist.playHere(item); onDismiss()
                        }, Modifier.fillMaxWidth().focusRequester(firstFocus), icon = Icons.Filled.PlayArrow, primary = true)
                        Text("Join a Syncplay room to watch together.", color = AppColors.TextDim)
                    }
                    if (onMal != null && container.mal.client.configured && item.malInfo() != null) {
                        ActionButton("MyAnimeList…", { onDismiss(); onMal() }, Modifier.fillMaxWidth(), icon = AnimeListIcons.MyAnimeList)
                    }
                }
            }
            }
        }
    }
}
