package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.data.defaultSavedPlaylistName
import com.yarmiplaytv.data.formatSavedPlaylistDate
import com.yarmiplaytv.data.VoiceTalkMode
import com.yarmiplaytv.voice.VoiceCaptureKind
import com.yarmiplaytv.voice.VoiceConnection
import com.yarmiplaytv.voice.micControlDescription
import com.yarmiplaytv.voice.micControlLabel
import com.yarmiplaytv.voice.micControlLive
import com.yarmiplaytv.voice.peerPrefs
import com.yarmiplaytv.voice.voiceBanner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.media.sidecarLanguage
import com.yarmiplaytv.media.subtitles.SubtitleLanguages
import com.yarmiplaytv.media.subtitles.SubtitleSearchQuery
import com.yarmiplaytv.media.subtitles.SubtitleSearchResult
import com.yarmiplaytv.player.SubtitleScale
import com.yarmiplaytv.player.TrackType
import com.yarmiplaytv.sync.RoomSkip
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.Filenames
import com.yarmiplaytv.syncplay.ManagedRooms
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.ui.player.fileDifferenceNote
import com.yarmiplaytv.ui.player.formatClock
import com.yarmiplaytv.ui.player.sizeWarning
import com.yarmiplaytv.ui.shared.BLOCKED_NOTE
import com.yarmiplaytv.ui.shared.HIDDEN_CHAT_NOTE
import com.yarmiplaytv.ui.shared.ROOM_SKIP_TITLE
import com.yarmiplaytv.ui.shared.connectionRouteLine
import com.yarmiplaytv.ui.shared.relayNote
import com.yarmiplaytv.ui.shared.roomSkipSubtitle
import com.yarmiplaytv.ui.shared.roomsOnServer
import com.yarmiplaytv.ui.shared.savedRoomLabel
import com.yarmiplaytv.ui.shared.serverStatusLine
import com.yarmiplaytv.ui.chat.ChatMessageText
import com.yarmiplaytv.ui.chat.chatLineAnnotated
import com.yarmiplaytv.ui.chat.chatNameColor
import com.yarmiplaytv.ui.chat.formatChatTimestamp
import com.yarmiplaytv.ui.chat.seekToChatTimestamp
import com.yarmiplaytv.ui.theme.AppColors
import kotlinx.coroutines.launch

