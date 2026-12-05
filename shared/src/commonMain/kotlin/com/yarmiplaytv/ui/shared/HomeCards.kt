package com.yarmiplaytv.ui.shared

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.data.AppSettings
import com.yarmiplaytv.libraries.serverLibrariesVisible
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.ManagedRooms
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.theme.AppColors

/** Which home card it is; also its test tag ("card_room", …). */
enum class HomeCardKind {
    ROOM, NOW_PLAYING, SERVERS, NETWORK, LOCAL, PLAYER, ANIME, EXIT, LIBRARIES,
    /** The two entries of the Anime lists screen, not Home's cards. */
    MAL, ANILIST;

    val tag: String get() = "card_${name.lowercase()}"
}

/**
 * One of the home screen's cards, the same on TV, phones, tablets and desktop; each home draws them its own way.
 * [dot] says how it stands: green when connected or signed in, amber while connecting, the accent for what's playing,
 * and none for something not set up yet (the [detail] says what it would do).
 */
data class HomeCard(
    val kind: HomeCardKind,
    val icon: ImageVector,
    val title: String,
    val detail: String,
    val dot: Color?,
    val onClick: () -> Unit,
    /** Drawn in the warning colour (the TV's Exit card). */
    val warning: Boolean = false,
)

/** What the home cards say for this device: [tv] has a Player and an Exit card instead of Files, and shorter details. */
@Composable
fun homeCards(container: AppContainer, nav: Navigator, tv: Boolean, showServerLibraryTile: Boolean = true): List<HomeCard> {
    val room by container.sync.roomView.collectAsStateWithLifecycle()
    val settings by container.settings.collectAsStateWithLifecycle()
    val jellyfin by container.jellyfinServers.collectAsStateWithLifecycle()
    val plex by container.plexServers.collectAsStateWithLifecycle()
    val nowPlaying by container.playlist.nowPlaying.collectAsStateWithLifecycle()
    val localFiles by container.local.files.collectAsStateWithLifecycle()
    val folders by container.local.folders.collectAsStateWithLifecycle()
    val shares by container.shares.locations.collectAsStateWithLifecycle()
    return buildList {
        val roomTarget = { if (tv) nav.push(if (room.status == ConnectionStatus.CONNECTED) Screen.Room else Screen.SyncplayConnect) else nav.switchTab(Screen.SyncplayConnect) }
        add(
            when (room.status) {
                ConnectionStatus.CONNECTED -> HomeCard(
                    HomeCardKind.ROOM, Icons.Filled.Groups,
                    "Room: ${ManagedRooms.label(room.room)}",
                    "${room.users.size} watching · ${room.users.count { it.isReady == true }} ready",
                    AppColors.Ready, roomTarget,
                )
                ConnectionStatus.CONNECTING, ConnectionStatus.RECONNECTING -> HomeCard(
                    HomeCardKind.ROOM, Icons.Filled.Groups, "Connecting…", container.sync.client?.config?.host ?: "", AppColors.NotReady, roomTarget,
                )
                ConnectionStatus.DISCONNECTED -> HomeCard(
                    HomeCardKind.ROOM, Icons.Filled.Groups, "Join a Syncplay room",
                    settings.savedRooms.firstOrNull()?.let { if (tv) "Rejoin ${savedRoomLabel(it)}" else "Rejoin ${savedRoomLabel(it)} on ${it.host}" }
                        ?: "Watch in sync with friends",
                    null, roomTarget,
                )
            },
        )
        if (serverLibrariesVisible(room) && showServerLibraryTile) {
            add(
                HomeCard(
                    HomeCardKind.LIBRARIES,
                    Icons.Filled.VideoLibrary,
                    "Libraries",
                    if (tv) "Browse this server" else "Browse libraries on this server",
                    AppColors.Ready,
                    { nav.push(Screen.ServerLibraries()) },
                ),
            )
        }
        nowPlaying?.let { np ->
            add(HomeCard(HomeCardKind.NOW_PLAYING, Icons.Filled.PlayCircle, "Now playing", np.title, AppColors.Accent, { nav.push(Screen.Player) }))
        }
        // One card for Jellyfin and Plex: their screen adds, lists and signs out of either.
        val serverSummary = mediaServersSummary(jellyfin, plex)
        add(
            HomeCard(
                HomeCardKind.SERVERS, Icons.Filled.Dns, "Media servers",
                when {
                    serverSummary.isNotEmpty() -> serverSummary
                    tv -> "Browse Jellyfin or Plex"
                    else -> "Browse and play from your Jellyfin or Plex server"
                },
                if (serverSummary.isNotEmpty()) AppColors.Ready else null,
                { nav.push(Screen.Servers) },
            ),
        )
        // Every device, TV included, beside the media servers: the Room and Media servers tiles a remote starts on stay put.
        add(
            HomeCard(
                HomeCardKind.NETWORK, Icons.Filled.FolderShared, "Network shares",
                when {
                    shares.isEmpty() && tv -> "Play from a PC or NAS"
                    shares.isEmpty() -> "Play videos from a PC or NAS over SMB or FTP"
                    shares.size == 1 -> shares.single().name
                    tv -> "${shares.size} shares"
                    else -> "${shares.size} shares · ${shares.joinToString { it.name }}"
                },
                if (shares.isNotEmpty()) AppColors.Ready else null,
                { nav.push(Screen.NetworkShares) },
            ),
        )
        // TV reaches its files from Browse; a card here would move the tiles its remote steps through.
        if (!tv) add(
            HomeCard(
                HomeCardKind.LOCAL, Icons.Filled.SdStorage, "Files on this device",
                if (folders.isEmpty()) "Open a video or add media folders"
                else "${localFiles.size} videos in ${folders.size} folder${if (folders.size == 1) "" else "s"}",
                if (folders.isNotEmpty()) AppColors.Ready else null,
                { nav.push(Screen.LocalFiles) },
            ),
        )
        if (tv && nowPlaying == null) {
            add(HomeCard(HomeCardKind.PLAYER, Icons.Filled.PlayCircle, "Player", "Open player", null, { nav.push(Screen.Player) }))
        }
        // MyAnimeList and AniList share one card; with both available it opens a screen that has each of them.
        val trackers = animeListCards(container, nav, tv)
        if (trackers.isNotEmpty()) {
            val signedIn = trackers.filter { it.dot != null }
            add(
                HomeCard(
                    HomeCardKind.ANIME,
                    if (trackers.size == 1) trackers.single().icon else Icons.Filled.Bookmarks,
                    if (trackers.size == 1) trackers.single().title else "Anime lists",
                    when {
                        trackers.size == 1 -> trackers.single().detail
                        signedIn.isNotEmpty() -> signedIn.joinToString(" · ") { "${it.title}: ${settingsUser(settings, it.kind)}" }
                        tv -> "MyAnimeList or AniList"
                        else -> "Keep MyAnimeList or AniList up to date as you watch"
                    },
                    if (signedIn.isNotEmpty()) AppColors.Ready else null,
                    if (trackers.size == 1) trackers.single().onClick else ({ nav.push(Screen.AnimeLists) }),
                ),
            )
        }
        if (tv) {
            add(HomeCard(HomeCardKind.EXIT, Icons.AutoMirrored.Filled.Logout, "Exit YarmiplayTV", "Close the app completely", null, { container.exitApp() }, warning = true))
        }
    }
}

