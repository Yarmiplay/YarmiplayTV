package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Slider
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.DevicePlatform
import com.yarmiplaytv.data.PlaybackPrefs
import com.yarmiplaytv.data.VoiceNoiseMode
import com.yarmiplaytv.media.subtitles.SubtitleLanguages
import com.yarmiplaytv.player.SubtitleStyleOverride
import com.yarmiplaytv.sync.INSTANT_ADD_NOTE
import com.yarmiplaytv.sync.INSTANT_ADD_TITLE
import com.yarmiplaytv.sync.INSTANT_PLAY_NOTE
import com.yarmiplaytv.sync.INSTANT_PLAY_TITLE
import com.yarmiplaytv.syncplay.SyncSettings
import com.yarmiplaytv.syncplay.UnpauseMode
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.shared.ANIME_LISTS_DISCLAIMER
import com.yarmiplaytv.ui.shared.AnimeListIcons
import com.yarmiplaytv.ui.shared.CHAT_ON_VIDEO_NOTE
import com.yarmiplaytv.ui.shared.DETECT_ANY_NETWORK_SUBTITLE
import com.yarmiplaytv.ui.shared.DETECT_ANY_NETWORK_TITLE
import com.yarmiplaytv.ui.shared.DETECT_SKIPS_SUBTITLE
import com.yarmiplaytv.ui.shared.DETECT_SKIPS_TITLE
import com.yarmiplaytv.ui.shared.MAL_ATTRIBUTION
import com.yarmiplaytv.ui.shared.SKIP_ALONE_SUBTITLE
import com.yarmiplaytv.ui.shared.SKIP_ALONE_TITLE
import com.yarmiplaytv.ui.shared.SKIP_BUTTON_SUBTITLE
import com.yarmiplaytv.ui.shared.SKIP_BUTTON_TITLE
import com.yarmiplaytv.ui.shared.SYNCPLAY_PLAIN_TEXT_NOTE
import com.yarmiplaytv.ui.shared.SYNCPLAY_PLAIN_TEXT_SETTING
import com.yarmiplaytv.ui.player.ADVANCED_MODE_NOTE
import com.yarmiplaytv.ui.player.ADVANCED_MODE_TITLE
import com.yarmiplaytv.ui.player.HIDE_CONTROLS_BUTTON_NOTE
import com.yarmiplaytv.ui.player.HIDE_CONTROLS_BUTTON_TITLE
import com.yarmiplaytv.ui.player.LABEL_BACKGROUND_NOTE
import com.yarmiplaytv.ui.player.LABEL_BACKGROUND_TITLE
import com.yarmiplaytv.ui.player.PIP_BUTTON_NOTE
import com.yarmiplaytv.ui.player.PIP_BUTTON_TITLE
import com.yarmiplaytv.ui.player.PREV_NEXT_NOTE
import com.yarmiplaytv.ui.player.PREV_NEXT_TITLE
import com.yarmiplaytv.ui.player.ROOM_STATUS_NOTE
import com.yarmiplaytv.ui.player.ROOM_STATUS_TITLE
import com.yarmiplaytv.ui.player.DOWNLOAD_BUTTON_NOTE
import com.yarmiplaytv.ui.player.DOWNLOAD_BUTTON_TITLE
import com.yarmiplaytv.ui.player.SCREENSHOT_BUTTON_NOTE
import com.yarmiplaytv.ui.player.SCREENSHOT_BUTTON_TITLE
import com.yarmiplaytv.ui.player.SEEK_BUTTONS_NOTE
import com.yarmiplaytv.ui.player.SEEK_BUTTONS_TITLE
import com.yarmiplaytv.ui.player.THEMES_TITLE
import com.yarmiplaytv.ui.player.advancedModeOn
import com.yarmiplaytv.ui.shared.aboutLinks
import com.yarmiplaytv.ui.shared.nextPreferred
import com.yarmiplaytv.ui.shared.preferredOf
import com.yarmiplaytv.ui.shared.rememberSavedText
import com.yarmiplaytv.ui.shared.serverLabel
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.AppTheme
import com.yarmiplaytv.ui.theme.Palette
import com.yarmiplaytv.ui.theme.THEME_NOTE
import com.yarmiplaytv.ui.theme.COMPACT_PLAYLIST_NOTE
import com.yarmiplaytv.ui.theme.COMPACT_PLAYLIST_TITLE
import com.yarmiplaytv.ui.theme.ICON_LABELS_NOTE
import com.yarmiplaytv.ui.theme.ICON_LABELS_TITLE
import com.yarmiplaytv.ui.theme.MERGE_ROOM_SIDEBAR_NOTE
import com.yarmiplaytv.ui.theme.MERGE_ROOM_SIDEBAR_TITLE
import com.yarmiplaytv.ui.theme.SHOW_PLAYER_TAB_NOTE
import com.yarmiplaytv.ui.theme.SHOW_PLAYER_TAB_TITLE
import com.yarmiplaytv.ui.theme.DEBUG_MODE_NOTE
import com.yarmiplaytv.ui.theme.DEBUG_MODE_TITLE
import com.yarmiplaytv.ui.theme.DEBUG_SAVE_NOTE
import com.yarmiplaytv.ui.theme.DEBUG_SAVE_TITLE
import com.yarmiplaytv.ui.theme.PLAYBACK_DETAILS_NOTE
import com.yarmiplaytv.ui.theme.PLAYBACK_DETAILS_TITLE
import com.yarmiplaytv.voice.DiscordSdkAudio
import com.yarmiplaytv.voice.VoiceAudioDevice
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The groups of settings: on phones a list of these, each opening its own page; on wide windows the list beside the
 * chosen one's settings. [summary] says what's in it, on the phone's list.
 */
internal enum class SettingsCategory(val title: String, val icon: ImageVector, val summary: String) {
    MEDIA("Media", Icons.Filled.VideoLibrary, "Media servers, media folders, sharing your files, pre-downloading, where files are saved"),
    ANIME("Anime lists", Icons.Filled.FactCheck, "MyAnimeList and AniList: your accounts and list updates"),
    SYNCING("Syncing", Icons.Filled.Sync, "Unpausing, catching up, readiness, playlists, chat, your device's name"),
    VOICE("Voice", Icons.Filled.Mic, "Room voice, auto-join, auto-mute, devices, volume, mic test, join/leave sounds"),
    PLAYBACK("Playback", Icons.Filled.PlayCircle, "Decoding, picture-in-picture, openings and endings, seeking, languages"),
    APPEARANCE("Appearance", Icons.Filled.Palette, "Themes, Advanced mode, player buttons, labels, the Player tab"),
    UPDATES("Updates", Icons.Filled.SystemUpdate, "Checking for and installing new versions"),
    ABOUT("About", Icons.Filled.Info, "Version, what's new, the manual, privacy, licenses"),
}

/** The categories this build has: Anime lists only with MyAnimeList or AniList to sign in to. */
internal fun settingsCategories(container: AppContainer): List<SettingsCategory> =
    SettingsCategory.entries.filter { it != SettingsCategory.ANIME || container.mal.client.configured || container.anilist.client.configured }

/** Windows at least this wide show the categories beside the settings. */
private val TWO_PANES_WIDTH = 840.dp