@Composable
private fun SheetTitle(title: String, subtitle: String? = null) {
    Column(Modifier.padding(bottom = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        if (subtitle != null) Text(subtitle, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaylistContent(container: AppContainer, onBrowse: () -> Unit, modifier: Modifier = Modifier, maxHeight: androidx.compose.ui.unit.Dp = 480.dp) {
    val room by container.sync.roomView.collectAsStateWithLifecycle()
    val nowPlaying by container.playlist.nowPlaying.collectAsStateWithLifecycle()
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        SheetTitle("Shared playlist", if (room.status == ConnectionStatus.CONNECTED) "Everyone in '${ManagedRooms.label(room.room)}' sees these changes" else null)
        if (room.status != ConnectionStatus.CONNECTED) {
            Text("Join a Syncplay room to use the shared playlist.", color = AppColors.TextDim)
            return@Column
        }
        val np = nowPlaying
        val canUndo by container.playlist.shared.canUndo.collectAsStateWithLifecycle()
        val savedPlaylists by container.settingsStore.savedPlaylists.collectAsStateWithLifecycle(emptyList())
        var addingLinks by rememberSaveable { mutableStateOf(false) }
        var saving by rememberSaveable { mutableStateOf(false) }
        var showingSaved by rememberSaveable { mutableStateOf(false) }
        var saveName by rememberSaveable { mutableStateOf("") }
        var renamingId by rememberSaveable { mutableStateOf<String?>(null) }
        var renameText by rememberSaveable { mutableStateOf("") }
        var confirmEmpty by rememberSaveable { mutableStateOf(false) }
        val scope = rememberCoroutineScope()

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        ) {
            androidx.compose.material3.FilledTonalButton(
                onClick = onBrowse,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text("Add from library")
            }
            if (np != null && room.playlist.none { Filenames.same(it, np.fileName) }) {
                androidx.compose.material3.OutlinedButton(
                    onClick = { container.playlist.addFilenameToRoomPlaylist(np.fileName) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Add current")
                }
            }
            if (np?.episode != null && !room.followsOperators) {
                androidx.compose.material3.OutlinedButton(
                    onClick = { container.playlist.queueNextEpisodeForCurrent() },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("playlist_queue_next"),
                ) {
                    Text("Queue next episode")
                }
                androidx.compose.material3.OutlinedButton(
                    onClick = { container.playlist.queueRestOfSeasonForCurrent() },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("playlist_queue_season"),
                ) {
                    Text("Queue rest of season")
                }
            }
            androidx.compose.material3.OutlinedButton(
                onClick = {
                    saveName = defaultSavedPlaylistName(room.playlist)
                    saving = !saving
                    if (saving) showingSaved = false
                },
                enabled = room.playlist.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("playlist_save"),
            ) {
                Text("Save playlist")
            }
            androidx.compose.material3.OutlinedButton(
                onClick = {
                    showingSaved = !showingSaved
                    if (showingSaved) saving = false
                },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("playlist_load"),
            ) {
                Text("Load playlist (${savedPlaylists.size})")
            }
            if (room.playlist.isNotEmpty()) {
                androidx.compose.material3.OutlinedButton(
                    onClick = { confirmEmpty = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("playlist_empty"),
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null, tint = AppColors.Error)
                    Spacer(Modifier.width(4.dp))
                    Text("Empty playlist")
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LabeledIconButton(Icons.Filled.Link, "Add links", { addingLinks = !addingLinks }, Modifier.testTag("playlist_add_links"), shortLabel = "Links")
                LabeledIconButton(
                    Icons.Filled.SortByAlpha,
                    "Sort A to Z",
                    { container.playlist.shared.sortAlphabetically() },
                    Modifier.testTag("playlist_sort"),
                    enabled = room.playlist.size > 1,
                    shortLabel = "Sort",
                )
                if (canUndo) LabeledIconButton(Icons.AutoMirrored.Filled.Undo, "Undo", { container.playlist.shared.undo() }, Modifier.testTag("playlist_undo"))
            }
        }
        if (confirmEmpty) {
            AlertDialog(
                onDismissRequest = { confirmEmpty = false },
                title = { Text("Empty the playlist?") },
                text = { Text("Remove every entry from this room's shared playlist. Everyone in the room sees the change. Undo brings the list back.") },
                confirmButton = {
                    TextButton(
                        {
                            confirmEmpty = false
                            container.playlist.shared.clear()
                        },
                        Modifier.testTag("playlist_empty_confirm"),
                    ) { Text("Empty playlist") }
                },
                dismissButton = { TextButton({ confirmEmpty = false }) { Text("Cancel") } },
            )
        }
        if (saving) {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = saveName,
                    onValueChange = { saveName = it },
                    label = { Text("Playlist name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        if (saveName.isNotBlank() && room.playlist.isNotEmpty()) {
                            scope.launch {
                                container.settingsStore.savePlaylist(saveName, room.playlist)
                                saving = false
                                showingSaved = true
                            }
                        }
                    },
                    enabled = saveName.isNotBlank(),
                ) { Text("Save") }
                TextButton(onClick = { saving = false }) { Text("Cancel") }
            }
        }
        if (showingSaved) {
            Column(
                Modifier.fillMaxWidth().background(AppColors.SurfaceHigh, RoundedCornerShape(10.dp)).padding(12.dp).testTag("playlist_saved_box"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Saved playlists", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = { showingSaved = false; renamingId = null }) { Text("Close") }
                }
                if (savedPlaylists.isEmpty()) {
                    Text("No saved playlists yet.", color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
                } else {
                    savedPlaylists.forEach { sp ->
                        Column(
                            Modifier.fillMaxWidth().background(AppColors.Surface, RoundedCornerShape(8.dp)).padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (renamingId == sp.id) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = renameText,
                                        onValueChange = { renameText = it },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Button(
                                        onClick = {
                                            scope.launch {
                                                if (container.settingsStore.renameSavedPlaylist(sp.id, renameText)) renamingId = null
                                            }
                                        },
                                        enabled = renameText.isNotBlank(),
                                    ) { Text("Rename") }
                                    TextButton(onClick = { renamingId = null }) { Text("Cancel") }
                                }
                            } else {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(sp.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val date = formatSavedPlaylistDate(sp.createdAt)
                                        val meta = buildString {
                                            append(if (sp.entries.size == 1) "1 item" else "${sp.entries.size} items")
                                            if (date.isNotEmpty()) append(" · ").append(date)
                                        }
                                        Text(meta, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        androidx.compose.material3.FilledTonalButton(
                                            onClick = { container.playlist.shared.add(sp.entries) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { Text("Add") }
                                        Button(
                                            onClick = { container.playlist.shared.replace(sp.entries) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { Text("Replace") }
                                        TextButton(onClick = { renamingId = sp.id; renameText = sp.name }) { Text("Rename") }
                                        IconButton(
                                            onClick = { scope.launch { container.settingsStore.deleteSavedPlaylist(sp.id) } },
                                            modifier = Modifier.size(32.dp),
                                        ) { Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = AppColors.TextDim) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (addingLinks) LinkField(onAdd = { text -> container.playlist.addUrlsToRoomPlaylist(text.split(Regex("\\s+"))) > 0 }, onClose = { addingLinks = false })
        if (room.playlist.isEmpty()) {
            Text("The playlist is empty.", color = AppColors.TextDim, modifier = Modifier.padding(vertical = 12.dp))
            return@Column
        }
        val state = rememberLazyListState(initialFirstVisibleItemIndex = (room.playlistIndex ?: 0).coerceIn(0, room.playlist.lastIndex))
        val compact = container.settings.collectAsStateWithLifecycle().value.compactPlaylist
        LazyColumn(state = state, modifier = Modifier.heightIn(max = maxHeight)) {
            itemsIndexed(room.playlist) { index, file ->
                val current = index == room.playlistIndex
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(if (current) AppColors.Accent.copy(alpha = 0.18f) else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable { container.playlist.selectIndex(index) }
                        .padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (current) Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = AppColors.Accent, modifier = Modifier.width(28.dp))
                    else Text("${index + 1}.", color = AppColors.TextDim, modifier = Modifier.width(28.dp))
                    Column(Modifier.weight(1f).padding(vertical = if (compact) 4.dp else 12.dp)) {
                        Text(
                            if (compact) Filenames.baseName(file) else file,
                            fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                            style = if (compact) MaterialTheme.typography.bodyMedium else LocalTextStyle.current,
                            maxLines = if (compact) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        room.sizeWarning(file)?.let { warning ->
                            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Warning, contentDescription = null, tint = AppColors.NotReady, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(warning, color = AppColors.NotReady, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    PlaylistEntryMenu(container, index, room.playlist.lastIndex, file)
                }
            }
        }
    }
}

/**
 * One entry's actions behind a single button, so the list shows the file names rather than a column of arrows and
 * red bins: play it for the room, move it, or take it out.
 */
@Composable
private fun PlaylistEntryMenu(container: AppContainer, index: Int, lastIndex: Int, file: String) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }, Modifier.testTag("playlist_entry_menu_$index")) {
            Icon(Icons.Filled.MoreVert, contentDescription = "Actions for $file", tint = AppColors.TextDim)
        }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(
                { Text("Play for everyone") },
                { open = false; container.playlist.selectIndex(index) },
                leadingIcon = { Icon(Icons.Filled.PlayArrow, null) },
            )
            if (index > 0) {
                DropdownMenuItem(
                    { Text("Move to the top") },
                    { open = false; container.playlist.move(index, 0) },
                    leadingIcon = { Icon(Icons.Filled.KeyboardArrowUp, null) },
                )
                DropdownMenuItem(
                    { Text("Move up") },
                    { open = false; container.playlist.move(index, index - 1) },
                    leadingIcon = { Icon(Icons.Filled.ArrowUpward, null) },
                    modifier = Modifier.testTag("playlist_move_up"),
                )
            }
            if (index < lastIndex) {
                DropdownMenuItem(
                    { Text("Move down") },
                    { open = false; container.playlist.move(index, index + 1) },
                    leadingIcon = { Icon(Icons.Filled.ArrowDownward, null) },
                    modifier = Modifier.testTag("playlist_move_down"),
                )
            }
            DropdownMenuItem(
                { Text("Remove", color = AppColors.Error) },
                { open = false; container.playlist.removeIndex(index) },
                leadingIcon = { Icon(Icons.Filled.Delete, null, tint = AppColors.Error) },
                modifier = Modifier.testTag("playlist_remove"),
            )
        }
    }
}

/**
 * Links (http or https, e.g. a video page or a stream) for the shared playlist, several at once separated by spaces or
 * lines, as a paste from a browser often is. Add or the keyboard's Done adds them; anything that isn't a link is left out.
 */
@Composable
private fun LinkField(onAdd: (String) -> Boolean, onClose: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun add() {
        if (onAdd(text)) {
            text = ""
            onClose()
        } else {
            invalid = text.isNotBlank()
        }
    }
    OutlinedTextField(
        text, { text = it; invalid = false },
        label = { Text("Links") },
        placeholder = { Text("https://…") },
        supportingText = { Text(if (invalid) "Enter links starting with http:// or https://" else "Several at once: separate them with spaces or new lines") },
        isError = invalid,
        maxLines = 4,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onDone = { add() }),
        trailingIcon = {
            IconButton(::add, enabled = text.isNotBlank(), modifier = Modifier.testTag("playlist_links_add")) { Icon(Icons.Filled.Add, "Add to the playlist") }
        },
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).focusRequester(focus).testTag("playlist_links_field"),
    )
}

/**
 * The room, its ready button and its users; with [showChangeRoom] also [RoomSwitchContent]'s options under them
 * (the player's room sheet and the desktop panel). The Room tab shows those at its very end instead.
 */
/** The room's "skip openings and endings" switch, with whose setting it is under it. */
@Composable
private fun RoomSkipToggle(skip: RoomSkip, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().testTag("toggle_room_auto_skip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(ROOM_SKIP_TITLE, style = MaterialTheme.typography.bodyMedium)
            Text(roomSkipSubtitle(skip), color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
        }
        Switch(skip.on, onChange, enabled = skip.canChange)
    }
}

@Composable
fun RoomUsersContent(container: AppContainer, modifier: Modifier = Modifier, showChangeRoom: Boolean = true) {
    val room by container.sync.roomView.collectAsStateWithLifecycle()
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (room.status != ConnectionStatus.CONNECTED) {
            SheetTitle("Room")
            Text(if (room.status == ConnectionStatus.DISCONNECTED) "Not connected to Syncplay." else "Connecting…", color = AppColors.TextDim)
            return@Column
        }
        SheetTitle(ManagedRooms.label(room.room), "${container.sync.client?.config?.host ?: ""} · Syncplay ${room.serverVersion ?: ""}")
        serverStatusLine(room.yarmiplay)?.let { Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall) }
        connectionRouteLine(room)?.let { Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("connection_route")) }
        val relayStatus = container.relay?.let { relay ->
            val current by relay.status.collectAsStateWithLifecycle()
            current
        }
        val streamingFrom = relayStatus?.takeIf { !it.downloading && !it.complete }?.seeders?.toSet().orEmpty()
        relayStatus?.let { s ->
            if (streamingFrom.isEmpty()) {
                Text(s.text, color = AppColors.Accent, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("relay_status"))
            }
            if (s.downloading && !s.complete) RelayDownloadBar(s.fraction, Modifier.testTag("relay_download_bar"))
            s.error?.let { Text(it, color = AppColors.NotReady, style = MaterialTheme.typography.labelSmall) }
        }
        ReadyChip(room.isReady == true, { container.sync.toggleReady() }, Modifier.testTag("ready_toggle"))
        val skip by container.roomAutoSkip.state.collectAsStateWithLifecycle()
        RoomSkipToggle(skip) { container.roomAutoSkip.set(it) }
        val voiceUi by container.voice.ui.collectAsStateWithLifecycle()
        val settings by container.settings.collectAsStateWithLifecycle()
        voiceBanner(voiceUi)?.let {
            Text(it, color = if (voiceUi.micLive) AppColors.Ready else AppColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("voice_banner"))
        }
        if (voiceUi.showVoiceMembershipButton) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (voiceUi.showMicButton) {
                    val voiceLevel by container.voice.captureLevel.collectAsStateWithLifecycle()
                    IconButton(
                        { container.voice.toggleMic() },
                        Modifier.testTag("voice_self_mic"),
                    ) {
                        val live = voiceUi.micControlLive()
                        com.yarmiplaytv.voice.MicWithActivity(
                            live = live,
                            level = voiceLevel,
                            tint = if (live) AppColors.Ready else AppColors.TextDim,
                            contentDescription = voiceUi.micControlDescription(showKeyboardShortcut = container.deviceKind == DeviceKind.DESKTOP),
                            iconSize = 24.dp,
                            ringSize = 36.dp,
                        )
                    }
                    Text(
                        voiceUi.micControlLabel(),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (voiceUi.talkMode == VoiceTalkMode.PUSH_TO_TALK && voiceUi.capture != VoiceCaptureKind.NONE) {
                        TextButton(
                            onClick = { container.voice.setPushToTalkHeld(!voiceUi.talking) },
                            modifier = Modifier.testTag("voice_ptt"),
                        ) { Text(if (voiceUi.talking) "Release" else "Hold to talk") }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (voiceUi.voiceMembershipIsLeave) {
                    TextButton({ container.voice.leave() }, Modifier.testTag("voice_leave")) { Text("Leave voice") }
                } else {
                    TextButton({ container.voice.join() }, Modifier.testTag("voice_join")) { Text("Join voice") }
                }
            }
        }
        if (voiceUi.showMicPermissionSettings) {
            AlertDialog(
                onDismissRequest = { container.voice.dismissMicPermissionSettings() },
                title = { Text("Microphone permission") },
                text = { Text("Microphone access is needed to talk. Enable it in the app's settings.") },
                confirmButton = {
                    TextButton({ container.voice.openMicPermissionSettings() }, Modifier.testTag("voice_mic_settings")) {
                        Text("Open settings")
                    }
                },
                dismissButton = {
                    TextButton({ container.voice.dismissMicPermissionSettings() }) { Text("Not now") }
                },
            )
        }
        val blocked by container.sync.blocked.collectAsStateWithLifecycle()
        val me = room.users.firstOrNull { it.name == room.username }
        room.users.forEach { user ->
            val isMe = user.name == room.username
            val difference = if (isMe) null else fileDifferenceNote(user.file, me?.file)
            val mismatch = difference != null
            val peerId = voiceUi.peers.firstOrNull { it.username == user.name }?.participantId
            val speaking = voiceUi.showUi && peerId != null && peerId in voiceUi.speakingIds
            val prefs = settings.peerPrefs(user.name)
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(10.dp).clip(CircleShape).background(
                        when {
                            speaking -> AppColors.Accent
                            user.isReady == true -> AppColors.Ready
                            user.isReady == false -> AppColors.NotReady
                            else -> AppColors.TextDim
                        },
                    ),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        user.name + (if (isMe) " (you)" else "") + (if (user.isController) " ★ operator" else "") +
                            (if (user.name in streamingFrom) " · streaming" else "") +
                            (if (speaking) " · speaking" else ""),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = if (user.name in streamingFrom) Modifier.testTag("relay_status") else Modifier,
                    )
                    Text(
                        user.file?.let { "${it.name} (${formatClock(it.duration)})" } ?: "No file open",
                        color = if (mismatch) AppColors.NotReady else AppColors.TextDim,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (difference != null) Text(difference, color = AppColors.NotReady, style = MaterialTheme.typography.labelSmall)
                    relayNote(room, user)?.let { Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.labelSmall) }
                    if (user.name in blocked) Text(BLOCKED_NOTE, color = AppColors.Error, style = MaterialTheme.typography.labelSmall)
                    if (voiceUi.showUi && !isMe) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Voice", color = AppColors.TextDim, style = MaterialTheme.typography.labelSmall)
                            Slider(
                                value = if (prefs.muted) 0f else prefs.volume.coerceIn(0f, 2f),
                                onValueChange = { v ->
                                    if (v <= 0.01f) container.voice.setPeerMuted(user.name, true)
                                    else {
                                        if (prefs.muted) container.voice.setPeerMuted(user.name, false)
                                        container.voice.setPeerVolume(user.name, v)
                                    }
                                },
                                valueRange = 0f..2f,
                                modifier = Modifier.weight(1f).testTag("voice_vol_${user.name}"),
                            )
                        }
                    }
                }
                if (voiceUi.showUi && !isMe) {
                    LabeledIconButton(
                        if (prefs.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        if (prefs.muted) "Unmute ${user.name}'s voice" else "Mute ${user.name}'s voice (local only)",
                        { container.voice.setPeerMuted(user.name, !prefs.muted) },
                        Modifier.testTag("voice_mute_${user.name}"),
                        tint = if (prefs.muted) AppColors.Error else AppColors.TextDim,
                        shortLabel = if (prefs.muted) "Unmute" else "Mute",
                    )
                }
                if (!isMe && room.isOperator) {
                    val markReady = user.isReady != true
                    LabeledIconButton(
                        if (markReady) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                        if (markReady) "Mark ${user.name} ready" else "Mark ${user.name} not ready",
                        { container.sync.setOthersReady(user.name, markReady) },
                        Modifier.testTag("mark_ready_${user.name}"),
                        tint = if (markReady) AppColors.Ready else AppColors.NotReady,
                        shortLabel = if (markReady) "Set ready" else "Not ready",
                    )
                }
                if (!isMe) {
                    val isBlocked = user.name in blocked
                    LabeledIconButton(
                        Icons.Filled.Block,
                        if (isBlocked) "Unblock ${user.name}" else "Block ${user.name} (hide their messages)",
                        { if (isBlocked) container.sync.unblock(user.name) else container.sync.block(user.name) },
                        Modifier.testTag("block_${user.name}"),
                        tint = if (isBlocked) AppColors.Error else AppColors.TextDim,
                        shortLabel = if (isBlocked) "Unblock" else "Block chat",
                    )
                }
            }
        }
        if (showChangeRoom) RoomSwitchOptions(container, room)
    }
}

/** Switching rooms and the managed-room options, while connected; nothing otherwise. */
@Composable
fun RoomSwitchContent(container: AppContainer, modifier: Modifier = Modifier) {
    val room by container.sync.roomView.collectAsStateWithLifecycle()
    if (room.status != ConnectionStatus.CONNECTED) return
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RoomSwitchOptions(container, room)
    }
}

@Composable
private fun RoomSwitchOptions(container: AppContainer, room: RoomState) {
    var newRoom by rememberSaveable { mutableStateOf("") }
    fun change() { if (newRoom.isNotBlank()) { container.sync.changeRoom(newRoom.trim()); newRoom = "" } }
    OutlinedTextField(
        newRoom, { newRoom = it.take(60) },
        label = { Text("Switch room") },
        placeholder = { Text(ManagedRooms.label(room.room)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { change() }),
        trailingIcon = { IconButton(::change) { Icon(Icons.Filled.MeetingRoom, "Change room") } },
        modifier = Modifier.fillMaxWidth(),
    )
    val settings by container.settings.collectAsStateWithLifecycle()
    val others = roomsOnServer(settings.savedRooms, container.sync.server, room.room)
    if (others.isNotEmpty()) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            others.forEach { r ->
                AssistChip(
                    onClick = { container.sync.changeRoom(r.room) },
                    label = { Text(savedRoomLabel(r), maxLines = 1) },
                    leadingIcon = if (r.saved) ({ Icon(Icons.Filled.Star, null, Modifier.size(16.dp), tint = AppColors.Accent) }) else null,
                    modifier = Modifier.testTag("switch_to_${r.room}"),
                )
            }
        }
    }
    if (room.managedRooms) ManagedRoomActions(container, room)
}

/** "[label]: [value]" with its own copy button. */
@Composable
private fun CopyRow(label: String, value: String, copyDescription: String, buttonModifier: Modifier, textModifier: Modifier = Modifier, onCopy: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$label: $value",
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = textModifier.weight(1f),
        )
        IconButton(onCopy, buttonModifier) { Icon(Icons.Filled.ContentCopy, copyDescription, tint = AppColors.TextDim) }
    }
}

