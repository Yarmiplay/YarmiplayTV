package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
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
import com.yarmiplaytv.libraries.ChannelCategoryRow
import com.yarmiplaytv.libraries.categoryRowTag
import com.yarmiplaytv.libraries.channelCategoryRows
import com.yarmiplaytv.libraries.libraryCountLabel
import com.yarmiplaytv.libraries.libraryDetail
import com.yarmiplaytv.libraries.libraryPrefetchDistance
import com.yarmiplaytv.libraries.librarySearchHint
import com.yarmiplaytv.libraries.libraryMenuActions
import com.yarmiplaytv.libraries.showAudioFolderActions
import com.yarmiplaytv.libraries.libraryPoster
import com.yarmiplaytv.libraries.liveNowPoster
import com.yarmiplaytv.libraries.nextQueueEpisode
import com.yarmiplaytv.ui.shared.listedLibraryStyle
import com.yarmiplaytv.ui.shared.openListedLibrary
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.SurfaceInk
import coil3.compose.AsyncImage

/**
 * Libraries the connected server advertised, in the server's order. A live library is a channel grid,
 * a show library is a poster grid, and anything else is a text list. MyAnimeList numbers on a card are the server's.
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
    val runner = rememberLibraryActionRunner(container, state.actions, screen.parentId, screen.audioOnly)
    val folderActions = rememberAudioFolderActions(container, state.actions, screen.libraryId, screen.parentId, screen.audioOnly)
    val style = screen.resolvedStyle(state.items)
    val room by container.sync.roomView.collectAsStateWithLifecycle()
    val inRoom = room.status == ConnectionStatus.CONNECTED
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

    val desktop = kind == DeviceKind.DESKTOP
    if (selected != null) {
        val item = selected!!
        val next = if (style == ServerLibraryStyle.ANIME) nextQueueEpisode(state.items, item) else null
        LibraryItemActions(
            container,
            item,
            style,
            runner,
            desktop = desktop,
            canQueueNext = next != null,
            onDismiss = {
                runner.cancel()
                selected = null
            },
            onQueueNext = {
                val libraryId = screen.libraryId ?: return@LibraryItemActions
                val episode = next ?: return@LibraryItemActions
                runner.queueNext(libraryId, episode)
            },
            onPlay = {
                val libraryId = screen.libraryId ?: return@LibraryItemActions
                runner.play(libraryId, item)
            },
            onAdd = {
                val libraryId = screen.libraryId ?: return@LibraryItemActions
                runner.add(libraryId, item)
            },
        )
    }

    val searchable = screen.searchable && screen.libraryId != null
    BoxWithConstraints(Modifier.fillMaxSize().testTag("server_libraries")) {
        val inlineDesktopScope = desktop && searchable && screen.parentId != null && maxWidth >= 760.dp
        Column(Modifier.fillMaxSize()) {
            MobileTopBar(screen.libraryName, nav, showBack = nav.canGoBack, actions = {
                if (state.refreshing || state.loadingMore) {
                    CircularProgressIndicator(Modifier.padding(end = 12.dp).size(18.dp).testTag("library_refresh"))
                }
                // Desktop keeps search in the bar, so the posters start right under it.
                if (inlineDesktopScope) {
                    LibrarySearchScope(
                        state.searchInFolder,
                        state.setSearchInFolder,
                        Modifier.padding(end = 8.dp).height(40.dp),
                        fill = false,
                    )
                }
                if (desktop && searchable) DesktopLibrarySearch(state.query, state.setQuery, screen.searchPlaceholder)
            })
            if (showAudioFolderActions(screen.audioOnly, screen.parentId, style, state.items)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        folderActions.playAll,
                        enabled = !folderActions.busy,
                        modifier = Modifier.testTag("library_play_all"),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Text("Play all")
                    }
                    if (inRoom) {
                        FilledTonalButton(
                            folderActions.addAll,
                            enabled = !folderActions.busy,
                            modifier = Modifier.testTag("library_add_all"),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null)
                            Text("Add all to playlist")
                        }
                    }
                }
            }
            if (searchable && !desktop) {
                val hint = librarySearchHint(screen.searchPlaceholder, "Search")
                val folderSearch = screen.parentId != null
                OutlinedTextField(
                    state.query,
                    state.setQuery,
                    label = { Text(hint) },
                    placeholder = { Text(hint) },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = if (folderSearch) 4.dp else 8.dp)
                        .testTag("library_search"),
                )
            }
            if (searchable && screen.parentId != null && !inlineDesktopScope) {
                if (desktop) {
                    // Narrow desktop: keep the scope on the search field's right edge, under the bar.
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp, end = DesktopSearchEndInset, bottom = 4.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        LibrarySearchScope(
                            state.searchInFolder,
                            state.setSearchInFolder,
                            Modifier.width(DesktopSearchWidth).height(32.dp),
                        )
                    }
                } else {
                    LibrarySearchScope(
                        state.searchInFolder,
                        state.setSearchInFolder,
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp).height(40.dp),
                    )
                }
            }
            SeriesHeading(screen.year, screen.overview, desktop)
            libraryCountLabel(state.total, state.items.size)?.let { label ->
                Text(
                    label,
                    color = AppColors.TextDim,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = if (desktop) DesktopSide else 16.dp, vertical = 2.dp).testTag("library_count"),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    screen.libraryId == null && state.loading -> EmptyMessage("Loading…")
                    screen.libraryId == null && state.error != null && state.libraries.isEmpty() -> LibraryError(state.error, state.retry)
                    screen.libraryId == null && state.libraries.isEmpty() -> EmptyMessage("No libraries")
                    screen.libraryId == null && desktop -> DesktopLibraryCards(
                        state.libraries,
                        styleOf = { listedLibraryStyle(container.ghostLibraries, it) },
                    ) { openListedLibrary(container.ghostLibraries, nav, it) }
                    screen.libraryId == null -> LibraryList(state.libraries) { library ->
                        openListedLibrary(container.ghostLibraries, nav, library)
                    }
                    style == ServerLibraryStyle.LIST -> TextItemList(state, screen, nav, kind, if (desktop) DesktopSide else 16.dp, onVideo)
                    desktop -> DesktopPosterLibrary(state, screen, style, kind, nav, onVideo)
                    else -> PosterLibrary(state, screen, style, kind, nav, onVideo)
                }
            }
        }
    }
}

/** Desktop side margin, lined up with the top bar title. */
private val DesktopSide = 16.dp

