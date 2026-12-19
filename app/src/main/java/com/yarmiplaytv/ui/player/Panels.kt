package com.yarmiplaytv.ui.player

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.media.subtitles.SubtitleLanguages
import com.yarmiplaytv.media.subtitles.SubtitleSearchQuery
import com.yarmiplaytv.media.subtitles.SubtitleSearchResult
import com.yarmiplaytv.player.TrackType
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.Filenames
import com.yarmiplaytv.syncplay.ManagedRooms
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.ui.components.ActionButton
import com.yarmiplaytv.ui.components.Dot
import com.yarmiplaytv.ui.components.IconAction
import com.yarmiplaytv.ui.components.LabeledIconAction
import com.yarmiplaytv.ui.components.ToggleRow
import com.yarmiplaytv.ui.components.TvTextField
import com.yarmiplaytv.ui.components.TvTile
import com.yarmiplaytv.ui.mobile.RelayDownloadBar
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.shared.BLOCKED_NOTE
import com.yarmiplaytv.ui.shared.HIDDEN_CHAT_NOTE
import com.yarmiplaytv.ui.shared.ROOM_SKIP_TITLE
import com.yarmiplaytv.ui.shared.connectionRouteLine
import com.yarmiplaytv.ui.shared.relayNote
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.voice.peerPrefs
import com.yarmiplaytv.voice.steppedVoiceVolume
import com.yarmiplaytv.voice.voiceBanner
import com.yarmiplaytv.ui.shared.roomSkipSubtitle
import com.yarmiplaytv.ui.shared.roomsOnServer
import com.yarmiplaytv.ui.shared.savedRoomLabel
import com.yarmiplaytv.ui.shared.serverStatusLine
import com.yarmiplaytv.ui.chat.ChatTimestamps
import com.yarmiplaytv.ui.chat.formatChatTimestamp
import com.yarmiplaytv.ui.chat.seekToChatTimestamp
import com.yarmiplaytv.ui.mobile.AudioAdjustments
import com.yarmiplaytv.ui.mobile.collectStateWithoutClock
import com.yarmiplaytv.ui.mobile.AssOverrideControls
import com.yarmiplaytv.ui.mobile.SubtitleAdjustments
import com.yarmiplaytv.ui.mobile.SubtitleSizeControls
import com.yarmiplaytv.ui.mobile.SubtitleTimingControls
import com.yarmiplaytv.ui.mobile.VideoAdjustments
import kotlinx.coroutines.launch