/**
 * Syncplay's managed rooms, on servers that have them: the room's full name and (for its operator) the password to
 * share, identifying as operator, and creating a new managed room.
 */
@Composable
private fun ManagedRoomActions(container: AppContainer, room: RoomState) {
    val clipboard = LocalClipboardManager.current
    var newManaged by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    // Subscribed while the sheet is open, including before this room is managed. The password is often saved in
    // the same moment the room becomes one we operate; a collector that starts only then misses that update.
    val savedPasswords by container.sync.savedOperatorPasswords.collectAsStateWithLifecycle()
    if (room.inManagedRoom) {
        val saved = if (room.isOperator) container.sync.savedOperatorPassword(room.room, savedPasswords) else null
        Surface(color = AppColors.SurfaceHigh, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().testTag("managed_room_info")) {
            Column(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = AppColors.Accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (room.isOperator) "Managed room · you're an operator" else "Managed room · only operators control playback and the playlist",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                // The name is for everyone joining; the password only for those who should be operators too.
                CopyRow("Room", room.room, "Copy the room name", Modifier.testTag("copy_room_name")) { clipboard.setText(AnnotatedString(room.room)) }
                saved?.let { password ->
                    CopyRow("Operator password", password, "Copy the operator password", Modifier.testTag("copy_operator_password"), Modifier.testTag("operator_password")) {
                        clipboard.setText(AnnotatedString(password))
                    }
                }
            }
        }
        if (!room.isOperator) {
            fun identify() { if (password.isNotBlank()) { container.sync.identifyAsOperator(password); password = "" } }
            OutlinedTextField(
                password, { password = it.uppercase().take(20) },
                label = { Text("Operator password") },
                placeholder = { Text("AB-123-456") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { identify() }),
                trailingIcon = { IconButton(::identify, Modifier.testTag("identify_operator")) { Icon(Icons.Filled.Key, "Identify as operator") } },
                modifier = Modifier.fillMaxWidth().testTag("operator_password_field"),
            )
        }
    }
    fun create() { if (container.sync.createManagedRoom(newManaged)) newManaged = "" }
    OutlinedTextField(
        newManaged, { newManaged = it.take(ManagedRooms.MAX_BASE_NAME_LENGTH) },
        label = { Text("Create managed room") },
        supportingText = { Text("Only its operators control playback; you get a password to make others operators") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { create() }),
        trailingIcon = { IconButton(::create, Modifier.testTag("managed_create")) { Icon(Icons.Filled.Lock, "Create managed room") } },
        modifier = Modifier.fillMaxWidth().testTag("managed_create_field"),
    )
}

