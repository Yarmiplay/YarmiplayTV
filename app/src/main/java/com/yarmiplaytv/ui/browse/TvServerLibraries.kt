package com.yarmiplaytv.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.libraries.LibraryMenuAction
import com.yarmiplaytv.libraries.LibraryPoster
import com.yarmiplaytv.libraries.LibraryProgress
import com.yarmiplaytv.libraries.SERVER_LIBRARY_ERROR
import com.yarmiplaytv.libraries.ServerLibraryItem
import com.yarmiplaytv.libraries.nextEpisodeToWarm
import com.yarmiplaytv.libraries.ServerLibraryKind
import com.yarmiplaytv.libraries.ServerLibraryStyle
import com.yarmiplaytv.libraries.ChannelCategoryRow
import com.yarmiplaytv.libraries.categoryRowTag
import com.yarmiplaytv.libraries.channelCategoryRows
import com.yarmiplaytv.libraries.libraryDetail
import com.yarmiplaytv.libraries.LIBRARY_PREFETCH_LARGE
import com.yarmiplaytv.libraries.libraryCountLabel
import com.yarmiplaytv.libraries.librarySearchHint
import com.yarmiplaytv.libraries.libraryMenuActions
import com.yarmiplaytv.libraries.showAudioFolderActions
import com.yarmiplaytv.ui.mobile.rememberAudioFolderActions
import com.yarmiplaytv.libraries.libraryPoster
import com.yarmiplaytv.libraries.liveNowPoster
import com.yarmiplaytv.libraries.nextQueueEpisode
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.ui.SharedScreen
import com.yarmiplaytv.ui.components.ActionButton
import com.yarmiplaytv.ui.components.EmptyState
import com.yarmiplaytv.ui.components.PosterCard
import com.yarmiplaytv.ui.components.SectionTitle
import com.yarmiplaytv.ui.components.TvTextField
import com.yarmiplaytv.ui.mobile.LibraryWait
import com.yarmiplaytv.ui.mobile.chooseServerLibraryVideo
import com.yarmiplaytv.ui.mobile.rememberLibraryActionRunner
import com.yarmiplaytv.ui.mobile.LibraryViewport
import com.yarmiplaytv.ui.mobile.LoadLibraryPageNearEnd
import com.yarmiplaytv.ui.mobile.TrackLibraryViewport
import com.yarmiplaytv.ui.mobile.rememberServerLibraryBrowser
import com.yarmiplaytv.ui.mobile.resolvedStyle
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.SurfaceInk
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * A poster or live-channel library on a TV: the same poster grid as Jellyfin, with focus restored onto the opened card.
 * List progress and live state come from the server. The client does not ask another service for them.
 */