@Composable
private fun PanelHeader(title: String, subtitle: String? = null) {
    Column(Modifier.padding(bottom = 12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        if (subtitle != null) Text(subtitle, color = AppColors.TextDim)
    }
}

@Composable
private fun SizeWarning(text: String) {
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Warning, contentDescription = null, tint = AppColors.NotReady, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, color = AppColors.NotReady, style = MaterialTheme.typography.labelMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaylistPanel(container: AppContainer, nav: Navigator, focus: FocusRequester) {
    val room by container.sync.room.collectAsStateWithLifecycle()
    val nowPlaying by container.playlist.nowPlaying.collectAsStateWithLifecycle()
    val inRoom = room.status == ConnectionStatus.CONNECTED
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        PanelHeader("Shared playlist", if (inRoom) "Room ${ManagedRooms.label(room.room)} · everyone sees these changes" else null)
        if (!inRoom) {
            Text("Join a Syncplay room to use the shared playlist.", color = AppColors.TextDim)
            ActionButton("Browse", { nav.push(Screen.LocalFiles) }, Modifier.padding(top = 16.dp).focusRequester(focus), icon = Icons.Filled.Home)
            return@Column
        }
        val np = nowPlaying
        val canAddCurrent = np != null && room.playlist.none { Filenames.same(it, np.fileName) }
        val canUndo by container.playlist.shared.canUndo.collectAsStateWithLifecycle()
        var confirmEmpty by remember { mutableStateOf(false) }
        var restoreEmptyFocus by remember { mutableStateOf(false) }
        var focusAfterEmpty by remember { mutableStateOf(false) }
        val emptyButtonFocus = remember { FocusRequester() }
        val emptyConfirmFocus = remember { FocusRequester() }
        LaunchedEffect(confirmEmpty, room.playlist.isEmpty()) {
            if (confirmEmpty && room.playlist.isNotEmpty()) {
                repeat(12) {
                    if (runCatching { emptyConfirmFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
                    delay(32)
                }
            }
        }
        LaunchedEffect(restoreEmptyFocus, confirmEmpty, room.playlist.isNotEmpty()) {
            if (!restoreEmptyFocus || confirmEmpty || room.playlist.isEmpty()) return@LaunchedEffect
            repeat(12) {
                if (runCatching { emptyButtonFocus.requestFocus() }.getOrDefault(false)) {
                    restoreEmptyFocus = false
                    return@LaunchedEffect
                }
                delay(32)
            }
        }
        LaunchedEffect(focusAfterEmpty, room.playlist.isEmpty()) {
            if (!focusAfterEmpty || room.playlist.isNotEmpty()) return@LaunchedEffect
            repeat(12) {
                if (runCatching { focus.requestFocus() }.getOrDefault(false)) {
                    focusAfterEmpty = false
                    return@LaunchedEffect
                }
                delay(32)
            }
        }
        // The buttons wrap rather than squeeze the last ones into slivers in the panel's width.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 12.dp)) {
            ActionButton("Add from your libraries", { nav.popTo(Screen.Home) }, if (room.playlist.isEmpty()) Modifier.focusRequester(focus) else Modifier, icon = Icons.Filled.Home)
            if (canAddCurrent && np != null) {
                ActionButton("Add current", { container.playlist.addFilenameToRoomPlaylist(np.fileName) }, icon = Icons.Filled.Add)
            }
            if (np?.episode != null && !room.followsOperators) {
                ActionButton("Queue next episode", { container.playlist.queueNextEpisodeForCurrent() }, Modifier.testTag("playlist_queue_next"), icon = Icons.Filled.Add)
                ActionButton("Queue rest of season", { container.playlist.queueRestOfSeasonForCurrent() }, Modifier.testTag("playlist_queue_season"), icon = Icons.Filled.Add)
            }
            if (room.playlist.size > 1) {
                ActionButton("Sort A to Z", { container.playlist.shared.sortAlphabetically() }, Modifier.testTag("playlist_sort"), icon = Icons.Filled.SortByAlpha)
            }
            if (canUndo) ActionButton("Undo", { container.playlist.shared.undo() }, Modifier.testTag("playlist_undo"), icon = Icons.AutoMirrored.Filled.Undo)
            if (room.playlist.isNotEmpty() && !confirmEmpty) {
                ActionButton(
                    "Empty playlist",
                    { confirmEmpty = true },
                    Modifier.focusRequester(emptyButtonFocus).testTag("playlist_empty"),
                    icon = Icons.Filled.Delete,
                    tint = AppColors.Error,
                )
            }
        }
        if (confirmEmpty && room.playlist.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Remove every entry for everyone in the room?", color = AppColors.TextDim, modifier = Modifier.weight(1f))
                ActionButton(
                    "Empty playlist",
                    {
                        confirmEmpty = false
                        focusAfterEmpty = true
                        container.playlist.shared.clear()
                    },
                    Modifier.focusRequester(emptyConfirmFocus).testTag("playlist_empty_confirm"),
                    icon = Icons.Filled.Delete,
                    tint = AppColors.Error,
                )
                ActionButton(
                    "Cancel",
                    {
                        confirmEmpty = false
                        restoreEmptyFocus = true
                    },
                    Modifier.testTag("playlist_empty_cancel"),
                )
            }
        }
        if (room.playlist.isEmpty()) {
            Text("The playlist is empty.", color = AppColors.TextDim)
            return@Column
        }
        val focusIndex = (room.playlistIndex ?: 0).coerceIn(0, room.playlist.lastIndex)
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = focusIndex)
        val compact = container.settings.collectAsStateWithLifecycle().value.compactPlaylist
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)) {
            itemsIndexed(room.playlist) { index, file ->
                val current = index == room.playlistIndex
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TvTile(
                        onClick = { container.playlist.selectIndex(index) },
                        modifier = Modifier.weight(1f).then(if (index == focusIndex) Modifier.focusRequester(focus) else Modifier),
                        container = if (current) AppColors.Accent.copy(alpha = 0.2f) else AppColors.SurfaceHigh,
                        focusedScale = 1.02f,
                    ) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = if (compact) 6.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (current) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = AppColors.Accent)
                                Spacer(Modifier.width(8.dp))
                            } else {
                                Text("${index + 1}.", color = AppColors.TextDim, modifier = Modifier.width(32.dp))
                            }
                            // Compact: the file's name on one line. Otherwise the whole name, on as many lines as it takes.
                            Column(Modifier.weight(1f)) {
                                if (compact) {
                                    Text(
                                        Filenames.baseName(file),
                                        fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                } else {
                                    Text(file, fontWeight = if (current) FontWeight.Bold else FontWeight.Normal)
                                }
                                room.sizeWarning(file)?.let { SizeWarning(it) }
                            }
                        }
                    }
                    IconAction(Icons.Filled.ArrowUpward, "Move up", { container.playlist.move(index, index - 1) }, enabled = index > 0)
                    IconAction(Icons.Filled.ArrowDownward, "Move down", { container.playlist.move(index, index + 1) }, enabled = index < room.playlist.lastIndex)
                    IconAction(Icons.Filled.Delete, "Remove", { container.playlist.removeIndex(index) }, tint = AppColors.Error)
                }
            }
        }
    }
}

