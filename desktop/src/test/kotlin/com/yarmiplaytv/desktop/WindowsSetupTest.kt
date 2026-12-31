package com.yarmiplaytv.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WindowsSetupTest {
    @get:Rule val tmp = TemporaryFolder()

    private val empty = DiscoveredInstall(null, false, false, false, emptyList(), false)

    @Test
    fun `a fresh install ticks the shortcuts and leaves video files off`() {
        val choices = choicesFor(empty, emptyArray(), File("C:/Users/Sam/AppData/Local/Comfyplay"), unattended = false)
        assertEquals("C:/Users/Sam/AppData/Local/Comfyplay", choices.directory.path.replace('\\', '/'))
        assertTrue(choices.desktopShortcut)
        assertTrue(choices.startMenuShortcut)
        assertFalse("fresh Comfyplay must not take over YarmiplayTV file associations", choices.videoFiles)
        assertTrue(choices.launchWhenFinished)
    }

    @Test
    fun `an upgrade keeps the shortcuts that are already there`() {
        val found = DiscoveredInstall(
            directory = File("D:/Apps/Comfyplay"),
            desktopShortcut = true,
            startMenuShortcut = false,
            videoFiles = false,
            msiProductCodes = emptyList(),
            managedByUs = true,
        )
        val choices = choicesFor(found, emptyArray(), File("C:/default"), unattended = false)
        assertEquals("D:/Apps/Comfyplay", choices.directory.path.replace('\\', '/'))
        assertTrue(choices.desktopShortcut)
        assertFalse(choices.startMenuShortcut)
        assertFalse("a previous branded install with videos off stays off", choices.videoFiles)
    }

    @Test
    fun `an msi upgrade of Comfyplay keeps video files off unless they were already on`() {
        val msi = DiscoveredInstall(
            directory = File("C:/Users/Sam/AppData/Local/Comfyplay"),
            desktopShortcut = true,
            startMenuShortcut = true,
            videoFiles = false,
            msiProductCodes = listOf("{533F475E-1807-4ADC-9378-9C63E2A1BA15}"),
            managedByUs = false,
        )
        val choices = choicesFor(
            msi,
            arrayOf("--silent", "--dir", "C:/Keep/Comfyplay"),
            File("C:/default"),
            unattended = true,
        )
        assertEquals("C:/Keep/Comfyplay", choices.directory.path.replace('\\', '/'))
        assertFalse(choices.videoFiles)
        assertFalse(choices.launchWhenFinished)
        assertTrue(choicesFor(msi, arrayOf("--relaunch"), File("C:/default"), unattended = true).launchWhenFinished)
    }

    @Test
    fun `the probe ignores a YarmiplayTV install`() {
        val script = probeScript()
        assertTrue(script.contains("DisplayName -eq 'Comfyplay'"))
        assertFalse(script.contains("DisplayName -eq 'YarmiplayTV'"))
        assertTrue(script.contains("Comfyplay.lnk"))
        assertFalse(script.contains("YarmiplayTV.lnk"))
        assertTrue(script.contains("*Comfyplay*"))
        assertFalse(script.contains("*YarmiplayTV*"))
    }

    @Test
    fun `the probe names the install folder, shortcuts and msi product`() {
        val probe = parseProbe(
            """
            desktop=C:\Users\Sam\Desktop
            programs=C:\Users\Sam\AppData\Roaming\Microsoft\Windows\Start Menu\Programs
            local=C:\Users\Sam\AppData\Local
            desktopLnk=1
            startLnk=0
            ours=C:\Users\Sam\AppData\Local\Comfyplay
            """.trimIndent() + "\nmsi={AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE}\tC:\\Old\nassoc=0\n",
        )
        assertEquals("C:/Users/Sam/AppData/Local/Comfyplay", slash(probe.discovered.directory!!))
        assertTrue(probe.discovered.managedByUs)
        assertTrue(probe.discovered.desktopShortcut)
        assertFalse(probe.discovered.startMenuShortcut)
        assertEquals(listOf("{AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE}"), probe.discovered.msiProductCodes)
        assertEquals("C:/Users/Sam/Desktop/Comfyplay.lnk", slash(probe.paths.desktopShortcut))
        assertEquals("C:/Users/Sam/AppData/Local/Comfyplay", slash(probe.paths.defaultDir))
    }

    @Test
    fun `copying the image replaces stale files and reports progress`() {
        val source = tmp.newFolder("image")
        File(source, "Comfyplay.exe").writeText("new")
        File(source, "app").mkdirs()
        File(source, "app/app.jar").writeText("jar")
        val dest = tmp.newFolder("dest")
        File(dest, "old.dll").writeText("stale")
        val seen = mutableListOf<Float>()
        copyAppImage(source, dest) { seen += it }
        assertEquals("new", File(dest, "Comfyplay.exe").readText())
        assertEquals("jar", File(dest, "app/app.jar").readText())
        assertFalse(File(dest, "old.dll").exists())
        assertEquals(1f, seen.last())
    }

    @Test
    fun `install refuses to copy the package onto itself`() {
        val source = tmp.newFolder("pack")
        File(source, "Comfyplay.exe").writeText("x")
        assertThrows(IllegalStateException::class.java) {
            assertInstallable(source, source)
        }
        assertThrows(IllegalStateException::class.java) {
            assertInstallable(source, File(source, "nested"))
        }
    }

    @Test
    fun `the setup footer is a little-endian length and the magic`() {
        val out = ByteArrayOutputStream()
        writeSetupFooter(out, 300L)
        val bytes = out.toByteArray()
        assertEquals(16, bytes.size)
        assertEquals(300L, ByteBuffer.wrap(bytes, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long)
        assertEquals(SETUP_PAYLOAD_MAGIC, bytes.copyOfRange(8, 16).toString(Charsets.US_ASCII))
    }

    @Test
    fun `install and removal scripts name the shortcuts, videos and uninstall entry`() {
        val exe = File("C:/Apps/Comfyplay/Comfyplay.exe")
        val dir = exe.parentFile
        val choices = SetupChoices(dir, desktopShortcut = true, startMenuShortcut = false, videoFiles = true, launchWhenFinished = true)
        val desktop = File("C:/Users/Sam/Desktop/Comfyplay.lnk")
        val start = File("C:/Users/Sam/AppData/Roaming/Microsoft/Windows/Start Menu/Programs/Comfyplay/Comfyplay.lnk")
        val script = installScript(exe, dir, "2.7.4", 12000, choices, desktop, start)
        assertTrue(script.contains("Comfyplay.exe"))
        assertTrue(script.contains("YptvShortcut"))
        assertTrue("shortcuts are flushed to disk", script.contains("Flush(true)"))
        assertFalse("PowerShell must not assign TargetPath itself", script.contains("\$link.TargetPath"))
        assertTrue(script.contains("Comfyplay.video"))
        assertTrue(script.contains("--setup --uninstall"))
        assertTrue(script.contains("DisplayVersion"))
        assertTrue(script.contains("2.7.4"))
        assertTrue(script.contains("Remove-Item"))
        val spacedExe = File("C:/Users/Dor Farhi/AppData/Local/Comfyplay/Comfyplay.exe")
        val spacedDir = spacedExe.parentFile
        val spaced = installScript(
            spacedExe,
            spacedDir,
            "3.0.0",
            10,
            SetupChoices(spacedDir, true, true, true, false),
            File("C:/Users/Dor Farhi/Desktop/Comfyplay.lnk"),
            File("C:/Users/Dor Farhi/AppData/Roaming/Microsoft/Windows/Start Menu/Programs/Comfyplay/Comfyplay.lnk"),
        )
        assertTrue(spaced.contains(psQuoted(spacedExe.absolutePath)))
        assertTrue(spaced.contains(psQuoted(spacedDir.absolutePath)))
        assertTrue(spaced.contains(psQuoted("\"${spacedExe.absolutePath}\" \"%1\"")))
        assertTrue(spaced.contains(psQuoted("\"${spacedExe.absolutePath}\" --setup --uninstall")))
        val removal = removalScript(desktop, start)
        assertTrue(removal.contains("Uninstall\\Comfyplay") || removal.contains("Uninstall\\\\Comfyplay") || removal.contains("Comfyplay"))
        assertFalse(removal.contains("Set-Link"))
        assertTrue("uninstall drops the registered name", removal.contains("Applications\\Comfyplay.exe"))
        assertTrue(probeScript().contains("DisplayName"))
        assertTrue(probeScript().contains("Comfyplay.lnk"))
    }

    @Test
    fun `installing names the app Comfyplay for Windows and drops the name it cached from an older build`() {
        val exe = File("C:/Users/Sam/AppData/Local/Comfyplay/Comfyplay.exe")
        val choices = SetupChoices(exe.parentFile, true, true, true, false)
        val script = installScript(exe, exe.parentFile, "3.1.2", 10, choices, File("C:/d.lnk"), File("C:/s.lnk"))
        assertTrue(script.contains("Applications\\Comfyplay.exe"))
        assertTrue(script.contains("-Name FriendlyAppName -Value 'Comfyplay'"))
        // Windows keys its cache by the exe's path with the value name after it.
        assertTrue(script.contains(psQuoted("${exe.absolutePath}.FriendlyAppName")))
        assertTrue(script.contains(psQuoted("${exe.absolutePath}.ApplicationCompany")))
        assertTrue("a missing cache entry isn't an error", script.lines().filter { "MuiCache" in it }.all { "SilentlyContinue" in it })
        assertFalse(script.contains("Syncplay servers"))
    }

    private fun slash(file: File) = file.path.replace('\\', '/')

    @Test
    fun `the setup scripts parse in powershell`() {
        if (!System.getProperty("os.name").lowercase().startsWith("windows")) return
        val exe = File("C:/Apps/Yarmiplay's TV/Comfyplay.exe")
        val choices = SetupChoices(exe.parentFile, true, true, true, false)
        val scripts = listOf(
            probeScript(),
            installScript(exe, exe.parentFile, "2.7.4", 10, choices, File("C:/Users/Sam/Desktop/Comfyplay.lnk"), File("C:/Start/Comfyplay.lnk")),
            removalScript(File("C:/Users/Sam/Desktop/Comfyplay.lnk"), File("C:/Start/Comfyplay.lnk")),
            deleteAfterExitScript(exe.parentFile, listOf(4, 5)),
        )
        scripts.forEach { script ->
            val file = tmp.newFile("script.txt").apply { writeText(script) }
            val check = "\$e = \$null; [void][System.Management.Automation.Language.Parser]::ParseInput((Get-Content -Raw -LiteralPath '${file.path}'), [ref]\$null, [ref]\$e); \$e.Count"
            val process = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", check)
                .redirectErrorStream(true).start()
            val out = process.inputStream.bufferedReader().readText().trim()
            process.waitFor()
            assertEquals("parse errors in:\n$script\n$out", "0", out)
            file.delete()
        }
    }

    /**
     * 2.9.9's updater is what starts the 3.0.0 setup.exe. It builds one CommandLineToArgvW-quoted
     * line (`--silent --dir "C:\Users\Dor Farhi\AppData\Local\Comfyplay"`) and passes it with
     * `UseShellExecute = $true`. ShellExecuteEx drops those quotes, so the process receives the
     * path split on the space. The setup stub re-quotes each token and the installer has to join
     * them back. A token list that stops at the profile root must not be used as the install folder.
     */
    @Test
    fun `a 2_9_9 shell-execute update into a profile path with spaces installs in that folder`() {
        val install = "C:\\Users\\Dor Farhi\\AppData\\Local\\Comfyplay"
        val quoted = windowsCommandLine(listOf("--silent", "--dir", install))
        assertEquals("--silent --dir \"$install\"", quoted)

        // What 2.9.9 actually hands the process: the same line with the quotes removed.
        val received = splitWindowsCommandLine(quoted.replace("\"", ""))
        assertEquals(listOf("--silent", "--dir", "C:\\Users\\Dor", "Farhi\\AppData\\Local\\Comfyplay"), received)

        // SetupStub.ChildArguments quotes every token again, then the JVM parses that line.
        val forwarded = splitWindowsCommandLine(received.joinToString(" ") { token ->
            if (token.none { it == ' ' || it == '\t' || it == '"' }) token else "\"$token\""
        })
        val argv = arrayOf("--setup", *forwarded.toTypedArray())
        assertEquals(install, WindowsSetupArgs.installDir(argv))

        val home = "C:\\Users\\Dor Farhi"
        val localAppData = "C:\\Users\\Dor Farhi\\AppData\\Local"
        val choices = choicesFor(
            empty,
            argv,
            File(localAppData, "Comfyplay"),
            unattended = true,
            home = home,
            env = { key -> if (key == "USERPROFILE") home else if (key == "LOCALAPPDATA") localAppData else null },
        )
        assertEquals(install.replace('\\', '/'), choices.directory.path.replace('\\', '/'))
        assertTrue(isSafeWindowsInstallDir(choices.directory, home) { key ->
            if (key == "USERPROFILE") home else if (key == "LOCALAPPDATA") localAppData else null
        })

        // If the leftover token never arrives, the truncated profile root is rejected and the
        // default per-user folder (the same Comfyplay directory) is used instead.
        val truncated = choicesFor(
            empty,
            arrayOf("--silent", "--dir", "C:\\Users\\Dor"),
            File(localAppData, "Comfyplay"),
            unattended = true,
            home = home,
            env = { key -> if (key == "USERPROFILE") home else if (key == "LOCALAPPDATA") localAppData else null },
        )
        assertEquals(install.replace('\\', '/'), truncated.directory.path.replace('\\', '/'))
    }

    @Test
    fun `installDir reconstructs paths split at spaces and rejects user profile or colon-corrupted paths`() {
        // Pre-2.9.8 PowerShell Start-Process -ArgumentList split unquoted paths at spaces
        val splitArgs = arrayOf("--setup", "--silent", "--dir", "C:\\Users\\Dor", "Farhi\\AppData\\Local\\Comfyplay", "--relaunch")
        assertEquals(
            "C:\\Users\\Dor Farhi\\AppData\\Local\\Comfyplay",
            WindowsSetupArgs.installDir(splitArgs),
        )

        // Equals syntax with spaces
        val eqArgs = arrayOf("--silent", "--dir=C:\\Users\\Dor", "Ben", "David\\AppData\\Local\\Comfyplay")
        assertEquals(
            "C:\\Users\\Dor Ben David\\AppData\\Local\\Comfyplay",
            WindowsSetupArgs.installDir(eqArgs),
        )

        // When --dir was truncated to the user profile (C:\Users\Dor), choicesFor rejects it and falls back to discovered/default
        val defaultDir = File("C:/Users/Dor/AppData/Local/Comfyplay")
        val truncatedChoices = choicesFor(
            empty,
            arrayOf("--silent", "--dir", "C:\\Users\\Dor"),
            defaultDir,
            unattended = true,
        )
        assertEquals("C:/Users/Dor/AppData/Local/Comfyplay", slash(truncatedChoices.directory))

        // When --dir has an error message or second path concatenated with a colon, choicesFor rejects it
        val colonChoices = choicesFor(
            empty,
            arrayOf("--silent", "--dir", "C:\\Users\\Dor: C:\\Users\\Dor\\app\\.jpackage.xml"),
            defaultDir,
            unattended = true,
        )
        assertEquals("C:/Users/Dor/AppData/Local/Comfyplay", slash(colonChoices.directory))
    }

    @Test
    fun `probe falls back to shortcut target when registry InstallLocation is missing or points to user profile`() {
        val probe = parseProbe(
            """
            desktop=C:\Users\Dor\OneDrive\Desktop
            programs=C:\Users\Dor\AppData\Roaming\Microsoft\Windows\Start Menu\Programs
            local=C:\Users\Dor\AppData\Local
            desktopLnk=1
            startLnk=1
            ours=C:\Users\Dor
            lnkDir=C:\Program Files\Comfyplay
            msi={AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE}	
            assoc=1
            """.trimIndent(),
        )
        assertEquals("C:/Program Files/Comfyplay", slash(probe.discovered.directory!!))
        assertFalse("ours was invalid so managedByUs is false", probe.discovered.managedByUs)
        assertTrue(probe.discovered.desktopShortcut)
        assertTrue(probe.discovered.startMenuShortcut)
        assertTrue(probe.discovered.videoFiles)
    }

    @Test
    fun `assertInstallable rejects user profile, container folders, and colon-corrupted paths`() {
        val source = tmp.newFolder("image-src")
        File(source, "Comfyplay.exe").writeText("exe")

        val badTargets = listOf(
            File("C:/Users/Dor"),
            File("C:/Users/Dor/AppData"),
            File("C:/Users/Dor/AppData/Local"),
            File("C:/Users/Dor/OneDrive"),
            File("C:/Users/Dor/OneDrive/Documenten"),
            File("C:/Program Files"),
            File("C:/Program Files (x86)"),
            File("C:/Windows"),
            File("C:/Users/Dor: C:/Users/Dor/app/.jpackage.xml"),
        )
        for (bad in badTargets) {
            assertThrows("expected $bad to be rejected", IllegalStateException::class.java) {
                assertInstallable(source, bad)
            }
        }

        // Valid per-user, per-machine, non-ASCII, and OneDrive subfolder targets are accepted
        val goodTargets = listOf(
            File("C:/Users/Dor/AppData/Local/Comfyplay"),
            File("C:/Users/Dor Farhi/AppData/Local/Comfyplay"),
            File("C:/Users/דור פרחי/AppData/Local/Comfyplay"),
            File("C:/Program Files/Comfyplay"),
            File("C:/Users/Dor/OneDrive/Documenten/Comfyplay"),
        )
        for (good in goodTargets) {
            assertInstallable(source, good)
        }
    }

    @Test
    fun `formatReplaceFailure strips duplicate destination prefix from FileNotFoundException message`() {
        val dest = File("C:\\Users\\Dor\\AppData\\Local\\Comfyplay")
        val ex = java.io.FileNotFoundException(
            "C:\\Users\\Dor\\AppData\\Local\\Comfyplay\\app\\.jpackage.xml (The system cannot find the path specified)",
        )
        val formatted = formatReplaceFailure(dest, ex)
        assertEquals(
            "Couldn't replace files in ${dest.path}: app\\.jpackage.xml (The system cannot find the path specified)",
            formatted.replace('/', '\\'),
        )
        assertFalse("destination path must not appear twice with a colon", formatted.contains("${dest.path}: ${dest.path}"))
    }
}
