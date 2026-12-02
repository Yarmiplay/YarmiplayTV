package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.data.WINDOWS_RENDERER_NOTE
import com.yarmiplaytv.data.WindowsRenderer
import com.yarmiplaytv.data.WindowsRendererRuntime
import com.yarmiplaytv.data.windowsRendererMessages
import com.yarmiplaytv.ui.theme.AppColors
import kotlinx.coroutines.launch

/** Windows only: Auto / On / Off for the OpenGL Skiko renderer. The caller checks [showWindowsRendererSetting]. */
@Composable
internal fun WindowsRendererSetting(container: AppContainer) {
    val settings by container.settings.collectAsStateWithLifecycle()
    val saved = settings.windowsRenderer
    // The click updates this before the store emits, so Restart saves the row the user just chose.
    var pending by remember { mutableStateOf<WindowsRenderer?>(null) }
    val choice = pending ?: saved
    val messages = windowsRendererMessages(
        choice,
        WindowsRendererRuntime.gsync,
        WindowsRendererRuntime.usingOpenGl,
        container.relaunchApp != null,
        WindowsRendererRuntime.openGlSupported,
    )
    var restartFailed by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).testTag("windows_renderer")) {
        Text(
            "OpenGL renderer",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Text(
            WINDOWS_RENDERER_NOTE,
            color = AppColors.TextDim,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        WindowsRenderer.entries.forEach { mode ->
            Row(
                Modifier.fillMaxWidth().selectable(mode == choice, role = Role.RadioButton) {
                    pending = mode
                    restartFailed = false
                    container.scope.launch {
                        container.settingsStore.saveWindowsRenderer(mode)
                        pending = null
                    }
                }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("renderer_${mode.key}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(mode.label, style = MaterialTheme.typography.bodyLarge)
                    Text(mode.detail, color = AppColors.TextDim, style = MaterialTheme.typography.bodySmall)
                }
                RadioButton(mode == choice, onClick = null)
            }
        }
        Text(
            messages.gsync,
            color = AppColors.TextDim,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("renderer_gsync"),
        )
        messages.active?.let { active ->
            Text(
                active,
                color = AppColors.TextDim,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("renderer_active"),
            )
        }
        messages.restart?.let { restart ->
            Text(
                restart,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("renderer_restart_note"),
            )
            if (container.relaunchApp != null) {
                Button(
                    onClick = {
                        restartFailed = false
                        val mode = choice
                        container.scope.launch {
                            container.settingsStore.saveWindowsRenderer(mode)
                            pending = null
                            val started = container.relaunchApp?.invoke() == true
                            if (started) container.exitApp() else restartFailed = true
                        }
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("renderer_restart"),
                ) { Text("Restart now") }
            }
        }
        if (restartFailed) {
            Text(
                "Couldn't start YarmiplayTV again. Quit it and open it yourself.",
                color = AppColors.TextDim,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("renderer_restart_failed"),
            )
        }
    }
}
