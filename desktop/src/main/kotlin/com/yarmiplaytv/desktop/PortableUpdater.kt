package com.yarmiplaytv.desktop

import com.yarmiplaytv.update.Update
import com.yarmiplaytv.update.UpdateFailedException
import com.yarmiplaytv.update.UpdateInstaller
import java.io.File

/**
 * Updates the portable Windows app from the download page's zip: once the app has exited, the zip's files replace
 * the app's own (the launcher, `app` and `runtime`) in its folder, and `data` (the settings) is left alone. If
 * copying fails, the old `app` and `runtime` are put back.
 */
internal class PortableUpdater(
    private val launcher: File,
    private val args: List<String>,
) : UpdateInstaller {
    private var zip: File? = null
    private var version: String? = null

    override suspend fun download(update: Update, progress: (Float?) -> Unit) {
        zip = downloadIntoNewDir(update, "YarmiplayTV-${update.version}-portable.zip", progress)
        version = update.version
    }

    override fun installAfterExit(relaunch: Boolean) {
        val zip = zip ?: throw UpdateFailedException("launch", "the downloaded archive is missing")
        val targetDir = parentDirOf(launcher)
        if (!isSafePortableDir(targetDir)) {
            throw UpdateFailedException("replace", "Couldn't replace files in ${targetDir?.path ?: launcher.path}: unsafe portable folder")
        }
        runDetachedPowerShell(script(zip, launcher, args, version.orEmpty(), appProcessIds(launcher), relaunch, cleanupDir = zip.parentFile))
    }

    companion object {
        /** The folders of the app the zip replaces; anything else in the folder, `data` above all, stays. */
        val REPLACED = listOf("app", "runtime")

        /** [cleanupDir], when given, is the download's own folder, removed with the zip. */
        fun script(
            zip: File,
            launcher: File,
            args: List<String>,
            version: String,
            pids: List<Long>,
            relaunch: Boolean,
            cleanupDir: File? = null,
        ): String {
            // parentDirOf keeps `C:\Users\Dor Farhi\...` one folder even when `\` is not this OS's separator.
            val folder = parentDirOf(launcher) ?: launcher.absoluteFile.parentFile
            val dir = psQuoted(folder?.path ?: launcher.parent.orEmpty())
            val exe = psQuoted(launcher.name)
            val replaced = REPLACED.joinToString(",") { psQuoted(it) }
            return buildString {
                append(psWaitForAppExit(pids))
                append("Unblock-File -LiteralPath ${psQuoted(zip.path)} -ErrorAction SilentlyContinue; ")
                append("\$ok = \$false; \$code = -1; \$detail = ''; \$stage = 'unpack'; \$dir = $dir; \$tmp = Join-Path \$env:TEMP ('YarmiplayTV-update-' + [guid]::NewGuid()); ")
                append("try { ")
                append("Expand-Archive -LiteralPath ${psQuoted(zip.path)} -DestinationPath \$tmp -Force -ErrorAction Stop; ")
                // The zip holds the app in a YarmiplayTV folder.
                append("\$src = if (Test-Path -LiteralPath (Join-Path \$tmp $exe)) { \$tmp } else { (Get-ChildItem -LiteralPath \$tmp -Directory | Select-Object -First 1).FullName }; ")
                append("if (-not \$src -or -not (Test-Path -LiteralPath (Join-Path \$src $exe))) { throw 'the archive has no YarmiplayTV.exe' }; ")
                append("\$stage = 'replace'; ")
                append("try { ")
                append("foreach (\$n in $replaced) { \$d = Join-Path \$dir \$n; Remove-Item -LiteralPath (\$d + '.old') -Recurse -Force -ErrorAction SilentlyContinue; if (Test-Path -LiteralPath \$d) { Move-Item -LiteralPath \$d -Destination (\$d + '.old') -Force -ErrorAction Stop } }; ")
                append("Get-ChildItem -LiteralPath \$src -Force | Where-Object { \$_.Name -ne 'data' } | Copy-Item -Destination \$dir -Recurse -Force -ErrorAction Stop; ")
                append("\$ok = \$true; \$code = 0 ")
                append("} catch { ")
                append("\$detail = \$_.Exception.Message; \$code = 1; ")
                append("foreach (\$n in $replaced) { \$d = Join-Path \$dir \$n; if (Test-Path -LiteralPath (\$d + '.old')) { Remove-Item -LiteralPath \$d -Recurse -Force -ErrorAction SilentlyContinue; Move-Item -LiteralPath (\$d + '.old') -Destination \$d -Force } } ")
                append("}; ")
                append("if (\$ok) { foreach (\$n in $replaced) { Remove-Item -LiteralPath (Join-Path \$dir (\$n + '.old')) -Recurse -Force -ErrorAction SilentlyContinue } } ")
                append("} catch { \$detail = \$_.Exception.Message; \$code = 1 }; ")
                append("Remove-Item -LiteralPath \$tmp -Recurse -Force -ErrorAction SilentlyContinue; ")
                append("Remove-Item -LiteralPath ${psQuoted(zip.path)} -ErrorAction SilentlyContinue; ")
                append(psRemoveDir(cleanupDir))
                append(if (relaunch) psRelaunch(launcher, args, version) else psWriteOutcome(version))
            }
        }
    }
}
