package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.local.LocalMatcher
import com.yarmiplaytv.network.NetworkDraft
import com.yarmiplaytv.network.NetworkEntry
import com.yarmiplaytv.network.NetworkLocation
import com.yarmiplaytv.network.NetworkLocations
import com.yarmiplaytv.network.NetworkUris
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.ManagedRooms
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.SurfaceInk
import kotlinx.coroutines.launch
import java.util.UUID

/** The form's key while adding a share rather than editing a saved one. */
private const val NEW_SHARE = "new"

/** The widest the share list and form get, so they stay readable on desktop, tablets and TVs. */
private val ContentMaxWidth = 720.dp

/** True on TV, where the remote needs to see what has focus: Material's own focus tint is too faint across a room. */
private val LocalFocusRings = compositionLocalOf { false }

private val PillShape = RoundedCornerShape(50)

/** An accent border while this control has the remote's focus (TV only). Put it before the click handler. */
@Composable
private fun Modifier.focusRing(shape: Shape = PillShape): Modifier {
    if (!LocalFocusRings.current) return this
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.hasFocus }
        .border(3.dp, if (focused) AppColors.Accent else Color.Transparent, shape)
}

/**
 * SMB and FTP shares, on their own screen on every device (phones, tablets, desktop and TV): the saved shares, a form
 * to add or change one (with a connection test), and a browser for the folders inside a share. Playing a file from a
 * share works like a local file: alone, or for the room when connected to one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkSharesScreen(container: AppContainer, nav: Navigator) {
    val places by container.shares.locations.collectAsStateWithLifecycle()
    val room by container.sync.roomView.collectAsStateWithLifecycle()
    val inRoom = room.status == ConnectionStatus.CONNECTED
    val scope = rememberCoroutineScope()
    // What is shown: the form (adding, or the id being edited), a share being browsed at a path, or the list.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var path by rememberSaveable { mutableStateOf("") }
    var removing by remember { mutableStateOf<NetworkLocation?>(null) }
    var picked by remember { mutableStateOf<String?>(null) }
    val open = places.firstOrNull { it.id == openId }
    val edited = editing?.takeIf { it != NEW_SHARE }?.let { id -> places.firstOrNull { it.id == id } }

    fun back() {
        when {
            editing != null -> editing = null
            open != null && path.isNotEmpty() && path != open.startPath -> path = path.substringBeforeLast('/', "")
            open != null -> openId = null
            else -> nav.back()
        }
    }
    fun play(uri: String) {
        if (inRoom) picked = uri else container.playlist.playLocal(uri, inRoom = false)
    }
    PlatformBackHandler(enabled = editing != null || open != null) { back() }

    CompositionLocalProvider(LocalFocusRings provides (container.deviceKind == DeviceKind.TV)) {
    Column(Modifier.fillMaxSize().testTag("network_shares")) {
        MobileTopBar(
            title = when {
                editing == NEW_SHARE -> "Add a network share"
                editing != null -> "Edit ${edited?.name ?: "share"}"
                open != null -> path.substringAfterLast('/').ifEmpty { open.name }
                else -> "Network shares"
            },
            nav = nav,
            subtitle = when {
                editing != null -> "Network shares"
                open != null -> shareBreadcrumb(open, path)
                else -> null
            },
            showBack = editing != null || open != null || nav.canGoBack,
            onBack = ::back,
        ) {
            if (editing == null && open == null && places.isNotEmpty()) {
                IconButton({ editing = NEW_SHARE }, Modifier.focusRing().testTag("add_share_top")) { Icon(Icons.Filled.Add, "Add a network share") }
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val content = Modifier.widthIn(max = ContentMaxWidth).fillMaxSize()
            when {
                editing != null -> ShareForm(
                    container = container,
                    initial = edited,
                    modifier = content,
                    onCancel = { editing = null },
                    onSaved = { saved ->
                        editing = null
                        // A new share opens straight away, which is what the user added it for.
                        if (edited == null) {
                            openId = saved.id
                            path = saved.startPath
                        }
                    },
                )
                open != null -> ShareBrowser(
                    container = container,
                    share = open,
                    path = path,
                    modifier = content,
                    onOpenFolder = { path = it },
                    onPlay = ::play,
                    onEdit = { editing = open.id },
                )
                else -> ShareList(
                    places = places,
                    modifier = content,
                    onOpen = { openId = it.id; path = it.startPath },
                    onEdit = { editing = it.id },
                    onRemove = { removing = it },
                    onAdd = { editing = NEW_SHARE },
                )
            }
        }
    }
    }

    removing?.let { share ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${share.name}?") },
            text = { Text("Its address and sign-in are forgotten on this device. Nothing on the server changes.") },
            confirmButton = {
                TextButton({
                    scope.launch { container.shares.remove(share.id) }
                    removing = null
                }, Modifier.testTag("confirm_remove_share")) { Text("Remove") }
            },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } },
        )
    }

    picked?.let { uri ->
        ModalBottomSheet(
            onDismissRequest = { picked = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = AppColors.Surface,
            contentColor = AppColors.OnSurface,
            modifier = Modifier.exposeTestTags(),
        ) {
            SurfaceInk {
                val name = NetworkUris.parse(uri)?.second?.substringAfterLast('/').orEmpty()
                LocalFileActions(container, uri, null, name, ManagedRooms.label(room.room)) { picked = null }
            }
        }
    }
}

/** "SMB · nas.local / Media / Films" for the share and the folders above the one shown. */
private fun shareBreadcrumb(share: NetworkLocation, path: String): String =
    (listOf("${share.protocol.uppercase()} · ${share.name}") + path.split('/').dropLast(1).filter(String::isNotEmpty))
        .joinToString(" / ")