/**
 * MyAnimeList and AniList, the ones this build can sign in to: Home folds them into its Anime lists card and the Anime
 * lists screen shows each. Signed in has the green dot and goes to its list; otherwise it goes to sign in.
 */
@Composable
fun animeListCards(container: AppContainer, nav: Navigator, tv: Boolean): List<HomeCard> {
    val settings by container.settings.collectAsStateWithLifecycle()
    fun detail(user: String?) = when {
        user != null && tv -> "Signed in as $user"
        user != null -> "Signed in as $user · your list follows what you watch"
        tv -> "Keep your anime list up to date"
        else -> "Keep your anime list up to date as you watch"
    }
    return buildList {
        if (container.mal.client.configured) {
            val user = settings.mal?.userName
            add(
                HomeCard(
                    HomeCardKind.MAL, AnimeListIcons.MyAnimeList, "MyAnimeList", detail(user),
                    if (user != null) AppColors.Ready else null,
                    { nav.push(if (user == null) Screen.MalLogin else Screen.Mal) },
                ),
            )
        }
        if (container.anilist.client.configured) {
            val user = settings.anilist?.userName
            add(
                HomeCard(
                    HomeCardKind.ANILIST, AnimeListIcons.AniList, "AniList", detail(user),
                    if (user != null) AppColors.Ready else null,
                    { nav.push(if (user == null) Screen.AniListLogin else Screen.AniList) },
                ),
            )
        }
    }
}

private fun settingsUser(settings: AppSettings, kind: HomeCardKind): String =
    (if (kind == HomeCardKind.MAL) settings.mal?.userName else settings.anilist?.userName).orEmpty()
