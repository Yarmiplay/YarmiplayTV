package com.yarmiplaytv.data

/**
 * Windows desktop Skiko renderer. [AUTO] uses OpenGL when NVIDIA reports G-SYNC (variable refresh) is enabled
 * on a connected display, and Direct3D otherwise. Ignored on Android, macOS and Linux: those builds never
 * set `skiko.renderApi`.
 *
 * Skiko reads the property when the first Compose window is created. A change applies on the next launch,
 * to every window in that process.
 */
enum class WindowsRenderer(val key: String, val label: String, val detail: String) {
    AUTO("auto", "Auto", "OpenGL when G-SYNC is on, otherwise Direct3D"),
    OPENGL("opengl", "On", "Always OpenGL"),
    DIRECT3D("direct3d", "Off", "Always Direct3D"),
    ;

    companion object {
        fun fromKey(key: String?): WindowsRenderer = entries.firstOrNull { it.key == key } ?: AUTO
    }
}

/**
 * What NVIDIA's driver reported for variable refresh on a connected display.
 * [UNKNOWN] means the driver wasn't there or didn't answer; it is not a report that G-SYNC is off.
 */
enum class GsyncReport { ON, OFF, UNKNOWN }

/** What this process told Skiko to use, and what G-SYNC detection said at startup. The settings screen reads it. */
object WindowsRendererRuntime {
    @Volatile var gsync: GsyncReport = GsyncReport.UNKNOWN
    @Volatile var usingOpenGl: Boolean = false

    /**
     * Skiko 0.9.22 rejects `OPENGL` on Windows ARM (it throws when the window is created).
     * x64 Windows, which is the shipped build, accepts it.
     */
    @Volatile var openGlSupported: Boolean = true
}

/** OpenGL is the renderer that does not stutter under G-SYNC. Direct3D is Skiko's Windows default. */
fun windowsRendererUsesOpenGl(choice: WindowsRenderer, gsync: GsyncReport): Boolean = when (choice) {
    WindowsRenderer.OPENGL -> true
    WindowsRenderer.DIRECT3D -> false
    WindowsRenderer.AUTO -> gsync == GsyncReport.ON
}

/**
 * The `skiko.renderApi` value for [choice]. Skiko's names are `OPENGL` and `DIRECT3D`.
 * [openGlSupported] is false on Windows ARM, where Skiko throws if asked for OpenGL.
 */
fun skiaRenderApiName(choice: WindowsRenderer, gsync: GsyncReport, openGlSupported: Boolean = true): String =
    if (windowsRendererUsesOpenGl(choice, gsync) && openGlSupported) "OPENGL" else "DIRECT3D"

/** Skiko's Windows OpenGL backend exists for x64, not ARM. */
fun windowsOpenGlSupported(arch: String): Boolean {
    val a = arch.lowercase()
    return a != "aarch64" && a != "arm64"
}

data class WindowsRendererMessages(
    /** What detection found. Null when a restart line already says which renderer this window is using. */
    val gsync: String,
    val active: String?,
    /** Set when the saved choice is not the renderer this process started with. */
    val restart: String?,
)

fun windowsRendererMessages(
    choice: WindowsRenderer,
    gsync: GsyncReport,
    usingOpenGl: Boolean,
    canRestart: Boolean,
    openGlSupported: Boolean = true,
): WindowsRendererMessages {
    val gsyncText = when (gsync) {
        GsyncReport.ON -> "NVIDIA reports G-SYNC is on for a display, so Auto uses OpenGL."
        GsyncReport.OFF -> "NVIDIA reports G-SYNC is not on for a connected display, so Auto uses Direct3D."
        GsyncReport.UNKNOWN ->
            "Couldn't tell whether G-SYNC is on, so Auto keeps Direct3D. Choose On if the mouse lags while this window is focused."
    }
    if (!openGlSupported) {
        return WindowsRendererMessages(
            gsyncText,
            "OpenGL isn't available on this PC, so this window uses Direct3D.",
            null,
        )
    }
    val active = if (usingOpenGl) "This window is using OpenGL." else "This window is using Direct3D."
    val restart = if (windowsRendererUsesOpenGl(choice, gsync) == usingOpenGl) {
        null
    } else if (canRestart) {
        "Restart YarmiplayTV to apply this. $active"
    } else {
        "Quit YarmiplayTV and open it again to apply this. $active"
    }
    return WindowsRendererMessages(gsyncText, if (restart == null) active else null, restart)
}

internal const val WINDOWS_RENDERER_NOTE =
    "On Windows, Direct3D stutters the mouse while a focused window is moved when G-SYNC is on. OpenGL does not. " +
        "The choice applies to every window the next time YarmiplayTV starts. If the mouse still lags with Auto, choose On."
