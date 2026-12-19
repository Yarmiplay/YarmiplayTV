package com.yarmiplaytv.ui.mobile

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.local.StorageAccess
import com.yarmiplaytv.local.StorageAccessPolicy
import com.yarmiplaytv.local.documentTreeIntent
import com.yarmiplaytv.local.explicitRealActivity
import com.yarmiplaytv.local.storageFolderUris
import com.yarmiplaytv.player.Player
import com.yarmiplaytv.player.SurfacePlayer
import com.yarmiplaytv.relay.SaveTarget
import com.yarmiplaytv.shared.R
import java.io.IOException

actual fun Modifier.exposeTestTags(): Modifier = semantics { testTagsAsResourceId = true }

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)

internal actual fun bindSectionCycle(cycle: (Int) -> Unit) = Unit
internal actual fun unbindSectionCycle() = Unit

actual val controlsHideMillis = 5000L

actual fun noteScreenComposition(screen: String) = Unit

actual val hideControlsButton = false

/** Fingers need more than the mouse's 24 dp to catch the thin track. */
actual val playerTrackTouchHeight = 40.dp

@Composable
actual fun Modifier.playerScreenInput(input: PlayerInput): Modifier = this

@Composable
actual fun Modifier.videoGestures(input: PlayerInput): Modifier = pointerInput(input.seekStep) {
    detectTapGestures(
        onTap = { input.toggleControls() },
        onDoubleTap = { offset ->
            val third = size.width / 3f
            when {
                offset.x < third -> input.seekBy(-input.seekStep)
                offset.x > third * 2 -> input.seekBy(input.seekStep)
                else -> input.togglePause()
            }
        },
    )
}

actual fun toggleRoomSidePanel(tab: RoomPanelTab): Boolean = false

@Composable
actual fun RoomSidePanel(container: AppContainer) = Unit

@Composable
actual fun VideoSurface(player: Player, modifier: Modifier) {
    val surfacePlayer = player as SurfacePlayer
    AndroidView(
        factory = { ctx -> SurfaceView(ctx).apply { holder.addCallback(surfacePlayer.surfaceCallback) } },
        onRelease = { it.holder.removeCallback(surfacePlayer.surfaceCallback) },
        modifier = modifier,
    )
}

@Composable
actual fun FullscreenLandscape(pictureInPicture: Boolean, systemBars: Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    // In picture-in-picture the window belongs to the system; the lock and hidden bars come back with full screen.
    if (pictureInPicture) return
    val activity = remember(context) { context.findActivity() }
    val insets = remember(activity, view) { activity?.window?.let { WindowCompat.getInsetsController(it, view) } }
    SideEffect {
        if (systemBars) {
            insets?.show(WindowInsetsCompat.Type.systemBars())
        } else {
            insets?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets?.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            insets?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
actual fun rememberFullscreenToggle(isPortrait: Boolean): (() -> Unit)? {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() } ?: return null
    val portrait by rememberUpdatedState(isPortrait)
    DisposableEffect(activity) {
        onDispose {
            if (!activity.isChangingConfigurations && activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
    return remember(activity) {
        {
            activity.requestedOrientation = if (portrait) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }
    }
}

internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * A single video picked with the system document picker can't see the subtitle files beside it until the
 * activity offers the folder. Set from the activity; absent in tests that play the URI directly.
 */
object LocalVideoOpener {
    var open: ((uri: String, play: () -> Unit) -> Unit)? = null
}

/** Keeps read access to the picked file across restarts when possible. */
@Composable
actual fun rememberVideoPicker(onPicked: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val play = { onPicked(uri.toString()) }
            val opener = LocalVideoOpener.open
            if (opener != null) opener(uri.toString(), play) else play()
        }
    }
    return { launcher.launch(arrayOf("video/*", "audio/*")) }
}

@Composable
actual fun rememberSubtitlePicker(onPicked: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            onPicked(uri.toString())
        }
    }
    return {
        launcher.launch(arrayOf("application/x-subrip", "application/x-ssa", "text/vtt", "text/plain", "*/*"))
    }
}

@Composable
actual fun rememberFolderPicker(container: AppContainer): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.let { container.local.addFolder(it.toString()) }
    }
    return {
        val intent = context.explicitRealActivity(documentTreeIntent())
        if (intent == null) {
            Toast.makeText(context, StorageAccessPolicy.NO_DOCUMENTS_UI, Toast.LENGTH_LONG).show()
        } else {
            try {
                launcher.launch(intent)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, StorageAccessPolicy.NO_DOCUMENTS_UI, Toast.LENGTH_LONG).show()
            }
        }
    }
}