@Composable
fun TvServerLibrariesScreen(container: AppContainer, nav: Navigator, screen: Screen.ServerLibraries) {
    val state = rememberServerLibraryBrowser(container, screen)
    val runner = rememberLibraryActionRunner(container, state.actions, screen.parentId, screen.audioOnly)
    val folderActions = rememberAudioFolderActions(container, state.actions, screen.libraryId, screen.parentId, screen.audioOnly)
    val style = screen.resolvedStyle(state.items)
    val room by container.sync.roomView.collectAsStateWithLifecycle()
    val inRoom = room.status == ConnectionStatus.CONNECTED
    var focusedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var refocusToken by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<ServerLibraryItem?>(null) }
    val onVideo: (ServerLibraryItem) -> Unit = { item ->
        chooseServerLibraryVideo(
            inRoom = container.sync.room.value.status == ConnectionStatus.CONNECTED,
            instantAdd = container.settings.value.instantAddToPlaylist,
            libraryId = screen.libraryId,
            add = { screen.libraryId?.let { runner.add(it, item) } },
            openChoices = { selected = item },
        )
    }
    var sheetOpen by remember { mutableStateOf(false) }
    LaunchedEffect(selected) {
        val open = selected != null
        if (sheetOpen && !open) refocusToken++
        sheetOpen = open
    }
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

    selected?.let { item ->
        val next = if (style == ServerLibraryStyle.ANIME) nextQueueEpisode(state.items, item) else null
        ServerLibraryActionsDialog(
            container,
            item,
            style,
            runner.busy,
            runner.progress,
            runner.error,
            runner.note,
            canQueueNext = next != null,
            onDismiss = {
                runner.cancel()
                selected = null
            },
            onPlay = { screen.libraryId?.let { runner.play(it, item) } },
            onAdd = { screen.libraryId?.let { runner.add(it, item) } },
            onQueueNext = {
                val episode = next
                if (episode != null) screen.libraryId?.let { runner.queueNext(it, episode) }
            },
        )
    }

    val atRoot = screen.parentId == null && state.query.isBlank()
    val watching = if (style == ServerLibraryStyle.ANIME && atRoot) state.watching else emptyList()
    val live = if (style == ServerLibraryStyle.CHANNELS && atRoot) state.live else emptyList()
    val categories = if (atRoot && style == ServerLibraryStyle.CHANNELS) channelCategoryRows(state.items) else null

    Column(Modifier.fillMaxSize().testTag("server_libraries")) {
        Column(Modifier.padding(start = GridPad, top = 28.dp, end = GridPad)) {
            Text(screen.libraryName, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            libraryCountLabel(state.total, state.items.size)?.let {
                Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp).testTag("library_count"))
            }
            screen.year?.let { Text(it.toString(), color = AppColors.TextDim, modifier = Modifier.padding(top = 4.dp)) }
            screen.overview?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = AppColors.TextDim, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp).width(1100.dp).testTag("library_series"))
            }
            if (showAudioFolderActions(screen.audioOnly, screen.parentId, style, state.items)) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ActionButton(
                        "Play all",
                        folderActions.playAll,
                        Modifier.testTag("library_play_all"),
                        icon = Icons.Filled.PlayArrow,
                        enabled = !folderActions.busy,
                        primary = true,
                    )
                    if (inRoom) {
                        ActionButton(
                            "Add all to playlist",
                            folderActions.addAll,
                            Modifier.testTag("library_add_all"),
                            icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                            enabled = !folderActions.busy,
                        )
                    }
                }
            }
            if (screen.searchable && screen.libraryId != null) {
                TvTextField(
                    state.query,
                    state.setQuery,
                    "Search",
                    Modifier.fillMaxWidth().padding(top = 12.dp).testTag("library_search"),
                    placeholder = librarySearchHint(screen.searchPlaceholder, "Type to search"),
                )
                if (screen.parentId != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp).testTag("library_search_scope"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ActionButton(
                            "This folder",
                            { state.setSearchInFolder(true) },
                            Modifier.weight(1f).testTag("library_search_scope_folder"),
                            primary = state.searchInFolder,
                            singleLine = true,
                        )
                        ActionButton(
                            "Whole library",
                            { state.setSearchInFolder(false) },
                            Modifier.weight(1f).testTag("library_search_scope_library"),
                            primary = !state.searchInFolder,
                            singleLine = true,
                        )
                    }
                }
            }
        }
        if (watching.isNotEmpty()) {
            TvPosterStrip("Continue watching", "library_continue", watching.map { libraryPoster(it, style) }) { id ->
                openItem(state.watching + state.items, id, screen, style, nav, state.openFolder, onVideo)
            }
        }
        if (live.isNotEmpty()) {
            TvPosterStrip("Live now", "library_live", live.map { liveNowPoster(it) }, wide = true) { id ->
                openItem(live, id, screen, style, nav, state.openFolder, onVideo)
            }
        }
        when {
            state.loading && state.items.isEmpty() -> TvPosterSkeleton(if (style == ServerLibraryStyle.CHANNELS) 1f else 2f / 3f, style == ServerLibraryStyle.CHANNELS)
            state.error != null && state.items.isEmpty() -> EmptyState(state.error ?: SERVER_LIBRARY_ERROR) {
                ActionButton("Try again", state.retry, Modifier.testTag("library_retry"))
            }
            state.items.isEmpty() -> EmptyState(if (state.query.isBlank()) "Nothing here" else "No results")
            categories != null -> Box(Modifier.weight(1f).fillMaxWidth()) {
                TvCategoryGrid(
                    categories,
                    style,
                    state.loadMore,
                    state.viewport,
                    focusedKey,
                    { focusedKey = it },
                    refocusToken,
                ) { id ->
                    openItem(state.items, id, screen, style, nav, state.openFolder, onVideo)
                }
            }
            else -> ItemGrid(
                posters = state.items.map { item -> item.toTvPoster(style) },
                onClick = { poster ->
                    focusedKey = poster.key
                    openItem(state.items, poster.key, screen, style, nav, state.openFolder, onVideo)
                },
                modifier = Modifier.fillMaxSize(),
                restoreKey = focusedKey,
                onFocusedKeyChange = { focusedKey = it },
                refocusToken = refocusToken,
                onNearEnd = state.loadMore,
                minCellWidth = libraryCellWidth(state.items.firstOrNull()?.let { libraryPoster(it, style) }),
                viewport = state.viewport,
            )
        }
    }
}

