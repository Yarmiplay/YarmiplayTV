package com.yarmiplaytv.desktop

import com.yarmiplaytv.Logger
import com.yarmiplaytv.data.DesktopPaths
import com.yarmiplaytv.data.WindowsRenderer
import com.yarmiplaytv.data.WindowsRendererRuntime
import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.data.skiaRenderApiName
import com.yarmiplaytv.data.windowsOpenGlSupported
import com.yarmiplaytv.data.windowsRendererLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * Sets `skiko.renderApi` before any Compose window. Skiko reads it lazily when the first window's
 * Skia layer is created, and every later window in the process (home, classic room, classic player,
 * picture-in-picture) uses that choice. Skiko 0.9.22 prefers a `SKIKO_RENDER_API` environment
 * variable over this property. On macOS and Linux this does nothing: their defaults stay.
 */
internal fun applyWindowsSkiaRenderer(
    choice: WindowsRenderer,
    windows: Boolean = isWindows,
    // A test can pretend to be Windows without being a Windows ARM machine. The host architecture
    // matters only in a real Windows process: GitHub's macOS runners are ARM, and Skiko rejects
    // OpenGL on Windows ARM, not on the machine that happens to run the test.
    arch: String = if (isWindows) System.getProperty("os.arch").orEmpty() else "amd64",
    envOverride: String? = System.getenv("SKIKO_RENDER_API"),
    setProperty: (String, String) -> String? = System::setProperty,
) {
    if (!windows) return
    val openGlSupported = windowsOpenGlSupported(arch)
    val api = skiaRenderApiName(choice, openGlSupported)
    setProperty("skiko.renderApi", api)
    WindowsRendererRuntime.usingOpenGl = api == "OPENGL"
    WindowsRendererRuntime.openGlSupported = openGlSupported
    Logger.i("renderer", windowsRendererLog(choice, api, openGlSupported, envOverride))
}

/** The saved choice, for a process that opens a Compose window without going through [runApp] (the benchmark). */
internal fun applySavedWindowsSkiaRenderer() {
    if (!isWindows) return
    val choice = runCatching {
        val dir = DesktopPaths.portableDir()?.also { DesktopPaths.copyPortableDataIfNeeded() }
            ?: DesktopPaths.migrateLegacyConfig()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            runBlocking { desktopSettingsStore(dir, scope).current().windowsRenderer }
        } finally {
            scope.cancel()
        }
    }.getOrDefault(WindowsRenderer.OPENGL)
    applyWindowsSkiaRenderer(choice)
}

/** Starts the packaged launcher. The caller quits this process after a true result. */
internal fun startPackagedApp(launcher: File): Boolean = runCatching {
    ProcessBuilder(launcher.absolutePath)
        .directory(launcher.parentFile)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    true
}.getOrDefault(false)