/** Where a share points: "SMB · nas.local · Media/Films". */
internal fun shareAddress(share: NetworkLocation): String = buildList {
    add(share.protocol.uppercase())
    add(if (share.port == NetworkLocations.defaultPort(share.protocol)) share.host else "${share.host}:${share.port}")
    listOf(share.share, share.startPath).filter(String::isNotEmpty).joinToString("/").takeIf { it.isNotEmpty() }?.let(::add)
}.joinToString(" · ")

@Composable
private fun ShareList(
    places: List<NetworkLocation>,
    modifier: Modifier,
    onOpen: (NetworkLocation) -> Unit,
    onEdit: (NetworkLocation) -> Unit,
    onRemove: (NetworkLocation) -> Unit,
    onAdd: () -> Unit,
) {
    LazyColumn(
        modifier.testTag("share_list"),
        contentPadding = PaddingValues(horizontal = HomeCardSidePadding, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(HomeCardGap),
    ) {
        if (places.isEmpty()) {
            item(key = "empty") {
                Column(
                    Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Filled.FolderShared, contentDescription = null, tint = AppColors.Accent, modifier = Modifier.size(64.dp))
                    Text("Play videos from your network", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Add a shared folder on a computer, NAS or router, and its videos play here without copying them over.",
                        color = AppColors.TextDim,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onAdd, Modifier.padding(top = 8.dp).focusRing().testTag("add_share")) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Add a network share")
                    }
                }
            }
        } else {
            items(places, key = { it.id }) { place ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("share_row")) {
                    HomeCard(
                        icon = Icons.Filled.FolderShared,
                        title = place.name,
                        detail = shareAddress(place) + (if (place.username.isEmpty()) " · guest" else " · ${place.username}"),
                        onClick = { onOpen(place) },
                        modifier = Modifier.weight(1f).focusRing(RoundedCornerShape(16.dp)).testTag("share_card"),
                    ) {
                        Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = AppColors.TextDim)
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton({ onEdit(place) }, Modifier.focusRing().testTag("edit_share")) { Icon(Icons.Filled.Edit, "Edit ${place.name}", tint = AppColors.TextDim) }
                    IconButton({ onRemove(place) }, Modifier.focusRing().testTag("remove_share")) { Icon(Icons.Filled.Delete, "Remove ${place.name}", tint = AppColors.TextDim) }
                }
            }
            item(key = "add") {
                FilledTonalButton(onAdd, Modifier.padding(top = 4.dp).focusRing().testTag("add_share")) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Add a network share")
                }
            }
        }
        item(key = "help") {
            Text(
                "SMB is Windows file sharing, which most NAS boxes and routers offer too; FTP works with most file servers. " +
                    "Subtitle files beside a video are loaded with it.",
                color = AppColors.TextDim,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 12.dp, bottom = 24.dp),
            )
        }
    }
}

