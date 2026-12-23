package com.yarmiplaytv.ui.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.ManagedRooms
import com.yarmiplaytv.ui.components.ActionButton
import com.yarmiplaytv.ui.components.CompactActionButton
import com.yarmiplaytv.ui.components.IconAction
import com.yarmiplaytv.ui.components.Pill
import com.yarmiplaytv.ui.components.ToggleRow
import com.yarmiplaytv.ui.components.TvTextField
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.shared.ROOM_PRIVACY_HINT
import com.yarmiplaytv.ui.shared.ROOM_RULES
import com.yarmiplaytv.ui.shared.ROOM_RULES_URL
import com.yarmiplaytv.ui.shared.approvedOnly
import com.yarmiplaytv.ui.shared.connectionRouteLine
import com.yarmiplaytv.ui.shared.connectionStatusLine
import com.yarmiplaytv.ui.shared.lanServerLabel
import com.yarmiplaytv.ui.shared.rememberSyncplayConnectModel
import com.yarmiplaytv.ui.shared.savedRoomLabel
import com.yarmiplaytv.ui.shared.savedRoomServerLabel
import com.yarmiplaytv.ui.shared.savedRoomTestId
import com.yarmiplaytv.ui.shared.serverStatusLine
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.theme.SurfaceInk
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SyncplayConnectScreen(container: AppContainer, nav: Navigator) {
    val room by container.sync.room.collectAsStateWithLifecycle()
    val settings by container.settings.collectAsStateWithLifecycle()
    val connectionError by container.sync.connectionError.collectAsStateWithLifecycle()
    val model = rememberSyncplayConnectModel(container)
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    val connected = room.status != ConnectionStatus.DISCONNECTED
    fun connect() {
        if (model.connect()) nav.back()
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 96.dp, vertical = 40.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Syncplay room", style = MaterialTheme.typography.headlineMedium)
            when (room.status) {
                ConnectionStatus.CONNECTED -> Pill("Connected to ${ManagedRooms.label(room.room)}" + if (room.tls) " · TLS" else "", AppColors.Ready)
                ConnectionStatus.CONNECTING, ConnectionStatus.RECONNECTING -> Pill("Connecting…", AppColors.NotReady)
                ConnectionStatus.DISCONNECTED -> Unit
            }
        }
        if (connected) serverStatusLine(room.yarmiplay)?.let { Text(it, color = AppColors.TextDim) }
        if (connected) connectionRouteLine(room)?.let { Text(it, color = AppColors.TextDim) }
        Text(
            "Everyone in the same room on the same server watches in sync. Use the public server syncplay.pl (ports 8995–8999) or your own. " +
                ROOM_PRIVACY_HINT,
            color = AppColors.TextDim,
        )
        val known = settings.savedRooms
        listOf("Saved rooms" to known.filter { it.saved }, "Recent rooms" to known.filterNot { it.saved }.take(6)).forEach { (title, rooms) ->
            if (rooms.isNotEmpty()) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                // End spacers leave room for ActionButton focusedScale so edge tiles are not clipped.
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Spacer(Modifier.width(10.dp))
                    rooms.forEach { r ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ActionButton(
                                savedRoomLabel(r),
                                { model.pick(r); connect() },
                                Modifier.testTag("known_room_${savedRoomTestId(r)}"),
                                icon = if (r.saved) Icons.Filled.Star else Icons.Filled.Groups,
                                subtitle = savedRoomServerLabel(r),
                            )
                            if (r.autoSkip) Text("Skips openings", color = AppColors.TextDim, style = MaterialTheme.typography.labelSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                IconAction(
                                    if (r.saved) Icons.Filled.Star else Icons.Filled.StarBorder,
                                    if (r.saved) "Remove from saved rooms" else "Save this room",
                                    { container.scope.launch { container.settingsStore.setRoomSaved(r.key, !r.saved) } },
                                )
                                IconAction(Icons.Filled.Delete, "Forget", { container.scope.launch { container.settingsStore.forgetSavedRoom(r.key) } })
                            }
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            TvTextField(model.host, { model.host = it }, "Server", Modifier.weight(3f).focusRequester(firstFocus), placeholder = "syncplay.pl", keyboardType = KeyboardType.Uri)
            TvTextField(model.port, { model.port = it.filter(Char::isDigit).take(5) }, "Port", Modifier.weight(1f), keyboardType = KeyboardType.Number)
        }
        if (model.discovered.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                model.discovered.forEach { server -> ActionButton(lanServerLabel(server), { model.pick(server) }, icon = Icons.Filled.Dns) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            TvTextField(model.username, { model.username = it.take(40) }, "Your name", Modifier.weight(1f))
            TvTextField(model.room, { model.room = it.take(60) }, "Room", Modifier.weight(1f), onSubmit = ::connect)
        }
        if (model.showsOperatorPassword) {
            TvTextField(model.operatorPassword, { model.operatorPassword = it.uppercase().take(20) }, "Operator password (optional)", placeholder = "AB-123-456", onSubmit = ::connect)
        }
        if (!approvedOnly(settings.knownServers, model.host, model.port)) {
            TvTextField(model.password, { model.password = it }, "Server password (optional)", password = true)
        }
        ToggleRow("Secure connection (TLS)", model.tls, { model.tls = !model.tls }, subtitle = "Falls back to plain TCP if the server doesn't support it")
        ToggleRow("Connect automatically when the app starts", model.autoConnect, { model.autoConnect = !model.autoConnect })
        model.error?.let { Text(it, color = AppColors.Error) }
        connectionStatusLine(room.status, connectionError)?.let {
            Text(it, color = if (room.status == ConnectionStatus.DISCONNECTED) AppColors.Error else AppColors.TextDim)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionButton(if (connected) "Reconnect" else "Connect", ::connect, icon = Icons.Filled.Link, primary = !connected)
            if (connected) {
                ActionButton("Room", { nav.push(Screen.Room) }, icon = Icons.Filled.Groups, primary = true)
            }
            if (!model.showsOperatorPassword) {
                ActionButton("Create managed room", { if (model.createManaged()) nav.back() }, icon = Icons.Filled.Lock)
            }
            if (connected) ActionButton("Disconnect", model::disconnect, icon = Icons.Filled.LinkOff)
            model.serverKey?.takeIf(container::hasDeviceKey)?.let { server ->
                CompactActionButton("Forget key", { container.forgetDeviceKey(server) }, icon = Icons.Filled.Key)
            }
        }
        if (connected && room.motd != null) {
            Text(room.motd ?: "", color = AppColors.TextDim, modifier = Modifier.width(900.dp))
        }
    }
    if (model.askRules) RoomRulesDialog(onAgree = { if (model.acceptRules()) nav.back() }, onDecline = model::declineRules)
}

@Composable
private fun RoomRulesDialog(onAgree: () -> Unit, onDecline: () -> Unit) {
    val agree = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { delay(50); agree.requestFocus() } }
    Dialog(onDismissRequest = onDecline) {
        Box(Modifier.width(820.dp).clip(RoundedCornerShape(20.dp)).background(AppColors.Surface).padding(32.dp)) {
            SurfaceInk {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Community rules", style = MaterialTheme.typography.headlineSmall)
                ROOM_RULES.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                Text("Also at $ROOM_RULES_URL", color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ActionButton("I agree", onAgree, Modifier.focusRequester(agree), icon = Icons.Filled.Check, primary = true)
                    ActionButton("Cancel", onDecline)
                }
            }
            }
        }
    }
}
