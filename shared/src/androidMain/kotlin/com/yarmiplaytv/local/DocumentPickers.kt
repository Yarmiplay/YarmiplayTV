package com.yarmiplaytv.local

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

private val SUBTITLE_MIME_TYPES = arrayOf(
    "application/x-subrip",
    "application/x-ssa",
    "text/vtt",
    "text/plain",
    "application/octet-stream",
    "*/*",
)

/** The folder-picker intent, with the grants a tree selection needs to be kept. */
fun documentTreeIntent(initial: Uri? = null): Intent =
    Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
        addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
        )
        if (initial != null) putExtra(DocumentsContract.EXTRA_INITIAL_URI, initial)
    }

/** Activities that match [intent], including ones that are not the default. */
fun Context.activitiesFor(intent: Intent): List<Pair<String, String>> {
    @Suppress("DEPRECATION")
    val infos = packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
    return infos.map { it.activityInfo.packageName.orEmpty() to it.activityInfo.name.orEmpty() }
}

/**
 * [intent] aimed at a real documents activity. Null when the only match is the system chooser or the
 * Android TV stub that shows "You don't have an app that can do this".
 */
fun Context.explicitRealActivity(intent: Intent): Intent? {
    val real = activitiesFor(intent).firstOrNull { (pkg, cls) -> isRealDocumentActivity(pkg, cls) } ?: return null
    return Intent(intent).setComponent(ComponentName(real.first, real.second))
}

/** True when a folder picker exists that is not the TV stub. */
fun Context.canOpenDocumentTree(): Boolean = explicitRealActivity(documentTreeIntent()) != null

/**
 * An intent that picks one subtitle file. `ACTION_OPEN_DOCUMENT` first, then `ACTION_GET_CONTENT`
 * when the device has no documents UI for the first. Null when neither has a real activity.
 */
fun Context.subtitlePickIntent(initial: Uri?): Intent? {
    val open = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
        putExtra(Intent.EXTRA_MIME_TYPES, SUBTITLE_MIME_TYPES)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        if (initial != null) putExtra(DocumentsContract.EXTRA_INITIAL_URI, initial)
    }
    explicitRealActivity(open)?.let { return it }
    val get = Intent(Intent.ACTION_GET_CONTENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
        putExtra(Intent.EXTRA_MIME_TYPES, SUBTITLE_MIME_TYPES)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (initial != null) putExtra(DocumentsContract.EXTRA_INITIAL_URI, initial)
    }
    return explicitRealActivity(get)
}

/**
 * True when `/storage` lists at least one volume whose own folder can be listed. That is the in-app
 * browser. A volume name with no readable contents is not enough.
 */
fun storageBrowserAvailable(): Boolean {
    val volumes = runCatching {
        File("/storage").listFiles()?.filter { it.name != "self" && !it.name.startsWith(".") && it.isDirectory }
    }.getOrNull().orEmpty()
    return volumes.any { volume ->
        val children = volume.listFiles() ?: return@any false
        storageVolumeBrowsable(children.map { it.name to it.isDirectory }) { name ->
            File(volume, name).list()?.toList()
        }
    }
}
