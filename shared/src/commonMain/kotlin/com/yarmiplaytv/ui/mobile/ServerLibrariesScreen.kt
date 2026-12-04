package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.libraries.LibraryActionResult
import com.yarmiplaytv.libraries.SERVER_LIBRARY_ADDED
import com.yarmiplaytv.libraries.SERVER_LIBRARY_ERROR
import com.yarmiplaytv.libraries.SERVER_LIBRARY_WAIT
import com.yarmiplaytv.libraries.ServerLibrary
import com.yarmiplaytv.libraries.ServerLibraryClient
import com.yarmiplaytv.libraries.ServerLibraryException
import com.yarmiplaytv.libraries.ServerLibraryItem
import com.yarmiplaytv.libraries.ServerLibraryKind
import com.yarmiplaytv.libraries.ServerLibraryPage
import com.yarmiplaytv.libraries.ServerLibraryActions
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.theme.AppColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Lists the libraries the connected server advertised, then their folders and videos.
 * A video offers Add to playlist and Play. Nothing here is shown unless that server advertised libraries.
 */
@Composable
fun ServerLibrariesScreen(container: AppContainer, nav: Navigator, screen: Screen.ServerLibraries) {
    val client = remember(container) { ServerLibraryClient(session = { container.sync.session.value }) }
    val actions = remember(client) { ServerLibraryActions(client) }
    val scope = rememberCoroutineScope()
    var libraries by remember { mutableStateOf<List<ServerLibrary>>(emptyList()) }
    var page by remember { mutableStateOf(ServerLibraryPage(emptyList(), null)) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var listError by remember { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf<ServerLibraryItem?>(null) }
    var busy by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var reload by remember { mutableStateOf(0) }

    fun closeItem() {
        job?.cancel()
        job = null
        selected = null
        busy = false
        actionError = null
        note = null
    }

    PlatformBackHandler(enabled = selected != null) { closeItem() }

    LaunchedEffect(screen.libraryId, screen.parentId, query, reload) {
        if (query.isNotBlank()) delay(400)
        loading = true
        listError = null
        if (screen.libraryId == null) libraries = emptyList() else page = ServerLibraryPage(emptyList(), null)
        val result = runCatching {
            val id = screen.libraryId
            if (id == null) {
                libraries = client.libraries()
            } else {
                val typed = query.trim().takeIf { screen.searchable && it.isNotEmpty() }
                page = client.items(id, if (typed == null) screen.parentId else null, typed, null)
            }
        }
        loading = false
        result.onFailure { listError = (it as? ServerLibraryException)?.message ?: SERVER_LIBRARY_ERROR }
    }

    Column(Modifier.fillMaxSize().testTag("server_libraries")) {
        MobileTopBar(screen.libraryName, nav, showBack = nav.canGoBack || selected != null, onBack = {
            if (selected != null) closeItem() else nav.back()
        })
        when {
            selected != null && busy -> PleaseWait()
            selected != null -> ItemActions(
                item = selected!!,
                error = actionError,
                note = note,
                onPlay = {
                    val item = selected ?: return@ItemActions
                    val libraryId = screen.libraryId ?: return@ItemActions
                    if (busy) return@ItemActions
                    actionError = null
                    note = null
                    busy = true
                    job = scope.launch {
                        when (val result = actions.play(libraryId, item.id)) {
                            is LibraryActionResult.Ready -> {
                                container.playlist.playServerLibraryFile(item.title, result.name, result.relayId, result.sizeBytes)
                                closeItem()
                            }
                            is LibraryActionResult.Failed -> {
                                busy = false
                                actionError = result.message
                            }
                            LibraryActionResult.Added -> busy = false
                        }
                    }
                },
                onAdd = {
                    val item = selected ?: return@ItemActions
                    val libraryId = screen.libraryId ?: return@ItemActions
                    if (busy) return@ItemActions
                    actionError = null
                    note = null
                    busy = true
                    job = scope.launch {
                        when (val result = actions.addToPlaylist(libraryId, item.id)) {
                            LibraryActionResult.Added -> {
                                busy = false
                                note = SERVER_LIBRARY_ADDED
                                container.sync.postLocal(SERVER_LIBRARY_ADDED)
                            }
                            is LibraryActionResult.Failed -> {
                                busy = false
                                actionError = result.message
                            }
                            is LibraryActionResult.Ready -> busy = false
                        }
                    }
                },
            )
            else -> {
                if (screen.searchable && screen.libraryId != null) {
                    OutlinedTextField(
                        query,
                        { query = it },
                        label = { Text("Search") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("library_search"),
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        loading && (screen.libraryId == null || page.items.isEmpty()) -> EmptyMessage("Loading…")
                        listError != null && ((screen.libraryId == null && libraries.isEmpty()) || page.items.isEmpty()) -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            EmptyMessage(listError ?: SERVER_LIBRARY_ERROR)
                            TextButton({ reload++ }, Modifier.testTag("library_retry")) { Text("Try again") }
                        }
                        screen.libraryId == null && libraries.isEmpty() -> EmptyMessage("No libraries")
                        screen.libraryId != null && page.items.isEmpty() -> EmptyMessage(if (query.isBlank()) "Nothing here" else "No results")
                        screen.libraryId == null -> LibraryList(libraries) { library ->
                            nav.push(Screen.ServerLibraries(library.id, library.name, searchable = library.searchable))
                        }
                        else -> ItemList(
                            page,
                            loadingMore,
                            onOpen = { item ->
                                if (item.kind == ServerLibraryKind.FOLDER) {
                                    nav.push(
                                        Screen.ServerLibraries(
                                            libraryId = screen.libraryId,
                                            libraryName = item.title,
                                            parentId = item.id,
                                            searchable = screen.searchable,
                                        ),
                                    )
                                } else {
                                    actionError = null
                                    note = null
                                    selected = item
                                }
                            },
                            onMore = {
                                val id = screen.libraryId ?: return@ItemList
                                val cursor = page.nextCursor ?: return@ItemList
                                if (loadingMore) return@ItemList
                                loadingMore = true
                                val typed = query.trim().takeIf { screen.searchable && it.isNotEmpty() }
                                val next = runCatching { client.items(id, if (typed == null) screen.parentId else null, typed, cursor) }
                                loadingMore = false
                                next.onSuccess { page = ServerLibraryPage(page.items + it.items, it.nextCursor) }
                                    .onFailure {
                                        container.sync.postLocal((it as? ServerLibraryException)?.message ?: SERVER_LIBRARY_ERROR, isError = true)
                                    }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PleaseWait() {
    Column(
        Modifier.fillMaxSize().testTag("library_wait"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Text(SERVER_LIBRARY_WAIT, modifier = Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
    }
}

/** Play and Add to playlist: wide enough for the icon and label, not the full TV screen. */
private val LibraryActionWidth = 400.dp

@Composable
private fun ItemActions(
    item: ServerLibraryItem,
    error: String?,
    note: String?,
    onPlay: () -> Unit,
    onAdd: () -> Unit,
) {
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(item.id) { runCatching { playFocus.requestFocus() } }
    Column(
        Modifier.padding(horizontal = 20.dp, vertical = 12.dp).widthIn(max = LibraryActionWidth).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(item.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        itemDetail(item)?.let { Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.bodyMedium) }
        if (note != null) Text(note, color = AppColors.Ready)
        if (error != null) Text(error, color = AppColors.Error, modifier = Modifier.testTag("library_error"))
        Button(onPlay, Modifier.focusRequester(playFocus).fillMaxWidth().testTag("library_play")) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null)
            Text("  Play")
        }
        FilledTonalButton(onAdd, Modifier.fillMaxWidth().testTag("library_add")) {
            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null)
            Text("  Add to playlist")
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
private fun ItemList(
    page: ServerLibraryPage,
    loadingMore: Boolean,
    onOpen: (ServerLibraryItem) -> Unit,
    onMore: suspend () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize().testTag("library_items"), state = listState) {
        items(page.items, key = { it.id }) { item ->
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(item) }.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (item.imageUrl != null) {
                    AsyncImage(
                        model = item.imageUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(72.dp, 40.dp),
                    )
                } else {
                    Icon(
                        if (item.kind == ServerLibraryKind.FOLDER) Icons.Filled.Folder else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = AppColors.TextDim,
                    )
                }
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    itemDetail(item)?.let {
                        Text(it, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (page.nextCursor != null) {
            item {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    if (loadingMore) {
                        CircularProgressIndicator(Modifier.size(24.dp))
                    } else {
                        TextButton({ scope.launch { onMore() } }, Modifier.testTag("library_more")) { Text("More") }
                    }
                }
            }
        }
    }
}

private fun itemDetail(item: ServerLibraryItem): String? {
    val length = item.durationSeconds?.takeIf { it > 0 }?.let { seconds ->
        val minutes = (seconds / 60).toInt()
        if (minutes < 1) "< 1 min" else "$minutes min"
    }
    return listOfNotNull(item.subtitle?.takeIf { it.isNotBlank() }, length).joinToString(" · ").ifBlank { null }
}