/** Desktop library search width. The folder scope control uses the same width so they stack as one group. */
private val DesktopSearchWidth = 320.dp

/** Search field end padding plus the top bar's own end inset, so a stacked scope lines up with search. */
private val DesktopSearchEndInset = 32.dp

/** This folder or the whole library, grouped with the search field while a folder is open. */
@Composable
private fun LibrarySearchScope(
    inFolder: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    fill: Boolean = true,
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier
            .clip(shape)
            .background(AppColors.Surface)
            .border(1.dp, AppColors.TextDim.copy(alpha = 0.32f), shape)
            .testTag("library_search_scope"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val choice = if (fill) Modifier.weight(1f) else Modifier
        SearchScopeChoice("This folder", inFolder, "library_search_scope_folder", choice, fill) { onChange(true) }
        SearchScopeChoice("Whole library", !inFolder, "library_search_scope_library", choice, fill) { onChange(false) }
    }
}

@Composable
private fun SearchScopeChoice(
    text: String,
    selected: Boolean,
    tag: String,
    modifier: Modifier,
    fill: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .then(if (fill) Modifier.fillMaxHeight() else Modifier)
            .background(if (selected) AppColors.Accent.copy(alpha = 0.18f) else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(vertical = if (fill) 0.dp else 8.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (selected) AppColors.Accent else AppColors.TextDim,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
}

/** Desktop library search. A short field in the top bar, the same 8 dp corners and 1 dp edge as the other controls. */
@Composable
private fun DesktopLibrarySearch(query: String, onQuery: (String) -> Unit, placeholder: String?) {
    val hint = librarySearchHint(placeholder, "Search")
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(8.dp)
    val border = when {
        focused -> AppColors.Accent
        hovered -> AppColors.TextDim.copy(alpha = 0.55f)
        else -> AppColors.TextDim.copy(alpha = 0.32f)
    }
    BasicTextField(
        value = query,
        onValueChange = onQuery,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = AppColors.Text),
        cursorBrush = SolidColor(AppColors.Accent),
        interactionSource = interaction,
        modifier = Modifier
            .padding(end = 16.dp)
            .width(DesktopSearchWidth)
            .requiredHeight(40.dp)
            .testTag("library_search")
            .hoverable(interaction)
            .background(AppColors.Surface, shape)
            .border(1.dp, border, shape)
            .padding(horizontal = 12.dp),
        decorationBox = { inner ->
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp), tint = AppColors.TextDim)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(hint, style = MaterialTheme.typography.bodyMedium, color = AppColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    inner()
                }
                if (query.isNotEmpty()) {
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable { onQuery("") }
                            .pointerHoverIcon(PointerIcon.Hand)
                            .testTag("library_search_clear"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear search", modifier = Modifier.size(16.dp), tint = AppColors.TextDim)
                    }
                }
            }
        },
    )
}

