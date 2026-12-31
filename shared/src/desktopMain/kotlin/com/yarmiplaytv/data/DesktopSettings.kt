package com.yarmiplaytv.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.FileStorage
import androidx.datastore.core.InterProcessCoordinator
import androidx.datastore.core.ReadScope
import androidx.datastore.core.Storage
import androidx.datastore.core.StorageConnection
import androidx.datastore.core.WriteScope
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesFileSerializer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/** Where the desktop app keeps its settings. */
object DesktopPaths {
    fun configDir(
        osName: String = System.getProperty("os.name").orEmpty(),
        env: (String) -> String? = System::getenv,
        home: String = System.getProperty("user.home").orEmpty(),
    ): File = dirNamed("Comfyplay", osName, env, home)

    /**
     * The portable Windows app's settings folder, data next to its launcher so the settings move with it;
     * null for an installed app. The portable zip's launcher sets yarmiplaytv.portable, and every jpackage
     * launcher sets jpackage.app-path.
     */
    fun portableDir(
        portable: String? = System.getProperty("yarmiplaytv.portable"),
        launcher: String? = System.getProperty("jpackage.app-path"),
    ): File? {
        if (portable.isNullOrEmpty() || launcher.isNullOrEmpty()) return null
        return File(File(launcher).absoluteFile.parentFile, "data")
    }

    /** The folder YarmiplayTV used. Copied, never moved, so that install can still run. */
    fun yarmiplayConfigDir(
        osName: String = System.getProperty("os.name").orEmpty(),
        env: (String) -> String? = System::getenv,
        home: String = System.getProperty("user.home").orEmpty(),
    ): File = dirNamed("YarmiplayTV", osName, env, home)

    /** The folder the app used while it was called SyncplayTV. */
    fun legacyConfigDir(
        osName: String = System.getProperty("os.name").orEmpty(),
        env: (String) -> String? = System::getenv,
        home: String = System.getProperty("user.home").orEmpty(),
    ): File = dirNamed("SyncplayTV", osName, env, home)

    /**
     * Copies an older data folder into [target] when [target] is missing or empty.
     * The source folder is left untouched. Safe to call on every launch.
     */
    fun migrateLegacyConfig(
        target: File = configDir(),
        legacy: File = yarmiplayConfigDir(),
        older: File = legacyConfigDir(),
        portableLauncher: String? = System.getProperty("jpackage.app-path"),
    ): File {
        copyFolderIfNeeded(target, legacy)
        if (!hasSettings(target)) copyFolderIfNeeded(target, older)
        copyPortableDataIfNeeded(portableLauncher)
        return target
    }

    /** Portable ZIP: copy `../YarmiplayTV/data` beside a new Comfyplay folder when this copy has no settings yet. */
    fun copyPortableDataIfNeeded(launcher: String? = System.getProperty("jpackage.app-path")) {
        if (launcher.isNullOrEmpty()) return
        val destData = File(File(launcher).absoluteFile.parentFile, "data")
        if (hasSettings(destData)) return
        val parent = File(launcher).absoluteFile.parentFile?.parentFile ?: return
        val oldData = File(parent, "YarmiplayTV/data")
        if (oldData.isDirectory) copyFolderIfNeeded(destData, oldData)
    }

    private fun hasSettings(dir: File): Boolean =
        dir.isDirectory && (File(dir, "settings.preferences_pb").isFile || dir.list()?.isNotEmpty() == true)

    private fun copyFolderIfNeeded(target: File, source: File) {
        if (!source.isDirectory) return
        if (hasSettings(target)) return
        target.mkdirs()
        source.walkTopDown().forEach { file ->
            val dest = File(target, file.relativeTo(source).path)
            if (file.isDirectory) dest.mkdirs()
            else if (!dest.exists()) file.copyTo(dest, overwrite = false)
        }
    }

