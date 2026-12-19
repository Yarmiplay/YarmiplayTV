package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.media.FileNames
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.SurfaceInk
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class Tab(val screen: Screen, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(Screen.Home, "Home", Icons.Filled.Home),
    // Opens the player over the current screen from anywhere, whether something is playing or not.
    Tab(Screen.Player, "Player", Icons.Filled.PlayCircle),
    Tab(Screen.Library(), "Library", Icons.Filled.VideoLibrary),
    Tab(Screen.SyncplayConnect, "Room", Icons.Filled.Groups),
    Tab(Screen.Settings, "Settings", Icons.Filled.Settings),
)

private val splitRoomTabs = listOf(
    Tab(Screen.RoomPlaylist, "Playlist", Icons.AutoMirrored.Filled.PlaylistPlay),
    Tab(Screen.RoomChat, "Chat", Icons.Filled.Forum),
    Tab(Screen.SyncplayConnect, "Room", Icons.Filled.Groups),
)

/**
 * Home, Library, Room and Settings, plus Player when Settings > Appearance > Show Player tab is on.
 * Desktop, while in a room and Merge Room sidebar is off, lists Playlist, Chat and Room instead of one Room item.
 * Playlist and Chat stay off the list until a room is joined.
 */
private fun sectionTabs(showPlayerTab: Boolean, splitRoom: Boolean): List<Tab> {
    val base = if (showPlayerTab) tabs else tabs.filter { it.screen != Screen.Player }
    if (!splitRoom) return base
    return base.flatMap { tab -> if (tab.screen == Screen.SyncplayConnect) splitRoomTabs else listOf(tab) }
}

private fun Screen.isRoomPane(): Boolean =
    this == Screen.SyncplayConnect || this == Screen.Room || this == Screen.RoomPlaylist || this == Screen.RoomChat

/** How the sections are reached: a bar at the bottom (phones), a rail of icons (tablets) or a side list (desktop). */
private enum class SectionNav { BAR, RAIL, SIDEBAR }

/**
 * The phone, tablet and desktop UI: bottom navigation on phones, a navigation rail on tablets, and on desktop a side
 * list like the Settings categories. [stack] is the screen stack; Android keeps it outside the activity so a
 * recreated activity comes back on the same screen.
 */