/** The room panel scrolls as a whole, so the people in the room always have room. */
@Composable
internal fun RoomPanel(container: AppContainer, nav: Navigator, focus: FocusRequester) {
    val room by container.sync.room.collectAsStateWithLifecycle()
    if (room.status != ConnectionStatus.CONNECTED) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PanelHeader("Room")
            Text(if (room.status == ConnectionStatus.DISCONNECTED) "Not connected to Syncplay." else "Connecting…", color = AppColors.TextDim)
            ActionButton("Join a room", { nav.push(Screen.SyncplayConnect) }, Modifier.focusRequester(focus))
        }
        return
    }
    val blocked by container.sync.blocked.collectAsStateWithLifecycle()
    val skip by container.roomAutoSkip.state.collectAsStateWithLifecycle()
    val settings by container.settings.collectAsStateWithLifecycle()
    val relayStatus = container.relay?.let { relay ->
        val current by relay.status.collectAsStateWithLifecycle()
        current
    }
    val voiceUi by container.voice.ui.collectAsStateWithLifecycle()
    val voiceLevel by container.voice.captureLevel.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { RoomPanelTop(container, room, relayStatus, skip, focus) }
        item {
            voiceBanner(voiceUi)?.let { Text(it, color = if (voiceUi.micLive) AppColors.Ready else AppColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("tv_voice_banner")) }
            if (voiceUi.showMicButton) {
                TvMicButton(voiceUi, onToggle = { container.voice.toggleTalk() }, level = voiceLevel)
            }
            if (voiceUi.showVoiceMembershipButton) {
                if (voiceUi.voiceMembershipIsLeave) {
                    ActionButton("Leave voice", { container.voice.leave() }, Modifier.testTag("voice_leave"))
                } else {
                    ActionButton("Join voice", { container.voice.join() }, Modifier.testTag("voice_join"))
                }
            }
        }
        val me = room.users.firstOrNull { it.name == room.username }
        val streamingFrom = relayStatus?.takeIf { !it.downloading && !it.complete }?.seeders?.toSet().orEmpty()
        items(room.users, key = { it.name }) { user -> RoomUserRow(container, room, user, me, blocked, streamingFrom, voiceUi) }
        item { RoomPanelBottom(container, room, settings) }
    }
}