@Composable
fun MobileSettingsScreen(container: AppContainer, nav: Navigator) {
    val categories = remember(container) {
        settingsCategories(container)
    }
    var selected by rememberSaveable { mutableStateOf(SettingsCategory.MEDIA.name) }
    /** Phones: the category whose page is open, or null for the list of categories. */
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    /** Appearance's Themes page, on phones and on wide windows. */
    var themesOpen by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= TWO_PANES_WIDTH
        val open = categories.firstOrNull { it.name == page }?.takeIf { !wide }
        PlatformBackHandler(enabled = themesOpen || open != null) {
            if (themesOpen) themesOpen = false else page = null
        }
        Column(Modifier.fillMaxSize()) {
            if (open != null && themesOpen) MobileTopBar(THEMES_TITLE, nav, showBack = true, onBack = { themesOpen = false })
            else if (open != null) MobileTopBar(open.title, nav, showBack = true, onBack = { page = null; themesOpen = false })
            else MobileTopBar(
                "Settings",
                nav,
                showBack = false,
                actions = {
                    TopSearchButton(onClick = { nav.push(Screen.Search()) })
                    IconButton(onClick = { container.exitApp() }, modifier = Modifier.testTag("settings_exit_app")) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Exit YarmiplayTV", tint = AppColors.TextDim)
                    }
                },
            )
            if (wide) {
                val category = categories.firstOrNull { it.name == selected } ?: categories.first()
                Row(Modifier.fillMaxSize().testTag("settings_two_panes")) {
                    Column(Modifier.width(260.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(12.dp)) {
                        categories.forEach { c ->
                            SideNavItem(c.title, c.icon, c == category, { selected = c.name; themesOpen = false }, Modifier.testTag("settings_category_${c.name.lowercase()}"))
                        }
                        Spacer(Modifier.height(16.dp))
                        ExitAppRow(container)
                    }
                    VerticalDivider(color = AppColors.SurfaceHigh)
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                        key(category, themesOpen) {
                            Column(
                                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).imePadding()
                                    .padding(top = 12.dp, bottom = 24.dp).testTag("settings"),
                            ) {
                                Text(if (themesOpen && category == SettingsCategory.APPEARANCE) THEMES_TITLE else category.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                                CategorySettings(category, container, nav, themesOpen, { themesOpen = it })
                            }
                        }
                    }
                }
            } else if (open != null) {
                key(open) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(top = 4.dp, bottom = 24.dp).testTag("settings")) {
                        CategorySettings(open, container, nav, themesOpen, { themesOpen = it })
                    }
                }
            } else {
                // Home's cards and spacing; the bottom padding keeps the last card clear of the mini player and the bar.
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(start = HomeCardSidePadding, end = HomeCardSidePadding, top = 4.dp, bottom = 24.dp).testTag("settings"),
                    verticalArrangement = Arrangement.spacedBy(HomeCardGap),
                ) {
                    categories.forEach { c -> CategoryRow(c, { page = c.name; themesOpen = false }, Modifier.testTag("settings_category_${c.name.lowercase()}")) }
                    Spacer(Modifier.height(6.dp))
                    ExitAppRow(container)
                }
            }
        }
    }
}

/** A category on the phone's list, as a Home card: its icon, name and what's in it; opens its page. */
@Composable
private fun CategoryRow(category: SettingsCategory, onClick: () -> Unit, modifier: Modifier = Modifier) {
    HomeCard(category.icon, category.title, category.summary, onClick, modifier.fillMaxWidth()) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = AppColors.TextDim)
    }
}

@Composable
private fun ExitAppRow(container: AppContainer, modifier: Modifier = Modifier) {
    HomeCard(
        Icons.AutoMirrored.Filled.Logout,
        "Exit YarmiplayTV",
        "Stop background playback and close app",
        { container.exitApp() },
        modifier.fillMaxWidth().testTag("settings_exit_app_button"),
        iconTint = AppColors.NotReady,
        titleColor = AppColors.NotReady,
    )
}

/**
 * A row in a settings page that opens another screen or a web page ([external]), as a Home card, so it looks like
 * the category list it came from. Settings that change a value in place stay plain rows.
 */
@Composable
private fun MenuCard(
    title: String,
    detail: String?,
    modifier: Modifier = Modifier,
    external: Boolean = false,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    HomeCard(
        icon,
        title,
        detail,
        onClick,
        modifier.fillMaxWidth().padding(horizontal = HomeCardSidePadding, vertical = HomeCardGap / 2),
    ) {
        Icon(
            if (external) Icons.AutoMirrored.Filled.OpenInNew else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = AppColors.TextDim,
            modifier = if (external) Modifier.size(18.dp) else Modifier,
        )
    }
}

@Composable
internal fun ColumnScope.CategorySettings(
    category: SettingsCategory,
    container: AppContainer,
    nav: Navigator,
    themesOpen: Boolean = false,
    onThemesOpen: (Boolean) -> Unit = {},
) {
    when (category) {
        SettingsCategory.MEDIA -> MediaSettings(container, nav)
        SettingsCategory.ANIME -> AnimeListSettings(container, nav)
        SettingsCategory.SYNCING -> SyncingSettings(container)
        SettingsCategory.VOICE -> VoiceSettings(container)
        SettingsCategory.PLAYBACK -> PlaybackSettings(container)
        SettingsCategory.APPEARANCE -> AppearanceSettings(container, themesOpen, onThemesOpen, showThemesBack = themesOpen)
        SettingsCategory.UPDATES -> UpdatesSettings(container, nav)
        SettingsCategory.ABOUT -> AboutSettings(container, nav)
    }
}