@Composable
private fun SeriesHeading(year: Int?, overview: String?, desktop: Boolean = false) {
    if (year == null && overview.isNullOrBlank()) return
    val side = if (desktop) DesktopSide else 16.dp
    Column(
        Modifier.fillMaxWidth().padding(horizontal = side, vertical = 4.dp).testTag("library_series"),
        verticalArrangement = Arrangement.spacedBy(if (desktop) 4.dp else 0.dp),
    ) {
        year?.let { Text(it.toString(), color = AppColors.TextDim, style = MaterialTheme.typography.labelLarge) }
        overview?.takeIf { it.isNotBlank() }?.let {
            // A long overview reads better as a column than as one line across a wide window.
            Text(
                it,
                color = AppColors.TextDim,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = if (desktop) Modifier.widthIn(max = 760.dp) else Modifier,
            )
        }
    }
}

/** The libraries a server shares, as Home-style cards in a grid. */
@Composable
private fun DesktopLibraryCards(
    libraries: List<ServerLibrary>,
    styleOf: (ServerLibrary) -> ServerLibraryStyle,
    onOpen: (ServerLibrary) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(280.dp),
        modifier = Modifier.fillMaxSize().testTag("library_list"),
        contentPadding = PaddingValues(horizontal = DesktopSide, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(HomeCardGap),
        verticalArrangement = Arrangement.spacedBy(HomeCardGap),
    ) {
        items(libraries, key = { it.id }) { library ->
            val icon = when (styleOf(library)) {
                ServerLibraryStyle.ANIME -> Icons.Filled.Tv
                ServerLibraryStyle.CHANNELS -> Icons.Filled.PlayCircle
                ServerLibraryStyle.LIST -> Icons.Filled.Folder
            }
            HomeCard(
                icon,
                library.name,
                detail = null,
                onClick = { onOpen(library) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("library_open_${library.id}"),
                trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = AppColors.TextDim) },
            )
        }
    }
}

/**
 * Desktop: one grid that scrolls as a whole. Continue watching and Live now sit at its top at the grid's own card size,
 * instead of a fixed strip with larger cards that the grid scrolls under.
 */
