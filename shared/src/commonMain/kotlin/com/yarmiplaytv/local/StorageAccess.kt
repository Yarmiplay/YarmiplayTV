package com.yarmiplaytv.local

/**
 * How an Android build reaches files outside its own storage.
 * The Play bundle uses the folder picker. The website APK may scan mounted volumes after all-files access.
 */
enum class StorageAccess {
    AllFiles,
    FolderPicker,
}

object StorageAccessPolicy {
    /** [declaresAllFilesAccess] is true only when this build's manifest asks for MANAGE_EXTERNAL_STORAGE. */
    fun forBuild(declaresAllFilesAccess: Boolean): StorageAccess =
        if (declaresAllFilesAccess) StorageAccess.AllFiles else StorageAccess.FolderPicker

    fun actionLabel(access: StorageAccess): String = when (access) {
        StorageAccess.AllFiles -> "Scan USB and internal storage"
        StorageAccess.FolderPicker -> "Choose a folder or USB drive"
    }

    /** Shown when the device has no documents UI, so FTP, SMB, links and Syncplay stay the way in. */
    const val NO_DOCUMENTS_UI =
        "This device has no folder picker. FTP, SMB, web links and Syncplay still work."
}

/**
 * What to offer when a video was opened on its own and the folder beside it still can't be listed.
 * [BrowseStorage] is an in-app list of volumes this process can already read.
 */
enum class SidecarAction {
    ChooseFolder,
    ChooseSubtitle,
    BrowseStorage,
    PlayWithout,
}

data class SidecarPrompt(
    val message: String,
    val positive: SidecarAction,
    val neutral: SidecarAction? = null,
)

fun sidecarActionLabel(action: SidecarAction): String = when (action) {
    SidecarAction.ChooseFolder -> "Choose folder"
    SidecarAction.ChooseSubtitle -> "Choose subtitle"
    SidecarAction.BrowseStorage -> "Browse storage"
    SidecarAction.PlayWithout -> "Play without subtitles"
}

/**
 * Buttons for the subtitle dialog. A folder picker is offered only when a real documents activity exists.
 * The system stub that shows "You don't have an app that can do this" is not one of those.
 * Picking the subtitle file is the way through when the folder can't be listed and no picker exists.
 */
fun sidecarPrompt(canPickFolder: Boolean, canPickSubtitle: Boolean, canBrowseStorage: Boolean): SidecarPrompt {
    val positive = when {
        canBrowseStorage -> SidecarAction.BrowseStorage
        canPickFolder -> SidecarAction.ChooseFolder
        canPickSubtitle -> SidecarAction.ChooseSubtitle
        else -> SidecarAction.PlayWithout
    }
    // A readable volume list already stands in for the system folder picker, so that picker is not a second button.
    val neutral = if (positive != SidecarAction.ChooseSubtitle && canPickSubtitle) SidecarAction.ChooseSubtitle else null
    val message = when (positive) {
        SidecarAction.BrowseStorage ->
            "Choose the folder on this device that contains the video so subtitle files next to it can load."
        SidecarAction.ChooseFolder ->
            "Choose the folder containing this video so YarmiplayTV can find external subtitle files next to it."
        SidecarAction.ChooseSubtitle ->
            "This device has no folder picker. Choose the subtitle file next to the video, or play without it."
        SidecarAction.PlayWithout ->
            "Couldn't look beside this video for subtitle files, and this device has no file picker."
    }
    return SidecarPrompt(message, positive, neutral)
}

/**
 * A resolved activity that opens documents. The system chooser and the Android TV stub activity both
 * answer the folder-picker intent and then show "You don't have an app that can do this".
 */
fun isRealDocumentActivity(packageName: String, className: String): Boolean {
    val pkg = packageName.lowercase()
    val cls = className.lowercase()
    if (pkg.isEmpty() || cls.isEmpty()) return false
    if (pkg == "android" || pkg.startsWith("com.android.internal")) return false
    if ("frameworkpackagestubs" in pkg || pkg.endsWith(".stub") || pkg.endsWith(".stubs") || pkg.endsWith("stubs")) return false
    if (cls.endsWith("resolveractivity") || cls.endsWith("chooseractivity") || "stub" in cls) return false
    return true
}

fun hasRealDocumentActivity(activities: List<Pair<String, String>>): Boolean =
    activities.any { (pkg, cls) -> isRealDocumentActivity(pkg, cls) }

private val STORAGE_VOLUME = Regex("[A-Za-z0-9._-]+")

/** A relative path with no `..` segments. Empty is the volume root. */
fun safeStorageRelativePath(relative: String): Boolean {
    if (relative.contains('\u0000') || relative.contains('\\')) return false
    return relative.split('/').none { it == ".." }
}

/**
 * Filesystem paths for an external-storage document id (`ABCD-1234:Movies/Show.mkv`, `primary:Show.mkv`).
 * The first path is the usual mount. Later ones are the other places TVs put the same volume.
 * Empty when [documentId] is not a volume path.
 */
