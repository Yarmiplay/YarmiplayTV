package com.yarmiplaytv.desktop

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Crash-safe Windows install layout. The new tree is written beside the live one, flushed, and checked
 * before the live directory is renamed out of the way. A power loss during the copy leaves the installed
 * app untouched. A power loss during the rename is finished or undone the next time setup or the app starts.
 *
 * Renaming the install folder fails while any process still has it as its current directory. The in-app
 * updater's helper is one of those processes, so a failed rename replaces the files in place instead.
 * `data` (portable settings) and `cache` stay. Settings for a normal install live in Roaming and are not here.
 */
internal const val INSTALL_MARKER = ".install-complete"
internal const val INSTALL_MANIFEST = ".install-manifest"

/** A new file waiting beside the live one. The live file is still the previous version. */
internal const val INCOMING_SUFFIX = ".yptv-new"

/** The previous bytes, kept until the new file is in place and checked. */
internal const val PREVIOUS_SUFFIX = ".yptv-old"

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
 * User `data` moves with the new tree. When the folder itself cannot be renamed, the files are
 * replaced in place and the previous bytes stay until each new file is in place. A failure puts
 * the previous files back. [moveDir] is the directory rename; tests pass one that refuses.
 */
internal fun commitStagedInstall(
    dest: File,
    staging: File,
    rollback: File,
    moveDir: (File, File) -> Boolean = ::moveInstallDirectory,
) {
    if (!stagingReady(staging)) error("The new files didn't check out")
    installLog(dest, "Switching ${dest.path} to the staged copy")
    if (!tryFinishSwap(dest, staging, rollback, moveDir)) {
        val log = installUpdateLog(dest)
        error("Couldn't switch to the new version. The current install was left as it was. Details: ${log.path}")
    }
    if (!installHealthy(dest)) error("The new install didn't check out")
    installLog(dest, "The new version is in place")
}

/**
 * Finishes a swap that stopped halfway, puts a damaged install back, or deletes a staging folder
 * that never finished. Returns [InstallRecovery.None] when a directory is still locked.
 */