@Composable
private fun DesktopPosterLibrary(
    state: ServerLibraryBrowserState,
    screen: Screen.ServerLibraries,
    style: ServerLibraryStyle,
    kind: DeviceKind,
    nav: Navigator,
    onVideo: (ServerLibraryItem) -> Unit,
) {
    val atRoot = screen.parentId == null && state.query.isBlank()
    val watching = if (style == ServerLibraryStyle.ANIME && atRoot) state.watching else emptyList()
    val live = if (style == ServerLibraryStyle.CHANNELS && atRoot) state.live else emptyList()
    val categories = libraryCategoryRows(screen, state.items, atRoot)
    val posters = state.items.map { libraryPoster(it, style) }
    val skeleton = state.loading && state.items.isEmpty()
    val aspect = posters.firstOrNull()?.aspect ?: if (style == ServerLibraryStyle.CHANNELS) 1f else 2f / 3f
    val min = libraryGridMin(aspect, kind)
    val gridState = rememberLibraryLazyGridState(state.viewport)
    LoadLibraryPageNearEnd(
        distance = libraryPrefetchDistance(kind),
        onNearEnd = state.loadMore,
        lastVisibleIndex = { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 },
        itemCount = { gridState.layoutInfo.totalItemsCount },
        canScrollForward = { gridState.canScrollForward },
    )
    val hand = Modifier.pointerHoverIcon(PointerIcon.Hand)
    LazyVerticalGrid(
        columns = GridCells.Adaptive(min),
        state = gridState,
        modifier = Modifier.fillMaxSize().testTag(if (skeleton) "library_skeleton" else "library_posters"),
        contentPadding = PaddingValues(start = DesktopSide, end = DesktopSide, top = 8.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        userScrollEnabled = !skeleton,
    ) {
        val full: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> androidx.compose.foundation.lazy.grid.GridItemSpan =
            { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }
        if (watching.isNotEmpty()) {
            item(key = "continue", span = full) {
                DesktopStrip("Continue watching", "library_continue", watching.map { libraryPoster(it, style) }, 168.dp, hand) { id ->
                    openLibraryItem(state.watching + state.items, id, screen, style, nav, state.openFolder, onVideo)
                }
            }
        }
        if (live.isNotEmpty()) {
            item(key = "live", span = full) {
                DesktopStrip("Live now", "library_live", live.map { liveNowPoster(it) }, 260.dp, hand) { id ->
                    openLibraryItem(live, id, screen, style, nav, state.openFolder, onVideo)
                }
            }
        }
        if ((watching.isNotEmpty() || live.isNotEmpty()) && categories == null) {
            val title = when {
                style == ServerLibraryStyle.CHANNELS -> "All channels"
                screen.parentId != null -> "Episodes"
                else -> "All series"
            }
            item(key = "all", span = full) { DesktopSectionTitle(title) }
        }
        when {
            skeleton -> items(8) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspect)
                        .clip(if (style == ServerLibraryStyle.CHANNELS) CircleShape else RoundedCornerShape(12.dp))
                        .background(AppColors.SurfaceHigh)
                        .testTag("library_skeleton_card"),
                )
            }
            state.error != null && state.items.isEmpty() -> item(key = "error", span = full) {
                Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) { LibraryError(state.error, state.retry) }
            }
            state.items.isEmpty() -> item(key = "empty", span = full) {
                EmptyMessage(if (state.query.isBlank()) "Nothing here" else "No results", Modifier.padding(top = 48.dp))
            }
            categories != null -> categories.forEach { row ->
                val tag = categoryRowTag(row.title)
                item(key = "category_${row.title}", span = full) {
                    Column(Modifier.testTag(tag)) { DesktopSectionTitle(row.title) }
                }
                items(row.items.map { libraryPoster(it, style) }, key = { poster -> "category_${row.title}_${poster.key}" }) { poster ->
                    LibraryPosterTile(poster, hand.testTag("${tag}_card_${poster.key}")) { id ->
                        openLibraryItem(state.items, id, screen, style, nav, state.openFolder, onVideo)
                    }
                }
            }
            else -> items(posters, key = { it.key }) { poster ->
                LibraryPosterTile(poster, hand.testTag("library_card_${poster.key}")) { id ->
                    openLibraryItem(state.items, id, screen, style, nav, state.openFolder, onVideo)
                }
            }
        }
    }
}

@Composable
private fun DesktopSectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, color = AppColors.Text, modifier = Modifier.padding(top = 4.dp))
}