fun storagePathCandidates(documentId: String): List<String> {
    val decoded = decodeSafDocumentId(documentId)
    val colon = decoded.indexOf(':')
    if (colon <= 0) return emptyList()
    val volume = decoded.substring(0, colon)
    if (!volume.matches(STORAGE_VOLUME)) return emptyList()
    val relative = decoded.substring(colon + 1).trimStart('/')
    if (!safeStorageRelativePath(relative)) return emptyList()
    // MediaProvider ids (`video:123`) are not mount paths. A real volume can still be named like that
    // when the rest of the id is a path.
    if ('/' !in relative && volume.lowercase() in setOf("video", "audio", "image", "images", "playlist")) return emptyList()
    val bases = if (volume.equals("primary", ignoreCase = true)) {
        listOf("/storage/emulated/0", "/sdcard", "/storage/self/primary")
    } else {
        listOf("/storage/$volume", "/mnt/media_rw/$volume")
    }
    return bases.map { base -> if (relative.isEmpty()) base else "$base/$relative" }.distinct()
}

/** Document id of [siblingName] in the same folder as [documentId], or null when the name isn't a single file. */
fun siblingDocumentId(documentId: String, siblingName: String): String? {
    if (siblingName.isEmpty() || '/' in siblingName || '\\' in siblingName || ':' in siblingName || '\u0000' in siblingName) return null
    val decoded = decodeSafDocumentId(documentId)
    val colon = decoded.indexOf(':')
    if (colon <= 0) return null
    val volume = decoded.substring(0, colon)
    if (!volume.matches(STORAGE_VOLUME)) return null
    val relative = decoded.substring(colon + 1)
    if (!safeStorageRelativePath(relative)) return null
    val slash = relative.lastIndexOf('/')
    val parent = if (slash < 0) "" else relative.substring(0, slash + 1)
    return "$volume:$parent$siblingName"
}

/**
 * Names to try when the folder can't be listed: `Show.srt` and `Show.en.srt` for each preferred language.
 * Capped so a long language list doesn't open dozens of documents.
 */
fun sidecarProbeNames(videoName: String, languages: String = "eng,en"): List<String> {
    val stem = videoName.substringBeforeLast('.').trim()
    if (stem.isEmpty() || stem == "." || stem == ".." || '/' in stem || '\\' in stem || '\u0000' in stem) return emptyList()
    val tags = languages.split(',', ';', ' ')
        .map { it.trim() }
        .filter { tag -> tag.isNotEmpty() && tag.length <= 12 && tag.none { it == '/' || it == '\\' || it == '.' || it == ':' } }
        .distinct()
    val names = LinkedHashSet<String>()
    for (ext in listOf("srt", "ass", "ssa", "vtt", "sub", "idx")) {
        names += "$stem.$ext"
        for (tag in tags) names += "$stem.$tag.$ext"
    }
    return names.take(24)
}

/**
 * True when a storage volume can be walked in the app. A file at the root counts. A child directory
 * counts only when that directory itself can be listed, so `/storage/emulated` showing `0` is not
 * enough when `0` cannot be read.
 */
fun storageVolumeBrowsable(
    children: List<Pair<String, Boolean>>,
    childListing: (name: String) -> List<String>?,
): Boolean {
    if (children.any { (name, isDirectory) -> !isDirectory && !name.startsWith(".") }) return true
    return children.any { (name, isDirectory) ->
        isDirectory && name != "self" && !name.startsWith(".") && childListing(name) != null
    }
}

/**
 * Parent directory of the first [candidateFiles] entry whose folder lists that file or [videoName].
 * [listDirectory] returns null when the folder can't be read. A readable folder that doesn't contain
 * the video is skipped, so a wrong mount isn't treated as the video's folder.
 */
fun firstReadableVideoDirectory(
    candidateFiles: List<String>,
    videoName: String,
    listDirectory: (parent: String) -> List<String>?,
): String? {
    for (file in candidateFiles) {
        val slash = file.lastIndexOf('/')
        if (slash <= 0) continue
        val parent = file.substring(0, slash)
        val name = file.substring(slash + 1)
        val names = listDirectory(parent) ?: continue
        if (names.any { it.equals(name, ignoreCase = true) || it.equals(videoName, ignoreCase = true) }) return parent
    }
    return null
}

/** Display name of a DocumentsContract tree id (`primary:Movies`, `ABCD-1234:`). */
fun documentTreeLabel(documentId: String): String {
    val path = documentId.substringAfter(':', documentId)
    val leaf = path.trimEnd('/').substringAfterLast('/')
    if (leaf.isNotEmpty()) return leaf
    val volume = documentId.substringBefore(':')
    return if (volume == "primary" || volume == documentId) "Internal storage" else volume
}

/** One document inside a tree the user granted. [mime] is the provider's type, or null when it didn't say. */
data class SafEntry(
    val id: String,
    val name: String,
    val mime: String?,
    val size: Long = 0L,
    val modified: Long = 0L,
)

/** What to do with one document while walking a granted tree. */
sealed class SafBrowseStep {
    data class Descend(val id: String, val directory: String) : SafBrowseStep()
    data class Media(
        val id: String,
        val name: String,
        val size: Long,
        val modified: Long,
        val directory: String,
    ) : SafBrowseStep()
}