@Composable
private fun RoomPanelTop(
    container: AppContainer,
    room: RoomState,
    relayStatus: com.yarmiplaytv.relay.RelayStatus?,
    skip: com.yarmiplaytv.sync.RoomSkip,
    focus: FocusRequester,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PanelHeader(ManagedRooms.label(room.room), "${container.sync.client?.config?.host ?: ""} · Syncplay ${room.serverVersion ?: ""}")
        serverStatusLine(room.yarmiplay)?.let { Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall) }
        connectionRouteLine(room)?.let { Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall) }
        val streamingFrom = relayStatus?.takeIf { !it.downloading && !it.complete }?.seeders?.toSet().orEmpty()
        relayStatus?.let { s ->
            if (streamingFrom.isEmpty()) Text(s.text, color = AppColors.Accent, style = MaterialTheme.typography.bodySmall)
            if (s.downloading && !s.complete) RelayDownloadBar(s.fraction)
            s.error?.let { Text(it, color = AppColors.NotReady, style = MaterialTheme.typography.labelSmall) }
        }
        val ready = room.isReady == true
        ActionButton(
            if (ready) "I'm ready" else "I'm not ready",
            { container.sync.toggleReady() },
            Modifier.focusRequester(focus),
            icon = if (ready) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            tint = if (ready) AppColors.Ready else AppColors.NotReady,
        )
        ToggleRow(ROOM_SKIP_TITLE, skip.on, { if (skip.canChange) container.roomAutoSkip.set(!skip.on) }, subtitle = roomSkipSubtitle(skip))
    }
}