@Composable
private fun MediaSettings(container: AppContainer, nav: Navigator) {
    val settings by container.settings.collectAsStateWithLifecycle()
    val folders by container.local.folders.collectAsStateWithLifecycle()
    val shares by container.shares.locations.collectAsStateWithLifecycle()
    val servers by container.servers.collectAsStateWithLifecycle()
    fun saveServerPrefs(preferred: String = settings.preferredServer, report: Boolean = settings.reportPlayback) =
        container.scope.launch { container.settingsStore.saveServerPrefs(preferred, report) }
    MenuCard(
        "Media servers",
        servers.joinToString { it.displayName }.ifEmpty { "Add a Jellyfin or Plex server" },
        Modifier.padding(top = 4.dp).testTag("settings_servers"),
    ) { nav.push(Screen.Servers) }
    MenuCard("Media folders on this device", if (folders.isEmpty()) "None" else folders.joinToString { it.name }) { nav.push(Screen.LocalFiles) }
    MenuCard("Network shares", if (shares.isEmpty()) "None" else shares.joinToString { it.name }, Modifier.testTag("settings_network_shares")) { nav.push(Screen.NetworkShares) }
    preferredOf(servers, settings.preferredServer)?.takeIf { servers.size > 1 }?.let { preferred ->
        ValueSetting(
            "Preferred server",
            "${serverLabel(preferred)} · streams a room's file when several servers have it",
        ) { saveServerPrefs(preferred = nextPreferred(servers, preferred.key)) }
    }
    SettingsToggle(
        "Report progress to your media servers",
        "Send watched state and how far you got to the servers that have the file",
        settings.reportPlayback,
        Modifier.testTag("toggle_report_playback"),
    ) { saveServerPrefs(report = it) }
    SettingsToggle(
        "Add media servers shared by Syncplay hosts",
        "When a YarmiplayServerTV host shares their Jellyfin, sign in to it automatically",
        settings.addSharedServers,
        Modifier.testTag("toggle_add_shared_servers"),
    ) { container.scope.launch { container.settingsStore.saveAddSharedServers(it) } }
    SettingsToggle(
        "Share my files with the room",
        "On YarmiplayServerTV servers, viewers without the playlist's file can stream it from your media folders",
        settings.shareFiles,
        Modifier.testTag("toggle_share_files"),
    ) { container.scope.launch { container.settingsStore.saveShareFiles(it) } }
    SettingsToggle(
        "Pre-download playlist on Wi-Fi / Ethernet",
        "Quietly download upcoming room playlist items in the background; always pauses for the video you're watching",
        settings.preDownloadPlaylistWifi,
        Modifier.testTag("toggle_predownload_wifi"),
    ) { container.scope.launch { container.settingsStore.savePreDownloadPlaylist(wifi = it, mobile = settings.preDownloadPlaylistMobile) } }
    if (container.deviceKind != DeviceKind.DESKTOP) {
        SettingsToggle(
            "Pre-download playlist on mobile data",
            "Allow background pre-downloading over metered connections",
            settings.preDownloadPlaylistMobile,
            Modifier.testTag("toggle_predownload_mobile"),
        ) { container.scope.launch { container.settingsStore.savePreDownloadPlaylist(wifi = settings.preDownloadPlaylistWifi, mobile = it) } }
    }
    if (settings.preDownloadPlaylistWifi || settings.preDownloadPlaylistMobile) {
        SettingsDropdownPicker(
            title = "Pre-download cache limit",
            subtitle = "Temporary space used for upcoming playlist files (never more than half of free storage)",
            selected = settings.preDownloadCacheGb,
            options = listOf(2 to "2 GB", 4 to "4 GB (Default)", 8 to "8 GB", 16 to "16 GB"),
            testTag = "predownload_cache_limit",
        ) { gb -> container.scope.launch { container.settingsStore.savePreDownloadCacheGb(gb) } }
        container.preloader?.let { pre ->
            val st by pre.state.collectAsStateWithLifecycle()
            val mb = st.cachedBytes / (1024L * 1024L)
            val statusLine = when {
                st.activeFile != null -> "Pre-downloading ${st.activeFile} · $mb MB cached"
                st.pausedForPlayback && st.cachedBytes > 0 -> "Paused while watching · $mb MB cached"
                st.cachedBytes > 0 -> "$mb MB cached (${st.cachedCount} ready)"
                else -> "Idle · 0 MB cached"
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(statusLine, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                if (st.cachedBytes > 0L) {
                    androidx.compose.material3.TextButton(onClick = { pre.clearCache() }, modifier = Modifier.testTag("predownload_clear_cache")) {
                        Text("Clear cache")
                    }
                }
            }
        }
    }
    FolderSetting(container, "Save relayed files to", settings.downloadDirectory, "Ask each time", "Ask each time", "download_folder") { uri ->
        container.scope.launch { container.settingsStore.saveDownloadDirectory(uri) }
    }
    container.screenshots?.let { screenshots ->
        FolderSetting(
            container, "Save screenshots to", settings.screenshotDirectory,
            unset = screenshots.defaultFolder, clear = "Use ${screenshots.defaultFolder}", tag = "screenshot_folder",
        ) { uri ->
            container.scope.launch { container.settingsStore.saveScreenshotDirectory(uri) }
        }
        val jpeg = settings.screenshotFormat == "jpg"
        ValueSetting(
            "Screenshot format",
            if (jpeg) "JPEG · smaller files, slightly softer" else "PNG · lossless, the picture exactly",
            Modifier.testTag("screenshot_format"),
        ) {
            container.scope.launch { container.settingsStore.saveScreenshotFormat(if (jpeg) "png" else "jpg") }
        }
    }
}

/**
 * MyAnimeList and AniList on one page, each that this build can sign in to: a row to sign in or open its screen
 * (everything else about it is there), and where it connects.
 */
@Composable
private fun AnimeListSettings(container: AppContainer, nav: Navigator) {
    if (container.mal.client.configured) MalSettings(container, nav)
    if (container.anilist.client.configured) AniListSettings(container, nav)
    Text(
        ANIME_LISTS_DISCLAIMER,
        color = AppColors.TextDim,
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
private fun MalSettings(container: AppContainer, nav: Navigator) {
    val settings by container.settings.collectAsStateWithLifecycle()
    val account = settings.mal
    if (account == null) {
        MenuCard("MyAnimeList account", "Sign in to update your list as you watch", Modifier.testTag("settings_mal_sign_in"), icon = AnimeListIcons.MyAnimeList) { nav.push(Screen.MalLogin) }
    } else {
        MenuCard(
            "MyAnimeList",
            "Signed in as ${account.userName} · your list, list updates and matched shows",
            Modifier.testTag("settings_mal_account"),
            icon = AnimeListIcons.MyAnimeList,
        ) { nav.push(Screen.Mal) }
    }
    Text(MAL_ATTRIBUTION, color = AppColors.TextDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
}

@Composable
private fun AniListSettings(container: AppContainer, nav: Navigator) {
    val settings by container.settings.collectAsStateWithLifecycle()
    val account = settings.anilist
    if (account == null) {
        MenuCard("AniList account", "Sign in to update your AniList as you watch", Modifier.testTag("settings_anilist_sign_in"), icon = AnimeListIcons.AniList) { nav.push(Screen.AniListLogin) }
    } else {
        MenuCard(
            "AniList",
            "Signed in as ${account.userName} · your list, list updates and matched shows",
            Modifier.testTag("settings_anilist_account"),
            icon = AnimeListIcons.AniList,
        ) { nav.push(Screen.AniList) }
    }
    Text("Connects directly to AniList (graphql.anilist.co).", color = AppColors.TextDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
}

@Composable
private fun SyncingSettings(container: AppContainer) {
    val settings by container.settings.collectAsStateWithLifecycle()
    fun saveSync(sync: SyncSettings = settings.sync, autoReady: Boolean = settings.autoReadyOnLoad) =
        container.scope.launch { container.settingsStore.saveSync(sync, autoReady) }
    val s = settings.sync
    ValueSetting(
        "When I unpause",
        when (s.unpauseMode) {
            UnpauseMode.IF_OTHERS_READY -> "Play if everyone is ready"
            UnpauseMode.IF_ALREADY_READY -> "Set ready first"
            UnpauseMode.ALWAYS -> "Always play"
        },
    ) { saveSync(s.copy(unpauseMode = UnpauseMode.entries[(s.unpauseMode.ordinal + 1) % UnpauseMode.entries.size])) }
    SettingsToggle("Rewind when I'm ahead", "Seek back when more than ${s.rewindThreshold.toInt()} s ahead of the room", s.rewindOnDesync) {
        saveSync(s.copy(rewindOnDesync = it))
    }
    SettingsToggle("Slow down to catch up", "Play at 0.95× when slightly ahead", s.slowOnDesync) { saveSync(s.copy(slowOnDesync = it)) }
    SettingsToggle("Ready when joining a room", null, s.readyAtStart, Modifier.testTag("toggle_ready_at_start")) { saveSync(s.copy(readyAtStart = it)) }
    SettingsToggle("Ready after loading a playlist item", "Mark yourself ready once the room's file is loaded", settings.autoReadyOnLoad) {
        saveSync(autoReady = it)
    }
    SettingsToggle(
        "Remember room playlists",
        "Put a room's playlist back when you rejoin and it's empty",
        settings.autosavePlaylists,
        Modifier.testTag("toggle_autosave_playlists"),
    ) { container.scope.launch { container.settingsStore.saveAutosavePlaylists(it) } }
    SettingsToggle(
        INSTANT_ADD_TITLE,
        INSTANT_ADD_NOTE,
        settings.instantAddToPlaylist,
        Modifier.testTag("toggle_instant_add"),
    ) { container.scope.launch { container.settingsStore.saveInstantAddToPlaylist(it) } }
    SettingsToggle(
        INSTANT_PLAY_TITLE,
        INSTANT_PLAY_NOTE,
        settings.instantPlayAfterAdd,
        Modifier.testTag("toggle_instant_play"),
    ) { container.scope.launch { container.settingsStore.saveInstantPlayAfterAdd(it) } }
    SettingsToggle(
        "Show room chat",
        "Off hides everyone's chat messages in rooms, whatever name they use",
        settings.showRoomChat,
        Modifier.testTag("toggle_show_chat"),
    ) { container.scope.launch { container.settingsStore.saveShowRoomChat(it) } }
    if (settings.showRoomChat) {
        SettingsToggle(
            "Chat on the video",
            CHAT_ON_VIDEO_NOTE,
            settings.chatOnVideo,
            Modifier.testTag("toggle_chat_on_video"),
        ) { container.scope.launch { container.settingsStore.saveChatOnVideo(it) } }
    }
    SettingsToggle(
        SYNCPLAY_PLAIN_TEXT_SETTING,
        SYNCPLAY_PLAIN_TEXT_NOTE,
        settings.syncplayPlainText,
        Modifier.testTag("toggle_syncplay_plain_text"),
    ) { container.scope.launch { container.settingsStore.saveSyncplayPlainText(it) } }
    if (container.supportsDeviceAccess) {
        SettingTextField(
            settings.deviceName,
            { name -> container.scope.launch { container.settingsStore.saveDeviceName(name) } },
            "Device name",
            DevicePlatform.deviceName,
            "Shown to YarmiplayServerTV hosts when you ask for access",
            Modifier.testTag("device_name"),
        )
    }
}

/** All room-voice prefs; preference keys unchanged so existing saves keep working. */
@Composable
private fun VoiceSettings(container: AppContainer) {
    val settings by container.settings.collectAsStateWithLifecycle()
    val voiceUi by container.voice.ui.collectAsStateWithLifecycle()
    val bitratePresets = listOf(32_000, 64_000, 96_000, 128_000)
    SettingsToggle(
        "Enable voice",
        "Talk in rooms on a YarmiplayServerTV server that has voice on; off fully disables voice (no join, mic, sounds, or voice UI)",
        settings.voiceChat,
        Modifier.testTag("toggle_voice_chat"),
    ) { container.scope.launch { container.settingsStore.saveVoiceChat(it) } }
    // Other voice prefs stay saved but are hidden while Enable voice is off.
    if (!settings.voiceChat) return
    SettingsToggle(
        "Auto-join voice",
        "Join voice automatically when you enter a room that has it; off shows Join voice until you tap it",
        settings.voiceAutoJoin,
        Modifier.testTag("toggle_voice_auto_join"),
    ) { container.scope.launch { container.settingsStore.saveVoiceAutoJoin(it) } }
    SettingsToggle(
        "Wait for others",
        "In an empty room, wait until someone else joins before connecting to voice",
        settings.voiceWaitToJoinEmptyRoom,
        Modifier.testTag("toggle_voice_wait_to_join_empty_room"),
    ) { container.scope.launch { container.settingsStore.saveVoiceWaitToJoinEmptyRoom(it) } }
    val noiseSubtitle = if (settings.voiceNoiseMode == VoiceNoiseMode.AI && voiceUi.aiFallbackNotice != null) {
        voiceUi.aiFallbackNotice!!
    } else {
        "One noise filter on the mic (replaces standard with AI when selected). Echo cancellation and gain each stay one stage"
    }
    SettingsDropdownPicker(
        title = "Noise suppression",
        subtitle = noiseSubtitle,
        selected = settings.voiceNoiseMode,
        options = listOf(
            VoiceNoiseMode.OFF to "Off",
            VoiceNoiseMode.STANDARD to "Standard",
            VoiceNoiseMode.AI to "AI (DeepFilterNet)",
        ),
        testTag = "voice_noise_mode",
    ) { container.scope.launch { container.settingsStore.saveVoiceNoiseMode(it) } }
    SettingsToggle(
        "Echo cancellation",
        "Prevent speaker playback from echoing back into your mic (WebRTC AEC3 on desktop, platform AEC on Android)",
        settings.voiceEchoCancellation,
        Modifier.testTag("toggle_voice_echo_cancellation"),
    ) { container.scope.launch { container.settingsStore.saveVoiceEchoCancellation(it) } }
    SettingsToggle(
        "Automatic gain control",
        "Normalize microphone loudness automatically (WebRTC adaptive AGC on desktop, platform AGC on Android)",
        settings.voiceAgc,
        Modifier.testTag("toggle_voice_agc"),
    ) { container.scope.launch { container.settingsStore.saveVoiceAgc(it) } }
    SettingsDropdownPicker(
        title = "Voice bitrate",
        subtitle = "Lobby Opus target bitrate · negotiates with server cap",
        selected = settings.voiceBitrate,
        options = listOf(
            32_000 to "32 kbps",
            64_000 to "64 kbps",
            96_000 to "96 kbps",
            128_000 to "128 kbps (Default)",
        ),
        testTag = "voice_bitrate",
    ) { container.scope.launch { container.settingsStore.saveVoiceBitrate(it) } }
    SettingsToggle(
        "Stereo voice",
        "Encode and play lobby voice in 48 kHz stereo (falls back to mono on legacy relays or older clients)",
        settings.voiceStereo,
        Modifier.testTag("toggle_voice_stereo"),
    ) { container.scope.launch { container.settingsStore.saveVoiceStereo(it) } }
    SettingsToggle(
        "Auto-mute when playing",
        "Mute your mic when playback starts or resumes",
        settings.voiceAutoMuteWhenPlaying,
        Modifier.testTag("toggle_voice_auto_mute_playing"),
    ) { container.scope.launch { container.settingsStore.saveVoiceAutoMuteWhenPlaying(it) } }
    SettingsToggle(
        "Auto-unmute when paused",
        "Unmute when playback pauses, only if auto-mute muted you — never overrides a mute you set yourself",
        settings.voiceAutoUnmuteWhenPaused,
        Modifier.testTag("toggle_voice_auto_unmute_paused"),
    ) { container.scope.launch { container.settingsStore.saveVoiceAutoUnmuteWhenPaused(it) } }
    VoiceDeviceSettings(container)
    VoiceGainSlider(
        "Microphone volume",
        settings.voiceInputGain,
        Modifier.testTag("voice_input_gain"),
    ) { container.scope.launch { container.settingsStore.saveVoiceInputGain(it) } }
    VoiceGainSlider(
        "Voice playback volume",
        settings.voiceOutputGain,
        Modifier.testTag("voice_output_gain"),
    ) { container.scope.launch { container.settingsStore.saveVoiceOutputGain(it) } }
    MicTestRow(container)
    SettingsToggle(
        "Join and leave sounds",
        "Short sound when someone joins or leaves voice",
        settings.voiceJoinLeaveSounds,
        Modifier.testTag("toggle_voice_join_leave_sounds"),
    ) { container.scope.launch { container.settingsStore.saveVoiceJoinLeaveSounds(it) } }
    if (settings.voiceJoinLeaveSounds) {
        VoiceGainSlider(
            "Join/leave sound volume",
            settings.voiceJoinLeaveVolume,
            Modifier.testTag("voice_join_leave_volume"),
            max = 1f,
        ) { container.scope.launch { container.settingsStore.saveVoiceJoinLeaveVolume(it) } }
    }
}

@Composable
private fun MicTestRow(container: AppContainer) {
    val active by container.voice.micTestActive.collectAsStateWithLifecycle()
    val level by container.voice.micTestLevel.collectAsStateWithLifecycle()
    DisposableEffect(Unit) {
        onDispose { container.voice.stopMicTest() }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { container.voice.toggleMicTest() }
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("voice_mic_test"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Mic test", style = MaterialTheme.typography.bodyLarge)
            Text(
                "Hear yourself through the voice pipeline. Nothing is sent to the room",
                color = AppColors.TextDim,
                style = MaterialTheme.typography.bodySmall,
            )
            if (active) {
                Box(
                    Modifier
                        .padding(top = 6.dp)
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(AppColors.SurfaceHigh)
                        .testTag("voice_mic_test_level"),
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(level.coerceIn(0f, 1f))
                            .background(AppColors.Accent),
                    )
                }
            }
        }
        Text(if (active) "Stop" else "Start", color = AppColors.Accent, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun VoiceGainSlider(
    title: String,
    value: Float,
    modifier: Modifier = Modifier,
    max: Float = 2f,
    onChange: (Float) -> Unit,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(DiscordSdkAudio.voiceGainPercentLabel(value), color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
        Slider(value = value.coerceIn(0f, max), onValueChange = onChange, valueRange = 0f..max)
    }
}

/** Mic and speaker pickers; lists refresh so unplugged devices disappear and selection falls back to default. */
@Composable
private fun VoiceDeviceSettings(container: AppContainer) {
    val settings by container.settings.collectAsStateWithLifecycle()
    var inputs by remember { mutableStateOf(container.voice.listInputDevices()) }
    var outputs by remember { mutableStateOf(container.voice.listOutputDevices()) }
    LaunchedEffect(Unit) {
        while (true) {
            inputs = container.voice.listInputDevices()
            outputs = container.voice.listOutputDevices()
            delay(2_000)
        }
    }
    VoiceDevicePicker(
        title = "Microphone",
        subtitle = "Input for voice chat; changes apply without leaving the room",
        devices = inputs,
        selectedId = settings.voiceInputDeviceId,
        testTag = "voice_input_device",
        onSelect = { container.voice.setInputDeviceId(it) },
    )
    VoiceDevicePicker(
        title = "Speaker",
        subtitle = "Output for voice chat; changes apply without leaving the room",
        devices = outputs,
        selectedId = settings.voiceOutputDeviceId,
        testTag = "voice_output_device",
        onSelect = { container.voice.setOutputDeviceId(it) },
    )
}

@Composable
private fun VoiceDevicePicker(
    title: String,
    subtitle: String,
    devices: List<VoiceAudioDevice>,
    selectedId: String,
    testTag: String,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val selected = devices.firstOrNull { it.id == selectedId } ?: devices.firstOrNull()
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { open = true }
                .padding(vertical = 8.dp)
                .testTag(testTag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(subtitle, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
                Text(
                    selected?.label ?: "System default",
                    color = AppColors.Accent,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 2.dp).testTag("${testTag}_value"),
                )
            }
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = AppColors.TextDim)
        }
        DropdownMenu(open, { open = false }) {
            devices.forEach { device ->
                DropdownMenuItem(
                    text = { Text(device.label) },
                    onClick = {
                        open = false
                        onSelect(device.id)
                    },
                    modifier = Modifier.testTag("${testTag}_${device.id.ifEmpty { "default" }}"),
                )
            }
        }
    }
}

@Composable
internal fun <T> SettingsDropdownPicker(
    title: String,
    subtitle: String,
    selected: T,
    options: List<Pair<T, String>>,
    testTag: String,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.first == selected }?.second ?: selected.toString()
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { open = true }
                .padding(vertical = 8.dp)
                .testTag(testTag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (subtitle.isNotEmpty()) {
                    Text(subtitle, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    selectedLabel,
                    color = AppColors.Accent,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 2.dp).testTag("${testTag}_value"),
                )
            }
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = AppColors.TextDim)
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        open = false
                        onSelect(value)
                    },
                    modifier = Modifier.testTag("${testTag}_${value.toString().lowercase()}"),
                )
            }
        }
    }
}