private var mobileChatDraft by mutableStateOf("")

/** The room's chat; with [fill], it takes the whole height it's given, with the message box at the bottom. */
@Composable
fun ChatContent(container: AppContainer, modifier: Modifier = Modifier, maxHeight: androidx.compose.ui.unit.Dp = 420.dp, fill: Boolean = false) {
    val feed by container.sync.feed.collectAsStateWithLifecycle()
    val settings by container.settings.collectAsStateWithLifecycle()
    val room by container.sync.roomView.collectAsStateWithLifecycle()
    val showChat = settings.showRoomChat
    var message by remember { mutableStateOf(mobileChatDraft) }
    val listState = rememberLazyListState()
    // requestScrollToItem waits for the next layout. scrollToItem measures immediately, and a
    // message that arrives during layout makes that call throw.
    LaunchedEffect(feed.size) { if (feed.isNotEmpty()) listState.requestScrollToItem(feed.lastIndex) }
    fun send() {
        if (message.isNotBlank()) {
            container.sync.sendChat(message)
            message = ""
            mobileChatDraft = ""
        }
    }
    Column(modifier.fillMaxWidth().then(if (fill) Modifier.fillMaxHeight().padding(bottom = 12.dp) else Modifier).padding(horizontal = 16.dp).imePadding()) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.weight(1f)) { SheetTitle("Chat") }
            TextButton(
                { container.scope.launch { container.settingsStore.saveShowRoomChat(!showChat) } },
                Modifier.testTag("toggle_chat"),
            ) { Text(if (showChat) "Hide chat" else "Show chat") }
        }
        if (!showChat) Text(HIDDEN_CHAT_NOTE, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp))
        LazyColumn(if (fill) Modifier.weight(1f).fillMaxWidth() else Modifier.heightIn(max = maxHeight), state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(feed) { msg ->
                val from = msg.from
                val desktop = container.deviceKind == DeviceKind.DESKTOP
                val openLinks = container.deviceKind != DeviceKind.TV
                val blockName = from?.takeIf { it != room.username }
                val color = when {
                    msg.isError -> AppColors.Error
                    from == null -> AppColors.TextDim
                    else -> AppColors.Text
                }
                if (desktop) {
                    ChatMessageText(
                        chatLineAnnotated(
                            from,
                            msg.text,
                            from?.let { chatNameColor(it) } ?: AppColors.Accent,
                            openLinks = true,
                            italic = from == null,
                            onTimestampClick = if (from != null) ({ seekToChatTimestamp(container, it) }) else null,
                            timestampColor = AppColors.Accent,
                        ),
                        color = color,
                        blockLabel = blockName?.let { "Block $it" },
                        onBlock = blockName?.let { name -> { container.sync.block(name) } },
                    )
                } else {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        Row {
                            if (from != null) {
                                Text(
                                    "$from: ",
                                    color = chatNameColor(from),
                                    fontWeight = FontWeight.Bold,
                                    modifier = if (blockName != null) Modifier.clickable { menu = true } else Modifier,
                                )
                            }
                            if (from == null && !msg.isError) {
                                // Joins, leaves and what people are playing: quieter than what people say.
                                Text(msg.text, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
                            } else if (openLinks) {
                                ChatMessageText(
                                    chatLineAnnotated(
                                        null,
                                        msg.text,
                                        AppColors.Accent,
                                        openLinks = true,
                                        onTimestampClick = if (from != null) ({ seekToChatTimestamp(container, it) }) else null,
                                    ),
                                    color = color,
                                )
                            } else {
                                Text(msg.text, color = color)
                            }
                        }
                        if (blockName != null) {
                            val sender = blockName
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem({ Text("Block $sender (hide their messages)") }, { menu = false; container.sync.block(sender) })
                            }
                        }
                    }
                }
            }
        }
        if (feed.isEmpty()) Text("No messages yet.", color = AppColors.TextDim)
        if (showChat) {
            val playerLoaded by container.player.collectStateWithoutClock()
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    message, { message = it.take(container.sync.maxChatLength); mobileChatDraft = message },
                    label = { Text("Message") },
                    singleLine = true,
                    enabled = room.status == ConnectionStatus.CONNECTED,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    trailingIcon = { IconButton(::send) { Icon(Icons.AutoMirrored.Filled.Send, "Send") } },
                    modifier = Modifier.weight(1f).testTag("chat_field"),
                )
                if (playerLoaded.fileLoaded && room.status == ConnectionStatus.CONNECTED) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = {
                            val stamp = formatChatTimestamp(container.player.currentPosition())
                            val sep = if (message.isNotEmpty() && !message.last().isWhitespace()) " " else ""
                            message = (message + sep + stamp + " ").take(container.sync.maxChatLength)
                            mobileChatDraft = message
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("chat_insert_timestamp"),
                    ) { Text(formatChatTimestamp(container.player.currentPosition()), style = MaterialTheme.typography.labelMedium, maxLines = 1) }
                }
            }
        }
    }
}

