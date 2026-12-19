package com.yarmiplaytv.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.IOException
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
    ): File = dirNamed("YarmiplayTV", osName, env, home)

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

    /** The folder the app used while it was called SyncplayTV. */
    fun legacyConfigDir(
        osName: String = System.getProperty("os.name").orEmpty(),
        env: (String) -> String? = System::getenv,
        home: String = System.getProperty("user.home").orEmpty(),
    ): File = dirNamed("SyncplayTV", osName, env, home)

    /** Moves [legacy] to [target] if only the legacy folder exists, so settings survive the rename. */
    fun migrateLegacyConfig(target: File = configDir(), legacy: File = legacyConfigDir()): File {
        if (!target.exists() && legacy.isDirectory) legacy.renameTo(target)
        return target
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
                File(env("LOCALAPPDATA")?.takeIf { it.isNotBlank() } ?: File(home, "AppData/Local").path, "YarmiplayTV/cache")
            os.startsWith("mac") || os.startsWith("darwin") -> File(home, "Library/Caches/YarmiplayTV")
            else -> File(env("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() } ?: File(home, ".cache").path, "yarmiplaytv")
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
        PreferenceDataStoreFactory.createWithPath(scope = scope, produceFile = { file.toOkioPath() }),
        isTv = false,
        isDesktop = true,
    )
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