/** Appearance: Themes opens its own page; player extras each have a switch, and Advanced mode presets them. */
@Composable
private fun AppearanceSettings(
    container: AppContainer,
    themesOpen: Boolean,
    onThemesOpen: (Boolean) -> Unit,
    showThemesBack: Boolean = false,
) {
    val settings by container.settings.collectAsStateWithLifecycle()
    val chosen = AppTheme.of(settings.theme)
    if (themesOpen) {
        if (showThemesBack) {
            MenuCard("Appearance", "Back to Appearance", Modifier.testTag("settings_themes_back")) { onThemesOpen(false) }
        }
        ThemeChoices(container)
        return
    }
    MenuCard(
        THEMES_TITLE,
        chosen.label,
        Modifier.padding(top = 4.dp).testTag("settings_themes"),
        icon = Icons.Filled.Palette,
    ) { onThemesOpen(true) }
    val pb = settings.playback
    fun savePlayback(change: (PlaybackPrefs) -> PlaybackPrefs) =
        container.scope.launch { container.settingsStore.savePlayback(change(container.settings.value.playback)) }
    SettingsToggle(
        ADVANCED_MODE_TITLE,
        ADVANCED_MODE_NOTE,
        advancedModeOn(pb, settings.iconLabels),
        Modifier.padding(top = 8.dp).testTag("toggle_advanced_mode"),
    ) { on -> container.scope.launch { container.settingsStore.saveAdvancedMode(on) } }
    SettingsToggle(
        SEEK_BUTTONS_TITLE,
        SEEK_BUTTONS_NOTE,
        pb.showSeekButtons,
        Modifier.padding(top = 8.dp).testTag("toggle_seek_buttons"),
    ) { on -> savePlayback { it.copy(showSeekButtons = on) } }
    SettingsToggle(
        PREV_NEXT_TITLE,
        PREV_NEXT_NOTE,
        pb.showPrevNextButtons,
        Modifier.padding(top = 8.dp).testTag("toggle_prev_next"),
    ) { on -> savePlayback { it.copy(showPrevNextButtons = on) } }
    SettingsToggle(
        SCREENSHOT_BUTTON_TITLE,
        SCREENSHOT_BUTTON_NOTE,
        pb.showScreenshotButton,
        Modifier.padding(top = 8.dp).testTag("toggle_screenshot_button"),
    ) { on -> savePlayback { it.copy(showScreenshotButton = on) } }
    SettingsToggle(
        DOWNLOAD_BUTTON_TITLE,
        DOWNLOAD_BUTTON_NOTE,
        pb.showDownloadButton,
        Modifier.padding(top = 8.dp).testTag("toggle_download_button"),
    ) { on -> savePlayback { it.copy(showDownloadButton = on) } }
    SettingsToggle(
        PIP_BUTTON_TITLE,
        PIP_BUTTON_NOTE,
        pb.showPipButton,
        Modifier.padding(top = 8.dp).testTag("toggle_pip_button"),
    ) { on -> savePlayback { it.copy(showPipButton = on) } }
    if (container.deviceKind == DeviceKind.DESKTOP) {
        SettingsToggle(
            HIDE_CONTROLS_BUTTON_TITLE,
            HIDE_CONTROLS_BUTTON_NOTE,
            pb.showHideControlsButton,
            Modifier.padding(top = 8.dp).testTag("toggle_hide_controls_button"),
        ) { on -> savePlayback { it.copy(showHideControlsButton = on) } }
    }
    SettingsToggle(
        ICON_LABELS_TITLE,
        ICON_LABELS_NOTE,
        settings.iconLabels,
        Modifier.padding(top = 8.dp).testTag("toggle_icon_labels"),
    ) { on -> container.scope.launch { container.settingsStore.saveIconLabels(on) } }
    SettingsToggle(
        ROOM_STATUS_TITLE,
        ROOM_STATUS_NOTE,
        pb.showRoomStatus,
        Modifier.padding(top = 8.dp).testTag("toggle_room_status"),
    ) { on -> savePlayback { it.copy(showRoomStatus = on) } }
    SettingsToggle(
        LABEL_BACKGROUND_TITLE,
        LABEL_BACKGROUND_NOTE,
        pb.labelBackground,
        Modifier.padding(top = 8.dp).testTag("toggle_label_background"),
    ) { on -> savePlayback { it.copy(labelBackground = on) } }
    SettingsToggle(
        PLAYBACK_DETAILS_TITLE,
        if (container.deviceKind == DeviceKind.DESKTOP) "$PLAYBACK_DETAILS_NOTE, dropped frames, A/V offset and display latency" else PLAYBACK_DETAILS_NOTE,
        pb.showPlaybackStats,
        Modifier.padding(top = 8.dp).testTag("toggle_playback_stats"),
    ) { on -> savePlayback { it.copy(showPlaybackStats = on) } }
    SettingsToggle(
        COMPACT_PLAYLIST_TITLE,
        COMPACT_PLAYLIST_NOTE,
        settings.compactPlaylist,
        Modifier.padding(top = 8.dp).testTag("toggle_compact_playlist"),
    ) { on -> container.scope.launch { container.settingsStore.saveCompactPlaylist(on) } }
    SettingsToggle(
        SHOW_PLAYER_TAB_TITLE,
        SHOW_PLAYER_TAB_NOTE,
        settings.showPlayerTab,
        Modifier.padding(top = 8.dp).testTag("toggle_show_player_tab"),
    ) { on -> container.scope.launch { container.settingsStore.saveShowPlayerTab(on) } }
    if (container.deviceKind == DeviceKind.DESKTOP) {
        SettingsToggle(
            MERGE_ROOM_SIDEBAR_TITLE,
            MERGE_ROOM_SIDEBAR_NOTE,
            settings.mergeRoomSidebar,
            Modifier.padding(top = 8.dp).testTag("toggle_merge_room_sidebar"),
        ) { on -> container.scope.launch { container.settingsStore.saveMergeRoomSidebar(on) } }
        SettingsDropdownPicker(
            WINDOW_LAYOUT_TITLE,
            WINDOW_LAYOUT_SUBTITLE,
            WindowLayout.of(settings.classicMode, settings.classicPlaylistColumn),
            WindowLayout.entries.map { it to it.label },
            "window_layout",
        ) { layout ->
            container.scope.launch { container.settingsStore.saveWindowLayout(layout.classic, layout.playlistColumn) }
        }
        if (settings.classicMode) {
            SettingsToggle(
                CLASSIC_CLOSE_TOGETHER_TITLE,
                CLASSIC_CLOSE_TOGETHER_SUBTITLE,
                settings.classicCloseTogether,
                Modifier.padding(top = 8.dp).testTag("toggle_classic_close_together"),
            ) { on -> container.scope.launch { container.settingsStore.saveClassicCloseTogether(on) } }
            SettingsToggle(
                SHOW_READY_ON_PLAYER_TITLE,
                SHOW_READY_ON_PLAYER_NOTE,
                settings.playback.showReadyOnPlayer,
                Modifier.padding(top = 8.dp).testTag("toggle_ready_on_player"),
            ) { on ->
                container.scope.launch {
                    container.settingsStore.savePlayback(container.settings.value.playback.copy(showReadyOnPlayer = on))
                }
            }
            SettingsToggle(
                SHOW_VOICE_ON_PLAYER_TITLE,
                SHOW_VOICE_ON_PLAYER_NOTE,
                settings.playback.showVoiceOnPlayer,
                Modifier.padding(top = 8.dp).testTag("toggle_voice_on_player"),
            ) { on ->
                container.scope.launch {
                    container.settingsStore.savePlayback(container.settings.value.playback.copy(showVoiceOnPlayer = on))
                }
            }
        }
    }
}

