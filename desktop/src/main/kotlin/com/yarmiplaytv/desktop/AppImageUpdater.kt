package com.yarmiplaytv.desktop

import com.yarmiplaytv.update.Update
import com.yarmiplaytv.update.UpdateFailedException
import com.yarmiplaytv.update.UpdateInstaller
import java.io.File

/**
 * Updates a download-page AppImage: after the app exits, the new file replaces the running AppImage
 * (the path in `APPIMAGE`) and the app starts again. No root and no package manager.
 */
internal class AppImageUpdater(
    private val appImage: File,
    private val args: List<String>,
) : UpdateInstaller {
    private var downloaded: File? = null
    private var version: String? = null

    override suspend fun download(update: Update, progress: (Float?) -> Unit) {
        downloaded = downloadIntoNewDir(update, "YarmiplayTV-${update.version}-x86_64.AppImage", progress)
        version = update.version
    }

    override fun installAfterExit(relaunch: Boolean) {
        val file = downloaded ?: throw UpdateFailedException("launch", "the downloaded AppImage is missing")
        runDetachedShell(
            script(file, appImage, args, version.orEmpty(), ProcessHandle.current().pid(), relaunch, cleanupDir = file.parentFile),
            "yarmiplaytv-update.sh",
        )
    }

    companion object {
        fun script(
            downloaded: File,
            appImage: File,
            args: List<String>,
            version: String,
            pid: Long,
            relaunch: Boolean,
            cleanupDir: File? = null,
        ): String = buildString {
            appendLine("#!/bin/sh")
            appendLine("while kill -0 $pid 2>/dev/null; do sleep 0.5; done")
            appendLine("ver=${shellQuote(version)}")
            appendLine("stage=replace")
            appendLine("ok=0")
            appendLine("detail=")
            appendLine("if chmod +x ${shellQuote(downloaded.path)} && mv -f ${shellQuote(downloaded.path)} ${shellQuote(appImage.path)}; then")
            appendLine("  ok=1")
            appendLine("else")
            appendLine("  detail='could not replace the AppImage'")
            appendLine("fi")
            if (cleanupDir != null) {
                appendLine("rm -rf ${shellQuote(cleanupDir.path)}")
            }
            appendLine("if [ \"\$ok\" != 1 ]; then")
            appendLine("  mkdir -p \"\$HOME/.config/yarmiplaytv\"")
            appendLine("  printf '%s\\n' \"\$ver|stage=\$stage|exit=1|\$detail\" > \"\$HOME/.config/yarmiplaytv/update-failure.txt\"")
            appendLine("fi")
            if (relaunch) {
                val quoted = args.joinToString(" ") { shellQuote(it) }
                appendLine("nohup ${shellQuote(appImage.path)} $quoted >/dev/null 2>&1 &")
            }
        }

        private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
    }
}