@Composable
private fun RoomUserRow(
    container: AppContainer,
    room: RoomState,
    user: com.yarmiplaytv.syncplay.RoomUser,
    me: com.yarmiplaytv.syncplay.RoomUser?,
    blocked: Set<String>,
    streamingFrom: Set<String>,
    voiceUi: com.yarmiplaytv.voice.VoiceUiState,
) {
    val isMe = user.name == room.username
    val difference = if (isMe) null else fileDifferenceNote(user.file, me?.file)
    val mismatch = difference != null
    val settings by container.settings.collectAsStateWithLifecycle()
    val peerId = voiceUi.peers.firstOrNull { it.username == user.name }?.participantId
    val speaking = voiceUi.showUi && peerId != null && peerId in voiceUi.speakingIds
    val prefs = settings.peerPrefs(user.name)
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(
            when {
                speaking -> AppColors.Accent
                user.isReady == true -> AppColors.Ready
                user.isReady == false -> AppColors.NotReady
                else -> AppColors.TextDim
            },
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                user.name + (if (isMe) " (you)" else "") + (if (user.isController) " ★ operator" else "") +
                    (if (user.name in streamingFrom) " · streaming" else "") +
                    (if (speaking) " · speaking" else "") +
                    (if (isMe && voiceUi.micLive) " · mic live" else ""),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                user.file?.let { "${it.name} (${formatClock(it.duration)})" } ?: "No file open",
                color = if (mismatch) AppColors.NotReady else AppColors.TextDim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
            )
            if (difference != null) Text(difference, color = AppColors.NotReady, style = MaterialTheme.typography.labelSmall)
            relayNote(room, user)?.let { Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.labelSmall) }
            if (user.name in blocked) Text(BLOCKED_NOTE, color = AppColors.Error, style = MaterialTheme.typography.labelSmall)
        }
        if (voiceUi.showUi && !isMe) {
            LabeledIconAction(
                if (prefs.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                if (prefs.muted) "Unmute ${user.name}'s voice" else "Mute ${user.name}'s voice (local only)",
                { container.voice.setPeerMuted(user.name, !prefs.muted) },
                Modifier.testTag("voice_mute_${user.name}"),
                tint = if (prefs.muted) AppColors.Error else AppColors.TextDim,
                label = if (prefs.muted) "Unmute" else "Mute",
            )
            LabeledIconAction(
                Icons.Filled.ArrowUpward,
                "Louder ${user.name}",
                { container.voice.setPeerVolume(user.name, steppedVoiceVolume(prefs.volume, up = true)) },
                tint = AppColors.TextDim,
                label = "Louder",
            )
            LabeledIconAction(
                Icons.Filled.ArrowDownward,
                "Quieter ${user.name}",
                { container.voice.setPeerVolume(user.name, steppedVoiceVolume(prefs.volume, up = false)) },
                tint = AppColors.TextDim,
                label = "Quieter",
            )
        }
        if (isMe && voiceUi.showMicButton) {
            IconAction(
                Icons.Filled.Mic,
                if (voiceUi.micLive) "Mic live — press to mute" else "Mic off — press to talk",
                { container.voice.toggleTalk() },
                Modifier.testTag("tv_mic_toggle_row"),
                tint = if (voiceUi.micLive) AppColors.Ready else AppColors.TextDim,
            )
        }
        if (!isMe && room.isOperator) {
            val markReady = user.isReady != true
            LabeledIconAction(
                if (markReady) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                if (markReady) "Mark ${user.name} ready" else "Mark ${user.name} not ready",
                { container.sync.setOthersReady(user.name, markReady) },
                tint = if (markReady) AppColors.Ready else AppColors.NotReady,
                label = if (markReady) "Set ready" else "Set not ready",
            )
        }
        if (!isMe) {
            val isBlocked = user.name in blocked
            LabeledIconAction(
                Icons.Filled.Block,
                if (isBlocked) "Unblock ${user.name}" else "Block ${user.name} (hide their messages)",
                { if (isBlocked) container.sync.unblock(user.name) else container.sync.block(user.name) },
                tint = if (isBlocked) AppColors.Error else AppColors.TextDim,
                label = if (isBlocked) "Unblock" else "Block chat",
            )
        }
    }
}

@Composable
private fun RoomPanelBottom(container: AppContainer, room: RoomState, settings: com.yarmiplaytv.data.AppSettings) {
    var newRoom by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvTextField(newRoom, { newRoom = it.take(60) }, "Switch room", Modifier.weight(1f), placeholder = ManagedRooms.label(room.room), onSubmit = {
                if (newRoom.isNotBlank()) container.sync.changeRoom(newRoom)
            })
            IconAction(Icons.Filled.MeetingRoom, "Change room", { if (newRoom.isNotBlank()) container.sync.changeRoom(newRoom) })
        }
        val server = container.sync.server
        val others = roomsOnServer(settings.savedRooms, server, room.room)
        if (others.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                others.take(4).forEach { r -> ActionButton(savedRoomLabel(r), { container.sync.changeRoom(r.room) }, icon = if (r.saved) Icons.Filled.Star else Icons.Filled.MeetingRoom) }
            }
        }
        if (server != null) {
            val key = "$server/${room.room}"
            val saved = settings.savedRooms.firstOrNull { it.key == key }?.saved == true
            ActionButton(if (saved) "Saved" else "Save this room", {
                container.scope.launch {
                    if (saved) container.settingsStore.setRoomSaved(key, false)
                    else container.sync.client?.config?.let { c ->
                        container.settingsStore.saveRoom(
                            com.yarmiplaytv.data.SavedRoom(server.substringBeforeLast(':'), server.substringAfterLast(':').toIntOrNull() ?: c.port, c.useTls, c.username, room.room, c.password.orEmpty(), lastUsedMillis = System.currentTimeMillis()),
                        )
                    }
                }
            }, icon = if (saved) Icons.Filled.Star else Icons.Filled.StarBorder)
        }
        if (room.managedRooms) ManagedRoomActions(container, room)
    }
}