/** The theme: each with a little picture of its colours, the chosen one marked. */
@Composable
private fun ThemeChoices(container: AppContainer) {
    val settings by container.settings.collectAsStateWithLifecycle()
    val chosen = AppTheme.of(settings.theme)
    val systemDark = isSystemInDarkTheme()
    AppTheme.choices(desktop = container.deviceKind == DeviceKind.DESKTOP).forEach { theme ->
        Row(
            Modifier.fillMaxWidth().selectable(theme == chosen, role = Role.RadioButton) {
                container.scope.launch { container.settingsStore.saveTheme(theme.key) }
            }.padding(horizontal = 16.dp, vertical = 10.dp).testTag("theme_${theme.key}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ThemeSwatch(theme.palette(systemDark))
            Column(Modifier.weight(1f)) {
                Text(theme.label, style = MaterialTheme.typography.bodyLarge)
                Text(theme.description, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
            }
            // Snow's accent is its background: the mark would be invisible there.
            val mark = if (AppColors.Accent == AppColors.Background) AppColors.Text else AppColors.Accent
            RadioButton(theme == chosen, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = mark))
        }
    }
    Text(THEME_NOTE, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

/** The desktop's window layouts, picked in Settings > Appearance. */
enum class WindowLayout(val label: String, val classic: Boolean, val playlistColumn: Boolean) {
    ONE_WINDOW("One window (default)", classic = false, playlistColumn = true),
    SYNCPLAY("Syncplay style", classic = true, playlistColumn = false),
    PLAYLIST_COLUMN("Playlist column", classic = true, playlistColumn = true),
    ;

    companion object {
        fun of(classic: Boolean, playlistColumn: Boolean): WindowLayout = when {
            !classic -> ONE_WINDOW
            playlistColumn -> PLAYLIST_COLUMN
            else -> SYNCPLAY
        }
    }
}

internal const val WINDOW_LAYOUT_TITLE = "Window layout"
internal const val WINDOW_LAYOUT_SUBTITLE =
    "One window: the player with the room beside it. Syncplay style: a join screen, then the room in this window " +
        "(the chat on the left; who's playing what and the playlist on the right) and the player in a window of its " +
        "own. Playlist column: the same, with the people above the chat and the playlist down the whole right side. " +
        "Drag the gaps between the room's panels to resize them"
internal const val CLASSIC_CLOSE_TOGETHER_TITLE = "Closing either window quits"
internal const val CLASSIC_CLOSE_TOGETHER_SUBTITLE =
    "Like Syncplay: closing the room window or the player window closes both. Off, closing one only hides it: " +
        "the room window's menus bring back the player, and the player's Room window button brings back the room"
internal const val SHOW_READY_ON_PLAYER_TITLE = "Show Ready on the player"
internal const val SHOW_READY_ON_PLAYER_NOTE =
    "Syncplay style keeps Ready on the room window. Turn this on to also show it on the player"
internal const val SHOW_VOICE_ON_PLAYER_TITLE = "Show Voice on the player"
internal const val SHOW_VOICE_ON_PLAYER_NOTE =
    "Syncplay style keeps Join voice and Leave voice on the room window. Turn this on to also show them on the player"

/** A theme in small: its background, a card, a line of text and its accent. */
@Composable
private fun ThemeSwatch(palette: Palette) {
    Box(Modifier.size(56.dp, 40.dp).clip(RoundedCornerShape(8.dp)).background(palette.background).border(1.dp, AppColors.TextDim.copy(alpha = 0.4f), RoundedCornerShape(8.dp))) {
        Box(Modifier.padding(start = 6.dp, top = 6.dp).size(30.dp, 28.dp).clip(RoundedCornerShape(4.dp)).background(palette.surface)) {
            Box(Modifier.padding(start = 4.dp, top = 6.dp).size(20.dp, 3.dp).background(palette.text))
            Box(Modifier.padding(start = 4.dp, top = 13.dp).size(14.dp, 3.dp).background(palette.textDim))
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(6.dp).size(12.dp).clip(RoundedCornerShape(6.dp)).background(palette.accent))
    }
}

@Composable
private fun PlaybackSettings(container: AppContainer) {
    val settings by container.settings.collectAsStateWithLifecycle()
    // The latest saved prefs, so a field saving while another setting changes doesn't undo it.
    fun savePlayback(change: (PlaybackPrefs) -> PlaybackPrefs) =
        container.scope.launch { container.settingsStore.savePlayback(change(container.settings.value.playback)) }
    val pb = settings.playback
    SettingsToggle(
        "Hardware decoding",
        if (container.deviceKind == DeviceKind.DESKTOP) {
            "Hardware decode with copy-back for the desktop player. Takes effect after restarting the app"
        } else {
            "MediaCodec with software fallback. Takes effect after restarting the app"
        },
        pb.hardwareDecoding,
    ) { on ->
        savePlayback { it.copy(hardwareDecoding = on) }
    }
    if (showWindowsRendererSetting()) WindowsRendererSetting(container)
    if (container.deviceKind != DeviceKind.DESKTOP) {
        SettingsToggle(
            "HDMI audio passthrough",
            "Send AC-3, E-AC-3, DTS, TrueHD and DTS-HD directly to an HDMI receiver; off decodes to PCM. Takes effect after restarting the app",
            pb.hdmiPassthrough,
            Modifier.testTag("toggle_hdmi_passthrough"),
        ) { on -> savePlayback { it.copy(hdmiPassthrough = on) } }
    }
    if (container.deviceKind == DeviceKind.DESKTOP) {
        SettingsToggle(
            "Low-end performance",
            "Smaller video readback and lighter cache for mid/low GPUs (e.g. GTX 1060). Takes effect after restart",
            pb.lowEndPerformance,
            Modifier.testTag("toggle_low_end"),
        ) { on -> savePlayback { it.copy(lowEndPerformance = on) } }
    }
    if (autoPictureInPictureSetting) {
        SettingsToggle(
            autoPictureInPictureTitle,
            autoPictureInPictureSubtitle,
            pb.pictureInPicture,
            Modifier.testTag("toggle_pip"),
        ) { on -> savePlayback { it.copy(pictureInPicture = on) } }
    }
    SettingsToggle(
        "Stay connected when minimized",
        "Keep room sync and playback active in background with playback controls in notifications",
        pb.stayConnectedMinimized,
        Modifier.testTag("toggle_stay_connected"),
    ) { on -> savePlayback { it.copy(stayConnectedMinimized = on) } }
    SettingsToggle(SKIP_ALONE_TITLE, SKIP_ALONE_SUBTITLE, pb.autoSkipAlone, Modifier.testTag("toggle_auto_skip")) { on ->
        savePlayback { it.copy(autoSkipAlone = on) }
    }
    SettingsToggle(SKIP_BUTTON_TITLE, SKIP_BUTTON_SUBTITLE, pb.showSkipButton, Modifier.testTag("toggle_skip_button")) { on ->
        savePlayback { it.copy(showSkipButton = on) }
    }
    SettingsToggle(DETECT_SKIPS_TITLE, DETECT_SKIPS_SUBTITLE, pb.detectSkips, Modifier.testTag("toggle_detect_skips")) { on ->
        savePlayback { it.copy(detectSkips = on) }
    }
    // A computer can't tell a metered network: there, server episodes are always listened to.
    if (pb.detectSkips && container.deviceKind != DeviceKind.DESKTOP) {
        SettingsToggle(
            DETECT_ANY_NETWORK_TITLE, DETECT_ANY_NETWORK_SUBTITLE, pb.detectOnAnyNetwork, Modifier.testTag("toggle_detect_any_network"),
        ) { on -> savePlayback { it.copy(detectOnAnyNetwork = on) } }
    }
    ValueSetting("Seek step", "${pb.seekStepSeconds} s · double-tap the left or right side of the video") {
        val steps = listOf(5, 10, 15, 30)
        savePlayback { it.copy(seekStepSeconds = steps[(steps.indexOf(it.seekStepSeconds) + 1) % steps.size]) }
    }
    SettingTextField(
        pb.audioLanguages, { text -> savePlayback { it.copy(audioLanguages = text) } },
        "Preferred audio languages", "jpn,ja,eng", "Language codes in order, separated by commas. Applies after restarting the app",
        Modifier.testTag("audio_languages"),
    )
    SettingTextField(
        pb.subtitleLanguages, { text -> savePlayback { it.copy(subtitleLanguages = text) } },
        "Preferred subtitle languages", "eng,en", "Applies after restarting the app",
        Modifier.testTag("subtitle_languages"),
    )
    ValueSetting(
        "ASS override",
        when (pb.subtitleOverride) {
            SubtitleStyleOverride.OFF -> "Off"
            SubtitleStyleOverride.POSITION -> "Position"
            SubtitleStyleOverride.STYLE -> "Style"
            SubtitleStyleOverride.BOTH -> "Position and style"
        },
        Modifier.testTag("subtitle_override"),
        subtitle = "In the player's Subtitles menu and here. Off keeps the file's position and style. Position, style, or both use your playback settings on ASS and SSA subtitles.",
    ) {
        val order = SubtitleStyleOverride.entries
        val index = order.indexOf(pb.subtitleOverride).let { if (it < 0) 0 else it }
        savePlayback { it.copy(subtitleOverride = order[(index + 1) % order.size]) }
    }
    SettingsToggle(
        "Online subtitles search",
        "Search OpenSubtitles.com and Subdl from the player's Subtitles menu. Off makes no requests",
        pb.onlineSubtitlesSearch,
        Modifier.testTag("toggle_online_subtitles"),
    ) { on -> savePlayback { it.copy(onlineSubtitlesSearch = on) } }
    if (pb.onlineSubtitlesSearch) {
        SettingsDropdownPicker(
            title = "Online subtitles language",
            subtitle = "Default language used when searching online subtitles",
            selected = pb.onlineSubtitlesLanguage.ifBlank { SubtitleLanguages.DEFAULT },
            options = SubtitleLanguages.COMMON,
            testTag = "online_subtitles_language",
        ) { code -> savePlayback { it.copy(onlineSubtitlesLanguage = code) } }
        OpenSubtitlesAccountRow(container)
    }
    // The desktop player keeps no debug log; the toggle is for Android phones and tablets.
    if (container.deviceKind != DeviceKind.DESKTOP) {
        SettingsToggle(DEBUG_MODE_TITLE, DEBUG_MODE_NOTE, pb.debugMode, Modifier.testTag("toggle_debug_mode")) { on ->
            savePlayback { it.copy(debugMode = on) }
        }
        if (pb.debugMode) {
            var saved by remember { mutableStateOf<String?>(null) }
            ValueSetting(DEBUG_SAVE_TITLE, saved ?: DEBUG_SAVE_NOTE, Modifier.testTag("save_debug_report")) {
                container.scope.launch { saved = container.saveDebugReport() }
            }
        }
    }
}

@Composable
private fun OpenSubtitlesAccountRow(container: AppContainer) {
    val subs = container.onlineSubtitles ?: return
    val settings by container.settings.collectAsStateWithLifecycle()
    val account = settings.openSubtitlesAccount
    var showLogin by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    if (account != null) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("OpenSubtitles account", style = MaterialTheme.typography.bodyLarge)
                Text("Signed in as ${account.username} · higher daily download limit", color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
            }
            androidx.compose.material3.TextButton(
                onClick = { container.scope.launch { subs.signOutOpenSubtitles() } },
                modifier = Modifier.testTag("opensubtitles_sign_out"),
            ) { Text("Sign out") }
        }
    } else {
        ValueSetting(
            "OpenSubtitles account (optional)",
            "Sign in for a higher daily download quota",
            Modifier.testTag("opensubtitles_sign_in"),
        ) { showLogin = true; error = null }
    }

    if (showLogin) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!busy) showLogin = false },
            title = { Text("Sign in to OpenSubtitles") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Only your session token is kept on this device; your password is never saved.", color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(username, { username = it }, label = { Text("Username") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        password,
                        { password = it },
                        label = { Text("Password") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    error?.let { Text(it, color = AppColors.Error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                androidx.compose.material3.Button(
                    enabled = !busy && username.isNotBlank() && password.isNotBlank(),
                    onClick = {
                        busy = true
                        error = null
                        container.scope.launch {
                            runCatching { subs.signInOpenSubtitles(username.trim(), password) }
                                .onSuccess {
                                    busy = false
                                    password = ""
                                    showLogin = false
                                }
                                .onFailure {
                                    busy = false
                                    error = it.message ?: "Sign-in failed"
                                }
                        }
                    },
                ) { Text(if (busy) "Signing in…" else "Sign in") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(enabled = !busy, onClick = { showLogin = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun AboutSettings(container: AppContainer, nav: Navigator) {
    val uriHandler = LocalUriHandler.current
    Text("YarmiplayTV ${container.appVersion}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    Text(
        "Syncplay protocol 1.7 · mpv (libmpv) · free and open source",
        color = AppColors.TextDim,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
    Spacer(Modifier.size(8.dp))
    MenuCard("What's new", "This version's changes", Modifier.testTag("about_whats_new")) { nav.push(Screen.WhatsNew) }
    aboutLinks(container).forEach { link ->
        MenuCard(link.title, link.subtitle, Modifier.testTag(link.tag), external = true) { uriHandler.openUri(link.url) }
    }
    MenuCard("Open-source licenses", "mpv, FFmpeg and the other parts this app is built on") { nav.push(Screen.Licenses) }
    MenuCard("Exit YarmiplayTV", "Close the app and stop background playback", Modifier.testTag("about_exit_app")) { container.exitApp() }
    Text(
        ANIME_LISTS_DISCLAIMER,
        color = AppColors.TextDim,
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/**
 * A settings text box. It keeps what's typed and saves it once typing stops, so the caret stays after the
 * letter just typed (see [rememberSavedText]).
 */
@Composable
private fun SettingTextField(
    value: String,
    onSave: (String) -> Unit,
    label: String,
    placeholder: String,
    supporting: String?,
    modifier: Modifier = Modifier,
) {
    var text by rememberSavedText(value, onSave)
    OutlinedTextField(
        text, { text = it },
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        supportingText = supporting?.let { { Text(it) } },
        singleLine = true,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
private fun ValueSetting(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Column(modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (subtitle != null) Text(subtitle, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
        Text(value, color = AppColors.Accent, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * A folder the app saves into, picked with the system's folder picker; [folder] empty means [unset] (asking each
 * time, or a default folder), which the [clear] button goes back to. [tag] names the row and the button in tests.
 */
@Composable
private fun FolderSetting(
    container: AppContainer,
    title: String,
    folder: String,
    unset: String,
    clear: String,
    tag: String,
    save: (String) -> Unit,
) {
    val pick = rememberDirectoryPicker(title, save)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = pick).padding(start = 16.dp, end = 4.dp).testTag("settings_$tag"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                if (folder.isEmpty()) unset else container.local.folderOf(folder).name,
                color = AppColors.Accent,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (folder.isNotEmpty()) {
            IconButton({ save("") }, Modifier.testTag("clear_$tag")) {
                Icon(Icons.Filled.Close, clear, tint = AppColors.TextDim)
            }
        }
    }
}

@Composable
internal fun SettingsToggle(title: String, subtitle: String?, checked: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    Row(
        modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked, onChange)
    }
}