@Composable
fun MobileRoot(container: AppContainer, kind: DeviceKind, stack: SnapshotStateList<Screen> = remember { mutableStateListOf(Screen.Home) }) {
    val saveable = rememberSaveableStateHolder()
    val nav = remember { Navigator(stack) { saveable.removeState(it.key) } }
    val snackbar = remember { SnackbarHostState() }

    val pip = rememberPictureInPicture(container.player, false, false)
    val desktopPip = pictureInPictureWindow && pip.active

    LaunchedEffect(desktopPip) {
        if (desktopPip && nav.current == Screen.Player) {
            if (nav.canGoBack) nav.back() else nav.switchTab(Screen.Home)
        }
    }

    LaunchedEffect(Unit) {
        container.playlist.openPlayerRequests.collect { request ->
            if (request <= container.playlist.handledPlayerRequests) return@collect
            container.playlist.handledPlayerRequests = request
            if (nav.current != Screen.Player && nav.current !is Screen.Search && !(pictureInPictureWindow && PlayerPictureInPicture.active)) {
                nav.push(Screen.Player)
            }
        }
    }
    LaunchedEffect(Unit) {
        // Only the latest message is shown. The player replaces the Scaffold (and its SnackbarHost),
        // so a snackbar left pending there would otherwise pop up stale after leaving the player.
        var showing: Job? = null
        launch { snapshotFlow { nav.current }.collect { if (it == Screen.Player) showing?.cancel() } }
        container.sync.toasts.collect { msg ->
            showing?.cancel()
            if (nav.current == Screen.Player) return@collect
            // The join form shows connection problems itself; a snackbar there would cover its buttons.
            if (nav.current.isRoomPane() && msg.from == null && container.sync.room.value.status != ConnectionStatus.CONNECTED) return@collect
            showing = launch { snackbar.showSnackbar(msg.from?.let { "$it: ${msg.text}" } ?: msg.text) }
        }
    }
    PlatformBackHandler(enabled = nav.canGoBack && nav.current != Screen.Player) { nav.back() }

    val screen = nav.current
    val settings by container.settings.collectAsStateWithLifecycle()
    var searchFocus by remember { mutableIntStateOf(0) }
    val openSearch = {
        searchFocus++
        if (nav.current !is Screen.Search) nav.push(Screen.Search())
    }
    val roomStatus by container.sync.room.collectAsStateWithLifecycle()
    val inRoom = roomStatus.status == ConnectionStatus.CONNECTED
    val splitRoom = kind == DeviceKind.DESKTOP && inRoom && !settings.mergeRoomSidebar
    val navTabs = sectionTabs(settings.showPlayerTab, splitRoom)
    DisposableEffect(navTabs, splitRoom) {
        bindSectionCycle { delta ->
            val tabs = navTabs.filter { it.screen != Screen.Player }
            if (tabs.isEmpty()) return@bindSectionCycle
            val current = nav.current
            val index = tabs.indexOfFirst { it.screen::class == current::class }.let { if (it < 0) 0 else it }
            val next = tabs[(index + delta).mod(tabs.size)]
            nav.switchTab(next.screen)
        }
        onDispose { unbindSectionCycle() }
    }
    // Playlist and Chat leave the side list when the room does, or when Room is merged back into one item.
    LaunchedEffect(splitRoom, screen) {
        if (!splitRoom && (screen == Screen.RoomPlaylist || screen == Screen.RoomChat)) {
            nav.switchTab(Screen.SyncplayConnect)
        }
    }
    // The player covers the tabs while it's showing in landscape; in portrait, the player shows with the tabs.
    // With the Player tab hidden, the section underneath stays selected so the four-tab bar still has a mark.
    val sections = navTabs.filter { it.screen != Screen.Player }
    val selectedTab = if (screen == Screen.Player && settings.showPlayerTab) {
        navTabs.first { it.screen == Screen.Player }
    } else {
        stack.lastOrNull { s -> sections.any { it.screen::class == s::class } }?.let { s -> sections.first { it.screen::class == s::class } }
            ?: navTabs.firstOrNull { it.screen == Screen.SyncplayConnect }?.takeIf { screen.isRoomPane() }
            ?: navTabs.first()
    }
    val inPictureInPicture = pip.active || PlayerPictureInPicture.active

    CompositionLocalProvider(
        LocalLayoutDirection provides LayoutDirection.Ltr,
        LocalSearchFocusRequest provides searchFocus,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().exposeTestTags()) {
            val isPortrait = maxWidth < maxHeight
            val style = when {
                kind == DeviceKind.DESKTOP -> SectionNav.SIDEBAR
                screen == Screen.Player && isPortrait -> SectionNav.BAR
                kind.isLarge -> SectionNav.RAIL
                else -> SectionNav.BAR
            }
            if (screen == Screen.Player && kind == DeviceKind.DESKTOP && !desktopPip) {
                // On desktop the player is fullscreen, covering the window
                CompositionLocalProvider(LocalContentColor provides AppColors.Text) { MobilePlayerScreen(container, nav) }
            } else {
                // The player has the whole window, without the navigation bar: in landscape, in Android's
                // picture-in-picture window (portrait-shaped for a portrait video), and in portrait full screen.
                val androidPip = !pictureInPictureWindow && (pip.active || PlayerPictureInPicture.active)
                val playerFills = screen == Screen.Player && (!isPortrait || androidPip || PlayerPortraitFullscreen.active)
                MobileScaffold(
                    container = container,
                    nav = nav,
                    snackbar = snackbar,
                    navTabs = navTabs,
                    selected = selectedTab,
                    style = style,
                    screen = screen,
                    playerFills = playerFills,
                    showMiniPlayer = screen != Screen.Player && !inPictureInPicture,
                    desktopPip = desktopPip,
                    onSearch = openSearch,
                    onTab = {
                        if (it.screen == Screen.Player) {
                            if (nav.current != Screen.Player) nav.push(Screen.Player)
                        } else {
                            nav.switchTab(it.screen)
                        }
                    },
                    onOpenPlayer = {
                        if (desktopPip) pip.toggle()
                        nav.push(Screen.Player)
                    },
                ) {
                    if (screen == Screen.Player) {
                        CompositionLocalProvider(LocalContentColor provides AppColors.Text) { MobilePlayerScreen(container, nav) }
                    } else {
                    saveable.SaveableStateProvider(screen.key) { AppScreen(container, nav, screen, kind) }
                }
            }
        }
            // A dialog would fill the small picture-in-picture window.
            if (!PlayerPictureInPicture.active || pictureInPictureWindow) {
                nav.actionItem?.let { item ->
                    MobileItemActionsSheet(container, item, onDismiss = { nav.actionItem = null }, onMal = { nav.push(Screen.MalEntry(item)) })
                }
                MobileDeviceAccessDialog(container)
                MobileSecurityPromptDialog(container)
            }
        }
    }
}