/**
 * Syncplay's managed rooms, on servers that have them: the room's full name and (for its operator) the password to
 * share, identifying as operator, and creating a new managed room.
 */
@Composable
private fun ManagedRoomActions(container: AppContainer, room: RoomState) {
    var newManaged by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    // Subscribed while the sheet is open, including before this room is managed. See the phone copy.
    val savedPasswords by container.sync.savedOperatorPasswords.collectAsStateWithLifecycle()
    if (room.inManagedRoom) {
        Text(
            if (room.isOperator) "Managed room · you're an operator" else "Managed room · only operators control playback and the playlist",
            color = AppColors.TextDim,
            style = MaterialTheme.typography.bodySmall,
        )
        val saved = if (room.isOperator) container.sync.savedOperatorPassword(room.room, savedPasswords) else null
        Text(room.room + (saved?.let { " · operator password $it" } ?: ""), color = AppColors.Accent, style = MaterialTheme.typography.labelMedium)
        if (!room.isOperator) {
            fun identify() { if (password.isNotBlank()) { container.sync.identifyAsOperator(password); password = "" } }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvTextField(password, { password = it.uppercase().take(20) }, "Operator password", Modifier.weight(1f), placeholder = "AB-123-456", onSubmit = ::identify)
                IconAction(Icons.Filled.Key, "Identify as operator", ::identify)
            }
        }
    }
    fun create() { if (container.sync.createManagedRoom(newManaged)) newManaged = "" }
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TvTextField(newManaged, { newManaged = it.take(ManagedRooms.MAX_BASE_NAME_LENGTH) }, "Create managed room", Modifier.weight(1f), onSubmit = ::create)
        IconAction(Icons.Filled.Lock, "Create managed room", ::create)
    }
}

private var tvChatDraft by mutableStateOf("")

