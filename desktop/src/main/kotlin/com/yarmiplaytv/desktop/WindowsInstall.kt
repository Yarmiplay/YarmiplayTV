package com.yarmiplaytv.desktop

import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Crash-safe Windows install layout. The new tree is written beside the live one, flushed, and checked
 * before the live directory is renamed out of the way. A power loss during the copy leaves the installed
 * app untouched. A power loss during the rename is finished or undone the next time setup or the app starts.
 *
 * `data` (portable settings, when present) is carried across. Settings for a normal install live in AppData
 * and are not in this directory.
 */
internal const val INSTALL_MARKER = ".install-complete"
internal const val INSTALL_MANIFEST = ".install-manifest"

internal fun stagingDirOf(dest: File): File = siblingInstallDir(dest, ".new")

internal fun rollbackDirOf(dest: File): File = siblingInstallDir(dest, ".prev")

private fun siblingInstallDir(dest: File, suffix: String): File {
    val parent = dest.absoluteFile.parentFile ?: return File(dest.name + suffix)
    return File(parent, dest.name + suffix)
}

internal data class StagedFile(val relativePath: String, val sha256: String, val size: Long)

internal data class InstallManifest(val version: String, val files: List<StagedFile>)

internal enum class InstallRecovery {
    /** Nothing to do. */
    None,
    /** An incomplete staging directory was removed. The installed app was left as it was. */
    DiscardedStaging,
    /** A finished staging directory was swapped in. */
    FinishedSwap,
    /** The installed tree was damaged, so the previous version was put back. */
    RolledBack,
}

/**
 * [FileChannel.force] is `fsync` on Linux and `FlushFileBuffers` on Windows. The bytes of a copied jar
 * have to reach the disk before the install is allowed to replace the running copy: a power loss after
 * the file size is updated but before the cache is flushed leaves a full-size file of zeros.
 */
internal fun syncFile(file: File) {
    FileOutputStream(file, true).use { out ->
        out.channel.force(true)
    }
}

/** True when [file] is missing, empty, or its sampled bytes are all zeros (the power-loss shape). */
internal fun fileIsAllZero(file: File, sample: Int = 8192): Boolean {
    if (!file.isFile) return true
    val length = file.length()
    if (length <= 0L) return true
    file.inputStream().use { input ->
        val take = sample.toLong().coerceAtMost(length).toInt()
        val head = ByteArray(take)
        val headN = input.read(head)
        if (headN <= 0) return true
        if (head.copyOf(headN).any { it != 0.toByte() }) return false
        if (length > headN) {
            val tailTake = sample.toLong().coerceAtMost(length - headN).toInt()
            val channel = input.channel
            channel.position(length - tailTake)
            val tail = ByteArray(tailTake)
            val tailN = channel.read(java.nio.ByteBuffer.wrap(tail))
            if (tailN > 0 && tail.copyOf(tailN).any { it != 0.toByte() }) return false
        }
        return true
    }
}

/**
 * The tree can be launched: the launcher, its cfg, and every jar are present and not zero-filled.
 * Older installs have no [INSTALL_MARKER]; a missing marker is not by itself damage.
 */
internal fun installHealthy(dir: File): Boolean {
    if (!dir.isDirectory) return false
    val exe = File(dir, "YarmiplayTV.exe")
    if (!exe.isFile || exe.length() == 0L || fileIsAllZero(exe)) return false
    val cfg = File(dir, "app/YarmiplayTV.cfg")
    if (!cfg.isFile || cfg.length() == 0L || fileIsAllZero(cfg)) return false
    val inner = File(dir, "YarmiplayTV-app.exe")
    val innerCfg = File(dir, "app/YarmiplayTV-app.cfg")
    if (inner.isFile && (!innerCfg.isFile || innerCfg.length() == 0L || fileIsAllZero(innerCfg))) return false
    val app = File(dir, "app")
    if (!app.isDirectory) return false
    val jars = app.walkTopDown().filter { it.isFile && it.name.endsWith(".jar", ignoreCase = true) }.toList()
    if (jars.isEmpty()) return false
    return jars.none { it.length() == 0L || fileIsAllZero(it) }
}

/**
 * Copies [source] into [staging], flushing every file and checking its SHA-256 before the completion
 * marker is written. [beforeFile] runs before each file is copied so a test can stop in the middle.
 * [dest] is not touched. An exception leaves [staging] without [INSTALL_MARKER].
 */
