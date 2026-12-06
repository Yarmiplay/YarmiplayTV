package com.yarmiplaytv.local

import com.yarmiplaytv.Logger
import com.yarmiplaytv.data.SettingsStore
import com.yarmiplaytv.media.ExternalSubtitle
import com.yarmiplaytv.media.sidecarLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.channels.FileChannel

data class LocalFolder(val uri: String, val name: String)

/**
 * The user's media folders (persisted in settings) and an index of the videos inside them, used to
 * resolve shared-playlist entries like desktop Syncplay's media directories, plus helpers for
 * single files opened directly. Platforms supply folder scanning and file descriptions.
 */
abstract class LocalLibrary(
    private val settingsStore: SettingsStore,
    protected val scope: CoroutineScope,
) {
    private val _folders = MutableStateFlow<List<LocalFolder>>(emptyList())
    val folders: StateFlow<List<LocalFolder>> = _folders.asStateFlow()

    private val _files = MutableStateFlow<List<LocalFile>>(emptyList())
    val files: StateFlow<List<LocalFile>> = _files.asStateFlow()

    private val _opened = MutableStateFlow<List<LocalFile>>(emptyList())
    /** Files picked directly this session (outside the media folders too), most recent last; the relay offers them. */
    val opened: StateFlow<List<LocalFile>> = _opened.asStateFlow()

    private val _indexing = MutableStateFlow(false)
    val indexing: StateFlow<Boolean> = _indexing.asStateFlow()

    private val indexLock = Mutex()
    private var lastIndexAt = 0L

    val hasFolders: Boolean get() = _folders.value.isNotEmpty()

    /** Loads the saved folders and indexes them; subclasses call this at the end of their constructor. */
    protected fun start(initialFolders: List<String>) {
        _folders.value = initialFolders.map(::folderOf)
        if (initialFolders.isNotEmpty()) scope.launch { refresh() }
    }

    fun addFolder(uri: String) {
        addFolders(listOf(uri))
    }

    /** Adds every folder that is not already saved, then indexes once. */
    fun addFolders(uris: Collection<String>) {
        val known = _folders.value.map { it.uri }.toSet()
        val extra = uris.filter { it.isNotBlank() && it !in known }
        extra.forEach(::onFolderAdded)
        if (extra.isEmpty()) return
        _folders.value = _folders.value + extra.map(::folderOf)
        persistAndRefresh()
    }

    fun removeFolder(folder: LocalFolder) {
        onFolderRemoved(folder.uri)
        _folders.value = _folders.value.filterNot { it.uri == folder.uri }
        persistAndRefresh()
    }

    private fun persistAndRefresh() {
        scope.launch {
            settingsStore.saveLocalFolders(_folders.value.map { it.uri })
            refresh()
        }
    }

    suspend fun refresh() = indexLock.withLock {
        _indexing.value = true
        try {
            val found = withContext(Dispatchers.IO) {
                _folders.value.flatMap { folder ->
                    runCatching { scan(folder) }
                        .onFailure { Logger.w(TAG, "Cannot read ${folder.name}", it) }
                        .getOrDefault(emptyList())
                }
            }
            _files.value = found.sortedBy { it.name.lowercase() }
            lastIndexAt = System.currentTimeMillis()
            Logger.i(TAG, "Indexed ${found.size} videos in ${_folders.value.size} folder(s)")
        } finally {
            _indexing.value = false
        }
    }

    /** Looks up a playlist filename; re-indexes once if it isn't there (files may have been added). */
    suspend fun resolve(fileName: String): LocalMatcher.Match? {
        if (!hasFolders) return null
        LocalMatcher.find(_files.value, fileName)?.let { return it }
        if (System.currentTimeMillis() - lastIndexAt < MIN_REFRESH_MS) return null
        refresh()
        return LocalMatcher.find(_files.value, fileName)
    }

    /** Name and size of a single file URI. */
    abstract suspend fun describe(uri: String): LocalFile

    fun rememberOpened(file: LocalFile) {
        _opened.update { list -> (list.filterNot { it.uri == file.uri } + file).takeLast(MAX_OPENED) }
    }

    /** Opens [uri] for reading at any offset (to serve it to the room's file relay); blocking, call on IO. */
    abstract fun openChannel(uri: String): FileChannel

    /** Videos inside [folder] and its subfolders (at most [MAX_FILES]); runs on the IO dispatcher. */
    protected abstract fun scan(folder: LocalFolder): List<LocalFile>

    /**
     * The other videos in the folder [uri] is in, for a file opened outside the media folders; empty where the
     * platform can't list it (Android's picked files). Blocking, call on IO.
     */
    open fun neighbours(uri: String): List<LocalFile> = emptyList()

    /**
     * Subtitle files beside the video at [videoUri] (`Episode.srt`, `Episode.en.ass`). Empty when the folder
     * can't be listed, such as a file opened on its own.
     */
    open fun sidecarsBeside(videoUri: String, videoName: String): List<ExternalSubtitle> = emptyList()

    /**
     * Subtitle files inside the granted folder [folderUri] matching [videoName], used right after the user
     * picks a folder to find subtitles for a single-file URI opened from another app.
     */
    open fun sidecarsInFolder(folderUri: String, videoName: String): List<ExternalSubtitle> = emptyList()

    /**
     * True when [videoUri] is a single-file URI whose parent folder cannot yet be listed to discover sidecar
     * subtitles (neither via `/tree/`, nor an already-indexed folder, nor granted storage access).
     */
    open fun needsSidecarFolderAccess(videoUri: String, videoName: String): Boolean = false

    /** One subtitle the user picked. Android copies a content URI into a file the player can open. */
    open fun externalSubtitle(uri: String, displayName: String): ExternalSubtitle {
        val name = displayName.substringAfterLast('/').substringAfterLast('\\').ifBlank { displayName }
        val title = name.substringBeforeLast('.').ifBlank { name }
        return ExternalSubtitle(uri, title, sidecarLanguage(name))
    }

    /** The folder entry (with display name) for a folder URI. */
    abstract fun folderOf(uri: String): LocalFolder

    protected open fun onFolderAdded(uri: String) {}
    protected open fun onFolderRemoved(uri: String) {}

    companion object {
        private const val TAG = "LocalLibrary"
        private const val MIN_REFRESH_MS = 30_000L
        const val MAX_FILES = 20_000
        private const val MAX_OPENED = 200
    }
}