    /** Disposable data (the file relay's cache): never roams, and the OS may clear it. */
    fun cacheDir(
        osName: String = System.getProperty("os.name").orEmpty(),
        env: (String) -> String? = System::getenv,
        home: String = System.getProperty("user.home").orEmpty(),
    ): File {
        val os = osName.lowercase()
        return when {
            os.startsWith("windows") ->
                File(env("LOCALAPPDATA")?.takeIf { it.isNotBlank() } ?: File(home, "AppData/Local").path, "Comfyplay/cache")
            os.startsWith("mac") || os.startsWith("darwin") -> File(home, "Library/Caches/Comfyplay")
            else -> File(env("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() } ?: File(home, ".cache").path, "comfyplay")
        }
    }

    private fun dirNamed(name: String, osName: String, env: (String) -> String?, home: String): File {
        val os = osName.lowercase()
        return when {
            os.startsWith("windows") ->
                File(env("APPDATA")?.takeIf { it.isNotBlank() } ?: File(home, "AppData/Roaming").path, name)
            os.startsWith("mac") || os.startsWith("darwin") ->
                File(home, "Library/Application Support/$name")
            else ->
                File(env("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() } ?: File(home, ".config").path, name.lowercase())
        }
    }
}

/**
 * Settings persisted with DataStore in [dir] (created if missing). Only one store per file may be
 * active in a process; cancel [scope] before opening the same file again.
 */
fun desktopSettingsStore(
    dir: File = DesktopPaths.configDir(),
    scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
): SettingsStore {
    val file = File(dir, "settings.preferences_pb")
    makeSettingsPrivate(dir, file)
    return SettingsStore(
        desktopPreferencesDataStore(file, scope),
        isTv = false,
        isDesktop = true,
    )
}

/**
 * File-backed preferences for desktop. Reads wait for an in-flight replace: DataStore's own
 * reader opens the destination even when a write holds the lock, and on Windows that open
 * handle makes `Files.move` fail with AccessDeniedException.
 */
fun desktopPreferencesDataStore(
    file: File,
    scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
): DataStore<Preferences> = PreferenceDataStoreFactory.create(
    storage = SerializedStorage(
        FileStorage(
            serializer = PreferencesFileSerializer,
            produceFile = { file },
        ),
    ),
    scope = scope,
)

/**
 * Serializes DataStore reads with writes. [FileStorage.readScope] uses [Mutex.tryLock] and still
 * opens the file when the lock is busy, which is what races the Windows atomic replace.
 */
internal class SerializedStorage<T>(private val delegate: Storage<T>) : Storage<T> {
    override fun createConnection(): StorageConnection<T> = SerializedConnection(delegate.createConnection())
}

private class SerializedConnection<T>(
    private val delegate: StorageConnection<T>,
) : StorageConnection<T> {
    private val mutex = Mutex()

    override val coordinator: InterProcessCoordinator
        get() = delegate.coordinator

    override suspend fun <R> readScope(block: suspend ReadScope<T>.(locked: Boolean) -> R): R =
        mutex.withLock { delegate.readScope(block) }

    override suspend fun writeScope(block: suspend WriteScope<T>.() -> Unit) {
        mutex.withLock {
            var last: IOException? = null
            repeat(WINDOWS_REPLACE_ATTEMPTS) { attempt ->
                try {
                    delegate.writeScope(block)
                    return
                } catch (e: IOException) {
                    if (!e.isWindowsReplaceDenied()) throw e
                    last = e
                    delay(WINDOWS_REPLACE_DELAY_MS * (attempt + 1))
                }
            }
            throw last ?: IOException("Unable to replace the settings file")
        }
    }

    override fun close() = delegate.close()
}

private const val WINDOWS_REPLACE_ATTEMPTS = 8
private const val WINDOWS_REPLACE_DELAY_MS = 10L

private fun IOException.isWindowsReplaceDenied(): Boolean {
    var current: Throwable? = this
    while (current != null) {
        if (current is AccessDeniedException) return true
        current = current.cause
    }
    return false
}

/**
 * The settings hold every saved token and password. On macOS and Linux [dir] is created (or, from an older
 * version, changed to) rwx------, so no other user can read anything in it, and an existing [file] is made
 * rw-------. Elsewhere (Windows) this only creates [dir]; a folder under the user's profile is already theirs.
 */
internal fun makeSettingsPrivate(dir: File, file: File) {
    val posix = FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
    if (!posix) {
        dir.mkdirs()
        return
    }
    val path = dir.toPath()
    try {
        if (!Files.isDirectory(path)) {
            path.toAbsolutePath().parent?.let { Files.createDirectories(it) }
            try {
                Files.createDirectory(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
            } catch (_: FileAlreadyExistsException) {
            }
        }
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwx------"))
        if (file.isFile) Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
    } catch (_: IOException) {
        // Settings still load and save; only the permissions stay as they were.
        dir.mkdirs()
    } catch (_: UnsupportedOperationException) {
        dir.mkdirs()
    }
}