internal fun stageAppImage(
    source: File,
    staging: File,
    version: String,
    onFraction: (Float) -> Unit = {},
    sync: (File) -> Unit = ::syncFile,
    beforeFile: (relative: String, index: Int, total: Int) -> Unit = { _, _, _ -> },
): InstallManifest {
    if (staging.exists()) staging.deleteRecursively()
    if (!staging.mkdirs() && !staging.isDirectory) error("Couldn't create ${staging.path}")
    val files = source.walkTopDown().filter { it.isFile }.toList()
    val totalBytes = files.sumOf { it.length() }.coerceAtLeast(1L)
    var copied = 0L
    val staged = ArrayList<StagedFile>(files.size)
    files.forEachIndexed { index, file ->
        val relative = file.relativeTo(source).invariantSeparatorsPath
        beforeFile(relative, index, files.size)
        val target = File(staging, relative)
        val parent = target.parentFile
        if (parent != null && !parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
            error("Couldn't create folder ${parent.path}")
        }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            target.outputStream().use { output ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    digest.update(buf, 0, n)
                }
            }
        }
        sync(target)
        val expected = digest.digest().toHex()
        val actual = sha256(target)
        if (actual != expected || target.length() != file.length()) {
            error("Copied ${relative} didn't match the setup package")
        }
        if (isInstallPayload(relative) && fileIsAllZero(target)) {
            error("Copied ${relative} was empty on disk")
        }
        staged += StagedFile(relative, expected, target.length())
        copied += file.length()
        onFraction((copied.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
    }
    val manifest = InstallManifest(version, staged)
    writeManifest(staging, manifest, sync)
    verifyInstallTree(staging, requireMarker = false)
    val marker = File(staging, INSTALL_MARKER)
    marker.writeText("version=$version\nfiles=${staged.size}\n")
    sync(marker)
    onFraction(1f)
    return manifest
}

/** Re-reads [dir] and checks it against [INSTALL_MANIFEST]. */
internal fun verifyInstallTree(dir: File, requireMarker: Boolean = true): InstallManifest {
    val manifest = readManifest(dir)
    for (entry in manifest.files) {
        val file = File(dir, entry.relativePath)
        if (!file.isFile) error("Missing ${entry.relativePath}")
        if (file.length() != entry.size) error("Size mismatch for ${entry.relativePath}")
        if (!sha256(file).equals(entry.sha256, ignoreCase = true)) error("Hash mismatch for ${entry.relativePath}")
        if (isInstallPayload(entry.relativePath) && fileIsAllZero(file)) error("${entry.relativePath} was empty on disk")
    }
    if (requireMarker) {
        val marker = File(dir, INSTALL_MARKER)
        if (!marker.isFile || marker.length() == 0L || fileIsAllZero(marker)) error("The install did not finish writing")
    }
    return manifest
}

internal fun stagingReady(staging: File): Boolean {
    if (!staging.isDirectory) return false
    val marker = File(staging, INSTALL_MARKER)
    if (!marker.isFile || marker.length() == 0L || fileIsAllZero(marker)) return false
    if (!installHealthy(staging)) return false
    return runCatching { verifyInstallTree(staging) }.isSuccess
}

/**
 * Puts a finished [staging] tree in [dest]'s place and keeps a healthy [dest] as [rollback].
 * User `data` moves with the new tree. If the rename cannot finish, `data` is put back and the live
 * directory is restored when that is still possible.
 */
internal fun commitStagedInstall(dest: File, staging: File, rollback: File) {
    if (!stagingReady(staging)) error("The new files didn't check out")
    if (!tryFinishSwap(dest, staging, rollback)) error("Couldn't switch to the new version")
    if (!installHealthy(dest)) error("The new install didn't check out")
}

/**
 * Finishes a swap that stopped halfway, puts a damaged install back, or deletes a staging folder
 * that never finished. Returns [InstallRecovery.None] when a directory is still locked.
 */
internal fun recoverWindowsInstall(dest: File): InstallRecovery {
    val staging = stagingDirOf(dest)
    val rollback = rollbackDirOf(dest)
    val stagingOk = stagingReady(staging)
    val destOk = installHealthy(dest)
    val rollbackOk = installHealthy(rollback)
    if (stagingOk) {
        return if (tryFinishSwap(dest, staging, rollback) && installHealthy(dest)) {
            InstallRecovery.FinishedSwap
        } else {
            InstallRecovery.None
        }
    }
    if (!destOk && rollbackOk) {
        return if (tryRestoreRollback(dest, rollback, staging)) InstallRecovery.RolledBack else InstallRecovery.None
    }
    if (destOk && staging.exists()) {
        moveDirectory(File(staging, "data"), File(dest, "data"))
        if (!staging.deleteRecursively() && staging.exists()) return InstallRecovery.None
        return InstallRecovery.DiscardedStaging
    }
    return InstallRecovery.None
}

