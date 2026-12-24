package com.yarmiplaytv.ui.settings

import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.BuildConfig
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
import com.yarmiplaytv.ui.components.ActionButton
import com.yarmiplaytv.ui.components.QrLinkDialog
import com.yarmiplaytv.ui.components.SectionTitle
import com.yarmiplaytv.ui.components.ToggleRow
import com.yarmiplaytv.ui.components.TvTextField
import com.yarmiplaytv.ui.components.ValueRow
import com.yarmiplaytv.ui.mobile.rememberDirectoryPicker
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.shared.AboutLink
import com.yarmiplaytv.ui.shared.CHANGELOG_URL
import com.yarmiplaytv.ui.shared.CHAT_ON_VIDEO_NOTE
import com.yarmiplaytv.ui.shared.DETECT_ANY_NETWORK_SUBTITLE
import com.yarmiplaytv.ui.shared.DETECT_ANY_NETWORK_TITLE
import com.yarmiplaytv.ui.shared.DETECT_SKIPS_SUBTITLE
import com.yarmiplaytv.ui.shared.DETECT_SKIPS_TITLE
import com.yarmiplaytv.ui.shared.ANIME_LISTS_DISCLAIMER
import com.yarmiplaytv.ui.shared.MAL_ATTRIBUTION
import com.yarmiplaytv.ui.shared.SKIP_ALONE_SUBTITLE
import com.yarmiplaytv.ui.shared.SKIP_ALONE_TITLE
import com.yarmiplaytv.ui.shared.SKIP_BUTTON_SUBTITLE
import com.yarmiplaytv.ui.shared.SKIP_BUTTON_TITLE
import com.yarmiplaytv.ui.shared.SYNCPLAY_PLAIN_TEXT_NOTE
import com.yarmiplaytv.ui.shared.SYNCPLAY_PLAIN_TEXT_SETTING
import com.yarmiplaytv.ui.shared.UpdateCheckModel
import com.yarmiplaytv.ui.player.ADVANCED_MODE_NOTE
import com.yarmiplaytv.ui.player.ADVANCED_MODE_TITLE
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
import com.yarmiplaytv.ui.shared.readyButtonLabel
import com.yarmiplaytv.ui.shared.rememberSavedText
import com.yarmiplaytv.ui.shared.serverLabel
import com.yarmiplaytv.ui.shared.shortUrl
import com.yarmiplaytv.ui.shared.updateSourceLine
import com.yarmiplaytv.ui.mobile.UpdateProgressBar
import com.yarmiplaytv.ui.shared.updateStateLine
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.AppTheme
import com.yarmiplaytv.ui.theme.THEME_NOTE
import com.yarmiplaytv.ui.theme.COMPACT_PLAYLIST_NOTE
import com.yarmiplaytv.ui.theme.COMPACT_PLAYLIST_TITLE
import com.yarmiplaytv.ui.theme.ICON_LABELS_NOTE
import com.yarmiplaytv.ui.theme.ICON_LABELS_TITLE
import com.yarmiplaytv.ui.theme.DEBUG_MODE_NOTE
import com.yarmiplaytv.ui.theme.DEBUG_MODE_TITLE
import com.yarmiplaytv.ui.theme.DEBUG_SAVE_NOTE
import com.yarmiplaytv.ui.theme.DEBUG_SAVE_TITLE
import com.yarmiplaytv.ui.theme.PLAYBACK_DETAILS_NOTE
import com.yarmiplaytv.ui.theme.PLAYBACK_DETAILS_TITLE
import com.yarmiplaytv.update.UpdateCheck
import com.yarmiplaytv.update.UpdateState
import com.yarmiplaytv.update.openStoreApp
import com.yarmiplaytv.voice.DiscordSdkAudio
import com.yarmiplaytv.voice.VoiceAudioDevice
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(container: AppContainer, nav: Navigator) {
    val settings by container.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    fun saveSync(sync: SyncSettings = settings.sync, autoReady: Boolean = settings.autoReadyOnLoad) =
        container.scope.launch { container.settingsStore.saveSync(sync, autoReady) }
    fun savePlayback(p: PlaybackPrefs) = container.scope.launch { container.settingsStore.savePlayback(p) }
    val servers by container.servers.collectAsStateWithLifecycle()
    fun saveServerPrefs(preferred: String = settings.preferredServer, report: Boolean = settings.reportPlayback) =
        container.scope.launch { container.settingsStore.saveServerPrefs(preferred, report) }

    val s = settings.sync
    val pb = settings.playback
    val categories = remember(container) {
        TvSettingsCategory.entries.filter {
            it != TvSettingsCategory.ANIME || container.mal.client.configured || container.anilist.client.configured
        }
    }
    var selected by rememberSaveable { mutableStateOf(TvSettingsCategory.MEDIA) }
    var themesOpen by rememberSaveable { mutableStateOf(false) }
    var qr by remember { mutableStateOf<AboutLink?>(null) }
    val pipSupported = LocalContext.current.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    BackHandler(enabled = themesOpen) { themesOpen = false }
    // The categories on the left, the chosen one's settings beside them, as on wide phone and desktop windows.
    Row(Modifier.fillMaxSize().padding(horizontal = 64.dp, vertical = 40.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        Column(Modifier.width(240.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Settings", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(bottom = 8.dp))
            categories.forEachIndexed { i, c ->
                ActionButton(
                    c.title,
                    { selected = c; themesOpen = false },
                    // Moving through the list shows each category's settings; Right goes into them.
                    Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) { selected = c; if (c != TvSettingsCategory.APPEARANCE) themesOpen = false } }
                        .then(if (i == 0) Modifier.focusRequester(firstFocus) else Modifier)
                        .testTag("settings_category_${c.name.lowercase()}"),
                    icon = c.icon,
                    primary = c == selected,
                )
            }
        }
        key(selected, themesOpen) {
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).testTag("settings"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(if (selected == TvSettingsCategory.APPEARANCE && themesOpen) THEMES_TITLE else selected.title, style = MaterialTheme.typography.headlineSmall)
                when (selected) {
                    TvSettingsCategory.SYNCING -> {
                ValueRow(
                    "When I unpause",
                    when (s.unpauseMode) {
                        UnpauseMode.IF_OTHERS_READY -> "Play if everyone is ready"
                        UnpauseMode.IF_ALREADY_READY -> "Set ready first"
                        UnpauseMode.ALWAYS -> "Always play"
                    },
                    { saveSync(s.copy(unpauseMode = UnpauseMode.entries[(s.unpauseMode.ordinal + 1) % UnpauseMode.entries.size])) },
                    subtitle = "Same options as the desktop Syncplay client",
                )
                ToggleRow("Rewind when I'm ahead", s.rewindOnDesync, { saveSync(s.copy(rewindOnDesync = !s.rewindOnDesync)) }, subtitle = "Seek back when more than ${s.rewindThreshold.toInt()} s ahead of the room")
                ToggleRow("Slow down to catch up", s.slowOnDesync, { saveSync(s.copy(slowOnDesync = !s.slowOnDesync)) }, subtitle = "Play at 0.95× when slightly ahead")
                ToggleRow("Ready when joining a room", s.readyAtStart, { saveSync(s.copy(readyAtStart = !s.readyAtStart)) })
                ToggleRow("Ready after loading a playlist item", settings.autoReadyOnLoad, { saveSync(autoReady = !settings.autoReadyOnLoad) }, subtitle = "Mark yourself ready once the room's file is loaded")
                ToggleRow(
                    "Remember room playlists",
                    settings.autosavePlaylists,
                    { container.scope.launch { container.settingsStore.saveAutosavePlaylists(!settings.autosavePlaylists) } },
                    subtitle = "Put a room's playlist back when you rejoin and it's empty",
                )
                ToggleRow(
                    INSTANT_ADD_TITLE,
                    settings.instantAddToPlaylist,
                    { container.scope.launch { container.settingsStore.saveInstantAddToPlaylist(!settings.instantAddToPlaylist) } },
                    Modifier.testTag("toggle_instant_add"),
                    INSTANT_ADD_NOTE,
                )
                ToggleRow(
                    INSTANT_PLAY_TITLE,
                    settings.instantPlayAfterAdd,
                    { container.scope.launch { container.settingsStore.saveInstantPlayAfterAdd(!settings.instantPlayAfterAdd) } },
                    Modifier.testTag("toggle_instant_play"),
                    INSTANT_PLAY_NOTE,
                )
                ToggleRow(
                    "Show room chat",
                    settings.showRoomChat,
                    { container.scope.launch { container.settingsStore.saveShowRoomChat(!settings.showRoomChat) } },
                    subtitle = "Off hides everyone's chat messages in rooms, whatever name they use",
                )
                if (settings.showRoomChat) {
                    ToggleRow(
                        "Chat on the video",
                        settings.chatOnVideo,
                        { container.scope.launch { container.settingsStore.saveChatOnVideo(!settings.chatOnVideo) } },
                        subtitle = CHAT_ON_VIDEO_NOTE,
                    )
                }
                ToggleRow(
                    SYNCPLAY_PLAIN_TEXT_SETTING,
                    settings.syncplayPlainText,
                    { container.scope.launch { container.settingsStore.saveSyncplayPlainText(!settings.syncplayPlainText) } },
                    subtitle = SYNCPLAY_PLAIN_TEXT_NOTE,
                )
                if (container.supportsDeviceAccess) {
                    var deviceName by rememberSavedText(settings.deviceName) { name -> container.scope.launch { container.settingsStore.saveDeviceName(name) } }
                    TvTextField(
                        deviceName,
                        { deviceName = it },
                        "Device name (shown to YarmiplayServerTV hosts when asking for access)",
                        placeholder = DevicePlatform.deviceName,
                    )
                }
                    }
                    TvSettingsCategory.VOICE -> {
                ToggleRow(
                    "Enable voice",
                    settings.voiceChat,
                    { container.scope.launch { container.settingsStore.saveVoiceChat(!settings.voiceChat) } },
                    subtitle = "Talk in rooms on a YarmiplayServerTV server that has voice on; off fully disables voice (no join, mic, sounds, or voice UI)",
                    modifier = Modifier.testTag("toggle_voice_chat"),
                )
                if (settings.voiceChat) {
                    val voiceUi by container.voice.ui.collectAsStateWithLifecycle()
                    val bitratePresets = listOf(32_000, 64_000, 96_000, 128_000)
                    ToggleRow(
                        "Auto-join voice",
                        settings.voiceAutoJoin,
                        { container.scope.launch { container.settingsStore.saveVoiceAutoJoin(!settings.voiceAutoJoin) } },
                        subtitle = "Join voice automatically when you enter a room that has it; off shows Join voice until you tap it",
                        modifier = Modifier.testTag("toggle_voice_auto_join"),
                    )
                    ToggleRow(
                        "Wait for others",
                        settings.voiceWaitToJoinEmptyRoom,
                        { container.scope.launch { container.settingsStore.saveVoiceWaitToJoinEmptyRoom(!settings.voiceWaitToJoinEmptyRoom) } },
                        subtitle = "In an empty room, wait until someone else joins before connecting to voice",
                        modifier = Modifier.testTag("toggle_voice_wait_to_join_empty_room"),
                    )
                    val noiseSubtitle = if (settings.voiceNoiseMode == VoiceNoiseMode.AI && voiceUi.aiFallbackNotice != null) {
                        voiceUi.aiFallbackNotice!!
                    } else {
                        "One noise filter on the mic (replaces standard with AI when selected). Echo cancellation and gain control run once each"
                    }
                    TvDropdownRow(
                        title = "Noise suppression",
                        selected = settings.voiceNoiseMode,
                        options = listOf(
                            VoiceNoiseMode.OFF to "Off",
                            VoiceNoiseMode.STANDARD to "Standard",
                            VoiceNoiseMode.AI to "AI (DeepFilterNet)",
                        ),
                        modifier = Modifier.testTag("voice_noise_mode"),
                        subtitle = noiseSubtitle,
                    ) { mode -> container.scope.launch { container.settingsStore.saveVoiceNoiseMode(mode) } }
                    ToggleRow(
                        "Echo cancellation",
                        settings.voiceEchoCancellation,
                        { container.scope.launch { container.settingsStore.saveVoiceEchoCancellation(!settings.voiceEchoCancellation) } },
                        subtitle = "Prevent TV speaker playback from echoing into your mic",
                        modifier = Modifier.testTag("toggle_voice_echo_cancellation"),
                    )
                    ToggleRow(
                        "Automatic gain control",
                        settings.voiceAgc,
                        { container.scope.launch { container.settingsStore.saveVoiceAgc(!settings.voiceAgc) } },
                        subtitle = "Normalize microphone loudness automatically",
                        modifier = Modifier.testTag("toggle_voice_agc"),
                    )
                    TvDropdownRow(
                        title = "Voice bitrate",
                        selected = settings.voiceBitrate,
                        options = listOf(
                            32_000 to "32 kbps",
                            64_000 to "64 kbps",
                            96_000 to "96 kbps",
                            128_000 to "128 kbps (Default)",
                        ),
                        modifier = Modifier.testTag("voice_bitrate"),
                        subtitle = "Lobby Opus target bitrate (32–128 kbps); negotiates with the server relay cap",
                    ) { bps -> container.scope.launch { container.settingsStore.saveVoiceBitrate(bps) } }
                    ToggleRow(
                        "Stereo voice",
                        settings.voiceStereo,
                        { container.scope.launch { container.settingsStore.saveVoiceStereo(!settings.voiceStereo) } },
                        subtitle = "Encode and play lobby voice in 48 kHz stereo (falls back to mono on legacy relays)",
                        modifier = Modifier.testTag("toggle_voice_stereo"),
                    )
                    ToggleRow(
                        "Auto-mute when playing",
                        settings.voiceAutoMuteWhenPlaying,
                        { container.scope.launch { container.settingsStore.saveVoiceAutoMuteWhenPlaying(!settings.voiceAutoMuteWhenPlaying) } },
                        subtitle = "Mute your mic when playback starts or resumes",
                        modifier = Modifier.testTag("toggle_voice_auto_mute_playing"),
                    )
                    ToggleRow(
                        "Auto-unmute when paused",
                        settings.voiceAutoUnmuteWhenPaused,
                        { container.scope.launch { container.settingsStore.saveVoiceAutoUnmuteWhenPaused(!settings.voiceAutoUnmuteWhenPaused) } },
                        subtitle = "Unmute when playback pauses, only if auto-mute muted you — never overrides a mute you set yourself",
                        modifier = Modifier.testTag("toggle_voice_auto_unmute_paused"),
                    )
                    TvVoiceDeviceRows(container)
                    TvVoiceGainRow(
                        "Microphone volume",
                        settings.voiceInputGain,
                        max = 2f,
                        Modifier.testTag("voice_input_gain"),
                    ) { container.scope.launch { container.settingsStore.saveVoiceInputGain(it) } }
                    TvVoiceGainRow(
                        "Voice playback volume",
                        settings.voiceOutputGain,
                        max = 2f,
                        Modifier.testTag("voice_output_gain"),
                    ) { container.scope.launch { container.settingsStore.saveVoiceOutputGain(it) } }
                    val micTest by container.voice.micTestActive.collectAsStateWithLifecycle()
                    val micLevel by container.voice.micTestLevel.collectAsStateWithLifecycle()
                    DisposableEffect(Unit) {
                        onDispose { container.voice.stopMicTest() }
                    }
                    ValueRow(
                        "Mic test",
                        if (micTest) "Stop ${"%.0f".format(micLevel * 100)}%" else "Start",
                        { container.voice.toggleMicTest() },
                        subtitle = "Hear yourself through the voice pipeline. Nothing is sent to the room",
                        modifier = Modifier.testTag("voice_mic_test"),
                    )
                    ToggleRow(
                        "Join and leave sounds",
                        settings.voiceJoinLeaveSounds,
                        { container.scope.launch { container.settingsStore.saveVoiceJoinLeaveSounds(!settings.voiceJoinLeaveSounds) } },
                        subtitle = "Short sound when someone joins or leaves voice",
                        modifier = Modifier.testTag("toggle_voice_join_leave_sounds"),
                    )
                    if (settings.voiceJoinLeaveSounds) {
                        TvVoiceGainRow(
                            "Join/leave sound volume",
                            settings.voiceJoinLeaveVolume,
                            max = 1f,
                            Modifier.testTag("voice_join_leave_volume"),
                        ) { container.scope.launch { container.settingsStore.saveVoiceJoinLeaveVolume(it) } }
                    }
                }
                    }
                    TvSettingsCategory.MEDIA -> {
                ValueRow(
                    "Media servers",
                    servers.joinToString { it.displayName }.ifEmpty { "None" },
                    { nav.push(Screen.Servers) },
                    subtitle = "Add Jellyfin and Plex servers, or sign out of one",
                )
                preferredOf(servers, settings.preferredServer)?.takeIf { servers.size > 1 }?.let { preferred ->
                    ValueRow(
                        "Preferred server",
                        serverLabel(preferred),
                        { saveServerPrefs(preferred = nextPreferred(servers, preferred.key)) },
                        subtitle = "Streams a room's file when several servers have it",
                    )
                }
                ToggleRow(
                    "Report progress to your media servers",
                    settings.reportPlayback,
                    { saveServerPrefs(report = !settings.reportPlayback) },
                    subtitle = "Send watched state and how far you got to the servers that have the file",
                )
                ToggleRow(
                    "Add media servers shared by Syncplay hosts",
                    settings.addSharedServers,
                    { container.scope.launch { container.settingsStore.saveAddSharedServers(!settings.addSharedServers) } },
                    subtitle = "When a YarmiplayServerTV host shares their Jellyfin, sign in to it automatically",
                )
                ToggleRow(
                    "Share my files with the room",
                    settings.shareFiles,
                    { container.scope.launch { container.settingsStore.saveShareFiles(!settings.shareFiles) } },
                    subtitle = "On YarmiplayServerTV servers, viewers without the playlist's file can stream it from your media folders",
                )
                ToggleRow(
                    "Pre-download playlist on Wi-Fi / Ethernet",
                    settings.preDownloadPlaylistWifi,
                    { container.scope.launch { container.settingsStore.savePreDownloadPlaylist(wifi = !settings.preDownloadPlaylistWifi, mobile = settings.preDownloadPlaylistMobile) } },
                    Modifier.testTag("toggle_predownload_wifi"),
                    subtitle = "Quietly download upcoming room playlist items in the background; always pauses for the video you're watching",
                )
                ToggleRow(
                    "Pre-download playlist on mobile data",
                    settings.preDownloadPlaylistMobile,
                    { container.scope.launch { container.settingsStore.savePreDownloadPlaylist(wifi = settings.preDownloadPlaylistWifi, mobile = !settings.preDownloadPlaylistMobile) } },
                    Modifier.testTag("toggle_predownload_mobile"),
                    subtitle = "Allow background pre-downloading over metered connections",
                )
                if (settings.preDownloadPlaylistWifi || settings.preDownloadPlaylistMobile) {
                    TvDropdownRow(
                        title = "Pre-download cache limit",
                        selected = settings.preDownloadCacheGb,
                        options = listOf(2 to "2 GB", 4 to "4 GB (Default)", 8 to "8 GB", 16 to "16 GB"),
                        modifier = Modifier.testTag("predownload_cache_limit"),
                        subtitle = "Temporary space used for upcoming playlist files (capped at half of free storage)",
                    ) { gb -> container.scope.launch { container.settingsStore.savePreDownloadCacheGb(gb) } }
                    container.preloader?.let { pre ->
                        val st by pre.state.collectAsStateWithLifecycle()
                        val mb = st.cachedBytes / (1024L * 1024L)
                        ValueRow(
                            "Pre-download cache",
                            if (st.cachedBytes > 0L) "$mb MB · Clear" else "Empty",
                            { if (st.cachedBytes > 0L) pre.clearCache() },
                            subtitle = st.activeFile?.let { "Downloading $it" } ?: if (st.pausedForPlayback) "Paused while watching" else "${st.cachedCount} ready",
                        )
                    }
                }
                val pickDownloadFolder = rememberDirectoryPicker("Save relayed files to") { uri ->
                    container.scope.launch { container.settingsStore.saveDownloadDirectory(uri) }
                }
                ValueRow(
                    "Save relayed files to",
                    if (settings.downloadDirectory.isEmpty()) "Ask each time" else container.local.folderOf(settings.downloadDirectory).name,
                    {
                        if (settings.downloadDirectory.isEmpty()) pickDownloadFolder()
                        else container.scope.launch { container.settingsStore.saveDownloadDirectory("") }
                    },
                    subtitle = if (settings.downloadDirectory.isEmpty()) "Pick a folder for the player's save button" else "Select to ask each time again",
                )
                container.screenshots?.let { screenshots ->
                    val pickScreenshotFolder = rememberDirectoryPicker("Save screenshots to") { uri ->
                        container.scope.launch { container.settingsStore.saveScreenshotDirectory(uri) }
                    }
                    val folder = settings.screenshotDirectory
                    ValueRow(
                        "Save screenshots to",
                        if (folder.isEmpty()) screenshots.defaultFolder else container.local.folderOf(folder).name,
                        {
                            if (folder.isEmpty()) pickScreenshotFolder()
                            else container.scope.launch { container.settingsStore.saveScreenshotDirectory("") }
                        },
                        subtitle = if (folder.isEmpty()) "Pick another folder for the player's screenshot button" else "Select to use ${screenshots.defaultFolder} again",
                    )
                    val jpeg = settings.screenshotFormat == "jpg"
                    ValueRow(
                        "Screenshot format",
                        if (jpeg) "JPEG" else "PNG",
                        { container.scope.launch { container.settingsStore.saveScreenshotFormat(if (jpeg) "png" else "jpg") } },
                        Modifier.testTag("screenshot_format"),
                        subtitle = if (jpeg) "Smaller files, slightly softer. Select for PNG" else "Lossless, the picture exactly. Select for JPEG",
                    )
                }
                    }
                    // MyAnimeList and AniList on one page, each that this build can sign in to.
                    TvSettingsCategory.ANIME -> {
                if (container.mal.client.configured) {
                    val account = settings.mal
                    if (account == null) {
                        ValueRow("MyAnimeList account", "Sign in", { nav.push(Screen.MalLogin) }, subtitle = "Update your list as you watch")
                    } else {
                        ValueRow("MyAnimeList", account.userName, { nav.push(Screen.Mal) }, subtitle = "Your list, list updates, matched shows and signing out")
                    }
                    Text(MAL_ATTRIBUTION, color = AppColors.TextDim, style = MaterialTheme.typography.labelSmall)
                }
                if (container.anilist.client.configured) {
                    val account = settings.anilist
                    if (account == null) {
                        ValueRow("AniList account", "Sign in", { nav.push(Screen.AniListLogin) }, subtitle = "Update your AniList as you watch")
                    } else {
                        ValueRow("AniList", account.userName, { nav.push(Screen.AniList) }, subtitle = "Your list, list updates, matched shows and signing out")
                    }
                    Text("Connects directly to AniList (graphql.anilist.co).", color = AppColors.TextDim, style = MaterialTheme.typography.labelSmall)
                }
                Text(ANIME_LISTS_DISCLAIMER, color = AppColors.TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                    TvSettingsCategory.PLAYBACK -> {
                ToggleRow("Hardware decoding", pb.hardwareDecoding, { savePlayback(pb.copy(hardwareDecoding = !pb.hardwareDecoding)) }, subtitle = "MediaCodec with software fallback. Takes effect after restarting the app")
                ToggleRow(
                    "HDMI audio passthrough",
                    pb.hdmiPassthrough,
                    { savePlayback(pb.copy(hdmiPassthrough = !pb.hdmiPassthrough)) },
                    Modifier.testTag("toggle_hdmi_passthrough"),
                    subtitle = "Send AC-3, E-AC-3, DTS, TrueHD and DTS-HD directly to an HDMI receiver; off decodes to PCM. Takes effect after restarting the app",
                )
                ToggleRow(
                    "Picture-in-picture when leaving the app",
                    pb.pictureInPicture,
                    { savePlayback(pb.copy(pictureInPicture = !pb.pictureInPicture)) },
                    subtitle = "A playing video keeps going, in sync, in a small window over other apps",
                )
                ToggleRow(
                    "Stay connected when in background",
                    pb.stayConnectedMinimized,
                    { savePlayback(pb.copy(stayConnectedMinimized = !pb.stayConnectedMinimized)) },
                    subtitle = "Keep room sync and playback active in background with playback controls",
                )
                ToggleRow(SKIP_ALONE_TITLE, pb.autoSkipAlone, { savePlayback(pb.copy(autoSkipAlone = !pb.autoSkipAlone)) }, subtitle = SKIP_ALONE_SUBTITLE)
                ToggleRow(SKIP_BUTTON_TITLE, pb.showSkipButton, { savePlayback(pb.copy(showSkipButton = !pb.showSkipButton)) }, subtitle = SKIP_BUTTON_SUBTITLE)
                ToggleRow(DETECT_SKIPS_TITLE, pb.detectSkips, { savePlayback(pb.copy(detectSkips = !pb.detectSkips)) }, subtitle = DETECT_SKIPS_SUBTITLE)
                if (pb.detectSkips) {
                    ToggleRow(
                        DETECT_ANY_NETWORK_TITLE,
                        pb.detectOnAnyNetwork,
                        { savePlayback(pb.copy(detectOnAnyNetwork = !pb.detectOnAnyNetwork)) },
                        subtitle = DETECT_ANY_NETWORK_SUBTITLE,
                    )
                }
                ValueRow("Seek step", "${pb.seekStepSeconds} s", {
                    val steps = listOf(5, 10, 15, 30)
                    savePlayback(pb.copy(seekStepSeconds = steps[(steps.indexOf(pb.seekStepSeconds) + 1) % steps.size]))
                }, subtitle = "D-pad left/right while the controls are hidden")
                ControlsHideSetting(pb, ::savePlayback)
                var audio by rememberSavedText(pb.audioLanguages) { text ->
                    container.scope.launch { container.settingsStore.savePlayback(container.settings.value.playback.copy(audioLanguages = text)) }
                }
                TvTextField(audio, { audio = it }, "Preferred audio languages (restart to apply)", placeholder = "jpn,ja,eng")
                var subtitles by rememberSavedText(pb.subtitleLanguages) { text ->
                    container.scope.launch { container.settingsStore.savePlayback(container.settings.value.playback.copy(subtitleLanguages = text)) }
                }
                TvTextField(subtitles, { subtitles = it }, "Preferred subtitle languages (restart to apply)", placeholder = "eng,en")
                ValueRow(
                    "ASS override",
                    when (pb.subtitleOverride) {
                        SubtitleStyleOverride.OFF -> "Off"
                        SubtitleStyleOverride.POSITION -> "Position"
                        SubtitleStyleOverride.STYLE -> "Style"
                        SubtitleStyleOverride.BOTH -> "Position and style"
                    },
                    {
                        val order = SubtitleStyleOverride.entries
                        val index = order.indexOf(pb.subtitleOverride).let { if (it < 0) 0 else it }
                        savePlayback(pb.copy(subtitleOverride = order[(index + 1) % order.size]))
                    },
                    Modifier.testTag("subtitle_override"),
                    subtitle = "In the player's Subtitles menu too. Off keeps the file's position and style.",
                )
                ToggleRow(
                    "Online subtitles search",
                    pb.onlineSubtitlesSearch,
                    { savePlayback(pb.copy(onlineSubtitlesSearch = !pb.onlineSubtitlesSearch)) },
                    Modifier.testTag("toggle_online_subtitles"),
                    subtitle = "Search OpenSubtitles.com and Subdl from the player's Subtitles menu. Off makes no requests",
                )
                if (pb.onlineSubtitlesSearch) {
                    TvDropdownRow(
                        title = "Online subtitles language",
                        selected = pb.onlineSubtitlesLanguage.ifBlank { SubtitleLanguages.DEFAULT },
                        options = SubtitleLanguages.COMMON,
                        modifier = Modifier.testTag("online_subtitles_language"),
                        subtitle = "Default language used when searching online subtitles",
                    ) { code -> savePlayback(pb.copy(onlineSubtitlesLanguage = code)) }
                }
                ToggleRow(DEBUG_MODE_TITLE, pb.debugMode, { savePlayback(pb.copy(debugMode = !pb.debugMode)) }, Modifier.testTag("toggle_debug_mode"), subtitle = DEBUG_MODE_NOTE)
                if (pb.debugMode) {
                    var saved by remember { mutableStateOf<String?>(null) }
                    ValueRow(
                        DEBUG_SAVE_TITLE,
                        "Save",
                        { container.scope.launch { saved = container.saveDebugReport() } },
                        Modifier.testTag("save_debug_report"),
                        subtitle = saved ?: DEBUG_SAVE_NOTE,
                    )
                }
                    }
                    TvSettingsCategory.APPEARANCE -> {
                        val chosen = AppTheme.of(settings.theme)
                        if (themesOpen) {
                            ValueRow("Back to Appearance", "Back", { themesOpen = false }, Modifier.testTag("settings_themes_back"), subtitle = "Return to Appearance")
                            AppTheme.choices(desktop = false).forEach { theme ->
                                ValueRow(
                                    theme.label, if (theme == chosen) "Chosen" else "",
                                    { container.scope.launch { container.settingsStore.saveTheme(theme.key) } },
                                    Modifier.testTag("theme_${theme.key}"),
                                    subtitle = theme.description,
                                )
                            }
                            Text(THEME_NOTE, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
                        } else {
                            ValueRow(THEMES_TITLE, chosen.label, { themesOpen = true }, Modifier.testTag("settings_themes"), subtitle = "Colours for the app and the player")
                            ToggleRow(
                                ADVANCED_MODE_TITLE,
                                advancedModeOn(pb, settings.iconLabels, pipApplies = pipSupported),
                                { container.scope.launch { container.settingsStore.saveAdvancedMode(!advancedModeOn(pb, settings.iconLabels, pipApplies = pipSupported)) } },
                                Modifier.testTag("toggle_advanced_mode"),
                                subtitle = ADVANCED_MODE_NOTE,
                            )
                            ToggleRow(SEEK_BUTTONS_TITLE, pb.showSeekButtons, { savePlayback(pb.copy(showSeekButtons = !pb.showSeekButtons)) }, Modifier.testTag("toggle_seek_buttons"), subtitle = SEEK_BUTTONS_NOTE)
                            ToggleRow(PREV_NEXT_TITLE, pb.showPrevNextButtons, { savePlayback(pb.copy(showPrevNextButtons = !pb.showPrevNextButtons)) }, Modifier.testTag("toggle_prev_next"), subtitle = PREV_NEXT_NOTE)
                            ToggleRow(SCREENSHOT_BUTTON_TITLE, pb.showScreenshotButton, { savePlayback(pb.copy(showScreenshotButton = !pb.showScreenshotButton)) }, Modifier.testTag("toggle_screenshot_button"), subtitle = SCREENSHOT_BUTTON_NOTE)
                            ToggleRow(DOWNLOAD_BUTTON_TITLE, pb.showDownloadButton, { savePlayback(pb.copy(showDownloadButton = !pb.showDownloadButton)) }, Modifier.testTag("toggle_download_button"), subtitle = DOWNLOAD_BUTTON_NOTE)
                            if (pipSupported) {
                                ToggleRow(PIP_BUTTON_TITLE, pb.showPipButton, { savePlayback(pb.copy(showPipButton = !pb.showPipButton)) }, Modifier.testTag("toggle_pip_button"), subtitle = PIP_BUTTON_NOTE)
                            }
                            ToggleRow(ICON_LABELS_TITLE, settings.iconLabels, { container.scope.launch { container.settingsStore.saveIconLabels(!settings.iconLabels) } }, Modifier.testTag("toggle_icon_labels"), subtitle = ICON_LABELS_NOTE)
                            ToggleRow(ROOM_STATUS_TITLE, pb.showRoomStatus, { savePlayback(pb.copy(showRoomStatus = !pb.showRoomStatus)) }, Modifier.testTag("toggle_room_status"), subtitle = ROOM_STATUS_NOTE)
                            ToggleRow(LABEL_BACKGROUND_TITLE, pb.labelBackground, { savePlayback(pb.copy(labelBackground = !pb.labelBackground)) }, Modifier.testTag("toggle_label_background"), subtitle = LABEL_BACKGROUND_NOTE)
                            ToggleRow(PLAYBACK_DETAILS_TITLE, pb.showPlaybackStats, { savePlayback(pb.copy(showPlaybackStats = !pb.showPlaybackStats)) }, Modifier.testTag("toggle_playback_stats"), subtitle = PLAYBACK_DETAILS_NOTE)
                            ToggleRow(COMPACT_PLAYLIST_TITLE, settings.compactPlaylist, { container.scope.launch { container.settingsStore.saveCompactPlaylist(!settings.compactPlaylist) } }, Modifier.testTag("toggle_compact_playlist"), subtitle = COMPACT_PLAYLIST_NOTE)
                            PlayerScaleSetting(pb, ::savePlayback)
                        }
                    }
                    TvSettingsCategory.UPDATES -> UpdatesSection(container) { qr = it }
                    TvSettingsCategory.ABOUT -> {
                Text("YarmiplayTV ${BuildConfig.VERSION_NAME} · Syncplay protocol 1.7 · mpv (libmpv)", color = AppColors.TextDim)
                ValueRow("What's new", "Open", { nav.push(Screen.WhatsNew) }, subtitle = "This version's changes")
                aboutLinks(container).forEach { link ->
                    ValueRow(link.title, shortUrl(link.url), { qr = link }, Modifier.testTag(link.tag), subtitle = link.subtitle)
                }
                ValueRow("Open-source licenses", "View", { nav.push(Screen.Licenses) }, subtitle = "mpv, FFmpeg and the other parts this app is built on")
                Text(ANIME_LISTS_DISCLAIMER, color = AppColors.TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
    qr?.let { link -> QrLinkDialog(link.title, link.url) { qr = null } }
}

/** The groups of settings on TV, in the same order as on phones and desktop. */
private enum class TvSettingsCategory(val title: String, val icon: ImageVector) {
    MEDIA("Media", Icons.Filled.VideoLibrary),
    ANIME("Anime lists", Icons.Filled.FactCheck),
    SYNCING("Syncing", Icons.Filled.Sync),
    VOICE("Voice", Icons.Filled.Mic),
    PLAYBACK("Playback", Icons.Filled.PlayCircle),
    APPEARANCE("Appearance", Icons.Filled.Palette),
    UPDATES("Updates", Icons.Filled.SystemUpdate),
    ABOUT("About", Icons.Filled.Info),
}

/** This version, "Check for updates" and installing what it finds; links are shown as QR codes with [showLink]. */
@Composable
private fun UpdatesSection(container: AppContainer, showLink: (AboutLink) -> Unit) {
    val updates = container.updates
    val settings by container.settings.collectAsStateWithLifecycle()
    val state by updates.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val check = remember(updates) { UpdateCheckModel(updates, scope) }
    // Coming back from Android's "install unknown apps" setting changes what's shown.
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    Text("YarmiplayTV ${BuildConfig.VERSION_NAME} · ${updateSourceLine(updates)}", color = AppColors.TextDim)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        ActionButton(if (check.checking) "Checking…" else "Check for updates", check::check, Modifier.testTag("check_updates"), icon = Icons.Filled.SystemUpdate, enabled = !check.checking)
        when (val result = check.result) {
            UpdateCheck.UpToDate -> Text("You're up to date.")
            is UpdateCheck.Failed -> Text(result.message, color = AppColors.Error)
            is UpdateCheck.InStore -> Text(
                when (result.available) {
                    true -> "A new version is available in ${result.store.name}."
                    false -> "You're up to date."
                    null -> "Couldn't check for updates in ${result.store.name}."
                },
            )
            else -> Unit
        }
    }
    val store = updates.store
    if (store != null) {
        val available = (check.result as? UpdateCheck.InStore)?.available
        val context = LocalContext.current
        // The store's app on the TV shows its page; a QR code for a phone only where it can't.
        fun openStore(url: String) {
            if (!openStoreApp(context, url)) showLink(AboutLink(store.name, "", url, ""))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (available == true) {
                ActionButton("Update", { if (!store.update()) store.pageUrl?.let(::openStore) }, primary = true)
            }
            store.pageUrl?.takeIf { it.startsWith("http") || it.startsWith("market") }?.let { url ->
                ActionButton(if (available == true) "Open ${store.name}" else "Check in ${store.name}", { openStore(url) }, Modifier.testTag("open_store"))
            }
        }
    }
    val s = state
    if (s != null) {
        key(lifecycleState) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("YarmiplayTV ${s.update.version} is available", style = MaterialTheme.typography.titleMedium, color = AppColors.Accent)
                Text(updateStateLine(updates, s), color = AppColors.TextDim, modifier = Modifier.testTag("update_state"))
                UpdateProgressBar(s)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    val canInstall = updates.installer != null
                    when {
                        s is UpdateState.Installing -> Unit
                        s is UpdateState.Ready -> ActionButton(readyButtonLabel(updates), updates::restartToInstall, Modifier.testTag("update_install"), primary = true)
                        s is UpdateState.Downloading -> ActionButton("Cancel", { updates.dismiss(remember = false) })
                        canInstall -> ActionButton(if (s is UpdateState.Failed) "Try again" else "Install", { updates.download(thenRestart = true) }, Modifier.testTag("update_install"), primary = true)
                        else -> ActionButton("Download link", { showLink(AboutLink("Download page", "", s.update.pageUrl, "")) })
                    }
                    ActionButton("All patch notes", { showLink(aboutLinks.first { it.url == CHANGELOG_URL }) })
                }
            }
        }
    }
    if (updates.platform != null) {
        ToggleRow(
            "Check for updates when the app starts",
            settings.checkForUpdates,
            { container.scope.launch { container.settingsStore.saveUpdatePrefs(!settings.checkForUpdates, settings.installUpdatesOnLaunch) } },
            subtitle = "Look for a new version on the download page (GitHub)",
        )
    }
}

/** Mic/speaker routes; each click advances to the next available device (including System default). */
@Composable
private fun TvVoiceDeviceRows(container: AppContainer) {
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
    TvVoiceDeviceRow(
        title = "Microphone",
        subtitle = "Input for voice chat; changes apply without leaving the room",
        devices = inputs,
        selectedId = settings.voiceInputDeviceId,
        testTag = "voice_input_device",
        onSelect = { container.voice.setInputDeviceId(it) },
    )
    TvVoiceDeviceRow(
        title = "Speaker",
        subtitle = "Output for voice chat; changes apply without leaving the room",
        devices = outputs,
        selectedId = settings.voiceOutputDeviceId,
        testTag = "voice_output_device",
        onSelect = { container.voice.setOutputDeviceId(it) },
    )
}

@Composable
private fun TvVoiceDeviceRow(
    title: String,
    subtitle: String,
    devices: List<VoiceAudioDevice>,
    selectedId: String,
    testTag: String,
    onSelect: (String) -> Unit,
) {
    val selected = devices.firstOrNull { it.id == selectedId } ?: devices.firstOrNull()
    ValueRow(
        title,
        selected?.label ?: "System default",
        {
            if (devices.isEmpty()) return@ValueRow
            val idx = devices.indexOfFirst { it.id == selectedId }.let { if (it < 0) 0 else it }
            onSelect(devices[(idx + 1) % devices.size].id)
        },
        Modifier.testTag(testTag),
        subtitle = subtitle,
    )
}

@Composable
private fun <T> TvDropdownRow(
    title: String,
    selected: T,
    options: List<Pair<T, String>>,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.first == selected }?.second ?: selected.toString()
    Box(modifier) {
        ValueRow(
            title = title,
            value = selectedLabel,
            onClick = { expanded = true },
            subtitle = subtitle,
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        expanded = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}

/** D-pad friendly gain steps (0–max); OK cycles. */
@Composable
private fun TvVoiceGainRow(
    title: String,
    value: Float,
    max: Float,
    modifier: Modifier = Modifier,
    onChange: (Float) -> Unit,
) {
    val steps = listOf(0f, 0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).filter { it <= max }
    val current = steps.minByOrNull { kotlin.math.abs(it - value) } ?: value
    ValueRow(
        title,
        DiscordSdkAudio.voiceGainPercentLabel(current),
        {
            val idx = steps.indexOfFirst { kotlin.math.abs(it - current) < 0.001f }.let { if (it < 0) 0 else it }
            onChange(steps[(idx + 1) % steps.size])
        },
        modifier,
    )
}

/** 0 is "Never"; after it the row offers "Custom", which shows a field for any number of seconds. */
private val controlsHidePresets = listOf(2, 3, 5, 10, 0)
private const val CONTROLS_HIDE_MAX = 60

@Composable
private fun ControlsHideSetting(pb: PlaybackPrefs, save: (PlaybackPrefs) -> Unit) {
    val seconds = pb.controlsHideSeconds
    var customPicked by remember { mutableStateOf(false) }
    val custom = customPicked || seconds !in controlsHidePresets
    ValueRow(
        "Hide player controls after",
        when {
            custom && seconds > 0 -> "$seconds s (custom)"
            custom -> "Custom"
            seconds == 0 -> "Never"
            else -> "$seconds s"
        },
        {
            val next = controlsHidePresets.indexOf(seconds) + 1
            when {
                custom -> { customPicked = false; save(pb.copy(controlsHideSeconds = controlsHidePresets.first())) }
                next == controlsHidePresets.size -> customPicked = true
                else -> save(pb.copy(controlsHideSeconds = controlsHidePresets[next]))
            }
        },
        subtitle = "While a video plays; paused videos keep the controls up",
    )
    if (custom) {
        var text by remember { mutableStateOf(if (seconds > 0) seconds.toString() else "") }
        val valid = text.toIntOrNull()?.takeIf { it in 1..CONTROLS_HIDE_MAX }
        TvTextField(
            text,
            {
                customPicked = true
                text = it.filter(Char::isDigit).take(3)
                text.toIntOrNull()?.takeIf { s -> s in 1..CONTROLS_HIDE_MAX }?.let { s -> save(pb.copy(controlsHideSeconds = s)) }
            },
            if (valid != null || text.isEmpty()) "Custom time (seconds)" else "Custom time (seconds): enter 1 to $CONTROLS_HIDE_MAX",
            placeholder = "7",
            keyboardType = KeyboardType.Number,
        )
    }
}

private val tvPlayerScalePresets = listOf(0.70f, 0.75f, 0.80f, 0.85f, 0.90f, 1.0f)

@Composable
private fun PlayerScaleSetting(pb: PlaybackPrefs, save: (PlaybackPrefs) -> Unit) {
    val scale = pb.tvPlayerScale
    val label = when {
        scale == 0.85f -> "85% (Default)"
        scale == 1.0f -> "100% (Full size)"
        else -> "${(scale * 100).toInt()}%"
    }
    ValueRow(
        "In-player menu scale",
        label,
        {
            val idx = tvPlayerScalePresets.indexOfFirst { kotlin.math.abs(it - scale) < 0.01f }
            val nextIdx = if (idx == -1) 0 else (idx + 1) % tvPlayerScalePresets.size
            save(pb.copy(tvPlayerScale = tvPlayerScalePresets[nextIdx]))
        },
        Modifier.testTag("player_scale"),
        subtitle = "Size of menus, controls, and overlays inside the player",
    )
}