@Composable
internal fun ChatPanel(container: AppContainer, focus: FocusRequester) {
    val feed by container.sync.feed.collectAsStateWithLifecycle()
    val settings by container.settings.collectAsStateWithLifecycle()
    val showChat = settings.showRoomChat
    var message by remember { mutableStateOf(tvChatDraft) }
    val listState = rememberLazyListState()
    // requestScrollToItem waits for the next layout. scrollToItem measures immediately, and a
    // message that arrives during layout makes that call throw.
    LaunchedEffect(feed.size) { if (feed.isNotEmpty()) listState.requestScrollToItem(feed.lastIndex) }
    fun send() {
        if (message.isNotBlank()) {
            container.sync.sendChat(message)
            message = ""
            tvChatDraft = ""
        }
    }
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) { PanelHeader("Chat") }
            ActionButton(
                if (showChat) "Hide chat" else "Show chat",
                { container.scope.launch { container.settingsStore.saveShowRoomChat(!showChat) } },
                if (showChat) Modifier else Modifier.focusRequester(focus),
                icon = if (showChat) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
            )
        }
        if (!showChat) Text(HIDDEN_CHAT_NOTE, color = AppColors.TextDim, modifier = Modifier.padding(bottom = 12.dp))
        LazyColumn(Modifier.weight(1f), state = listState, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(feed) { msg ->
                val timestamps = remember(msg.text, msg.from) {
                    if (msg.from != null) ChatTimestamps.find(msg.text) else emptyList()
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row {
                        if (msg.from != null) Text("${msg.from}: ", color = AppColors.Accent, fontWeight = FontWeight.Bold)
                        Text(msg.text, color = when {
                            msg.isError -> AppColors.Error
                            msg.from == null -> AppColors.TextDim
                            else -> AppColors.Text
                        })
                    }
                    if (timestamps.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
                        ) {
                            timestamps.distinctBy { it.seconds }.forEach { ts ->
                                ActionButton(
                                    text = "Jump to ${formatChatTimestamp(ts.seconds.toDouble())}",
                                    onClick = { seekToChatTimestamp(container, ts.seconds) },
                                    icon = Icons.Filled.PlayArrow,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (showChat) {
            val playerState by container.player.collectStateWithoutClock()
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvTextField(message, { message = it.take(500); tvChatDraft = message }, "Message", Modifier.weight(1f).focusRequester(focus), onSubmit = ::send)
                if (playerState.fileLoaded) {
                    ActionButton(
                        text = formatChatTimestamp(container.player.currentPosition()),
                        onClick = {
                            val stamp = formatChatTimestamp(container.player.currentPosition())
                            val sep = if (message.isNotEmpty() && !message.last().isWhitespace()) " " else ""
                            message = (message + sep + stamp + " ").take(500)
                            tvChatDraft = message
                        },
                    )
                }
                IconAction(Icons.AutoMirrored.Filled.Send, "Send", ::send)
            }
        }
    }
}

@Composable
internal fun VideoPanel(container: AppContainer, focus: FocusRequester) {
    // The first adjustment takes the focus. A focusable wrapper around the column trapped the remote on itself.
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        PanelHeader("Video")
        VideoAdjustments(container, Modifier.weight(1f).verticalScroll(rememberScrollState()), initialFocus = focus)
    }
}

@Composable
internal fun TracksPanel(container: AppContainer, type: TrackType, focus: FocusRequester) {
    val tracks by container.player.tracks.collectAsStateWithLifecycle()
    val settings by container.settings.collectAsStateWithLifecycle()
    val list = tracks.filter { it.type == type }
    var searchingOnline by rememberSaveable(type) { mutableStateOf(false) }

    if (type == TrackType.SUBTITLE && searchingOnline && settings.playback.onlineSubtitlesSearch && container.onlineSubtitles != null) {
        TvOnlineSubtitlesPanel(container, focus = focus, onDone = { searchingOnline = false })
        return
    }

    Column(Modifier.fillMaxSize().padding(24.dp)) {
        PanelHeader(if (type == TrackType.AUDIO) "Audio" else "Subtitles")
        if (type == TrackType.SUBTITLE) {
            SubtitleSizeControls(container)
            SubtitleTimingControls(container)
            AssOverrideControls(container)
        } else {
            // No selected track to land on (an empty list): the timing row is the panel's first control.
            AudioAdjustments(container, initialFocus = if (list.none { it.selected }) focus else null)
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (type == TrackType.SUBTITLE) {
                item {
                    TrackRow("Off", list.none { it.selected }, { container.player.selectTrack(type, null) }, if (list.none { it.selected }) Modifier.focusRequester(focus) else Modifier)
                }
            }
            items(list, key = { it.id }) { track ->
                TrackRow(
                    track.label + if (track.isExternal) " (external)" else "",
                    track.selected,
                    { container.player.selectTrack(type, track.id) },
                    if (track.selected) Modifier.focusRequester(focus) else Modifier,
                )
            }
            if (type == TrackType.SUBTITLE && settings.playback.onlineSubtitlesSearch && container.onlineSubtitles != null) {
                item {
                    TvTile(
                        onClick = { searchingOnline = true },
                        modifier = Modifier.fillMaxWidth().testTag("subtitles_search_online"),
                        container = AppColors.SurfaceHigh,
                        focusedScale = 1.02f,
                    ) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Add, contentDescription = null, tint = AppColors.Accent)
                            Spacer(Modifier.width(12.dp))
                            Text("Search online subtitles…", color = AppColors.Accent)
                        }
                    }
                }
            }
            item {
                if (type == TrackType.SUBTITLE) SubtitleAdjustments(container)
            }
        }
        if (list.isEmpty()) Text("No ${if (type == TrackType.AUDIO) "audio" else "subtitle"} tracks", color = AppColors.TextDim)
    }
}