/**
 * Continue watching and Live now on a desktop server library. Cards wrap into the vertical grid
 * instead of a sideways row, so the mouse wheel and the grid's scrollbar move them with the rest.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopStrip(
    title: String,
    tag: String,
    posters: List<LibraryPoster>,
    cardWidth: androidx.compose.ui.unit.Dp,
    hand: Modifier,
    onClick: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        DesktopSectionTitle(title)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            posters.forEach { poster ->
                key(poster.key) {
                    LibraryPosterTile(
                        poster,
                        hand.width(if (poster.round) 136.dp else cardWidth).testTag("${tag}_card_${poster.key}"),
                        onClick,
                    )
                }
            }
        }
    }
}

private fun libraryCategoryRows(screen: Screen.ServerLibraries, items: List<ServerLibraryItem>, atRoot: Boolean) =
    if (atRoot && screen.resolvedStyle(items) == ServerLibraryStyle.CHANNELS) channelCategoryRows(items) else null

@Composable
private fun CategorySections(
    rows: List<ChannelCategoryRow>,
    style: ServerLibraryStyle,
    kind: DeviceKind,
    viewport: LibraryViewport,
    onNearEnd: () -> Unit,
    onClick: (String) -> Unit,
) {
    val min = libraryGridMin(1f, kind)
    val gridState = rememberLibraryLazyGridState(viewport)
    LoadLibraryPageNearEnd(
        distance = libraryPrefetchDistance(kind),
        onNearEnd = onNearEnd,
        lastVisibleIndex = { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 },
        itemCount = { gridState.layoutInfo.totalItemsCount },
        canScrollForward = { gridState.canScrollForward },
    )
    LazyVerticalGrid(
        columns = GridCells.Adaptive(min),
        state = gridState,
        modifier = Modifier.fillMaxSize().testTag("library_categories"),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val full: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> androidx.compose.foundation.lazy.grid.GridItemSpan =
            { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }
        rows.forEach { row ->
            val tag = categoryRowTag(row.title)
            item(key = "category_${row.title}", span = full) {
                Text(
                    row.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = AppColors.TextDim,
                    modifier = Modifier.padding(top = 8.dp).testTag(tag),
                )
            }
            items(row.items.map { libraryPoster(it, style) }, key = { poster -> "category_${row.title}_${poster.key}" }) { poster ->
                LibraryPosterTile(poster, Modifier.testTag("${tag}_card_${poster.key}"), onClick)
            }
        }
    }
}

private fun libraryGridMin(aspect: Float, kind: DeviceKind) = when {
    aspect < 1f && kind.isLarge -> 150.dp
    aspect < 1f -> 110.dp
    aspect == 1f && kind.isLarge -> 140.dp
    aspect == 1f -> 108.dp
    kind.isLarge -> 240.dp
    else -> 170.dp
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
    val watching = if (style == ServerLibraryStyle.ANIME && atRoot) state.watching else emptyList()
    val live = if (style == ServerLibraryStyle.CHANNELS && atRoot) state.live else emptyList()
    val categories = libraryCategoryRows(screen, state.items, atRoot)
    Column(Modifier.fillMaxSize()) {
        if (watching.isNotEmpty()) {
            PosterStrip("Continue watching", "library_continue", watching.map { libraryPoster(it, style) }, kind) { id ->
                openLibraryItem(state.watching + state.items, id, screen, style, nav, state.openFolder, onVideo)
            }
        }
        if (live.isNotEmpty()) {
            PosterStrip("Live now", "library_live", live.map { liveNowPoster(it) }, kind, wide = true) { id ->
                openLibraryItem(live, id, screen, style, nav, state.openFolder, onVideo)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.loading && state.items.isEmpty() -> LibraryPosterSkeleton(kind, if (style == ServerLibraryStyle.CHANNELS) 1f else 2f / 3f, style == ServerLibraryStyle.CHANNELS)
                state.error != null && state.items.isEmpty() -> LibraryError(state.error, state.retry)
                state.items.isEmpty() -> EmptyMessage(if (state.query.isBlank()) "Nothing here" else "No results")
                categories != null -> CategorySections(categories, style, kind, state.viewport, state.loadMore) { id ->
                    openLibraryItem(state.items, id, screen, style, nav, state.openFolder, onVideo)
                }
                else -> LibraryPosterGrid(
                    state.items.map { libraryPoster(it, style) },
                    kind,
                    state.loadMore,
                    state.viewport,
                ) { id -> openLibraryItem(state.items, id, screen, style, nav, state.openFolder, onVideo) }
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
    openFolder: (ServerLibraryItem, () -> Unit, (ServerLibraryItem) -> Unit) -> Unit,
    onVideo: (ServerLibraryItem) -> Unit,
) {
    val item = items.firstOrNull { it.id == id } ?: return
    if (item.kind == ServerLibraryKind.FOLDER) {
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
                LibraryPosterTile(poster, Modifier.width(cardWidth).testTag("${tag}_card_${poster.key}"), onClick)
            }
        }
    }
}

@Composable
internal fun LibraryPosterGrid(
    posters: List<LibraryPoster>,
    kind: DeviceKind,
    onNearEnd: () -> Unit,
    viewport: LibraryViewport? = null,
    onClick: (String) -> Unit,
) {
    val aspect = posters.firstOrNull()?.aspect ?: (2f / 3f)
    val min = when {
        aspect < 1f && kind.isLarge -> 150.dp
        aspect < 1f -> 110.dp
        aspect == 1f && kind.isLarge -> 140.dp
        aspect == 1f -> 108.dp
        kind.isLarge -> 240.dp
        else -> 170.dp
    }
    val gridState = rememberLibraryLazyGridState(viewport)
    LoadLibraryPageNearEnd(
        distance = libraryPrefetchDistance(kind),
        onNearEnd = onNearEnd,
        lastVisibleIndex = { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 },
        itemCount = { gridState.layoutInfo.totalItemsCount.coerceAtLeast(posters.size) },
        canScrollForward = { gridState.canScrollForward },
    )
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
    kind: DeviceKind,
    side: androidx.compose.ui.unit.Dp,
    onVideo: (ServerLibraryItem) -> Unit,
) {
    when {
        state.loading && state.items.isEmpty() -> EmptyMessage("Loading…")
        state.error != null && state.items.isEmpty() -> LibraryError(state.error, state.retry)
        state.items.isEmpty() -> EmptyMessage(if (state.query.isBlank()) "Nothing here" else "No results")
        else -> {
            val listState = rememberLibraryLazyListState(state.viewport)
            LoadLibraryPageNearEnd(
                distance = libraryPrefetchDistance(kind),
                onNearEnd = state.loadMore,
                lastVisibleIndex = { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 },
                itemCount = { listState.layoutInfo.totalItemsCount.coerceAtLeast(state.items.size) },
                canScrollForward = { listState.canScrollForward },
            )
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
                                            style = screen.style,
                                            inferStyle = screen.inferStyle,
                                            audioOnly = screen.audioOnly || item.audioOnly,
                                            searchPlaceholder = screen.searchPlaceholder,
                                        ),
                                    )
                                } else {
                                    onVideo(item)
                                }
                            }
                            .padding(horizontal = side, vertical = 10.dp)
                            .testTag("library_row_${item.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LibraryRowArt(item)
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            libraryDetail(item, ServerLibraryStyle.LIST)?.let {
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

/** The wait while the server gets a video ready. [textColor] and [spinnerColor] default to the Material theme's. */
@Composable
fun LibraryWait(
    progress: LibraryProgress?,
    modifier: Modifier = Modifier,
    textColor: Color = Color.Unspecified,
    spinnerColor: Color = Color.Unspecified,
) {
    val fraction = progress?.fraction
    val spinner = spinnerColor.takeOrElse { MaterialTheme.colorScheme.primary }
    Column(modifier.testTag("library_wait"), horizontalAlignment = Alignment.CenterHorizontally) {
        if (fraction != null) {
            CircularProgressIndicator(progress = { fraction }, color = spinner)
        } else {
            CircularProgressIndicator(color = spinner)
        }
        Text(libraryWaitLabel(progress), color = textColor, modifier = Modifier.padding(top = 12.dp).testTag("library_wait_text"))
    }
}

