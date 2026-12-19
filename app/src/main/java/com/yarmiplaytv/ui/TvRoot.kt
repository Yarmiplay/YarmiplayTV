package com.yarmiplaytv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.LocalContentColor
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.libraries.ServerLibraryStyle
import com.yarmiplaytv.ui.browse.BrowseScreen
import com.yarmiplaytv.ui.browse.ItemActionsDialog
import com.yarmiplaytv.ui.browse.SearchScreen
import com.yarmiplaytv.ui.browse.TvServerLibrariesScreen
import com.yarmiplaytv.ui.components.ToastHost
import com.yarmiplaytv.ui.connect.DeviceAccessDialog
import com.yarmiplaytv.ui.connect.SecurityPromptDialog
import com.yarmiplaytv.ui.connect.JellyfinLoginScreen
import com.yarmiplaytv.ui.connect.PlexLoginScreen
import com.yarmiplaytv.ui.connect.RoomScreen
import com.yarmiplaytv.ui.connect.ServersScreen
import com.yarmiplaytv.ui.connect.SyncplayConnectScreen
import com.yarmiplaytv.ui.home.HomeScreen
import com.yarmiplaytv.ui.mal.AniListEntryScreen
import com.yarmiplaytv.ui.mal.AniListHubScreen
import com.yarmiplaytv.ui.mal.AniListLoginScreen
import com.yarmiplaytv.ui.mal.MalEntryScreen
import com.yarmiplaytv.ui.mal.MalHubScreen
import com.yarmiplaytv.ui.mal.AnimeListsScreen
import com.yarmiplaytv.ui.mal.MalLoginScreen
import com.yarmiplaytv.ui.mobile.MobileLocalFilesScreen
import com.yarmiplaytv.ui.mobile.MobileTheme
import com.yarmiplaytv.ui.mobile.NetworkSharesScreen
import com.yarmiplaytv.ui.mobile.PlayerPictureInPicture
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.player.PlayerScreen
import com.yarmiplaytv.ui.settings.LicensesScreen
import com.yarmiplaytv.ui.settings.SettingsScreen
import com.yarmiplaytv.ui.settings.WhatsNewScreen
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.OnVideo
/** The D-pad driven UI used on Google TV / Android TV. */
@Composable
fun TvRoot(container: AppContainer, stack: SnapshotStateList<Screen> = remember { mutableStateListOf(Screen.Home) }) {
    val saveable = rememberSaveableStateHolder()
    val nav = remember { Navigator(stack) { saveable.removeState(it.key) } }

    // The room switched files (or the user started playback): bring up the player.
    LaunchedEffect(Unit) {
        container.playlist.openPlayerRequests.collect { request ->
            if (request <= container.playlist.handledPlayerRequests) return@collect
            container.playlist.handledPlayerRequests = request
            if (nav.current != Screen.Player && nav.current !is Screen.Search) nav.push(Screen.Player)
        }
    }

    BackHandler(enabled = nav.canGoBack && nav.current != Screen.Player) { nav.back() }

    // The UI is English-only, so keep it left-to-right even when the TV's system language is RTL.
    CompositionLocalProvider(
        LocalContentColor provides AppColors.Text,
        LocalLayoutDirection provides LayoutDirection.Ltr,
    ) {
        Box(Modifier.fillMaxSize().background(AppColors.Background)) {
            val screen = nav.current
            saveable.SaveableStateProvider(screen.key) {
                when (screen) {
                    Screen.Home -> HomeScreen(container, nav)
                    Screen.SyncplayConnect -> SyncplayConnectScreen(container, nav)
                    Screen.Room, Screen.RoomPlaylist, Screen.RoomChat -> RoomScreen(container, nav)
                    Screen.JellyfinLogin -> JellyfinLoginScreen(container, nav)
                    Screen.PlexLogin -> PlexLoginScreen(container, nav)
                    Screen.Servers -> ServersScreen(container, nav)
                    // On the video, text is white whatever the theme; the panels over it take the theme.
                    Screen.Player -> CompositionLocalProvider(LocalContentColor provides OnVideo.Text) { PlayerScreen(container, nav) }
                    Screen.Settings -> SettingsScreen(container, nav)
                    Screen.LocalFiles -> SharedScreen { MobileLocalFilesScreen(container, nav) }
                    Screen.NetworkShares -> SharedScreen { NetworkSharesScreen(container, nav) }
                    Screen.Licenses -> LicensesScreen()
                    Screen.AnimeLists -> AnimeListsScreen(container, nav)
                    Screen.MalLogin -> MalLoginScreen(container, nav)
                    Screen.Mal -> MalHubScreen(container, nav)
                    Screen.WhatsNew -> WhatsNewScreen(container)
                    is Screen.MalEntry -> MalEntryScreen(container, nav, screen.item)
                    Screen.AniListLogin -> AniListLoginScreen(container, nav)
                    Screen.AniList -> AniListHubScreen(container, nav)
                    is Screen.AniListEntry -> AniListEntryScreen(container, nav, screen.item)
                    is Screen.Browse -> BrowseScreen(container, nav, screen.item)
                    // Phones, tablets and desktop have a Library tab. TV keeps its libraries on Home.
                    is Screen.Library -> HomeScreen(container, nav)
                    is Screen.Search -> SearchScreen(container, nav, screen.initialQuery, screen.pickFor)
                    is Screen.ServerLibraries -> {
                        // A list opened before its items arrive switches to the channel grid once the store knows.
                        val ghost by container.ghostLibraries.home.collectAsStateWithLifecycle()
                        val known = screen.libraryId?.let { id -> ghost.posters.firstOrNull { it.library.id == id }?.style }
                        val drawn = if (screen.style != ServerLibraryStyle.LIST) screen.style else known ?: ServerLibraryStyle.LIST
                        if (drawn == ServerLibraryStyle.LIST) {
                            SharedScreen { com.yarmiplaytv.ui.mobile.ServerLibrariesScreen(container, nav, screen) }
                        } else {
                            TvServerLibrariesScreen(container, nav, screen)
                        }
                    }
                }
            }
            if (screen != Screen.Player) {
                ToastHost(container.sync.toasts, Modifier.align(Alignment.BottomEnd).padding(32.dp))
            }
            // A dialog would fill the small picture-in-picture window.
            if (!PlayerPictureInPicture.active) {
                nav.actionItem?.let { item ->
                    ItemActionsDialog(container, item, onDismiss = { nav.actionItem = null }, onMal = { nav.push(Screen.MalEntry(item)) })
                }
                DeviceAccessDialog(container)
                SecurityPromptDialog(container)
            }
        }
    }
}

/**
 * A screen shared with phones, tablets and desktop. It draws with phone Material, whose colours and text colour TV
 * Material's theme doesn't set, so they come from the palette here.
 */
@Composable
internal fun SharedScreen(content: @Composable () -> Unit) {
    MobileTheme {
        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides AppColors.Text, content = content)
    }
}
