package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.onClick
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.data.SavedPlaylist
import com.yarmiplaytv.data.defaultSavedPlaylistName
import com.yarmiplaytv.data.formatSavedPlaylistDate
import com.yarmiplaytv.local.FileLocalLibrary
import com.yarmiplaytv.local.LocalFile
import com.yarmiplaytv.local.LocalMatcher
import com.yarmiplaytv.media.ResolveResult
import com.yarmiplaytv.sync.PlaylistEdits
import com.yarmiplaytv.sync.TrustedDomains
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.Filenames
import com.yarmiplaytv.ui.player.sizeWarning
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.LocalClassicChrome
import java.awt.datatransfer.StringSelection
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.awt.Toolkit
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ROW_MIN = 56.dp
private val COMPACT_ROW_MIN = 30.dp
private val THUMB_W = 80.dp
private val THUMB_H = 45.dp
/** Below this width the playlist's action labels don't fit beside each other, so the buttons show icons only. */
private val SAVED_ACTIONS_ICON_ONLY_BELOW = 248.dp
/** Save and Load share a width so the pair lines up whatever the label. */
private val SAVED_LABEL_W = 96.dp
private val SAVED_ICON_W = 48.dp

internal enum class PlaylistSourceKind { LOCAL, JELLYFIN, PLEX, URL, UNKNOWN }

internal data class PlaylistRowMeta(
    val source: PlaylistSourceKind = PlaylistSourceKind.UNKNOWN,
    val durationSeconds: Double? = null,
    val thumb: Any? = null,
    val localFile: LocalFile? = null,
)