/** DocumentsContract's directory type. Kept as a string so the walk can be tested without Android. */
const val SAF_DIRECTORY_MIME = "vnd.android.document/directory"

/**
 * One document in a Storage Access Framework tree. Hidden directories are not walked.
 * Videos and audio become files; everything else is skipped. [directory] is the path under the picked folder.
 */
fun classifySafEntry(entry: SafEntry, directory: String): SafBrowseStep? {
    if (entry.name.isEmpty()) return null
    if (entry.mime == SAF_DIRECTORY_MIME) {
        if (entry.name.startsWith(".")) return null
        val next = if (directory.isEmpty()) entry.name else "$directory/${entry.name}"
        return SafBrowseStep.Descend(entry.id, next)
    }
    if (!LocalMatcher.isMedia(entry.name, entry.mime)) return null
    return SafBrowseStep.Media(entry.id, entry.name, entry.size, entry.modified, directory)
}

/**
 * Walks a granted tree the way the Android library does: breadth-first, hidden folders skipped,
 * at most [maxFiles] videos and audio files. [childrenOf] lists one folder's documents.
 */
fun browseSaf(
    rootId: String,
    maxFiles: Int = LocalLibrary.MAX_FILES,
    childrenOf: (parentId: String) -> List<SafEntry>,
): List<SafBrowseStep.Media> {
    val out = ArrayList<SafBrowseStep.Media>()
    val pending = ArrayDeque<Pair<String, String>>()
    pending.add(rootId to "")
    while (pending.isNotEmpty() && out.size < maxFiles) {
        val (parent, directory) = pending.removeFirst()
        for (entry in childrenOf(parent)) {
            when (val step = classifySafEntry(entry, directory)) {
                is SafBrowseStep.Descend -> pending.add(step.id to step.directory)
                is SafBrowseStep.Media -> if (out.size < maxFiles) out += step
                null -> Unit
            }
        }
    }
    return out
}

/** Document ids sometimes keep `%2F` in place of `/`. One-byte escapes are enough for a path separator. */
fun decodeSafDocumentId(documentId: String): String {
    if ('%' !in documentId && '+' !in documentId) return documentId
    return buildString(documentId.length) {
        var i = 0
        while (i < documentId.length) {
            val c = documentId[i]
            if (c == '%' && i + 2 < documentId.length) {
                val byte = documentId.substring(i + 1, i + 3).toIntOrNull(16)
                if (byte != null) {
                    append(byte.toChar())
                    i += 3
                    continue
                }
            }
            append(if (c == '+') ' ' else c)
            i++
        }
    }
}

/**
 * Folder id of a tree document. `ABCD-1234:Movies/Show.mkv` is `ABCD-1234:Movies`.
 * A file on the tree root (`primary:Show.mkv` when the tree is `primary:`) uses [treeId].
 */
fun safParentDocumentId(documentId: String, treeId: String): String {
    val decoded = decodeSafDocumentId(documentId)
    val tree = decodeSafDocumentId(treeId)
    val slash = decoded.lastIndexOf('/')
    if (slash <= 0) return tree
    val parent = decoded.substring(0, slash)
    return if (parent.isEmpty() || parent == decoded) tree else parent
}

/**
 * The file's own name. A provider that returns the document id (or nothing) as the display name
 * still yields `Show.mkv` from `ABCD-1234:Movies/Show.mkv`.
 */
fun safFileName(displayName: String?, documentId: String): String {
    val decodedId = decodeSafDocumentId(documentId)
    val leaf = decodedId.substringAfterLast('/').substringAfterLast(':').trim()
    val shown = displayName?.trim().orEmpty()
    if (shown.isEmpty()) return leaf.ifEmpty { documentId }
    if (shown == documentId || shown == decodedId) return leaf.ifEmpty { shown }
    if ('/' in shown || ':' in shown || '%' in shown) {
        val fromShown = decodeSafDocumentId(shown).substringAfterLast('/').substringAfterLast(':').trim()
        if (fromShown.isNotEmpty() && ':' !in fromShown) return fromShown
    }
    return shown
}

/**
 * The folder id that contains [videoName], walking from [rootId]. Hidden folders are skipped.
 * Null when the video is not in the tree.
 */
fun safFolderContaining(
    rootId: String,
    videoName: String,
    childrenOf: (parentId: String) -> List<SafEntry>,
): String? {
    val pending = ArrayDeque<String>()
    pending.add(rootId)
    val seen = HashSet<String>()
    var walked = 0
    while (pending.isNotEmpty() && walked < LocalLibrary.MAX_FILES) {
        val parent = pending.removeFirst()
        if (!seen.add(parent)) continue
        walked++
        for (entry in childrenOf(parent)) {
            if (entry.mime == SAF_DIRECTORY_MIME) {
                if (entry.name.isNotEmpty() && !entry.name.startsWith(".")) pending.add(entry.id)
            } else if (entry.name.equals(videoName, ignoreCase = true)) {
                return parent
            }
        }
    }
    return null
}
