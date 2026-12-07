package com.yarmiplaytv.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WindowsInstallTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `a copy that stops halfway leaves the installed app in place`() {
        val source = image(tmp.newFolder("source"), "new-cfg", byteArrayOf(0x50, 0x4B, 3, 4))
        val dest = image(tmp.newFolder("YarmiplayTV"), "old-cfg", byteArrayOf(0x50, 0x4B, 1, 2))
        File(dest, "data").mkdirs()
        File(dest, "data/keep.txt").writeText("user")
        val before = File(dest, "app/YarmiplayTV.cfg").readText()
        val staging = stagingDirOf(dest)
        assertThrows(IllegalStateException::class.java) {
            stageAppImage(source, staging, "3.6.0", sync = {}, beforeFile = { _, index, _ ->
                if (index == 1) error("power loss")
            })
        }
        assertEquals(before, File(dest, "app/YarmiplayTV.cfg").readText())
        assertEquals("user", File(dest, "data/keep.txt").readText())
        assertFalse(File(staging, INSTALL_MARKER).exists())
        assertEquals(InstallRecovery.DiscardedStaging, recoverWindowsInstall(dest))
        assertFalse(staging.exists())
        assertTrue(installHealthy(dest))
        assertEquals("user", File(dest, "data/keep.txt").readText())
    }

    @Test
    fun `staging flushes and checks hashes before the live tree is replaced`() {
        val source = image(tmp.newFolder("source"), "new-cfg", byteArrayOf(0x50, 0x4B, 9, 9, 9))
        val dest = image(tmp.newFolder("YarmiplayTV"), "old-cfg", byteArrayOf(0x50, 0x4B, 1))
        File(dest, "data").mkdirs()
        File(dest, "data/keep.txt").writeText("user")
        val synced = mutableListOf<String>()
        val staging = stagingDirOf(dest)
        val manifest = stageAppImage(source, staging, "3.6.0", sync = { synced += it.name })
        assertTrue(synced.contains(INSTALL_MANIFEST))
        assertTrue(synced.contains(INSTALL_MARKER))
        assertEquals("3.6.0", manifest.version)
        assertEquals("3.6.0", verifyInstallTree(staging).version)
        assertTrue(stagingReady(staging))
        commitStagedInstall(dest, staging, rollbackDirOf(dest))
        assertEquals("new-cfg", File(dest, "app/YarmiplayTV.cfg").readText())
        assertEquals("user", File(dest, "data/keep.txt").readText())
        assertEquals("old-cfg", File(rollbackDirOf(dest), "app/YarmiplayTV.cfg").readText())
        assertFalse("user data stays with the new tree", File(rollbackDirOf(dest), "data/keep.txt").exists())
        assertTrue(installHealthy(dest))
        discardRollback(dest)
        assertFalse(rollbackDirOf(dest).exists())
    }

    @Test
    fun `a zeroed install rolls back and a finished staging directory is swapped in`() {
        val dest = image(tmp.newFolder("YarmiplayTV"), "live", byteArrayOf(0x50, 0x4B, 1))
        val rollback = image(rollbackDirOf(dest), "previous", byteArrayOf(0x50, 0x4B, 2))
        File(dest, "app/YarmiplayTV.cfg").writeBytes(ByteArray(8405))
        File(dest, "data").mkdirs()
        File(dest, "data/keep.txt").writeText("user")
        assertFalse(installHealthy(dest))
        assertTrue(fileIsAllZero(File(dest, "app/YarmiplayTV.cfg")))
        assertEquals(InstallRecovery.RolledBack, recoverWindowsInstall(dest))
        assertEquals("previous", File(dest, "app/YarmiplayTV.cfg").readText())
        assertEquals("user", File(dest, "data/keep.txt").readText())
        assertFalse(rollback.exists())
    }

    @Test
    fun `an interrupted rename is finished from the staging directory`() {
        val parent = tmp.newFolder("Local")
        val dest = File(parent, "YarmiplayTV")
        val fresh = image(tmp.newFolder("fresh"), "staged", byteArrayOf(0x50, 0x4B, 4))
        val staging = File(parent, "YarmiplayTV.new")
        stageAppImage(fresh, staging, "3.6.0", sync = {})
        File(staging, "data").mkdirs()
        File(staging, "data/keep.txt").writeText("user")
        assertFalse(dest.exists())
        assertEquals(InstallRecovery.FinishedSwap, recoverWindowsInstall(dest))
        assertEquals("staged", File(dest, "app/YarmiplayTV.cfg").readText())
        assertEquals("user", File(dest, "data/keep.txt").readText())
        assertTrue(installHealthy(dest))
    }

    @Test
    fun `a healthy install with no marker is not rolled back`() {
        val dest = image(tmp.newFolder("YarmiplayTV"), "current", byteArrayOf(0x50, 0x4B, 5))
        image(rollbackDirOf(dest), "previous", byteArrayOf(0x50, 0x4B, 6))
        assertEquals(InstallRecovery.None, recoverWindowsInstall(dest))
        assertEquals("current", File(dest, "app/YarmiplayTV.cfg").readText())
        assertTrue(rollbackDirOf(dest).exists())
        discardRollback(dest)
        assertFalse(rollbackDirOf(dest).exists())
    }

    @Test
    fun `a folder that cannot be renamed is updated in place and keeps cache`() {
        val parent = tmp.newFolder("Local")
        val dest = image(File(parent, "YarmiplayTV"), "old-cfg", byteArrayOf(0x50, 0x4B, 1, 1))
        File(dest, "cache").mkdirs()
        File(dest, "cache/poster.bin").writeText("cached")
        File(dest, "data").mkdirs()
        File(dest, "data/keep.txt").writeText("user")
        File(dest, "app/old.jar").writeBytes(byteArrayOf(0x50, 0x4B, 9))
        val source = image(tmp.newFolder("source"), "new-cfg", byteArrayOf(0x50, 0x4B, 2, 2))
        val staging = stagingDirOf(dest)
        stageAppImage(source, staging, "3.6.2", sync = {})
        commitStagedInstall(dest, staging, rollbackDirOf(dest), moveDir = { _, _ -> false })
        assertEquals("new-cfg", File(dest, "app/YarmiplayTV.cfg").readText())
        assertEquals("cached", File(dest, "cache/poster.bin").readText())
        assertEquals("user", File(dest, "data/keep.txt").readText())
        assertFalse(File(dest, "app/old.jar").exists())
        assertFalse(staging.exists())
        assertFalse(rollbackDirOf(dest).exists())
        assertTrue(installHealthy(dest))
        val log = installUpdateLog(dest).readText()
        assertTrue(log.contains("Replacing files in place"))
        assertTrue(log.contains("The new version is in place"))
        assertEquals(File(parent, "YarmiplayTV-update.log").path, installUpdateLog(dest).path)
    }

    @Test
    fun `an in-place copy that stops before the rename leaves the installed files`() {
        val dest = image(tmp.newFolder("YarmiplayTV"), "old-cfg", byteArrayOf(0x50, 0x4B, 3, 3))
        val source = image(tmp.newFolder("source"), "new-cfg", byteArrayOf(0x50, 0x4B, 4, 4))
        val staging = stagingDirOf(dest)
        stageAppImage(source, staging, "3.6.2", sync = {})
        assertThrows(IllegalStateException::class.java) {
            replaceTreeInPlace(dest, staging) { error("stopped") }
        }
        assertEquals("old-cfg", File(dest, "app/YarmiplayTV.cfg").readText())
        assertTrue(dest.walkTopDown().none { it.name.endsWith(INCOMING_SUFFIX) || it.name.endsWith(PREVIOUS_SUFFIX) })
        assertTrue(stagingReady(staging))
    }

    @Test
    fun `a half-renamed file is put back`() {
        val dest = image(tmp.newFolder("YarmiplayTV"), "live", byteArrayOf(0x50, 0x4B, 5, 5))
        val cfg = File(dest, "app/YarmiplayTV.cfg")
        cfg.renameTo(File(cfg.path + PREVIOUS_SUFFIX))
        File(cfg.path + INCOMING_SUFFIX).writeText("incoming")
        recoverPartialFileSwaps(dest)
        assertEquals("live", cfg.readText())
        assertFalse(File(cfg.path + PREVIOUS_SUFFIX).exists())
        assertFalse(File(cfg.path + INCOMING_SUFFIX).exists())
    }

    @Test
    fun `an incoming copy beside the live file is discarded`() {
        val dest = image(tmp.newFolder("YarmiplayTV"), "live", byteArrayOf(0x50, 0x4B, 6, 6))
        val cfg = File(dest, "app/YarmiplayTV.cfg")
        File(cfg.path + INCOMING_SUFFIX).writeText("incoming")
        recoverPartialFileSwaps(dest)
        assertEquals("live", cfg.readText())
        assertFalse(File(cfg.path + INCOMING_SUFFIX).exists())
    }

    @Test
    fun `install writes shortcuts only after the new files are in place`() {
        val source = image(tmp.newFolder("source"), "new-cfg", byteArrayOf(0x50, 0x4B, 7, 7))
        val dest = image(tmp.newFolder("YarmiplayTV"), "old-cfg", byteArrayOf(0x50, 0x4B, 8))
        File(dest, "data").mkdirs()
        File(dest, "data/keep.txt").writeText("user")
        val host = RecordingHost()
        val choices = SetupChoices(dest, desktopShortcut = true, startMenuShortcut = false, videoFiles = false, launchWhenFinished = false)
        val discovered = DiscoveredInstall(dest, true, false, false, emptyList(), true)
        val desktop = File(tmp.root, "Desktop/YarmiplayTV.lnk")
        val start = File(tmp.root, "Start/YarmiplayTV.lnk")
        performInstall(source, choices, discovered, SetupPaths(desktop, start, dest), { _, _ -> }, host)
        assertEquals("new-cfg", File(dest, "app/YarmiplayTV.cfg").readText())
        assertEquals("user", File(dest, "data/keep.txt").readText())
        assertEquals("old-cfg", File(rollbackDirOf(dest), "app/YarmiplayTV.cfg").readText())
        val script = host.scripts.single()
        val exe = File(dest, "YarmiplayTV.exe").absolutePath
        assertTrue(script.contains(psQuoted(exe)))
        assertTrue(script.contains("[YptvShortcut]::Write"))
        assertTrue("desktop shortcut is created", script.contains(psQuoted(desktop.absolutePath)))
        assertTrue("a missing start-menu shortcut is not created on upgrade", script.contains("Remove-Item"))
        val repair = shortcutRepairScript(File(dest, "YarmiplayTV.exe"), dest, desktop, start)
        val guard = repair.indexOf("Test-Path")
        val write = repair.indexOf("[YptvShortcut]::Write")
        assertTrue(guard >= 0 && write > guard)
        assertEquals("YarmiplayTV.exe", facingLauncher(File(dest, "YarmiplayTV-app.exe")).name)
    }

    @Test
    fun `shortcuts point at the exe and a deleted desktop shortcut stays deleted`() {
        if (!System.getProperty("os.name").lowercase().startsWith("windows")) return
        val root = tmp.newFolder("install")
        val realExe = File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32/notepad.exe")
        val exe = File(root, "YarmiplayTV.exe")
        check(realExe.isFile) { "notepad.exe is missing" }
        realExe.copyTo(exe, overwrite = true)
        val desktop = File(tmp.root, "Desktop/YarmiplayTV.lnk")
        val start = File(tmp.root, "Start/YarmiplayTV/YarmiplayTV.lnk")
        val choices = SetupChoices(root, desktopShortcut = true, startMenuShortcut = true, videoFiles = false, launchWhenFinished = false)
        runPowerShell(installScript(exe, root, "3.6.0", 10, choices, desktop, start))
        assertSameShortcut(exe, desktop)
        assertSameShortcut(exe, start)
        assertFalse(readShortcutIcon(desktop) == ",0")
        runPowerShell(
            """
            ${'$'}shell = New-Object -ComObject WScript.Shell
            foreach (${'$'}p in @(${psQuoted(desktop.absolutePath)}, ${psQuoted(start.absolutePath)})) {
              ${'$'}link = ${'$'}shell.CreateShortcut(${'$'}p)
              ${'$'}link.TargetPath = 'C:\missing\YarmiplayTV.exe'
              ${'$'}link.IconLocation = ',0'
              ${'$'}link.Save()
            }
            """.trimIndent(),
        )
        assertTrue(readShortcutTarget(desktop).isEmpty() || !File(readShortcutTarget(desktop)).isFile || readShortcutIcon(desktop) == ",0")
        runPowerShell(shortcutRepairScript(exe, root, desktop, start))
        assertSameShortcut(exe, desktop)
        assertSameShortcut(exe, start)
        desktop.delete()
        runPowerShell(shortcutRepairScript(exe, root, desktop, start))
        assertFalse("a deleted desktop shortcut is not recreated", desktop.exists())
        assertTrue(start.exists())
    }

    private fun image(root: File, cfg: String, jar: ByteArray): File {
        root.mkdirs()
        File(root, "YarmiplayTV.exe").writeBytes(byteArrayOf(0x4D, 0x5A, 0x01, 0x02))
        File(root, "app").mkdirs()
        File(root, "app/YarmiplayTV.cfg").writeText(cfg)
        File(root, "app/app.jar").writeBytes(jar)
        return root
    }

    private fun assertSameShortcut(exe: File, lnk: File) {
        val got = readShortcutTarget(lnk)
        val same = runCatching {
            exe.canonicalFile.absolutePath.equals(File(got).canonicalFile.absolutePath, ignoreCase = true)
        }.getOrDefault(false)
        assertTrue("shortcut ${lnk.name} target [$got] is not ${exe.absolutePath}", same)
    }

    private fun readShortcutTarget(lnk: File): String = readShortcutField(lnk, "TargetPath")

    private fun readShortcutIcon(lnk: File): String = readShortcutField(lnk, "IconLocation")

    private fun readShortcutField(lnk: File, field: String): String {
        val script = """
            ${'$'}ProgressPreference = 'SilentlyContinue'
            ${'$'}s = (New-Object -ComObject WScript.Shell).CreateShortcut(${psQuoted(lnk.absolutePath)})
            Write-Output ([string]${'$'}s.$field)
        """.trimIndent()
        val encoded = java.util.Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
        val process = ProcessBuilder(
            "powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-EncodedCommand", encoded,
        ).start()
        val text = process.inputStream.bufferedReader().readText()
        process.errorStream.bufferedReader().readText()
        process.waitFor()
        return text.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() && !it.startsWith("#<") }.orEmpty()
    }

    private class RecordingHost : SetupHost {
        val scripts = mutableListOf<String>()
        override fun uninstallProducts(codes: List<String>, onProgress: (String) -> Unit) = Unit
        override fun runScript(script: String) { scripts += script }
        override fun launch(exe: File) = Unit
        override fun scheduleDelete(dir: File, pids: List<Long>) = Unit
    }
}