/** Deletes the previous version after the new one has actually started. */
internal fun discardRollback(dest: File) {
    if (!installHealthy(dest)) return
    val rollback = rollbackDirOf(dest)
    if (rollback.exists()) rollback.deleteRecursively()
}

/**
 * Shortcuts and "start the app again" should use `YarmiplayTV.exe`. The jpackage launcher may sit
 * beside it as `YarmiplayTV-app.exe` so a small guard can roll back before Java starts.
 */
internal fun facingLauncher(launcher: File): File {
    val dir = parentDirOf(launcher) ?: return launcher
    if (!launcher.name.equals("YarmiplayTV-app.exe", ignoreCase = true)) return launcher
    val guard = File(dir, "YarmiplayTV.exe")
    return if (guard.isFile) guard else launcher
}

private fun tryFinishSwap(dest: File, staging: File, rollback: File): Boolean {
    val movedData = moveDirectory(File(dest, "data"), File(staging, "data"))
    val destExisted = dest.exists()
    val destWasHealthy = destExisted && installHealthy(dest)
    try {
        if (destExisted) {
            if (destWasHealthy) {
                if (rollback.exists() && !rollback.deleteRecursively() && rollback.exists()) {
                    error("Couldn't replace the previous rollback")
                }
                if (!dest.renameTo(rollback)) error("Couldn't move the current install aside")
            } else if (!dest.deleteRecursively() && dest.exists()) {
                error("Couldn't remove the damaged install")
            }
        }
        if (!staging.renameTo(dest)) error("Couldn't switch to the new version")
        return true
    } catch (_: Exception) {
        if (!dest.exists() && rollback.exists() && destWasHealthy) rollback.renameTo(dest)
        if (movedData && dest.exists()) moveDirectory(File(staging, "data"), File(dest, "data"))
        return false
    }
}

private fun tryRestoreRollback(dest: File, rollback: File, staging: File): Boolean {
    val movedData = moveDirectory(File(dest, "data"), File(rollback, "data"))
    try {
        if (dest.exists() && !dest.deleteRecursively() && dest.exists()) error("Couldn't remove the damaged install")
        if (!rollback.renameTo(dest)) error("Couldn't restore the previous version")
        if (staging.exists()) {
            moveDirectory(File(staging, "data"), File(dest, "data"))
            staging.deleteRecursively()
        }
        return installHealthy(dest)
    } catch (_: Exception) {
        if (!dest.exists() && rollback.exists()) rollback.renameTo(dest)
        if (movedData && dest.exists()) moveDirectory(File(rollback, "data"), File(dest, "data"))
        return false
    }
}

/** Moves [from] onto [to] when [to] is absent. Returns whether [from] was moved. */
internal fun moveDirectory(from: File, to: File): Boolean {
    if (!from.isDirectory) return false
    if (to.exists()) return false
    to.parentFile?.mkdirs()
    if (from.renameTo(to)) return true
    from.copyRecursively(to, overwrite = false)
    if (!from.deleteRecursively() && from.exists()) return false
    return to.isDirectory
}

private fun isInstallPayload(relative: String): Boolean {
    val name = relative.substringAfterLast('/')
    return name.equals("YarmiplayTV.cfg", ignoreCase = true) ||
        name.equals("YarmiplayTV-app.cfg", ignoreCase = true) ||
        name.endsWith(".jar", ignoreCase = true) ||
        name.equals("YarmiplayTV.exe", ignoreCase = true)
}

private fun writeManifest(dir: File, manifest: InstallManifest, sync: (File) -> Unit) {
    val file = File(dir, INSTALL_MANIFEST)
    file.writeText(buildString {
        append("version=").append(manifest.version).append('\n')
        for (entry in manifest.files) {
            append(entry.sha256).append('\t').append(entry.size).append('\t').append(entry.relativePath).append('\n')
        }
    })
    sync(file)
}

private fun readManifest(dir: File): InstallManifest {
    val file = File(dir, INSTALL_MANIFEST)
    if (!file.isFile) error("Missing install manifest")
    val lines = file.readLines()
    val version = lines.firstOrNull { it.startsWith("version=") }?.substringAfter("version=")?.trim().orEmpty()
    if (version.isEmpty()) error("Install manifest has no version")
    val files = lines.mapNotNull { line ->
        if (line.startsWith("version=") || line.isBlank()) return@mapNotNull null
        val parts = line.split('\t', limit = 3)
        if (parts.size != 3) error("Install manifest is damaged")
        val size = parts[1].toLongOrNull() ?: error("Install manifest is damaged")
        StagedFile(parts[2], parts[0], size)
    }
    if (files.isEmpty()) error("Install manifest lists no files")
    return InstallManifest(version, files)
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buf = ByteArray(256 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            digest.update(buf, 0, n)
        }
    }
    return digest.digest().toHex()
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