/** Smaller and larger subtitle text, and a reset back to the normal size. G and Shift+F do the same. */
@Composable
fun SubtitleSizeControls(container: AppContainer, modifier: Modifier = Modifier) {
    val scale by container.subtitleScale.collectAsStateWithLifecycle()
    StepperRow(
        title = "Size ${SubtitleScale.percent(scale)}%",
        hint = "G larger, Shift+F smaller",
        onDecrease = { container.changeSubtitleScale(-SubtitleScale.STEP) },
        onIncrease = { container.changeSubtitleScale(SubtitleScale.STEP) },
        onReset = { container.applySubtitleScale(SubtitleScale.DEFAULT, announce = true) },
        decreaseDescription = "Smaller subtitles",
        increaseDescription = "Larger subtitles",
        resetDescription = "Reset subtitle size",
        modifier = modifier,
        decreaseTag = "subtitle_smaller",
        increaseTag = "subtitle_larger",
    )
}

@Composable
fun TracksContent(container: AppContainer, type: TrackType, onPicked: () -> Unit, modifier: Modifier = Modifier) {
    val tracks by container.player.tracks.collectAsStateWithLifecycle()
    val settings by container.settings.collectAsStateWithLifecycle()
    val list = tracks.filter { it.type == type }
    var searchingOnline by rememberSaveable(type) { mutableStateOf(false) }

    if (type == TrackType.SUBTITLE && searchingOnline && settings.playback.onlineSubtitlesSearch && container.onlineSubtitles != null) {
        OnlineSubtitlesSearchContent(
            container = container,
            onBack = { searchingOnline = false },
            onAttached = {
                searchingOnline = false
                onPicked()
            },
            modifier = modifier,
        )
        return
    }

    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        SheetTitle(if (type == TrackType.AUDIO) "Audio" else "Subtitles")
        if (type == TrackType.SUBTITLE) {
            SubtitleSizeControls(container)
            SubtitleTimingControls(container)
            AssOverrideControls(container)
            SubtitleAdjustments(container)
            TrackRow("Off", list.none { it.selected }) { container.player.selectTrack(type, null); onPicked() }
        }
        if (type == TrackType.AUDIO) AudioAdjustments(container)
        list.forEach { track ->
            TrackRow(track.label + if (track.isExternal) " (external)" else "", track.selected) {
                container.player.selectTrack(type, track.id); onPicked()
            }
        }
        if (list.isEmpty()) Text("No ${if (type == TrackType.AUDIO) "audio" else "subtitle"} tracks", color = AppColors.TextDim)
        if (type == TrackType.SUBTITLE) {
            val pick = rememberSubtitlePicker { uri ->
                val name = uri.substringAfterLast('/').substringAfterLast('\\').substringBefore('?')
                val decoded = runCatching { java.net.URLDecoder.decode(name, "UTF-8") }.getOrDefault(name)
                container.playlist.addExternalSubtitle(uri, decoded.substringBeforeLast('.'), sidecarLanguage(decoded))
            }
            TrackRow("Open subtitle file", selected = false, onClick = pick)
            if (settings.playback.onlineSubtitlesSearch && container.onlineSubtitles != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { searchingOnline = true }
                        .padding(horizontal = 8.dp, vertical = 14.dp)
                        .testTag("subtitles_search_online"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = AppColors.Accent)
                    Spacer(Modifier.width(12.dp))
                    Text("Search online subtitles…", color = AppColors.Accent)
                }
            }
        }
    }
}