/** One screen of the app other than the player; the desktop's Syncplay-style window shows these too. */
@Composable
internal fun AppScreen(container: AppContainer, nav: Navigator, screen: Screen, kind: DeviceKind) {
    when (screen) {
        Screen.Home -> MobileHomeScreen(container, nav, kind)
        Screen.SyncplayConnect, Screen.Room -> MobileRoomScreen(container, nav, pane = RoomPane.ROOM)
        Screen.RoomPlaylist -> MobileRoomScreen(container, nav, pane = RoomPane.PLAYLIST)
        Screen.RoomChat -> MobileRoomScreen(container, nav, pane = RoomPane.CHAT)
        Screen.JellyfinLogin -> MobileJellyfinScreen(container, nav)
        Screen.PlexLogin -> MobilePlexScreen(container, nav)
        Screen.Servers -> MobileServersScreen(container, nav)
        Screen.Settings -> MobileSettingsScreen(container, nav)
        Screen.LocalFiles -> MobileLocalFilesScreen(container, nav)
        Screen.NetworkShares -> NetworkSharesScreen(container, nav)
        Screen.Licenses -> MobileLicensesScreen(nav)
        Screen.AnimeLists -> MobileAnimeListsScreen(container, nav)
        Screen.MalLogin -> MobileMalLoginScreen(container, nav)
        Screen.Mal -> MobileMalScreen(container, nav)
        Screen.WhatsNew -> MobileWhatsNewScreen(container, nav)
        is Screen.MalEntry -> MobileMalEntryScreen(container, nav, screen.item)
        Screen.AniListLogin -> MobileAniListLoginScreen(container, nav)
        Screen.AniList -> MobileAniListScreen(container, nav)
        is Screen.AniListEntry -> MobileAniListEntryScreen(container, nav, screen.item)
        is Screen.Browse -> MobileBrowseScreen(container, nav, screen.item, kind)
        is Screen.Library -> MobileLibraryScreen(container, nav, screen.libraryKey, kind)
        is Screen.Search -> MobileSearchScreen(container, nav, screen.initialQuery, screen.pickFor, kind)
        is Screen.ServerLibraries -> ServerLibrariesScreen(container, nav, screen, kind)
        Screen.Player -> Unit
    }
}