/** Artwork when the server sent one, otherwise the folder or play icon. */
@Composable
private fun LibraryRowArt(item: ServerLibraryItem) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier.size(48.dp).clip(shape).background(AppColors.SurfaceHigh).testTag("library_art_${item.id}"),
        contentAlignment = Alignment.Center,
    ) {
        val image = item.imageUrl
        if (image != null) {
            AsyncImage(
                model = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                if (item.kind == ServerLibraryKind.FOLDER) Icons.Filled.Folder else Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = AppColors.TextDim,
            )
        }
    }
}

/** A bottom sheet on phone and tablet; a centred dialog on desktop, where a sheet from the bottom of a wide window looks lost. */
@Composable
private fun LibraryItemActions(
    container: AppContainer,
    item: ServerLibraryItem,
    style: ServerLibraryStyle,
    runner: LibraryActionRunner,
    desktop: Boolean,
    canQueueNext: Boolean,
    onDismiss: () -> Unit,
    onQueueNext: () -> Unit,
    onPlay: () -> Unit,
    onAdd: () -> Unit,
) {
    if (desktop) {
        DesktopLibraryActionDialog(container, item, style, runner, canQueueNext, onDismiss, onQueueNext, onPlay, onAdd)
    } else {
        ServerLibraryActionSheet(container, item, style, runner, canQueueNext, onDismiss, onQueueNext, onPlay, onAdd)
    }
}