private fun openItem(
    items: List<ServerLibraryItem>,
    id: String,
    screen: Screen.ServerLibraries,
    style: ServerLibraryStyle,
    nav: Navigator,
    openFolder: (ServerLibraryItem, () -> Unit, (ServerLibraryItem) -> Unit) -> Unit,
    onVideo: (ServerLibraryItem) -> Unit,
) {
    val item = items.firstOrNull { it.id == id } ?: return
    if (item.kind == ServerLibraryKind.FOLDER) {
        // A channel holding a single video opens that video's actions instead of a page with one card.
        openFolder(item, {
            nav.push(
                Screen.ServerLibraries(
                    libraryId = screen.libraryId,
                    libraryName = item.title,
                    parentId = item.id,
                    searchable = screen.searchable,
                    style = style,
                    inferStyle = screen.inferStyle,
                    overview = item.overview,
                    year = item.year,
                    audioOnly = screen.audioOnly || item.audioOnly,
                    searchPlaceholder = screen.searchPlaceholder,
                ),
            )
        }, onVideo)
    } else {
        onVideo(item)
    }
}

private fun ServerLibraryItem.toTvPoster(style: ServerLibraryStyle): TvPoster {
    val poster = libraryPoster(this, style)
    return poster.toTvPoster()
}

private fun LibraryPoster.toTvPoster(): TvPoster = TvPoster(
    key = key,
    title = title,
    subtitle = subtitle,
    imageUrl = imageUrl,
    aspectRatio = aspect,
    placeholderIcon = if (round || aspect < 1f) Icons.Filled.Tv else Icons.Filled.PlayArrow,
    badge = badge,
    badgeLive = badgeLive,
    chip = chip,
    circular = round,
)

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
private fun TvCategoryGrid(
    rows: List<ChannelCategoryRow>,
    style: ServerLibraryStyle,
    onNearEnd: () -> Unit,
    viewport: LibraryViewport,
    restoreKey: String?,
    onFocusedKeyChange: (String) -> Unit,
    refocusToken: Int,
    onClick: (String) -> Unit,
) {
    val posters = rows.flatMap { row -> row.items.map { libraryPoster(it, style).toTvPoster() } }
    val sections = rows.map { it.items.size }
    val keys = posters.map { it.key }
    val cellWidth = libraryCellWidth(rows.firstOrNull()?.items?.firstOrNull()?.let { libraryPoster(it, style) })
    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = viewport.initialIndex,
        initialFirstVisibleItemScrollOffset = viewport.initialOffset,
        cacheWindow = LazyLayoutCacheWindow(ahead = 800.dp, behind = 400.dp),
    )
    TrackLibraryViewport(viewport, gridState)
    val scope = rememberCoroutineScope()
    val focus = remember(keys) { CategoryGridFocus(posters.size) }
    LaunchedEffect(keys, restoreKey, refocusToken) {
        if (posters.isEmpty()) return@LaunchedEffect
        val index = restoreFocusIndex(keys, restoreKey)
        val gridIndex = categoryPosterGridIndex(index, sections)
        repeat(12) {
            revealCategoryPoster(gridState, gridIndex)
            if (focus.request(index)) {
                revealCategoryPoster(gridState, gridIndex)
                return@LaunchedEffect
            }
            delay(32)
        }
    }
    LoadLibraryPageNearEnd(
        distance = LIBRARY_PREFETCH_LARGE,
        onNearEnd = onNearEnd,
        lastVisibleIndex = { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 },
        itemCount = { gridState.layoutInfo.totalItemsCount },
        canScrollForward = { gridState.canScrollForward },
    )
    LazyVerticalGrid(
        columns = GridCells.Adaptive(cellWidth),
        state = gridState,
        modifier = Modifier.fillMaxSize().testTag("library_categories").focusRestorer().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val rowsDelta = when (event.key) {
                Key.DirectionDown -> 1
                Key.DirectionUp -> -1
                else -> return@onPreviewKeyEvent false
            }
            val columns = gridState.layoutInfo.maxSpan
            val from = if (focus.landing >= 0) focus.landing else focus.cursor
            val target = categoryGridTarget(from, columns, rowsDelta, sections) ?: return@onPreviewKeyEvent false
            val gridIndex = categoryPosterGridIndex(target, sections)
            if (focus.request(target)) {
                scope.launch { revealCategoryPoster(gridState, gridIndex) }
                return@onPreviewKeyEvent true
            }
            focus.landing = target
            focus.job?.cancel()
            focus.job = scope.launch {
                val goal = target
                revealCategoryPoster(gridState, gridIndex)
                repeat(6) {
                    if (!isActive || focus.landing != goal) return@launch
                    if (focus.request(goal)) {
                        revealCategoryPoster(gridState, gridIndex)
                        return@launch
                    }
                    delay(16)
                }
                if (isActive && focus.landing == goal) revealCategoryPoster(gridState, gridIndex)
            }
            true
        },
        contentPadding = PaddingValues(horizontal = GridPad, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
        var posterIndex = 0
        rows.forEach { row ->
            val tag = categoryRowTag(row.title)
            item(key = "category_${row.title}", span = full) {
                SectionTitle(row.title, Modifier.testTag(tag))
            }
            row.items.forEach { _ ->
                val index = posterIndex
                posterIndex += 1
                val poster = posters[index]
                item(key = poster.key) {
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
                            onClick(poster.key)
                        },
                        modifier = Modifier
                            .focusRequester(focus.requesters[index])
                            .onFocusChanged {
                                if (it.hasFocus) {
                                    focus.arrived(index)
                                    onFocusedKeyChange(poster.key)
                                    scope.launch { revealCategoryPoster(gridState, categoryPosterGridIndex(index, sections)) }
                                }
                            }
                            .testTag("${tag}_card_${poster.key}"),
                    )
                }
            }
        }
    }
}