@Composable
actual fun rememberStorageScan(container: AppContainer, onUnavailable: (String) -> Unit): StorageScan? {
    val context = LocalContext.current
    val allFiles = remember { context.declaresAllFilesAccess() }
    val access = if (allFiles) StorageAccess.AllFiles else StorageAccess.FolderPicker
    val reportUnavailable by rememberUpdatedState(onUnavailable)
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.let { container.local.addFolder(it.toString()) }
    }
    fun addWhatIsReadable() {
        container.local.addFolders(storageFolderUris(context))
    }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        addWhatIsReadable()
    }
    val read = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        addWhatIsReadable()
    }
    return StorageScan(StorageAccessPolicy.actionLabel(access)) {
        if (access == StorageAccess.FolderPicker) {
            // DocumentsUI lists volumes, including USB, and takes the D-pad on Android TV.
            // The TV stub that only says no app can do this is not launched.
            val intent = context.explicitRealActivity(documentTreeIntent())
            if (intent == null) {
                reportUnavailable(StorageAccessPolicy.NO_DOCUMENTS_UI)
                Toast.makeText(context, StorageAccessPolicy.NO_DOCUMENTS_UI, Toast.LENGTH_LONG).show()
                return@StorageScan
            }
            try {
                tree.launch(intent)
            } catch (_: ActivityNotFoundException) {
                reportUnavailable(StorageAccessPolicy.NO_DOCUMENTS_UI)
                Toast.makeText(context, StorageAccessPolicy.NO_DOCUMENTS_UI, Toast.LENGTH_LONG).show()
            }
            return@StorageScan
        }
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager() -> {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}"),
                )
                try {
                    settings.launch(intent)
                } catch (_: ActivityNotFoundException) {
                    addWhatIsReadable()
                }
            }
            Build.VERSION.SDK_INT <= 32 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED -> read.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
            else -> addWhatIsReadable()
        }
    }
}

/** True only for the website APK, whose debug manifest declares all-files access. The Play bundle does not. */
private fun Context.declaresAllFilesAccess(): Boolean {
    val info = packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
    return info.requestedPermissions?.contains(Manifest.permission.MANAGE_EXTERNAL_STORAGE) == true
}

@Composable
actual fun rememberSavePicker(container: AppContainer): (String, (SaveTarget) -> Unit) -> Unit {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val pending = remember { arrayOfNulls<(SaveTarget) -> Unit>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(SAVE_MIME)) { uri ->
        val onPicked = pending[0]
        pending[0] = null
        if (uri != null && onPicked != null) onPicked(documentSaveTarget(resolver, uri))
    }
    return remember(container, launcher) {
        { name, onPicked ->
            val folder = container.settings.value.downloadDirectory
            if (folder.isNotEmpty()) {
                val created = runCatching {
                    val tree = Uri.parse(folder)
                    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                    DocumentsContract.createDocument(resolver, parent, SAVE_MIME, name)
                }.getOrNull()
                if (created != null) {
                    onPicked(documentSaveTarget(resolver, created))
                } else {
                    Toast.makeText(context, "Can't save to ${container.local.folderOf(folder).name}; pick the folder again in Settings", Toast.LENGTH_LONG).show()
                }
            } else {
                pending[0] = onPicked
                try {
                    launcher.launch(name)
                } catch (e: ActivityNotFoundException) {
                    pending[0] = null
                    Toast.makeText(context, "This device has no file picker to save with", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}

/** A document the picker or the download folder just created for the copy; a failed save deletes it again. */
private fun documentSaveTarget(resolver: ContentResolver, uri: Uri) = SaveTarget(
    label = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uriFileName(uri.toString()) ?: uri.toString(),
    open = { resolver.openOutputStream(uri, "wt") ?: throw IOException("Can't open $uri") },
    discard = { DocumentsContract.deleteDocument(resolver, uri) },
)

/** Any name the user keeps works: the providers keep the extension for this type. */
private const val SAVE_MIME = "application/octet-stream"

@Composable
actual fun rememberDirectoryPicker(title: String, onPicked: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val current by rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        current(uri.toString())
    }
    return {
        val intent = context.explicitRealActivity(documentTreeIntent())
        if (intent == null) {
            Toast.makeText(context, StorageAccessPolicy.NO_DOCUMENTS_UI, Toast.LENGTH_LONG).show()
        } else {
            try {
                launcher.launch(intent)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, StorageAccessPolicy.NO_DOCUMENTS_UI, Toast.LENGTH_LONG).show()
            }
        }
    }
}

actual fun uriFileName(uri: String): String? = Uri.parse(uri).lastPathSegment?.substringAfterLast('/')

@Composable
actual fun appLogoPainter(): Painter = painterResource(R.drawable.ic_logo)

actual fun showWindowsRendererSetting(): Boolean = false