@Composable
private fun DesktopLibraryActionDialog(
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
    val hand = Modifier.pointerHoverIcon(PointerIcon.Hand)
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = AppColors.Surface,
            contentColor = AppColors.OnSurface,
            modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
        ) {
            SurfaceInk {
                Column(
                    Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(24.dp).testTag("library_actions"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(item.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            libraryDetail(item, style)?.let { Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.bodyMedium) }
                        }
                        IconButton(onDismiss, hand.testTag("library_actions_close")) {
                            Icon(Icons.Filled.Close, contentDescription = "Close", tint = AppColors.TextDim)
                        }
                    }
                    item.overview?.takeIf { it.isNotBlank() && style == ServerLibraryStyle.ANIME }?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 6, overflow = TextOverflow.Ellipsis)
                    }
                    if (runner.note != null) Text(runner.note, color = AppColors.Ready)
                    if (runner.error != null) Text(runner.error, color = AppColors.Error, modifier = Modifier.testTag("library_error"))
                    Spacer(Modifier.height(8.dp))
                    if (runner.busy) {
                        LibraryWait(runner.progress, Modifier.fillMaxWidth().padding(vertical = 12.dp))
                    } else {
                        actions.forEach { action ->
                            val (icon, label) = when (action) {
                                LibraryMenuAction.PLAY -> Icons.Filled.PlayArrow to if (inRoom) "Play only on this device" else "Play"
                                LibraryMenuAction.ADD -> Icons.AutoMirrored.Filled.PlaylistAdd to "Add to room playlist"
                                LibraryMenuAction.QUEUE_NEXT -> Icons.AutoMirrored.Filled.PlaylistAdd to "Queue next episode"
                            }
                            val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
                                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(label)
                            }
                            val buttonModifier = hand.fillMaxWidth().height(44.dp)
                            when (action) {
                                LibraryMenuAction.PLAY -> Button(onPlay, buttonModifier.testTag("library_play"), content = content)
                                LibraryMenuAction.ADD -> FilledTonalButton(onAdd, buttonModifier.testTag("library_add"), content = content)
                                LibraryMenuAction.QUEUE_NEXT -> FilledTonalButton(onQueueNext, buttonModifier.testTag("library_queue_next"), content = content)
                            }
                        }
                        if (!inRoom) {
                            Text(
                                "Join a Syncplay room to watch together.",
                                color = AppColors.TextDim,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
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