/** The folders and media files at [path] in [share]; other files are left out. */
@Composable
private fun ShareBrowser(
    container: AppContainer,
    share: NetworkLocation,
    path: String,
    modifier: Modifier,
    onOpenFolder: (String) -> Unit,
    onPlay: (String) -> Unit,
    onEdit: () -> Unit,
) {
    var reload by remember { mutableIntStateOf(0) }
    val listing by produceState<ShareListing>(ShareListing.Loading, share, path, reload) {
        value = ShareListing.Loading
        value = runCatching { container.shares.list(share.id, path) }.fold(
            onSuccess = { entries -> ShareListing.Loaded(sortEntries(entries)) },
            onFailure = { ShareListing.Failed(shareProblem(it, share)) },
        )
    }
    Column(modifier) {
        if (listing == ShareListing.Loading) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("share_loading"))
        when (val state = listing) {
            ShareListing.Loading -> Unit
            is ShareListing.Failed -> Column(
                Modifier.fillMaxWidth().padding(24.dp).testTag("share_error"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = AppColors.Error, modifier = Modifier.size(40.dp))
                Text("Couldn't open ${share.name}", style = MaterialTheme.typography.titleMedium)
                Text(state.reason, color = AppColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button({ reload++ }, Modifier.focusRing().testTag("share_retry")) {
                        Icon(Icons.Filled.Refresh, contentDescription = null); Spacer(Modifier.width(8.dp)); Text("Try again")
                    }
                    FilledTonalButton(onEdit, Modifier.focusRing()) {
                        Icon(Icons.Filled.Edit, contentDescription = null); Spacer(Modifier.width(8.dp)); Text("Edit share")
                    }
                }
            }
            is ShareListing.Loaded -> LazyColumn(
                Modifier.fillMaxSize().testTag("share_entries"),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (state.entries.isEmpty()) item { EmptyMessage("No videos or folders here") }
                items(state.entries, key = { (if (it.directory) "d:" else "f:") + it.name }) { entry ->
                    val child = if (path.isEmpty()) entry.name else "$path/${entry.name}"
                    Row(
                        Modifier.fillMaxWidth()
                            .focusRing(RoundedCornerShape(8.dp))
                            .clickable { if (entry.directory) onOpenFolder(child) else onPlay(NetworkUris.of(share.id, child)) }
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .testTag(if (entry.directory) "share_folder" else "share_file"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            when {
                                entry.directory -> Icons.Filled.Folder
                                LocalMatcher.isAudio(entry.name, null) -> Icons.Filled.Audiotrack
                                else -> Icons.Filled.Movie
                            },
                            contentDescription = null,
                            tint = if (entry.directory) AppColors.Accent else AppColors.TextDim,
                        )
                        Spacer(Modifier.width(14.dp))
                        Text(entry.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(12.dp))
                        if (entry.directory) {
                            Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = AppColors.TextDim)
                        } else {
                            Text(formatSize(entry.size), color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

/** What went wrong reaching [share], in words; the library's own message when it is none of the usual ones. */
internal fun shareProblem(error: Throwable, share: NetworkLocation): String {
    val chain = generateSequence(error) { it.cause }.toList()
    val text = chain.joinToString(" ") { "${it::class.simpleName} ${it.message.orEmpty()}" }.lowercase()
    val address = if (share.port == NetworkLocations.defaultPort(share.protocol)) share.host else "${share.host}:${share.port}"
    return when {
        "unknownhost" in text || "nodename nor servname" in text || "no address associated" in text ->
            "Couldn't find ${share.host} on the network. Check the address."
        "refused" in text ->
            "Nothing answered at $address. Check the address and port, and that ${share.protocol.uppercase()} sharing is on."
        "timed out" in text || "timeout" in text ->
            "$address didn't answer in time. Is it on, and on the same network?"
        "logon_failure" in text || "530" in text || "login incorrect" in text || "access_denied" in text || "authentication" in text ->
            "The username or password wasn't accepted."
        "bad_network_name" in text ->
            "There's no share called \"${share.share}\" on ${share.host}."
        "object_name_not_found" in text || "object_path_not_found" in text || "550" in text ->
            "That folder isn't on the share."
        else -> error.message?.takeIf { it.isNotBlank() } ?: "Couldn't connect to $address."
    }
}

private sealed interface ShareListing {
    data object Loading : ShareListing
    data class Loaded(val entries: List<NetworkEntry>) : ShareListing
    data class Failed(val reason: String) : ShareListing
}

/** Folders first, then the files a player can open, each by name; hidden entries and other files are left out. */
internal fun sortEntries(entries: List<NetworkEntry>): List<NetworkEntry> =
    entries.filter { !it.name.startsWith('.') && (it.directory || LocalMatcher.isMedia(it.name, null)) }
        .sortedWith(compareBy<NetworkEntry>({ !it.directory }, { it.name.lowercase() }))

/** Adds a share, or changes [initial]. [onSaved] gets what was stored. */
@Composable
private fun ShareForm(
    container: AppContainer,
    initial: NetworkLocation?,
    modifier: Modifier,
    onCancel: () -> Unit,
    onSaved: (NetworkLocation) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var protocol by rememberSaveable { mutableStateOf(initial?.protocol ?: NetworkLocations.SMB) }
    var host by rememberSaveable { mutableStateOf(initial?.host.orEmpty()) }
    var port by rememberSaveable {
        mutableStateOf(initial?.takeIf { it.port != NetworkLocations.defaultPort(it.protocol) }?.port?.toString().orEmpty())
    }
    var shareName by rememberSaveable { mutableStateOf(initial?.share.orEmpty()) }
    var folder by rememberSaveable { mutableStateOf(initial?.startPath.orEmpty()) }
    var username by rememberSaveable { mutableStateOf(initial?.username.orEmpty()) }
    var password by rememberSaveable { mutableStateOf(initial?.password.orEmpty()) }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    // A typed name is kept; one the app made up follows the address as it changes.
    var name by rememberSaveable {
        mutableStateOf(initial?.name?.takeIf { it != NetworkLocations.defaultName(initial.protocol, initial.host, initial.share) }.orEmpty())
    }
    var error by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf<String?>(null) }
    val smb = protocol == NetworkLocations.SMB

    fun draft(): NetworkLocation? = when (
        val d = NetworkLocations.draft(initial?.id ?: UUID.randomUUID().toString(), protocol, host, port, username, password, shareName, name, folder)
    ) {
        is NetworkDraft.Ok -> d.location.also { error = null }
        is NetworkDraft.Invalid -> null.also { error = d.reason; checked = null }
    }
    // Anything typed makes an earlier test result stale.
    fun edited() { checked = null; error = null }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp).testTag("share_form"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Type", style = MaterialTheme.typography.labelLarge, color = AppColors.TextDim)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ProtocolChip("SMB · Windows, NAS", smb, Modifier.testTag("protocol_smb")) { protocol = NetworkLocations.SMB; edited() }
            ProtocolChip("FTP", !smb, Modifier.testTag("protocol_ftp")) { protocol = NetworkLocations.FTP; edited() }
        }

        SectionLabel("Server")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                host, { host = it; edited() },
                label = { Text("Address") },
                placeholder = { Text("192.168.1.20 or nas.local") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.weight(1f).testTag("share_host"),
            )
            OutlinedTextField(
                port, { value -> port = value.filter(Char::isDigit).take(5); edited() },
                label = { Text("Port") },
                placeholder = { Text(NetworkLocations.defaultPort(protocol).toString()) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                modifier = Modifier.width(110.dp).testTag("share_port"),
            )
        }
        if (smb) {
            OutlinedTextField(
                shareName, { shareName = it; edited() },
                label = { Text("Share name") },
                placeholder = { Text("Media") },
                supportingText = { Text("The name the folder is shared as, not its path on the computer") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().testTag("share_name"),
            )
        }
        OutlinedTextField(
            folder, { folder = it; edited() },
            label = { Text("Start in folder (optional)") },
            placeholder = { Text(if (smb) "Films/2024" else "pub/videos") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().testTag("share_folder_field"),
        )

        SectionLabel("Sign-in")
        OutlinedTextField(
            username, { username = it; edited() },
            label = { Text("Username") },
            supportingText = { Text(if (smb) "Leave empty to connect as a guest" else "Leave empty to sign in anonymously") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().testTag("share_username"),
        )
        OutlinedTextField(
            password, { password = it; edited() },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
            trailingIcon = {
                IconButton({ showPassword = !showPassword }) {
                    Icon(
                        if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        if (showPassword) "Hide password" else "Show password",
                    )
                }
            },
            modifier = Modifier.fillMaxWidth().testTag("share_password"),
        )

        SectionLabel("Shown as")
        OutlinedTextField(
            name, { name = it; edited() },
            label = { Text("Name (optional)") },
            placeholder = { Text(NetworkLocations.defaultName(protocol, host.trim().ifEmpty { "server" }, shareName.trim())) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth().testTag("share_label"),
        )

        error?.let { Text(it, color = AppColors.Error, modifier = Modifier.testTag("share_form_error")) }
        checked?.let {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("share_check_ok")) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = AppColors.Ready, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(it, color = AppColors.TextDim)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                {
                    val location = draft() ?: return@Button
                    scope.launch {
                        container.shares.add(location)
                        onSaved(location)
                    }
                },
                enabled = !checking,
                modifier = Modifier.focusRing().testTag("save_share"),
            ) { Text("Save") }
            FilledTonalButton(
                {
                    val location = draft() ?: return@FilledTonalButton
                    checking = true
                    checked = null
                    scope.launch {
                        runCatching { container.shares.check(location) }
                            .onSuccess { entries ->
                                val found = sortEntries(entries).size
                                checked = "Connected · $found ${if (found == 1) "item" else "items"} in this folder"
                            }
                            .onFailure { error = shareProblem(it, location) }
                        checking = false
                    }
                },
                enabled = !checking,
                modifier = Modifier.focusRing().testTag("test_share"),
            ) { Text("Test connection") }
            if (checking) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            Spacer(Modifier.weight(1f))
            TextButton(onCancel, Modifier.focusRing()) { Text("Cancel") }
        }
        Text(
            "The password is kept in this app's settings on this device and is never put in a playback address.",
            color = AppColors.TextDim,
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = AppColors.TextDim, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun ProtocolChip(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (selected) {
            { Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp)) }
        } else null,
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = AppColors.Accent.copy(alpha = 0.18f),
            selectedLabelColor = AppColors.Text,
            selectedLeadingIconColor = AppColors.Accent,
        ),
        modifier = modifier.focusRing(RoundedCornerShape(8.dp)),
    )
}