@Composable
private fun MobileScaffold(
    container: AppContainer,
    nav: Navigator,
    snackbar: SnackbarHostState,
    navTabs: List<Tab>,
    selected: Tab,
    style: SectionNav,
    screen: Screen,
    /** The player is showing and takes the whole window: no navigation bar and no insets around it. */
    playerFills: Boolean,
    /** A loaded file, away from the player and picture-in-picture: the floating now-playing bar. */
    showMiniPlayer: Boolean,
    desktopPip: Boolean = false,
    onTab: (Tab) -> Unit,
    onOpenPlayer: () -> Unit,
    onSearch: () -> Unit,
    content: @Composable () -> Unit,
) {
    val showBottomBar = style == SectionNav.BAR && !playerFills
    // Snow's cards are pale under a dark page, so the bar's labels follow the card ink. Every other theme keeps the defaults.
    val onCard = AppColors.OnSurface != AppColors.Text
    val barColors = if (onCard) {
        NavigationBarItemDefaults.colors(
            selectedIconColor = AppColors.OnSurface,
            selectedTextColor = AppColors.OnSurface,
            unselectedIconColor = AppColors.OnSurfaceDim,
            unselectedTextColor = AppColors.OnSurfaceDim,
            indicatorColor = AppColors.SurfaceHigh,
        )
    } else {
        NavigationBarItemDefaults.colors()
    }
    val railColors = if (onCard) {
        NavigationRailItemDefaults.colors(
            selectedIconColor = AppColors.OnSurface,
            selectedTextColor = AppColors.OnSurface,
            unselectedIconColor = AppColors.OnSurfaceDim,
            unselectedTextColor = AppColors.OnSurfaceDim,
            indicatorColor = AppColors.SurfaceHigh,
        )
    } else {
        NavigationRailItemDefaults.colors()
    }
    Scaffold(
        containerColor = AppColors.Background,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (showBottomBar) {
                Column {
                    // In the bar slot, so the page is padded up and the last row stays above the card.
                    if (showMiniPlayer) MiniPlayerBar(container, onOpenPlayer, aboveTabs = true)
                    NavigationBar(containerColor = AppColors.Surface, contentColor = AppColors.OnSurface) {
                        navTabs.forEach { tab ->
                            NavigationBarItem(
                                selected = tab == selected,
                                onClick = { onTab(tab) },
                                icon = { Icon(tab.icon, contentDescription = null) },
                                label = { Text(tab.label) },
                                colors = barColors,
                                modifier = Modifier.testTag("tab_${tab.label}"),
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        val contentPadding = if (playerFills) PaddingValues(0.dp) else padding
        Row(Modifier.fillMaxSize().padding(contentPadding)) {
            when (style) {
                SectionNav.RAIL -> if (screen != Screen.Player) {
                    NavigationRail(containerColor = AppColors.Surface, contentColor = AppColors.OnSurface) {
                        navTabs.forEach { tab ->
                            NavigationRailItem(
                                selected = tab == selected,
                                onClick = { onTab(tab) },
                                icon = { Icon(tab.icon, contentDescription = null) },
                                label = { Text(tab.label) },
                                colors = railColors,
                                modifier = Modifier.testTag("tab_${tab.label}"),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        NavigationRailItem(
                            selected = false,
                            onClick = { container.exitApp() },
                            icon = { Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Exit YarmiplayTV") },
                            label = { Text("Exit") },
                            colors = railColors,
                            modifier = Modifier.testTag("rail_exit"),
                        )
                    }
                }
                SectionNav.SIDEBAR -> if (screen != Screen.Player || desktopPip) {
                    Sidebar(container, nav, navTabs, selected, onTab, onSearch)
                    VerticalDivider(color = AppColors.SurfaceHigh)
                }
                SectionNav.BAR -> Unit
            }
            Column(Modifier.weight(1f).fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxSize()) { content() }
                // Rail and sidebar have no bottom bar; the card sits at the bottom of the page instead.
                if (style != SectionNav.BAR && showMiniPlayer) MiniPlayerBar(container, onOpenPlayer, aboveTabs = false)
            }
        }
    }
}

@Composable
private fun MiniPlayerBar(container: AppContainer, onOpenPlayer: () -> Unit, aboveTabs: Boolean) {
    val state by container.player.collectStateWithoutClock()
    if (!state.fileLoaded) return

    val nowPlaying by container.playlist.nowPlaying.collectAsStateWithLifecycle()
    val cover by container.player.coverArt.collectAsStateWithLifecycle()
    val room by container.sync.roomView.collectAsStateWithLifecycle()
    var position by remember { mutableDoubleStateOf(container.player.currentPosition()) }
    LaunchedEffect(state.fileLoaded, state.paused) {
        while (state.fileLoaded) {
            position = container.player.currentPosition()
            delay(500)
        }
    }

    val fileName = nowPlaying?.fileName ?: state.url.orEmpty()
    val isAudio = nowPlaying?.audioOnly == true || state.audioOnly || FileNames.isAudio(fileName)
    val title = nowPlaying?.title?.takeIf { it.isNotBlank() }
        ?: state.mediaTitle?.takeIf { it.isNotBlank() }
        ?: FileNames.withoutExtension(FileNames.baseName(fileName)).ifEmpty { "Playing" }
    val subtitle = nowPlaying?.episode?.seriesName?.takeIf { it.isNotBlank() }
        ?: state.mediaArtist?.takeIf { it.isNotBlank() }
    val artwork = cover?.takeIf { it.isNotEmpty() } ?: nowPlaying?.artworkUrl?.takeIf { it.isNotBlank() }

    Surface(
        onClick = onOpenPlayer,
        shape = RoundedCornerShape(16.dp),
        color = AppColors.Surface,
        contentColor = AppColors.OnSurface,
        shadowElevation = 8.dp,
        modifier = Modifier
            .padding(
                start = if (aboveTabs) 10.dp else 16.dp,
                end = if (aboveTabs) 10.dp else 16.dp,
                top = if (aboveTabs) 8.dp else 4.dp,
                bottom = if (aboveTabs) 6.dp else 12.dp,
            )
            .fillMaxWidth()
            .pointerHoverIcon(PointerIcon.Hand)
            .testTag("mini_player"),
    ) {
        SurfaceInk {
        Column {
            val progress = if (state.duration > 0) (position / state.duration).toFloat().coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = AppColors.Accent,
                trackColor = AppColors.SurfaceHigh,
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(AppColors.SurfaceHigh)
                        .testTag("mini_artwork"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (isAudio) Icons.Filled.Audiotrack else Icons.Filled.PlayCircle,
                        contentDescription = null,
                        tint = AppColors.Accent,
                        modifier = Modifier.size(24.dp),
                    )
                    if (artwork != null) {
                        AsyncImage(
                            model = artwork,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = AppColors.TextDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val inRoom = room.status == ConnectionStatus.CONNECTED
                val skips = inRoom && room.playlist.isNotEmpty()
                if (skips) {
                    IconButton(
                        onClick = { container.playlist.skip(false) },
                        enabled = container.playlist.skipTarget(room, forward = false) != null,
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous track", tint = AppColors.Text)
                    }
                }
                IconButton(
                    onClick = { container.player.setPaused(!state.paused) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("mini_play_pause"),
                ) {
                    Icon(
                        if (state.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                        contentDescription = if (state.paused) "Play" else "Pause",
                        tint = AppColors.Text,
                    )
                }
                if (skips) {
                    IconButton(
                        onClick = { container.playlist.skip(true) },
                        enabled = container.playlist.skipTarget(room, forward = true) != null,
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(Icons.Filled.SkipNext, contentDescription = "Next track", tint = AppColors.Text)
                    }
                }
            }
        }
        }
    }
}

/** Desktop: the app's name, then the sections as a list like the Settings categories. */
@Composable
private fun Sidebar(
    container: AppContainer,
    nav: Navigator,
    navTabs: List<Tab>,
    selected: Tab,
    onTab: (Tab) -> Unit,
    onSearch: () -> Unit,
) {
    Surface(
        color = AppColors.Surface,
        contentColor = AppColors.OnSurface,
        modifier = Modifier.width(SIDEBAR_WIDTH).fillMaxHeight(),
    ) {
        SurfaceInk {
            Column(Modifier.fillMaxSize().testTag("sidebar")) {
                // The nav scrolls on a short window; Exit stays on screen so it isn't pushed away.
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 16.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DesktopAppMark(40.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "YarmiplayTV",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.Text,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        navTabs.forEach { tab ->
                            DesktopSideNavItem(
                                label = tab.label,
                                icon = tab.icon,
                                selected = tab == selected,
                                onClick = { onTab(tab) },
                                modifier = Modifier.testTag("tab_${tab.label}"),
                            )
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 14.dp)) {
                    HorizontalDivider(color = AppColors.SurfaceHigh)
                    Spacer(Modifier.height(8.dp))
                    DesktopSideNavItem(
                        label = "Search",
                        icon = Icons.Filled.Search,
                        selected = nav.current is Screen.Search,
                        onClick = onSearch,
                        modifier = Modifier.testTag("sidebar_search"),
                    )
                    Spacer(Modifier.height(4.dp))
                    DesktopSideNavItem(
                        label = "Exit",
                        icon = Icons.AutoMirrored.Filled.Logout,
                        selected = false,
                        onClick = { container.exitApp() },
                        modifier = Modifier.testTag("sidebar_exit"),
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopSideNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(10.dp)
    val rings = InputModality.showFocusRings
    val bg = when {
        selected -> AppColors.SurfaceHigh
        hovered || focused -> AppColors.SurfaceHigh.copy(alpha = 0.55f)
        else -> Color.Transparent
    }
    val border = when {
        focused && rings -> BorderStroke(3.dp, AppColors.Accent)
        focused -> BorderStroke(1.5.dp, AppColors.Accent)
        selected -> BorderStroke(1.dp, AppColors.Accent.copy(alpha = 0.28f))
        else -> null
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .then(if (border != null) Modifier.border(border, shape) else Modifier)
            .clip(shape)
            .background(bg, shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(18.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (selected) AppColors.Accent else Color.Transparent),
        )
        Spacer(Modifier.width(9.dp))
        Icon(
            icon,
            contentDescription = null,
            tint = when {
                selected -> AppColors.Accent
                hovered || focused -> AppColors.Text
                else -> AppColors.TextDim
            },
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected || hovered || focused) AppColors.Text else AppColors.TextDim,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private val SIDEBAR_WIDTH
    get() = if (System.getProperty("yarmiplaytv.handheld") == "true") 208.dp else 248.dp