private class CategoryGridFocus(count: Int) {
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

private suspend fun revealCategoryPoster(state: LazyGridState, gridIndex: Int) {
    repeat(3) {
        val info = state.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == gridIndex }
        if (item == null) {
            state.scrollToItem(gridIndex)
            return@repeat
        }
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
private fun TvPosterStrip(title: String, tag: String, posters: List<LibraryPoster>, wide: Boolean = false, onClick: (String) -> Unit) {
    Column(Modifier.testTag(tag)) {
        SectionTitle(title, Modifier.padding(horizontal = GridPad))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            contentPadding = PaddingValues(horizontal = GridPad, vertical = 8.dp),
        ) {
            items(posters, key = { it.key }) { poster ->
                val card = poster.toTvPoster()
                PosterCard(
                    title = card.title,
                    subtitle = card.subtitle,
                    imageUrl = card.imageUrl,
                    aspectRatio = card.aspectRatio,
                    placeholderIcon = card.placeholderIcon,
                    badge = card.badge,
                    badgeColor = if (card.badgeLive) AppColors.Error else AppColors.Accent,
                    chip = card.chip,
                    circular = card.circular,
                    onClick = { onClick(poster.key) },
                    modifier = Modifier.width(if (wide) LiveStripWidth else StripWidth).testTag("${tag}_card_${poster.key}"),
                )
            }
        }
    }
}

@Composable
private fun TvPosterSkeleton(aspect: Float, round: Boolean) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(if (round) RoundCell else if (aspect < 1f) PortraitCell else WideCell),
        modifier = Modifier.fillMaxSize().testTag("library_skeleton"),
        contentPadding = PaddingValues(horizontal = GridPad, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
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
private fun ServerLibraryActionsDialog(
    container: AppContainer,
    item: ServerLibraryItem,
    style: ServerLibraryStyle,
    busy: Boolean,
    progress: LibraryProgress?,
    error: String?,
    note: String?,
    canQueueNext: Boolean,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onAdd: () -> Unit,
    onQueueNext: () -> Unit,
) {
    val room by container.sync.room.collectAsStateWithLifecycle()
    val inRoom = room.status == ConnectionStatus.CONNECTED
    val actions = libraryMenuActions(inRoom, canQueueNext)
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(busy) { if (!busy) runCatching { kotlinx.coroutines.delay(50); firstFocus.requestFocus() } }
    Dialog(onDismissRequest = onDismiss) {
        Box(
            Modifier.width(720.dp).clip(RoundedCornerShape(20.dp)).background(AppColors.Surface).padding(32.dp).testTag("library_actions"),
        ) {
            SurfaceInk {
                Column(
                    Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(item.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    libraryDetail(item, style)?.let { Text(it, color = AppColors.TextDim) }
                    item.overview?.takeIf { it.isNotBlank() && style == ServerLibraryStyle.ANIME }?.let {
                        Text(it, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    }
                    if (note != null) Text(note, color = AppColors.Ready)
                    if (error != null) Text(error, color = AppColors.Error, modifier = Modifier.testTag("library_error"))
                    if (busy) {
                        // Phone Material, whose colours TV Material's theme doesn't set: the card's ink is given outright, so
                        // the wait never falls back to Material's black text or its default purple spinner.
                        SharedScreen { LibraryWait(progress, textColor = AppColors.Text, spinnerColor = AppColors.Accent) }
                    } else {
                        actions.forEachIndexed { index, action ->
                            val focus = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier
                            when (action) {
                                LibraryMenuAction.PLAY -> ActionButton(
                                    if (inRoom) "Play only on this device" else "Play",
                                    onPlay,
                                    Modifier.fillMaxWidth().then(focus).testTag("library_play"),
                                    icon = Icons.Filled.PlayArrow,
                                    primary = true,
                                )
                                LibraryMenuAction.ADD -> ActionButton(
                                    "Add to room playlist",
                                    onAdd,
                                    Modifier.fillMaxWidth().testTag("library_add"),
                                    icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                                )
                                LibraryMenuAction.QUEUE_NEXT -> ActionButton(
                                    "Queue next episode",
                                    onQueueNext,
                                    Modifier.fillMaxWidth().testTag("library_queue_next"),
                                    icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                                )
                            }
                        }
                        if (!inRoom) Text("Join a Syncplay room to watch together.", color = AppColors.TextDim)
                    }
                }
            }
        }
    }
}

private val GridPad = 32.dp

// Server libraries are long lists of channels and series, so their cards are smaller than a media library's
// posters: more of them on screen, and a Live now / Continue watching row doesn't push the grid off it.
private val PortraitCell = 92.dp
private val RoundCell = 84.dp
private val WideCell = 150.dp
private val StripWidth = 112.dp
private val LiveStripWidth = 200.dp

private fun libraryCellWidth(poster: LibraryPoster?): Dp = when {
    poster == null -> PortraitCell
    poster.round || poster.aspect == 1f -> RoundCell
    poster.aspect < 1f -> PortraitCell
    else -> WideCell
}
