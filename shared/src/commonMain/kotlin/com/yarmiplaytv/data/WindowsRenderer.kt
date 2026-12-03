package com.yarmiplaytv.data

/**
 * Windows desktop Skiko renderer. OpenGL is the default: Direct3D stutters a focused window when the
 * pointer moves and G-SYNC is on, and asking the driver whether G-SYNC is on was not reliable.
 * Ignored on Android, macOS and Linux: those builds never set `skiko.renderApi`.
 *
 * Skiko reads the property when the first Compose window is created. A change applies on the next launch,
 * to every window in that process. A `SKIKO_RENDER_API` environment variable overrides the property.
 */
enum class WindowsRenderer(val key: String, val label: String) {
    OPENGL("opengl", "OpenGL"),
    DIRECT3D("direct3d", "Direct3D"),
    ;

    companion object {
        /**
         * Saved "auto" and "on" were the old Auto and On choices. Both mean OpenGL now, as does a missing
         * or unknown value. Saved "off" was Direct3D.
         */
        fun fromKey(key: String?): WindowsRenderer = when (key?.lowercase()) {
            "direct3d", "off" -> DIRECT3D
            else -> OPENGL
        }
    }
}

/** What this process told Skiko to use. The settings screen reads it. */
object WindowsRendererRuntime {
    @Volatile var usingOpenGl: Boolean = false

    /**
     * Skiko 0.9.22 rejects `OPENGL` on Windows ARM (it throws when the window is created).
     * x64 Windows, which is the shipped build, accepts it.
     */
    @Volatile var openGlSupported: Boolean = true
}

/** OpenGL is the renderer that does not stutter under G-SYNC. Direct3D is Skiko's Windows default. */
fun windowsRendererUsesOpenGl(choice: WindowsRenderer): Boolean = choice == WindowsRenderer.OPENGL

/**
 * The `skiko.renderApi` value for [choice]. Skiko's names are `OPENGL` and `DIRECT3D`.
 * [openGlSupported] is false on Windows ARM, where Skiko throws if asked for OpenGL.
 */
fun skiaRenderApiName(choice: WindowsRenderer, openGlSupported: Boolean = true): String =
    if (windowsRendererUsesOpenGl(choice) && openGlSupported) "OPENGL" else "DIRECT3D"

/** Skiko's Windows OpenGL backend exists for x64, not ARM. */
fun windowsOpenGlSupported(arch: String): Boolean {
    val a = arch.lowercase()
    return a != "aarch64" && a != "arm64"
}

/** One line for the log: the renderer this process asked for, and why it is not the saved choice when it isn't. */
fun windowsRendererLog(choice: WindowsRenderer, api: String, openGlSupported: Boolean, envOverride: String?): String {
    val why = buildList {
        add("setting ${choice.label}")
        if (!openGlSupported) add("OpenGL isn't available on Windows ARM")
        if (!envOverride.isNullOrBlank()) add("SKIKO_RENDER_API=$envOverride overrides the property")
    }
    return "Skiko $api (${why.joinToString("; ")})"
}

data class WindowsRendererMessages(
    val active: String?,
    /** Set when the saved choice is not the renderer this process started with. */
    val restart: String?,
)

fun windowsRendererMessages(
    choice: WindowsRenderer,
    usingOpenGl: Boolean,
    canRestart: Boolean,
    openGlSupported: Boolean = true,
): WindowsRendererMessages {
    if (!openGlSupported) {
        return WindowsRendererMessages(
            "OpenGL isn't available on this PC, so this window uses Direct3D.",
            null,
        )
    }
    val active = if (usingOpenGl) "This window is using OpenGL." else "This window is using Direct3D."
    val restart = if (windowsRendererUsesOpenGl(choice) == usingOpenGl) {
        null
    } else if (canRestart) {
        "Restart YarmiplayTV to apply this. $active"
    } else {
        "Quit YarmiplayTV and open it again to apply this. $active"
    }
    return WindowsRendererMessages(if (restart == null) active else null, restart)
}

internal const val WINDOWS_RENDERER_NOTE =
    "On Windows, Direct3D stutters the mouse while a focused window is moved when G-SYNC is on. OpenGL does not. " +
        "The choice applies to every window the next time YarmiplayTV starts."