@Composable
private fun TvOnlineSubtitlesPanel(container: AppContainer, focus: FocusRequester, onDone: () -> Unit) {
    val subs = container.onlineSubtitles ?: return
    val settings by container.settings.collectAsStateWithLifecycle()
    val nowPlaying by container.playlist.nowPlaying.collectAsStateWithLifecycle()
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    var baseQuery by remember { mutableStateOf<SubtitleSearchQuery?>(null) }
    var queryText by remember { mutableStateOf("") }
    var language by remember { mutableStateOf(settings.playback.onlineSubtitlesLanguage.ifBlank { SubtitleLanguages.DEFAULT }) }
    var results by remember { mutableStateOf<List<SubtitleSearchResult>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var downloadingId by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun runSearch(q: SubtitleSearchQuery) {
        if (!subs.configured) {
            error = "Online subtitle search isn't configured in this build."
            return
        }
        loading = true
        error = null
        scope.launch {
            runCatching { subs.search(q) }
                .onSuccess {
                    results = it
                    loading = false
                    if (it.isEmpty()) error = "No subtitles found."
                }
                .onFailure {
                    loading = false
                    error = it.message ?: "Search failed"
                }
        }
    }

    LaunchedEffect(nowPlaying?.url) {
        val initial = subs.defaultQuery(nowPlaying)
        baseQuery = initial
        queryText = initial.query
        language = initial.language
        if (initial.query.isNotBlank() || initial.movieHash != null) runSearch(initial)
    }

    fun submit() {
        val prev = baseQuery
        runSearch(
            SubtitleSearchQuery(
                query = queryText.trim(),
                language = language,
                season = prev?.season,
                episode = prev?.episode,
                movieHash = if (queryText.trim() == prev?.query) prev.movieHash else null,
                fileSize = prev?.fileSize,
                fileName = prev?.fileName,
            ),
        )
    }

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton("Back", onDone, Modifier.focusRequester(focus))
            Text("Online subtitles", style = MaterialTheme.typography.headlineSmall)
        }
        TvTextField(queryText, { queryText = it }, "Title or release", Modifier.fillMaxWidth(), onSubmit = ::submit)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton(SubtitleLanguages.labelOf(language), {
                val codes = SubtitleLanguages.COMMON.map { it.first }
                val idx = codes.indexOf(language).let { if (it < 0) 0 else it }
                language = codes[(idx + 1) % codes.size]
                submit()
            }, Modifier.weight(1f))
            ActionButton("Search", ::submit, primary = true)
        }
        if (loading) Text("Searching subtitles…", color = AppColors.TextDim)
        error?.let { Text(it, color = AppColors.TextDim) }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(results, key = { it.id }) { item ->
                val busy = downloadingId == item.id
                TvTile(
                    onClick = {
                        if (downloadingId != null) return@TvTile
                        downloadingId = item.id
                        error = null
                        scope.launch {
                            runCatching { subs.downloadAndAttach(item) }
                                .onSuccess {
                                    downloadingId = null
                                    onDone()
                                }
                                .onFailure {
                                    downloadingId = null
                                    error = it.message ?: "Download failed"
                                }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    container = AppColors.SurfaceHigh,
                    focusedScale = 1.02f,
                ) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(if (busy) "Downloading… ${item.releaseName}" else item.releaseName, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val meta = buildList {
                            if (item.exactHashMatch) add("Exact match")
                            add(item.provider.label)
                            add(item.language.uppercase())
                            if (item.hearingImpaired) add("HI")
                            if (item.downloads > 0) add("${item.downloads} dl")
                        }.joinToString(" · ")
                        Text(meta, color = if (item.exactHashMatch) AppColors.Accent else AppColors.TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackRow(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TvTile(onClick = onClick, modifier = modifier.fillMaxWidth(), container = if (selected) AppColors.Accent.copy(alpha = 0.2f) else AppColors.SurfaceHigh, focusedScale = 1.02f) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, contentDescription = null, tint = if (selected) AppColors.Accent else AppColors.TextDim)
            Spacer(Modifier.width(12.dp))
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