internal fun recoverWindowsInstall(dest: File): InstallRecovery {
    recoverPartialFileSwaps(dest)
    val staging = stagingDirOf(dest)
    val rollback = rollbackDirOf(dest)
    val stagingOk = stagingReady(staging)
    val destOk = installHealthy(dest)
    val rollbackOk = installHealthy(rollback)
    if (stagingOk) {
        return if (tryFinishSwap(dest, staging, rollback, ::moveInstallDirectory) && installHealthy(dest)) {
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

private fun tryFinishSwap(
    dest: File,
    staging: File,
    rollback: File,
    moveDir: (File, File) -> Boolean,
): Boolean {
    val movedData = moveDirectory(File(dest, "data"), File(staging, "data"))
    val destExisted = dest.exists()
    val destWasHealthy = destExisted && installHealthy(dest)
    val renamed = runCatching {
        if (destExisted) {
            if (destWasHealthy) {
                if (rollback.exists() && !deleteInstallTree(rollback)) error("Couldn't replace the previous rollback")
                if (!moveDir(dest, rollback)) error("Couldn't move the current install aside")
            } else if (!deleteInstallTree(dest)) {
                error("Couldn't remove the damaged install")
            }
        }
        if (!moveDir(staging, dest)) error("Couldn't switch to the new version")
        true
    }.getOrElse { error ->
        installLog(dest, "Renaming the install folder failed: ${error.message}")
        if (!dest.exists() && rollback.exists() && destWasHealthy) moveDir(rollback, dest)
        if (movedData && dest.exists()) moveDirectory(File(staging, "data"), File(dest, "data"))
        false
    }
    if (renamed) return true
    if (!dest.isDirectory || !stagingReady(staging)) return false
    return runCatching {
        installLog(dest, "Replacing files in place because the install folder could not be renamed")
        replaceTreeInPlace(dest, staging)
        true
    }.getOrElse { error ->
        installLog(dest, "In-place replace failed: ${error.message}")
        runCatching { recoverPartialFileSwaps(dest) }
        false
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

/**
 * Renames a directory, retrying when Windows reports the folder is still in use.
 * Returns false when the rename is refused, including when some process's current directory is [from].
 */
internal fun moveInstallDirectory(
    from: File,
    to: File,
    attempts: Int = 8,
    sleep: (Long) -> Unit = Thread::sleep,
): Boolean {
    if (!from.exists()) return false
    if (to.exists()) return false
    var last = "the folder could not be renamed"
    var waited = 0L
    val tries = attempts.coerceAtLeast(1)
    for (attempt in 0 until tries) {
        try {
            moveAtomically(from, to)
            return true
        } catch (e: Exception) {
            last = e.message?.ifBlank { null } ?: e.javaClass.simpleName
            val delay = 250L * (attempt + 1).coerceAtMost(6)
            if (attempt == tries - 1 || waited + delay > 8_000L) break
            sleep(delay)
            waited += delay
        }
    }
    installLog(installLogRoot(from), "Couldn't rename ${from.path} to ${to.path}: $last")
    return false
}

/** The install folder a `.new` or `.prev` sibling belongs to, so the log stays beside the real folder. */
private fun installLogRoot(dir: File): File {
    val name = dir.name.removeSuffix(".new").removeSuffix(".prev")
    val parent = dir.absoluteFile.parentFile ?: return dir
    return File(parent, name)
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

private fun moveAtomically(from: File, to: File) {
    try {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(from.toPath(), to.toPath())
    }
}

/**
 * Copies every file from a checked [staging] tree onto [dest] without renaming [dest].
 * Each file is written beside the live one, flushed, and checked before the live name changes.
 * `data` and `cache` are left alone. [beforeCommit] runs after the copies and before any live file moves.
 */
internal fun replaceTreeInPlace(dest: File, staging: File, beforeCommit: () -> Unit = {}) {
    recoverPartialFileSwaps(dest)
    val relativeFiles = staging.walkTopDown().filter { it.isFile }.map { file ->
        file.relativeTo(staging).invariantSeparatorsPath
    }.filterNot { preservedInstallPath(it) }.toList()
    val incoming = ArrayList<File>(relativeFiles.size)
    try {
        for (relative in relativeFiles) {
            val source = File(staging, relative)
            val live = File(dest, relative)
            val temp = File(live.path + INCOMING_SUFFIX)
            val parent = live.parentFile
            if (parent != null && !parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                error("Couldn't create folder ${parent.path}")
            }
            incoming += temp
            copyVerified(source, temp)
        }
        beforeCommit()
        val applied = ArrayList<AppliedSwap>(relativeFiles.size)
        try {
            for (relative in relativeFiles) {
                val live = File(dest, relative)
                val temp = File(live.path + INCOMING_SUFFIX)
                val previous = File(live.path + PREVIOUS_SUFFIX)
                val hadLive = live.exists()
                var parked = false
                try {
                    if (hadLive) {
                        if (previous.exists() && !deleteInstallFile(previous)) error("Couldn't move the current $relative aside")
                        moveFileOrError(live, previous, "Couldn't move the current $relative aside")
                        parked = true
                    }
                    moveFileOrError(temp, live, "Couldn't replace $relative")
                    applied += AppliedSwap(live, temp, previous, hadLive)
                } catch (error: Exception) {
                    if (parked && previous.exists()) {
                        if (live.exists()) live.delete()
                        moveFileOrError(previous, live, "Couldn't restore $relative")
                    }
                    throw error
                }
            }
        } catch (error: Exception) {
            undoApplied(applied)
            throw error
        }
        for (swap in applied) {
            if (swap.previous.exists()) deleteInstallFile(swap.previous)
        }
        pruneReplacedTree(dest, relativeFiles.toSet())
        moveDirectory(File(staging, "data"), File(dest, "data"))
        if (!deleteInstallTree(staging)) installLog(dest, "The new files are in place, but ${staging.name} could not be removed")
    } catch (error: Exception) {
        incoming.forEach { file -> if (file.exists()) deleteInstallFile(file) }
        throw error
    }
}

/**
 * Finishes or undoes a file swap that stopped between the copy and the rename.
 * A live file next to an incoming copy is kept. A previous file is put back when the live name is missing.
 */
internal fun recoverPartialFileSwaps(dest: File) {
    if (!dest.isDirectory) return
    val files = dest.walkTopDown().filter { it.isFile }.toList()
    val bases = LinkedHashSet<File>()
    for (file in files) {
        val name = file.name
        when {
            name.endsWith(INCOMING_SUFFIX, ignoreCase = true) ->
                bases += File(file.parentFile, name.dropLast(INCOMING_SUFFIX.length))
            name.endsWith(PREVIOUS_SUFFIX, ignoreCase = true) ->
                bases += File(file.parentFile, name.dropLast(PREVIOUS_SUFFIX.length))
        }
    }
    for (live in bases) {
        val incoming = File(live.path + INCOMING_SUFFIX)
        val previous = File(live.path + PREVIOUS_SUFFIX)
        when {
            previous.exists() && !live.exists() -> {
                if (incoming.exists()) incoming.delete()
                moveFileOrError(previous, live, "Couldn't restore ${live.name}")
            }
            previous.exists() && live.exists() -> {
                if (incoming.exists()) incoming.delete()
                previous.delete()
            }
            incoming.exists() && live.exists() -> incoming.delete()
            incoming.exists() && !live.exists() -> moveFileOrError(incoming, live, "Couldn't finish replacing ${live.name}")
        }
    }
}

private data class AppliedSwap(val live: File, val incoming: File, val previous: File, val hadLive: Boolean)

private fun undoApplied(applied: List<AppliedSwap>) {
    for (swap in applied.asReversed()) {
        if (swap.hadLive && swap.previous.exists()) {
            if (swap.live.exists() && !swap.live.delete()) {
                val aside = File(swap.live.path + ".yptv-undo")
                swap.live.renameTo(aside)
                aside.delete()
            }
            moveFileOrError(swap.previous, swap.live, "Couldn't restore ${swap.live.name}")
        } else if (!swap.hadLive && swap.live.exists()) {
            swap.live.delete()
        }
        if (swap.incoming.exists()) swap.incoming.delete()
    }
}

private fun copyVerified(source: File, target: File) {
    val digest = MessageDigest.getInstance("SHA-256")
    source.inputStream().use { input ->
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
    syncFile(target)
    val expected = digest.digest().toHex()
    if (target.length() != source.length() || !sha256(target).equals(expected, ignoreCase = true)) {
        target.delete()
        error("Copied ${source.name} didn't match")
    }
}

private fun pruneReplacedTree(dest: File, keep: Set<String>) {
    dest.walkBottomUp().filter { it != dest }.forEach { file ->
        val rel = file.relativeTo(dest).invariantSeparatorsPath
        if (preservedInstallPath(rel)) return@forEach
        if (rel.endsWith(INCOMING_SUFFIX, ignoreCase = true) || rel.endsWith(PREVIOUS_SUFFIX, ignoreCase = true)) return@forEach
        if (file.isFile && rel !in keep) file.delete()
        else if (file.isDirectory && file.list().isNullOrEmpty()) file.delete()
    }
}

private fun preservedInstallPath(relative: String): Boolean {
    val name = relative.substringBefore('/')
    return name.equals("data", ignoreCase = true) || name.equals("cache", ignoreCase = true)
}

private fun moveFileOrError(from: File, to: File, failure: String) {
    val detail = moveFileWithRetry(from, to)
    if (detail != null) error("$failure: $detail")
}

/** Null when [from] is now [to]. Otherwise the last operating-system error. */
private fun moveFileWithRetry(from: File, to: File, attempts: Int = 20, sleep: (Long) -> Unit = Thread::sleep): String? {
    if (!from.exists()) return "missing ${from.name}"
    if (to.exists()) return "${to.name} is already there"
    var waited = 0L
    var last = "the file could not be renamed"
    val tries = attempts.coerceAtLeast(1)
    for (attempt in 0 until tries) {
        try {
            moveAtomically(from, to)
            return null
        } catch (e: Exception) {
            last = e.message?.ifBlank { null } ?: e.javaClass.simpleName
            val delay = 200L * (attempt + 1).coerceAtMost(8)
            if (attempt == tries - 1 || waited + delay > 8_000L) break
            sleep(delay)
            waited += delay
        }
    }
    return last
}

private fun deleteInstallFile(file: File, attempts: Int = 10, sleep: (Long) -> Unit = Thread::sleep): Boolean {
    var waited = 0L
    val tries = attempts.coerceAtLeast(1)
    for (attempt in 0 until tries) {
        if (!file.exists() || file.delete()) return true
        val delay = 200L * (attempt + 1).coerceAtMost(8)
        if (attempt == tries - 1 || waited + delay > 4_000L) break
        sleep(delay)
        waited += delay
    }
    return !file.exists()
}

private fun deleteInstallTree(dir: File): Boolean {
    if (!dir.exists()) return true
    if (dir.deleteRecursively() && !dir.exists()) return true
    return !dir.exists()
}

/** Processes whose program is inside [dest], not including this one. */
internal fun processesUsingInstall(dest: File): List<String> {
    val root = dest.absoluteFile.path.trimEnd('\\', '/')
    val self = ProcessHandle.current().pid()
    return ProcessHandle.allProcesses().use { stream ->
        stream.filter { it.pid() != self }.map { handle ->
            val cmd = handle.info().command().orElse("")
            if (cmd.isNotEmpty() && pathIsInsideInstall(cmd, root)) "${handle.pid()} $cmd" else null
        }.filter { it != null }.map { it!! }.toList()
    }
}

/** Waits until programs running from [dest] have exited, then continues either way. */
internal fun waitForInstallProcesses(dest: File, attempts: Int = 40, sleep: (Long) -> Unit = Thread::sleep) {
    repeat(attempts.coerceAtLeast(1)) { attempt ->
        val busy = runCatching { processesUsingInstall(dest) }.getOrDefault(emptyList())
        if (busy.isEmpty()) return
        if (attempt == 0 || attempt == attempts - 1) {
            installLog(dest, "Still running from the install folder: ${busy.joinToString("; ")}")
        }
        if (attempt == attempts - 1) return
        sleep(500)
    }
}

private fun pathIsInsideInstall(command: String, root: String): Boolean {
    val cmd = command.trimEnd('\\', '/')
    if (cmd.equals(root, ignoreCase = true)) return true
    return cmd.startsWith(root + "\\", ignoreCase = true) || cmd.startsWith(root + "/", ignoreCase = true)
}

/** `%LOCALAPPDATA%\YarmiplayTV-update.log` when [dest] is the usual install folder: beside it, so a rename cannot hide it. */
internal fun installUpdateLog(dest: File): File {
    val parent = dest.absoluteFile.parentFile ?: return File(dest.name + "-update.log")
    return File(parent, dest.name + "-update.log")
}

internal fun installLog(dest: File, message: String) {
    runCatching {
        val file = installUpdateLog(dest)
        val line = LOG_TIME.format(LocalDateTime.now()) + " " + message.replace("\r", " ").replace("\n", " ")
        val existing = if (file.isFile) file.readText() else ""
        val body = if (existing.length > 200_000) existing.takeLast(160_000) else existing
        file.writeText(body + line + "\n")
    }
}

private val LOG_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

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