@Composable
private fun OnlineSubtitlesSearchContent(
    container: AppContainer,
    onBack: () -> Unit,
    onAttached: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val subs = container.onlineSubtitles ?: return
    val settings by container.settings.collectAsStateWithLifecycle()
    val nowPlaying by container.playlist.nowPlaying.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var baseQuery by remember { mutableStateOf<SubtitleSearchQuery?>(null) }
    var queryText by remember { mutableStateOf("") }
    var language by remember { mutableStateOf(settings.playback.onlineSubtitlesLanguage.ifBlank { SubtitleLanguages.DEFAULT }) }
    var langMenuOpen by remember { mutableStateOf(false) }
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
        if (initial.query.isNotBlank() || initial.movieHash != null) {
            runSearch(initial)
        }
    }

    fun submitSearch() {
        val prev = baseQuery
        val q = SubtitleSearchQuery(
            query = queryText.trim(),
            language = language,
            season = prev?.season,
            episode = prev?.episode,
            movieHash = if (queryText.trim() == prev?.query) prev.movieHash else null,
            fileSize = prev?.fileSize,
            fileName = prev?.fileName,
        )
        runSearch(q)
    }

    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("online_subtitles_panel"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text("← Back") }
            Text("Online subtitles", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(
            value = queryText,
            onValueChange = { queryText = it },
            label = { Text("Title or release") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
            modifier = Modifier.fillMaxWidth().testTag("online_subtitles_query"),
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                androidx.compose.material3.OutlinedButton(
                    onClick = { langMenuOpen = true },
                    modifier = Modifier.fillMaxWidth().testTag("online_subtitles_lang_btn"),
                ) {
                    Text(SubtitleLanguages.labelOf(language), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(langMenuOpen, { langMenuOpen = false }) {
                    SubtitleLanguages.COMMON.forEach { (code, label) ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                langMenuOpen = false
                                language = code
                                submitSearch()
                            },
                        )
                    }
                }
            }
            Button(
                onClick = ::submitSearch,
                enabled = !loading && queryText.isNotBlank(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            ) { Text("Search") }
        }
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp))
                Text("Searching subtitles…", color = AppColors.TextDim)
            }
        }
        error?.let { Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall) }
        LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(results, key = { it.id }) { item ->
                val busy = downloadingId == item.id
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(AppColors.SurfaceHigh)
                        .clickable(enabled = downloadingId == null) {
                            downloadingId = item.id
                            error = null
                            scope.launch {
                                runCatching { subs.downloadAndAttach(item) }
                                    .onSuccess {
                                        downloadingId = null
                                        onAttached()
                                    }
                                    .onFailure {
                                        downloadingId = null
                                        error = it.message ?: "Download failed"
                                    }
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.releaseName, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        val meta = buildList {
                            if (item.exactHashMatch) add("Exact match")
                            add(item.provider.label)
                            add(item.language.uppercase())
                            if (item.hearingImpaired) add("HI")
                            if (item.downloads > 0) add("${item.downloads} dl")
                        }.joinToString(" · ")
                        Text(meta, color = if (item.exactHashMatch) AppColors.Accent else AppColors.TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                    if (busy) androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun TrackRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, contentDescription = null, tint = if (selected) AppColors.Accent else AppColors.TextDim)
        Spacer(Modifier.width(12.dp))
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