internal fun formatPlaylistDuration(seconds: Double?): String? {
    if (seconds == null || seconds <= 0.0 || !seconds.isFinite()) return null
    val total = seconds.toInt()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

internal fun playlistSourceLabel(kind: PlaylistSourceKind): String = when (kind) {
    PlaylistSourceKind.LOCAL -> "Local"
    PlaylistSourceKind.JELLYFIN -> "Jellyfin"
    PlaylistSourceKind.PLEX -> "Plex"
    PlaylistSourceKind.URL -> "URL"
    PlaylistSourceKind.UNKNOWN -> ""
}

internal fun playlistSourceHint(kind: PlaylistSourceKind): String = when (kind) {
    PlaylistSourceKind.LOCAL -> "Plays from your media folders"
    PlaylistSourceKind.JELLYFIN -> "Resolves on Jellyfin when picked"
    PlaylistSourceKind.PLEX -> "Resolves on Plex when picked"
    PlaylistSourceKind.URL -> "Direct stream URL"
    PlaylistSourceKind.UNKNOWN -> ""
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun DesktopPlaylist(container: AppContainer, modifier: Modifier) {
    val room by container.sync.roomView.collectAsState()
    val settings by container.settings.collectAsState()
    val localFiles by container.local.files.collectAsState()
    val nowPlaying by container.playlist.nowPlaying.collectAsState()
    val canUndo by container.playlist.shared.canUndo.collectAsState()
    val mediaSource by container.mediaSource.collectAsState()
    val shared = container.playlist.shared
    val playlist = room.playlist
    val savedPlaylists by container.settingsStore.savedPlaylists.collectAsState(emptyList())
    var selected by remember { mutableStateOf(emptySet<Int>()) }
    var anchor by remember { mutableStateOf<Int?>(null) }
    var addingUrls by remember { mutableStateOf(false) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var contextIndex by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    var showingSaved by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf("") }
    var renamingId by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val listFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    LaunchedEffect(playlist) {
        selected = selected.filter { it in playlist.indices }.toSet()
        if (anchor != null && anchor !in playlist.indices) anchor = selected.minOrNull()
    }
    val localIndex by produceState<LocalMatcher.Index?>(null, localFiles) {
        value = withContext(Dispatchers.Default) { LocalMatcher.Index(localFiles) }
    }
    // Until the local index is ready, treat every entry as available so rows don't flash italic.
    val availabilityKnown = localIndex != null
    val available = remember(playlist, localIndex) {
        localIndex?.let { index -> playlist.map { container.playlist.isAvailable(it, index) } }.orEmpty()
    }
    val doubleClickMs = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val lastClick = remember { LastClick() }
    val options = settings.sync
    val peerDurations = remember(room.users) {
        buildMap {
            for (user in room.users) {
                val info = user.file ?: continue
                if (info.duration > 0) put(Filenames.baseName(info.name).lowercase(), info.duration)
            }
        }
    }

    fun saveOptions(sharedPlaylists: Boolean = options.sharedPlaylists, loop: Boolean = options.loopPlaylist, single: Boolean = options.loopSingleFile) {
        container.scope.launch { container.settingsStore.savePlaylistOptions(sharedPlaylists, loop, single) }
    }
    fun addPaths(paths: List<java.nio.file.Path>, at: Int? = null) =
        container.playlist.addLocalFilesToRoomPlaylist(paths.flatMap(DesktopDialogs::videosIn).map(FileLocalLibrary::uriOf), at)
    fun removeSelected() {
        if (selected.isEmpty()) return
        shared.remove(selected)
        selected = emptySet()
        anchor = null
    }
    fun play(index: Int) {
        if (index in playlist.indices) container.playlist.selectIndex(index)
    }
    fun addCurrent() {
        val name = nowPlaying?.fileName?.takeIf { it.isNotBlank() } ?: return
        container.playlist.addFilenameToRoomPlaylist(name)
    }

    var dropAt by remember { mutableStateOf<Int?>(null) }
    var listCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val density by rememberUpdatedState(LocalDensity.current.density)
    val drop = remember(container) {
        object : DragAndDropTarget {
            fun indexAt(event: DragAndDropEvent): Int {
                val count = container.sync.room.value.playlist.size
                val coords = listCoords?.takeIf { it.isAttached } ?: return count
                val pointerY = when (val native = event.nativeEvent) {
                    is DropTargetDragEvent -> native.location.y
                    is DropTargetDropEvent -> native.location.y
                    else -> return count
                }
                val y = pointerY * density - coords.positionInRoot().y
                return playlistDropIndex(y, coords.size.height, listState.layoutInfo.visibleItemsInfo, count)
            }
            override fun onEntered(event: DragAndDropEvent) { dropAt = indexAt(event) }
            override fun onMoved(event: DragAndDropEvent) { dropAt = indexAt(event) }
            override fun onExited(event: DragAndDropEvent) { dropAt = null }
            override fun onEnded(event: DragAndDropEvent) { dropAt = null }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val at = indexAt(event)
                dropAt = null
                val paths = (event.dragData() as? DragData.FilesList)?.readFiles().orEmpty()
                    .mapNotNull { runCatching { Paths.get(URI(it)) }.getOrNull() }
                if (paths.isEmpty()) return false
                addPaths(paths, at)
                return true
            }
        }
    }
    val connected = room.status == ConnectionStatus.CONNECTED
    val chrome = LocalClassicChrome.current
    val canAddCurrent = nowPlaying?.fileName?.let { name ->
        name.isNotBlank() && playlist.none { Filenames.same(it, name) }
    } == true

    LaunchedEffect(room.playlistIndex, chrome) {
        if (chrome) return@LaunchedEffect
        val idx = room.playlistIndex?.takeIf { it in playlist.indices } ?: return@LaunchedEffect
        listState.animateScrollToItem(idx)
    }

    Column(
        modifier.fillMaxWidth().then(
            if (connected && !chrome) {
                Modifier.dragAndDropTarget(shouldStartDragAndDrop = { it.dragData() is DragData.FilesList }, target = drop)
            } else {
                Modifier
            }
        ),
    ) {
        if (!connected) {
            Text(
                "Join a Syncplay room to use the shared playlist.",
                color = AppColors.TextDim,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(20.dp),
            )
            return@Column
        }
        if (!options.sharedPlaylists && !chrome) {
            Row(
                Modifier.fillMaxWidth().background(AppColors.NotReady.copy(alpha = 0.15f)).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Shared playlists are off: you won't follow the room's picks.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton({ saveOptions(sharedPlaylists = true) }) { Text("Turn on") }
            }
        }
        if (!chrome) Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Tools wrap onto a second line on a narrow panel instead of squeezing what follows them.
            FlowRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ToolButton(Icons.Filled.Add, "Add videos") { addPaths(DesktopDialogs.pickVideos()) }
                ToolButton(Icons.Filled.CreateNewFolder, "Add the videos in a folder") {
                    DesktopDialogs.pickFolder("Add the videos in a folder")?.let { addPaths(listOf(it)) }
                }
                ToolButton(Icons.Filled.Link, "Add URLs") { addingUrls = !addingUrls }
                ToolButton(Icons.AutoMirrored.Filled.PlaylistAdd, "Add current", enabled = canAddCurrent) { addCurrent() }
                Box {
                    var open by remember { mutableStateOf(false) }
                    ToolButton(Icons.Filled.Shuffle, "Shuffle", enabled = playlist.size > 1) { open = true }
                    DropdownMenu(open, { open = false }) {
                        DropdownMenuItem({ Text("Shuffle what's left") }, { open = false; shared.shuffle(entire = false) })
                        DropdownMenuItem({ Text("Shuffle everything") }, { open = false; shared.shuffle(entire = true) })
                    }
                }
                ToolButton(Icons.Filled.SortByAlpha, "Sort A to Z", enabled = playlist.size > 1) { shared.sortAlphabetically() }
                ToolButton(Icons.AutoMirrored.Filled.Undo, "Undo (Ctrl+Z)", enabled = canUndo) { shared.undo() }
                if (selected.isNotEmpty()) {
                    ToolButton(Icons.Filled.Remove, "Remove selected (${selected.size})") { removeSelected() }
                }
            }
            if (playlist.isNotEmpty()) {
                StableTooltip(tooltip = { Tooltip("Empty playlist") }) {
                    IconButton({ confirmEmpty = true }, Modifier.testTag("playlist_empty")) {
                        Icon(Icons.Filled.Delete, contentDescription = "Empty playlist", tint = AppColors.Error)
                    }
                }
            }
            Box {
                var open by remember { mutableStateOf(false) }
                ToolButton(Icons.Filled.MoreVert, "Playlist options") { open = true }
                DropdownMenu(open, { open = false }) {
                    CheckItem("Loop at end of playlist", options.loopPlaylist) { saveOptions(loop = !options.loopPlaylist) }
                    CheckItem("Loop single file", options.loopSingleFile) { saveOptions(single = !options.loopSingleFile) }
                    CheckItem("Enable shared playlists", options.sharedPlaylists) { saveOptions(sharedPlaylists = !options.sharedPlaylists) }
                    HorizontalDivider()
                    DropdownMenuItem({ Text("Export playlist to file…") }, {
                        open = false
                        DesktopDialogs.savePlaylist("${room.room.replace(Regex("[\\\\/:*?\"<>|]"), "-")}.txt")?.let { path ->
                            runCatching { Files.writeString(path, PlaylistEdits.format(playlist)) }
                                .onSuccess { container.sync.postLocal("Exported the playlist to ${path.fileName}") }
                                .onFailure { container.sync.postLocal("Couldn't export the playlist: ${it.message}", isError = true) }
                        }
                    }, enabled = playlist.isNotEmpty())
                    DropdownMenuItem({ Text("Import playlist from file…") }, {
                        open = false
                        DesktopDialogs.openPlaylist()?.let { path ->
                            runCatching { PlaylistEdits.parse(Files.readString(path)) }
                                .onSuccess { shared.replace(it); container.sync.postLocal("Imported ${it.size} entries from ${path.fileName}") }
                                .onFailure { container.sync.postLocal("Couldn't read the playlist: ${it.message}", isError = true) }
                        }
                    })
                }
            }
        }
        // One row under the tools: the episode actions on the left, the saved playlists on the right. On a narrow
        // panel the saved-playlist pair wraps under the episode pair rather than squeezing it.
        val episodeActions = nowPlaying?.episode != null && !room.followsOperators
        if (!chrome) BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp)) {
            val iconOnly = maxWidth < SAVED_ACTIONS_ICON_ONLY_BELOW
            FlowRow(
                Modifier.fillMaxWidth().testTag("playlist_actions_row"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (episodeActions) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("playlist_queue_row")) {
                        PlaylistActionButton(
                            Icons.Filled.SkipNext,
                            "Next episode",
                            iconOnly,
                            tooltip = "Queue the next episode of what's playing",
                            tag = "playlist_queue_next",
                            accent = true,
                        ) { container.playlist.queueNextEpisodeForCurrent() }
                        PlaylistActionButton(
                            Icons.AutoMirrored.Filled.PlaylistAdd,
                            "Rest of season",
                            iconOnly,
                            tooltip = "Queue the rest of this season",
                            tag = "playlist_queue_season",
                            accent = true,
                        ) { container.playlist.queueRestOfSeasonForCurrent() }
                    }
                    Spacer(Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlaylistActionButton(
                        Icons.Filled.Bookmarks,
                        "Save",
                        iconOnly,
                        tooltip = "Save this playlist to load later",
                        tag = "playlist_Save playlist",
                        enabled = playlist.isNotEmpty(),
                        modifier = Modifier.width(if (iconOnly) SAVED_ICON_W else SAVED_LABEL_W),
                        fill = true,
                    ) {
                        saveName = defaultSavedPlaylistName(playlist)
                        saving = !saving
                        if (saving) showingSaved = false
                    }
                    PlaylistActionButton(
                        Icons.Filled.Folder,
                        "Load",
                        iconOnly,
                        tooltip = "Load a saved playlist",
                        tag = "playlist_Load playlist",
                        modifier = Modifier.width(if (iconOnly) SAVED_ICON_W else SAVED_LABEL_W),
                        fill = true,
                    ) {
                        showingSaved = !showingSaved
                        if (showingSaved) saving = false
                    }
                }
            }
        }
        if (saving) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = saveName,
                    onValueChange = { saveName = it },
                    label = { Text("Playlist name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("playlist_save_name"),
                )
                Button(
                    onClick = {
                        if (saveName.isNotBlank() && playlist.isNotEmpty()) {
                            scope.launch {
                                container.settingsStore.savePlaylist(saveName, playlist)
                                saving = false
                                showingSaved = true
                                container.sync.postLocal("Saved playlist \"$saveName\" (${playlist.size} entries)")
                            }
                        }
                    },
                    enabled = saveName.isNotBlank(),
                    modifier = Modifier.testTag("playlist_save_confirm"),
                ) { Text("Save") }
                TextButton({ saving = false }) { Text("Cancel") }
            }
        }
        if (showingSaved) {
            SavedPlaylistsBox(
                savedPlaylists = savedPlaylists,
                renamingId = renamingId,
                renameText = renameText,
                onRenameText = { renameText = it },
                onStartRename = { sp -> renamingId = sp.id; renameText = sp.name },
                onConfirmRename = { id ->
                    scope.launch {
                        if (container.settingsStore.renameSavedPlaylist(id, renameText)) {
                            renamingId = null
                        }
                    }
                },
                onCancelRename = { renamingId = null },
                onAdd = { shared.add(it.entries) },
                onReplace = { shared.replace(it.entries) },
                onDelete = { scope.launch { container.settingsStore.deleteSavedPlaylist(it) } },
                onClose = { showingSaved = false; renamingId = null },
            )
        }
        if (addingUrls) {
            UrlField(
                onAdd = { text -> container.playlist.addUrlsToRoomPlaylist(text.split(Regex("\\s+"))) > 0 },
                onClose = { addingUrls = false },
            )
        }
        if (confirmEmpty) {
            AlertDialog(
                onDismissRequest = { confirmEmpty = false },
                title = { Text("Empty the playlist?") },
                text = { Text("Remove every entry from this room's shared playlist. Everyone in the room sees the change. Undo brings the list back.") },
                confirmButton = {
                    TextButton({ confirmEmpty = false; shared.clear(); selected = emptySet(); anchor = null }, Modifier.testTag("playlist_empty_confirm")) {
                        Text("Empty playlist")
                    }
                },
                dismissButton = { TextButton({ confirmEmpty = false }) { Text("Cancel") } },
            )
        }

        if (!chrome && playlist.isEmpty()) {
            Text(
                "The playlist is empty. Add videos, a folder or URLs, or drop videos or folders here.",
                color = AppColors.TextDim,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(20.dp),
            )
        }

        if (chrome) {
            ClassicSyncplayPlaylist(
                container = container,
                playlist = playlist,
                playlistIndex = room.playlistIndex,
                available = available,
                availabilityKnown = availabilityKnown,
                localIndex = localIndex,
                enabled = options.sharedPlaylists,
                canUndo = canUndo,
                loop = options.loopPlaylist,
                loopSingle = options.loopSingleFile,
                episodeActions = episodeActions,
                onPlay = ::play,
                onToggleLoop = { saveOptions(loop = !options.loopPlaylist) },
                onToggleSingle = { saveOptions(single = !options.loopSingleFile) },
                onAddUrls = { addingUrls = true },
                onEmpty = { confirmEmpty = true },
                onSaveNamed = {
                    saveName = defaultSavedPlaylistName(playlist)
                    saving = true
                    showingSaved = false
                },
                onLoadSaved = {
                    showingSaved = true
                    saving = false
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
        var dragFrom by remember { mutableStateOf<Int?>(null) }
        var dragOffset by remember { mutableFloatStateOf(0f) }
        val dropLine = AppColors.Accent
        if (!chrome) LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("playlist_list")
                .padding(horizontal = 4.dp)
                .onGloballyPositioned { listCoords = it }
                .background(if (dropAt != null) dropLine.copy(alpha = 0.06f) else Color.Transparent)
                .drawWithContent {
                    drawContent()
                    val at = dropAt ?: return@drawWithContent
                    val rows = listState.layoutInfo.visibleItemsInfo
                    val y = rows.firstOrNull { it.index == at }?.offset?.toFloat()
                        ?: rows.lastOrNull()?.let { (it.offset + it.size).toFloat() } ?: 0f
                    val thickness = 2.dp.toPx()
                    val inset = 8.dp.toPx()
                    drawRect(
                        dropLine,
                        topLeft = Offset(inset, (y - thickness / 2).coerceIn(0f, size.height - thickness)),
                        size = Size(size.width - 2 * inset, thickness),
                    )
                }
                .focusRequester(listFocus).focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val ctrl = event.isCtrlPressed || event.isMetaPressed
                    when {
                        event.key == Key.Delete || event.key == Key.Backspace -> { removeSelected(); true }
                        event.isAltPressed && event.key == Key.DirectionUp -> {
                            selected = shared.shift(selected, -1); true
                        }
                        event.isAltPressed && event.key == Key.DirectionDown -> {
                            selected = shared.shift(selected, 1); true
                        }
                        ctrl && event.key == Key.Z -> { shared.undo(); true }
                        ctrl && event.key == Key.A -> { selected = playlist.indices.toSet(); true }
                        event.key == Key.Enter || event.key == Key.NumPadEnter -> {
                            selected.minOrNull()?.let(::play); true
                        }
                        event.key == Key.MoveHome -> {
                            if (playlist.isEmpty()) return@onPreviewKeyEvent true
                            selected = setOf(0).also { anchor = 0 }
                            container.scope.launch { listState.animateScrollToItem(0) }
                            true
                        }
                        event.key == Key.MoveEnd -> {
                            if (playlist.isEmpty()) return@onPreviewKeyEvent true
                            val last = playlist.lastIndex
                            selected = setOf(last).also { anchor = last }
                            container.scope.launch { listState.animateScrollToItem(last) }
                            true
                        }
                        event.key == Key.DirectionUp || event.key == Key.DirectionDown -> {
                            if (playlist.isEmpty()) return@onPreviewKeyEvent true
                            val from = anchor ?: selected.minOrNull() ?: -1
                            val to = (from + if (event.key == Key.DirectionUp) -1 else 1).coerceIn(0, playlist.lastIndex)
                            selected = if (event.isShiftPressed && anchor != null) rangeOf(anchor!!, to) else setOf(to).also { anchor = to }
                            container.scope.launch { listState.animateScrollToItem(to) }
                            true
                        }
                        else -> false
                    }
                },
        ) {
            itemsIndexed(playlist, key = { index, file -> "$index:$file" }) { index, file ->
                val dragging = dragFrom == index
                val meta = rememberPlaylistRowMeta(container, file, localIndex, peerDurations, mediaSource)
                Box {
                    PlaylistRow(
                        index = index,
                        file = file,
                        current = index == room.playlistIndex,
                        selected = index in selected,
                        available = if (availabilityKnown) available.getOrElse(index) { true } else true,
                        sizeWarning = room.sizeWarning(file),
                        meta = meta,
                        compact = settings.compactPlaylist,
                        modifier = Modifier
                            .zIndexSafe(dragging)
                            .graphicsLayer {
                                translationY = if (dragging) dragOffset else 0f
                                alpha = if (dragging) 0.92f else 1f
                            }
                            .onPointerEvent(PointerEventType.Press) { ev ->
                                if (ev.button == PointerButton.Secondary) {
                                    listFocus.requestFocus()
                                    if (index !in selected) {
                                        selected = setOf(index)
                                        anchor = index
                                    }
                                    contextIndex = index
                                }
                            }
                            .onClick(keyboardModifiers = { isCtrlPressed || isMetaPressed }) {
                                listFocus.requestFocus()
                                selected = if (index in selected) selected - index else selected + index
                                anchor = index
                            }
                            .onClick(keyboardModifiers = { isShiftPressed }) {
                                listFocus.requestFocus()
                                selected = rangeOf(anchor ?: index, index)
                            }
                            .onClick(keyboardModifiers = { !isCtrlPressed && !isMetaPressed && !isShiftPressed }) {
                                listFocus.requestFocus()
                                selected = setOf(index)
                                anchor = index
                                if (lastClick.isSecond(index, doubleClickMs)) play(index)
                            }
                            .pointerInput(index, playlist.size) {
                                detectDragGestures(
                                    onDragStart = { dragFrom = index; dragOffset = 0f },
                                    onDragEnd = {
                                        val to = playlistDragTarget(index, dragOffset, listState.layoutInfo.visibleItemsInfo, playlist.lastIndex)
                                        if (to != index) {
                                            shared.move(index, to)
                                            selected = setOf(to)
                                            anchor = to
                                        }
                                        dragFrom = null
                                        dragOffset = 0f
                                    },
                                    onDragCancel = { dragFrom = null; dragOffset = 0f },
                                    onDrag = { change, amount -> change.consume(); dragOffset += amount.y },
                                )
                            },
                    )
                    DropdownMenu(contextIndex == index, { contextIndex = null }) {
                        DropdownMenuItem({ Text("Play now") }, { contextIndex = null; play(index) })
                        DropdownMenuItem({ Text("Remove") }, {
                            contextIndex = null
                            val remove = if (index in selected && selected.size > 1) selected else setOf(index)
                            shared.remove(remove)
                            selected = emptySet()
                            anchor = null
                        })
                        DropdownMenuItem(
                            { Text("Move up") },
                            { contextIndex = null; selected = shared.shift(setOf(index), -1); anchor = selected.minOrNull() },
                            enabled = index > 0,
                        )
                        DropdownMenuItem(
                            { Text("Move down") },
                            { contextIndex = null; selected = shared.shift(setOf(index), 1); anchor = selected.minOrNull() },
                            enabled = index < playlist.lastIndex,
                        )
                        DropdownMenuItem({ Text("Copy name") }, {
                            contextIndex = null
                            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(file), null)
                        })
                    }
                }
            }
        }
        if (!chrome) when {
            dropAt != null -> Text(
                if (dropAt!! < playlist.size) "Release to insert at the line" else "Release to add at the end",
                color = AppColors.Accent,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("playlist_drop_hint"),
            )
            playlist.isNotEmpty() -> Text(
                buildString {
                    append(if (playlist.size == 1) "1 entry" else "${playlist.size} entries")
                    if (selected.isNotEmpty()) append(" · ${selected.size} selected")
                    append(" · Double-click plays · Del removes · drag or Alt+↑↓ moves")
                },
                color = AppColors.TextDim,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

/**
 * Syncplay 1.7's playlist: a plain list (the current file marked with a bullet), drag to reorder, and the
 * right-click menu. The toolbar the other themes use is not drawn. YarmiplayTV's extra playlist actions sit at
 * the bottom of that menu.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun ClassicSyncplayPlaylist(
    container: AppContainer,
    playlist: List<String>,
    playlistIndex: Int?,
    available: List<Boolean>,
    availabilityKnown: Boolean,
    localIndex: LocalMatcher.Index?,
    enabled: Boolean,
    canUndo: Boolean,
    loop: Boolean,
    loopSingle: Boolean,
    episodeActions: Boolean,
    onPlay: (Int) -> Unit,
    onToggleLoop: () -> Unit,
    onToggleSingle: () -> Unit,
    onAddUrls: () -> Unit,
    onEmpty: () -> Unit,
    onSaveNamed: () -> Unit,
    onLoadSaved: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shared = container.playlist.shared
    val listState = rememberLazyListState()
    val listFocus = remember { FocusRequester() }
    val doubleClickMs = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val lastClick = remember { LastClick() }
    var selected by remember { mutableStateOf(emptySet<Int>()) }
    var anchor by remember { mutableStateOf<Int?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var menuIndex by remember { mutableStateOf<Int?>(null) }
    var editing by remember { mutableStateOf<String?>(null) }
    var mediaDirs by remember { mutableStateOf<String?>(null) }
    var trustedText by remember { mutableStateOf<String?>(null) }
    var dragFrom by remember { mutableStateOf<Int?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var listCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var dropAt by remember { mutableStateOf<Int?>(null) }
    val density by rememberUpdatedState(LocalDensity.current.density)
    LaunchedEffect(playlist) {
        selected = selected.filter { it in playlist.indices }.toSet()
        if (anchor != null && anchor !in playlist.indices) anchor = selected.minOrNull()
    }
    LaunchedEffect(playlistIndex) {
        val idx = playlistIndex?.takeIf { it in playlist.indices } ?: return@LaunchedEffect
        listState.animateScrollToItem(idx)
    }
    fun localFile(name: String): File? {
        val uri = localIndex?.find(name)?.file?.uri ?: return null
        return runCatching { Paths.get(URI(uri)).toFile() }.getOrNull()?.takeIf { it.isFile }
    }
    fun openMenu(index: Int?) {
        if (!enabled) return
        listFocus.requestFocus()
        menuIndex = index
        menuOpen = true
    }
    val drop = remember(container, enabled) {
        object : DragAndDropTarget {
            fun indexAt(event: DragAndDropEvent): Int {
                val count = container.sync.room.value.playlist.size
                val coords = listCoords?.takeIf { it.isAttached } ?: return count
                val pointerY = when (val native = event.nativeEvent) {
                    is DropTargetDragEvent -> native.location.y
                    is DropTargetDropEvent -> native.location.y
                    else -> return count
                }
                val y = pointerY * density - coords.positionInRoot().y
                return playlistDropIndex(y, coords.size.height, listState.layoutInfo.visibleItemsInfo, count)
            }
            override fun onEntered(event: DragAndDropEvent) { if (enabled) dropAt = indexAt(event) }
            override fun onMoved(event: DragAndDropEvent) { if (enabled) dropAt = indexAt(event) }
            override fun onExited(event: DragAndDropEvent) { dropAt = null }
            override fun onEnded(event: DragAndDropEvent) { dropAt = null }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                if (!enabled) return false
                val at = indexAt(event)
                dropAt = null
                val paths = (event.dragData() as? DragData.FilesList)?.readFiles().orEmpty()
                    .mapNotNull { runCatching { Paths.get(URI(it)) }.getOrNull() }
                if (paths.isEmpty()) return false
                container.playlist.addLocalFilesToRoomPlaylist(paths.flatMap(DesktopDialogs::videosIn).map(FileLocalLibrary::uriOf), at)
                return true
            }
        }
    }
    val ink = classicText()
    val missingColor = classicMissing()
    val untrustedColor = classicUntrusted()
    val highlight = classicHighlight()
    val highlightInk = classicHighlightText()
    // Syncplay paints a file this client has open in the normal text colour, even when it is not in a media
    // directory. A file that cannot be found is red (dark: #E94F64). An untrusted URL is purple. The bullet marks
    // the current entry and does not change its colour.
    val openName by container.playlist.nowPlaying.collectAsState()
    Box(
        modifier
            .then(if (enabled) Modifier.dragAndDropTarget(shouldStartDragAndDrop = { it.dragData() is DragData.FilesList }, target = drop) else Modifier)
            .onPointerEvent(PointerEventType.Press, pass = PointerEventPass.Final) { ev ->
                if (!enabled || ev.button != PointerButton.Secondary) return@onPointerEvent
                if (ev.changes.any { it.isConsumed }) return@onPointerEvent
                openMenu(null)
            },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("playlist_list")
                .onGloballyPositioned { listCoords = it }
                .drawWithContent {
                    drawContent()
                    val at = dropAt ?: return@drawWithContent
                    val rows = listState.layoutInfo.visibleItemsInfo
                    val y = rows.firstOrNull { it.index == at }?.offset?.toFloat()
                        ?: rows.lastOrNull()?.let { (it.offset + it.size).toFloat() } ?: 0f
                    val thickness = 1.dp.toPx()
                    drawRect(ink, topLeft = Offset(0f, (y - thickness / 2).coerceAtLeast(0f)), size = Size(size.width, thickness))
                }
                .focusRequester(listFocus).focusable()
                .onPreviewKeyEvent { event ->
                    if (!enabled || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Delete, Key.Backspace -> {
                            if (selected.isNotEmpty()) {
                                shared.remove(selected)
                                selected = emptySet()
                                anchor = null
                            }
                            true
                        }
                        Key.Enter, Key.NumPadEnter -> {
                            selected.minOrNull()?.let(onPlay)
                            true
                        }
                        else -> false
                    }
                },
        ) {
            if (playlist.isEmpty()) {
                item {
                    Text(
                        "Drag file here to add it to the shared playlist.",
                        color = if (enabled) ink else Color(0xFF808080),
                        fontSize = 13.sp,
                        fontStyle = FontStyle.Italic,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 22.dp).padding(horizontal = 4.dp, vertical = 1.dp)
                            .onPointerEvent(PointerEventType.Press) { ev ->
                                if (ev.button == PointerButton.Secondary) {
                                    ev.changes.forEach { it.consume() }
                                    openMenu(null)
                                }
                            },
                    )
                }
            }
            itemsIndexed(playlist, key = { index, file -> "$index:$file" }) { index, file ->
                val current = index == playlistIndex
                val rowSelected = index in selected
                val untrusted = Filenames.isUrl(file) && !TrustedDomains.isTrusted(file, container.settings.value.trustedDomains)
                val openedHere = openName?.fileName?.let { Filenames.same(it, file) } == true
                val missing = !openedHere && availabilityKnown && available.getOrElse(index) { true }.not()
                val dragging = dragFrom == index
                val color = when {
                    !enabled -> Color(0xFF808080)
                    rowSelected -> highlightInk
                    untrusted -> untrustedColor
                    missing -> missingColor
                    else -> ink
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .zIndexSafe(dragging)
                        .graphicsLayer { translationY = if (dragging) dragOffset else 0f }
                        .heightIn(min = 22.dp)
                        .background(if (enabled && rowSelected) highlight else Color.Transparent)
                        .padding(start = 4.dp, end = 4.dp, top = 1.dp, bottom = 1.dp)
                        .then(if (!enabled) Modifier else Modifier
                            .onPointerEvent(PointerEventType.Press) { ev ->
                                if (ev.button == PointerButton.Secondary) {
                                    ev.changes.forEach { it.consume() }
                                    listFocus.requestFocus()
                                    if (index !in selected) {
                                        selected = setOf(index)
                                        anchor = index
                                    }
                                    openMenu(index)
                                }
                            }
                            .onClick(keyboardModifiers = { isCtrlPressed || isMetaPressed }) {
                                listFocus.requestFocus()
                                selected = if (index in selected) selected - index else selected + index
                                anchor = index
                            }
                            .onClick(keyboardModifiers = { isShiftPressed }) {
                                listFocus.requestFocus()
                                selected = rangeOf(anchor ?: index, index)
                            }
                            .onClick(keyboardModifiers = { !isCtrlPressed && !isMetaPressed && !isShiftPressed }) {
                                listFocus.requestFocus()
                                selected = setOf(index)
                                anchor = index
                                if (lastClick.isSecond(index, doubleClickMs)) onPlay(index)
                            }
                            .pointerInput(index, playlist.size) {
                                detectDragGestures(
                                    onDragStart = { dragFrom = index; dragOffset = 0f },
                                    onDragEnd = {
                                        val to = playlistDragTarget(index, dragOffset, listState.layoutInfo.visibleItemsInfo, playlist.lastIndex)
                                        if (to != index) {
                                            shared.move(index, to)
                                            selected = setOf(to)
                                            anchor = to
                                        }
                                        dragFrom = null
                                        dragOffset = 0f
                                    },
                                    onDragCancel = { dragFrom = null; dragOffset = 0f },
                                    onDrag = { change, amount -> change.consume(); dragOffset += amount.y },
                                )
                            }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (current) SilkIcon("bullet_right_grey", Modifier.padding(end = 4.dp).size(6.dp, 16.dp))
                    Text(file, color = color, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        DropdownMenu(menuOpen, { menuOpen = false }) {
            val index = menuIndex
            val file = index?.let { playlist.getOrNull(it) }
            if (index != null && file != null) {
                val currentName = container.playlist.nowPlaying.value?.fileName
                val isCurrent = currentName != null && Filenames.same(file, currentName)
                val found = localFile(file)
                if (!isCurrent && Filenames.isUrl(file)) {
                    PlaylistMenuRow("world_go", "Open media stream URL") { menuOpen = false; onPlay(index) }
                } else if (!isCurrent && found != null) {
                    PlaylistMenuRow("film_go", "Open media file") { menuOpen = false; onPlay(index) }
                }
                if (found != null) {
                    PlaylistMenuRow("folder_film", "Open folder containing this file") {
                        menuOpen = false
                        runCatching { java.awt.Desktop.getDesktop().open(found.parentFile) }
                            .onFailure { container.sync.postLocal("Couldn't open the folder: ${it.message}", isError = true) }
                    }
                }
                if (Filenames.isUrl(file) && !TrustedDomains.isTrusted(file, container.settings.value.trustedDomains)) {
                    val domain = TrustedDomains.domainOf(file)
                    if (domain != null) {
                        PlaylistMenuRow("shield_add", "Add $domain as trusted domain") {
                            menuOpen = false
                            val settings = container.settings.value
                            container.scope.launch {
                                container.settingsStore.saveTrustedDomains(settings.trustedDomains + domain, settings.onlySwitchToTrustedDomains)
                            }
                        }
                    }
                }
                PlaylistMenuRow("delete", "Remove from playlist") {
                    menuOpen = false
                    val remove = if (index in selected && selected.size > 1) selected else setOf(index)
                    shared.remove(remove)
                    selected = emptySet()
                    anchor = null
                }
                HorizontalDivider()
            }
            PlaylistMenuRow("arrow_switch", "Shuffle remaining playlist") { menuOpen = false; shared.shuffle(entire = false) }
            PlaylistMenuRow("arrow_switch", "Shuffle entire playlist") { menuOpen = false; shared.shuffle(entire = true) }
            PlaylistMenuRow("arrow_undo", "Undo last change to playlist", enabled = canUndo) { menuOpen = false; shared.undo() }
            PlaylistMenuRow("film_edit", "Edit playlist") {
                menuOpen = false
                editing = playlist.joinToString("\n")
            }
            PlaylistMenuRow("film_add", "Add file(s) to bottom of playlist") {
                menuOpen = false
                val paths = DesktopDialogs.pickVideos()
                if (paths.isNotEmpty()) container.playlist.addLocalFilesToRoomPlaylist(paths.flatMap(DesktopDialogs::videosIn).map(FileLocalLibrary::uriOf))
            }
            PlaylistMenuRow("world_add", "Add URL(s) to bottom of playlist") { menuOpen = false; onAddUrls() }
            HorizontalDivider()
            PlaylistMenuRow(null, "Load playlist from file") { menuOpen = false; loadPlaylistFile(container, shuffle = false) }
            PlaylistMenuRow(null, "Load and shuffle playlist from file") { menuOpen = false; loadPlaylistFile(container, shuffle = true) }
            PlaylistMenuRow(null, "Save playlist to file", enabled = playlist.isNotEmpty()) {
                menuOpen = false
                val room = container.sync.room.value.room
                DesktopDialogs.savePlaylist("${room.replace(Regex("[\\\\/:*?\"<>|]"), "-")}.txt")?.let { path ->
                    runCatching { Files.writeString(path, PlaylistEdits.format(playlist)) }
                        .onSuccess { container.sync.postLocal("Playlist saved as ${path.fileName}") }
                        .onFailure { container.sync.postLocal("Couldn't save the playlist: ${it.message}", isError = true) }
                }
            }
            HorizontalDivider()
            PlaylistMenuRow("film_folder_edit", "Set media directories") {
                menuOpen = false
                mediaDirs = container.local.folders.value.joinToString("\n") { folder ->
                    runCatching { Paths.get(URI(folder.uri)).toString() }.getOrElse { folder.uri }
                }
            }
            PlaylistMenuRow("shield_edit", "Set trusted domains") {
                menuOpen = false
                trustedText = container.settings.value.trustedDomains.joinToString("\n")
            }
            HorizontalDivider()
            CheckItem("Loop at end of playlist", loop) { onToggleLoop() }
            CheckItem("Loop single file", loopSingle) { onToggleSingle() }
            PlaylistMenuRow(null, "Sort A to Z", enabled = playlist.size > 1) { menuOpen = false; shared.sortAlphabetically() }
            PlaylistMenuRow(null, "Empty playlist", enabled = playlist.isNotEmpty()) { menuOpen = false; onEmpty() }
            PlaylistMenuRow(null, "Save this playlist…", enabled = playlist.isNotEmpty()) { menuOpen = false; onSaveNamed() }
            PlaylistMenuRow(null, "Load a saved playlist…") { menuOpen = false; onLoadSaved() }
            if (episodeActions) {
                PlaylistMenuRow(null, "Queue the next episode") { menuOpen = false; container.playlist.queueNextEpisodeForCurrent() }
                PlaylistMenuRow(null, "Queue the rest of this season") { menuOpen = false; container.playlist.queueRestOfSeasonForCurrent() }
            }
        }
    }
    editing?.let { text ->
        LinesDialog("Set playlist (one per line)", text, { editing = it }, { editing = null }) {
            shared.replace(PlaylistEdits.parse(text))
            editing = null
        }
    }
    mediaDirs?.let { text ->
        LinesDialog(
            "Directories to search for media (one path per line)",
            text,
            { mediaDirs = it },
            { mediaDirs = null },
            extra = {
                TextButton({
                    DesktopDialogs.pickFolder("Add folder")?.let { path ->
                        val soFar = mediaDirs.orEmpty()
                        mediaDirs = if (soFar.isBlank()) path.toString() else soFar.trimEnd() + "\n" + path
                    }
                }) { Text("Add folder") }
            },
        ) {
            val uris = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
                runCatching { FileLocalLibrary.uriOf(Paths.get(line)) }.getOrElse { line }
            }.toList()
            val current = container.local.folders.value
            current.filter { it.uri !in uris }.forEach { container.local.removeFolder(it) }
            container.local.addFolders(uris)
            mediaDirs = null
        }
    }
    trustedText?.let { text ->
        LinesDialog("Domains it is okay to automatically switch to (one per line)", text, { trustedText = it }, { trustedText = null }) {
            val domains = PlaylistEdits.parse(text)
            val only = container.settings.value.onlySwitchToTrustedDomains
            container.scope.launch { container.settingsStore.saveTrustedDomains(domains, only) }
            trustedText = null
        }
    }
}

@Composable
private fun PlaylistMenuRow(icon: String?, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        { Text(label, fontSize = 13.sp) },
        onClick,
        enabled = enabled,
        leadingIcon = if (icon == null) null else ({ SilkIcon(icon, Modifier.size(16.dp)) }),
    )
}

@Composable
private fun LinesDialog(
    title: String,
    text: String,
    onText: (String) -> Unit,
    onDismiss: () -> Unit,
    extra: @Composable (() -> Unit)? = null,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    text,
                    onText,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                    minLines = 8,
                )
                extra?.invoke()
            }
        },
        confirmButton = { TextButton(onConfirm) { Text("OK") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

private fun loadPlaylistFile(container: AppContainer, shuffle: Boolean) {
    val path = DesktopDialogs.openPlaylist() ?: return
    runCatching { PlaylistEdits.parse(Files.readString(path)).filter { !it.startsWith("#") } }
        .onSuccess { parsed ->
            val files = if (shuffle) parsed.shuffled() else parsed
            container.playlist.shared.replace(files)
            container.sync.postLocal("Imported ${files.size} entries from ${path.fileName}")
        }
        .onFailure { container.sync.postLocal("Couldn't read the playlist: ${it.message}", isError = true) }
}

@Composable
private fun rememberPlaylistRowMeta(
    container: AppContainer,
    file: String,
    localIndex: LocalMatcher.Index?,
    peerDurations: Map<String, Double>,
    mediaSource: com.yarmiplaytv.media.MediaSource?,
): PlaylistRowMeta {
    val thumbnails = container.thumbnails
    return produceState(PlaylistRowMeta(), file, localIndex, peerDurations, mediaSource, thumbnails) {
        val peer = peerDurations[Filenames.baseName(file).lowercase()]
        if (Filenames.isUrl(file)) {
            value = PlaylistRowMeta(source = PlaylistSourceKind.URL, durationSeconds = peer)
            return@produceState
        }
        val local = localIndex?.find(file)
        if (local != null) {
            val thumb = runCatching { thumbnails?.thumbnail(local.file) }.getOrNull()
            value = PlaylistRowMeta(
                source = PlaylistSourceKind.LOCAL,
                durationSeconds = peer,
                thumb = thumb,
                localFile = local.file,
            )
            return@produceState
        }
        // Wait for the local index before hitting media servers, so Local wins when both match.
        if (localIndex == null) {
            value = PlaylistRowMeta(durationSeconds = peer)
            return@produceState
        }
        val found = withContext(Dispatchers.IO) {
            runCatching { mediaSource?.findExact(file) }.getOrNull() as? ResolveResult.Found
        }
        if (found != null) {
            val key = found.playable.sourceKey.lowercase()
            val kind = when {
                "jellyfin" in key -> PlaylistSourceKind.JELLYFIN
                "plex" in key -> PlaylistSourceKind.PLEX
                mediaSource?.kind == "jellyfin" -> PlaylistSourceKind.JELLYFIN
                mediaSource?.kind == "plex" -> PlaylistSourceKind.PLEX
                else -> PlaylistSourceKind.UNKNOWN
            }
            value = PlaylistRowMeta(
                source = kind,
                durationSeconds = found.playable.durationSeconds.takeIf { it > 0 } ?: peer,
                thumb = mediaSource?.imageUrl(found.item, maxWidth = 160),
            )
        } else {
            value = PlaylistRowMeta(source = PlaylistSourceKind.UNKNOWN, durationSeconds = peer)
        }
    }.value
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlaylistActionButton(
    icon: ImageVector,
    label: String,
    iconOnly: Boolean,
    tooltip: String,
    tag: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Boolean = false,
    /** Fill [modifier]'s width (Save and Load, which are given one), rather than wrap the label. */
    fill: Boolean = false,
    onClick: () -> Unit,
) {
    StableTooltip(tooltip = { Tooltip(tooltip) }, modifier = modifier) {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = if (iconOnly) 6.dp else 12.dp, vertical = 4.dp),
            colors = if (accent) ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Accent) else ButtonDefaults.outlinedButtonColors(),
            modifier = Modifier.height(34.dp).then(if (fill) Modifier.fillMaxWidth() else Modifier).testTag(tag),
        ) {
            if (iconOnly) {
                Icon(icon, contentDescription = label, modifier = Modifier.size(18.dp))
            } else {
                Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SavedPlaylistsBox(
    savedPlaylists: List<SavedPlaylist>,
    renamingId: String?,
    renameText: String,
    onRenameText: (String) -> Unit,
    onStartRename: (SavedPlaylist) -> Unit,
    onConfirmRename: (String) -> Unit,
    onCancelRename: () -> Unit,
    onAdd: (SavedPlaylist) -> Unit,
    onReplace: (SavedPlaylist) -> Unit,
    onDelete: (String) -> Unit,
    onClose: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .background(AppColors.SurfaceHigh, RoundedCornerShape(10.dp))
            .padding(12.dp)
            .testTag("playlist_saved_box"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Saved playlists", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
            TextButton(onClose) { Text("Close") }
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
                                onValueChange = onRenameText,
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("playlist_rename_${sp.id}"),
                            )
                            Button(
                                onClick = { onConfirmRename(sp.id) },
                                enabled = renameText.isNotBlank(),
                                modifier = Modifier.testTag("playlist_rename_confirm_${sp.id}"),
                            ) { Text("Rename") }
                            TextButton(onCancelRename) { Text("Cancel") }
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
                                FilledTonalButton(
                                    onClick = { onAdd(sp) },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                ) { Text("Add") }
                                Button(
                                    onClick = { onReplace(sp) },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                ) { Text("Replace") }
                                TextButton(onClick = { onStartRename(sp) }) { Text("Rename") }
                                IconButton(
                                    onClick = { onDelete(sp.id) },
                                    modifier = Modifier.size(32.dp).testTag("playlist_delete_saved_${sp.id}"),
                                ) { Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = AppColors.TextDim) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun PlaylistRow(
    index: Int,
    file: String,
    current: Boolean,
    selected: Boolean,
    available: Boolean,
    sizeWarning: String?,
    meta: PlaylistRowMeta,
    compact: Boolean,
    modifier: Modifier,
) {
    val accent = AppColors.Accent
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val background = when {
        selected -> accent.copy(alpha = 0.28f)
        current -> accent.copy(alpha = 0.14f)
        hovered -> AppColors.SurfaceHigh.copy(alpha = 0.55f)
        else -> Color.Transparent
    }
    val title = Filenames.baseName(file)
    val showPath = file != title
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) COMPACT_ROW_MIN else ROW_MIN)
            .padding(horizontal = 4.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(8.dp))
            .hoverable(hover)
            .background(background)
            .drawWithContent {
                drawContent()
                if (current) {
                    drawRect(accent, topLeft = Offset.Zero, size = Size(3.dp.toPx(), size.height))
                }
            }
            .padding(start = 8.dp, end = 10.dp, top = if (compact) 3.dp else 7.dp, bottom = if (compact) 3.dp else 7.dp)
            .testTag("playlist_row_$index"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
    ) {
        if (compact) {
            // One line: the number (or the play mark), the name, then the same chips as the full row.
            Box(Modifier.width(24.dp), contentAlignment = Alignment.CenterStart) {
                if (current) {
                    Icon(Icons.Filled.PlayArrow, "Playing", tint = accent, modifier = Modifier.size(16.dp).testTag("playlist_now_$index"))
                } else {
                    Text("${index + 1}", color = AppColors.TextDim, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }
            StableTooltip(tooltip = { Tooltip(file) }, modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                    fontStyle = if (available) FontStyle.Normal else FontStyle.Italic,
                    color = if (available) AppColors.Text else AppColors.TextDim,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().testTag("playlist_title_$index"),
                )
            }
            PlaylistRowChips(index, available, sizeWarning, meta)
            return@Row
        }
        Box(
            Modifier.size(THUMB_W, THUMB_H).clip(RoundedCornerShape(5.dp)).background(AppColors.SurfaceHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Movie, null, tint = AppColors.TextDim, modifier = Modifier.size(18.dp))
            when (val thumb = meta.thumb) {
                is File -> AsyncImage(thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                is String -> AsyncImage(thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            StableTooltip(tooltip = { Tooltip(file) }) {
                Text(
                    title,
                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
                    fontStyle = if (available) FontStyle.Normal else FontStyle.Italic,
                    color = if (available) AppColors.Text else AppColors.TextDim,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = true,
                    modifier = Modifier.fillMaxWidth().testTag("playlist_title_$index"),
                )
            }
            if (showPath) {
                Text(
                    file,
                    color = AppColors.TextDim,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (current) {
                        Icon(Icons.Filled.PlayArrow, "Playing", tint = accent, modifier = Modifier.size(16.dp))
                    } else {
                        Text(
                            "${index + 1}",
                            color = AppColors.TextDim,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                    if (current) {
                        Text(
                            "Now",
                            color = AppColors.OnAccent,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(accent)
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                .testTag("playlist_now_$index"),
                        )
                    }
                }
                PlaylistRowChips(index, available, sizeWarning, meta)
            }
        }
    }
}

/** What follows an entry's name: where it plays from, its length, and why it may not play the same here. */
@Composable
private fun PlaylistRowChips(index: Int, available: Boolean, sizeWarning: String?, meta: PlaylistRowMeta) {
    val accent = AppColors.Accent
    val source = playlistSourceLabel(meta.source)
    if (source.isNotEmpty()) {
        StableTooltip(tooltip = { Tooltip(playlistSourceHint(meta.source)) }) {
            Text(
                source,
                color = accent,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(accent.copy(alpha = 0.12f))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
                    .testTag("playlist_source_$index"),
            )
        }
    }
    formatPlaylistDuration(meta.durationSeconds)?.let { dur ->
        Text(
            dur,
            color = AppColors.TextDim,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            modifier = Modifier.testTag("playlist_duration_$index"),
        )
    }
    if (sizeWarning != null) {
        StableTooltip(tooltip = { Tooltip(sizeWarning) }) {
            Icon(Icons.Filled.Warning, sizeWarning, tint = AppColors.NotReady, modifier = Modifier.size(18.dp).testTag("playlist_size_warning_$index"))
        }
    }
    if (!available) {
        StableTooltip(tooltip = { Tooltip("Not in your media folders; looked up on media servers when picked") }) {
            Icon(Icons.Filled.SearchOff, "Not found here", tint = AppColors.TextDim, modifier = Modifier.size(18.dp))
        }
    }
}

private fun Modifier.zIndexSafe(dragging: Boolean) = if (dragging) zIndex(1f) else this

private fun rangeOf(a: Int, b: Int): Set<Int> = (minOf(a, b)..maxOf(a, b)).toSet()

/** The last click on a playlist row, to tell a double click from two single ones. */
internal class LastClick(private val now: () -> Long = System::currentTimeMillis) {
    private var index = -1
    private var at = 0L

    fun isSecond(index: Int, withinMs: Long): Boolean {
        val time = now()
        val second = index == this.index && time - at <= withinMs
        this.index = if (second) -1 else index
        at = time
        return second
    }
}

internal fun playlistDragTarget(from: Int, offset: Float, rows: List<LazyListItemInfo>, lastIndex: Int): Int {
    val dragged = rows.firstOrNull { it.index == from } ?: return from
    val middle = dragged.offset + dragged.size / 2f + offset
    val over = rows.firstOrNull { middle < it.offset + it.size } ?: rows.last()
    return over.index.coerceIn(0, lastIndex)
}

internal fun playlistDropIndex(y: Float, height: Int, rows: List<LazyListItemInfo>, count: Int): Int {
    if (y < 0f || y > height) return count
    val row = rows.firstOrNull { y < it.offset + it.size / 2f } ?: return rows.lastOrNull()?.let { it.index + 1 } ?: count
    return row.index
}
