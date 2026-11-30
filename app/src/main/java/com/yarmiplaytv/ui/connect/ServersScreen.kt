package com.yarmiplaytv.ui.connect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.media.MediaSource
import com.yarmiplaytv.ui.components.ActionButton
import com.yarmiplaytv.ui.components.Dot
import com.yarmiplaytv.ui.components.Panel
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.shared.isSharedServer
import com.yarmiplaytv.ui.shared.serverDetail
import com.yarmiplaytv.ui.shared.signOutOfServer
import com.yarmiplaytv.ui.theme.AppColors

/**
 * Media servers, from Home's one card for them: Jellyfin and Plex side by side, each with how it stands, its servers
 * with Sign out, and Add.
 */
@Composable
fun ServersScreen(container: AppContainer, nav: Navigator) {
    val jellyfin by container.jellyfinServers.collectAsStateWithLifecycle()
    val plex by container.plexServers.collectAsStateWithLifecycle()
    val firstFocus = remember { FocusRequester() }
    // Signing out removes the focused button, so focus moves back to the top of the list.
    LaunchedEffect(jellyfin.size + plex.size) { runCatching { firstFocus.requestFocus() } }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 96.dp, vertical = 40.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Media servers", style = MaterialTheme.typography.headlineMedium)
            Text("Browse and play from Jellyfin and Plex. Add as many servers as you like.", color = AppColors.TextDim)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            // Focus starts on the first server's Sign out, or on Add Jellyfin server while there are none.
            val plexFirst = jellyfin.isEmpty() && plex.isNotEmpty()
            ServerKindPanel(
                container, Icons.Filled.Dns, "Jellyfin", jellyfin, "Add Jellyfin server", { nav.push(Screen.JellyfinLogin) },
                Modifier.weight(1f), firstFocus.takeUnless { plexFirst },
            )
            ServerKindPanel(
                container, Icons.Filled.VideoLibrary, "Plex", plex, "Add Plex server", { nav.push(Screen.PlexLogin) },
                Modifier.weight(1f), firstFocus.takeIf { plexFirst },
            )
        }
    }
}

@Composable
private fun ServerKindPanel(
    container: AppContainer,
    icon: ImageVector,
    name: String,
    servers: List<MediaSource>,
    addLabel: String,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
    focus: FocusRequester? = null,
) {
    val focusFirst = focus?.let { Modifier.focusRequester(it) } ?: Modifier
    Panel(modifier) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = AppColors.Accent, modifier = Modifier.size(32.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (servers.isEmpty()) "Not connected" else if (servers.size == 1) "1 server" else "${servers.size} servers",
                        style = MaterialTheme.typography.bodySmall, color = AppColors.TextDim,
                    )
                }
                if (servers.isNotEmpty()) Dot(AppColors.Ready)
            }
            servers.forEachIndexed { i, s ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.displayName, style = MaterialTheme.typography.titleMedium)
                    Text(serverDetail(s, withKind = false), style = MaterialTheme.typography.bodySmall, color = AppColors.TextDim)
                    ActionButton(
                        if (isSharedServer(s)) "Remove" else "Sign out",
                        { signOutOfServer(container, s.key) },
                        if (i == 0) focusFirst else Modifier,
                        icon = Icons.AutoMirrored.Filled.Logout,
                    )
                }
            }
            ActionButton(addLabel, onAdd, if (servers.isEmpty()) focusFirst else Modifier, icon = Icons.Filled.Add, primary = servers.isEmpty())
        }
    }
}
