package com.yarmiplaytv.desktop

/**
 * Steam Deck / SteamOS / Gamescope detection from the environment and the screen size.
 * Pure functions so tests do not need a Deck. A 1280×800 laptop is not treated as a Deck unless
 * SteamOS or Gamescope also identifies itself.
 */
internal data class SteamDeckEnv(
    val steamDeck: Boolean,
    val steamos: Boolean,
    val gamescope: Boolean,
    val handheldViewport: Boolean,
) {
    /** Handheld-style layout: Deck hardware, SteamOS, Gamescope, or a Deck-sized Gamescope session. */
    val handheld: Boolean get() = steamDeck || steamos || gamescope || handheldViewport

    /** Gaming Mode (Gamescope) or a Deck session should fill the panel. */
    val openFullscreen: Boolean get() = gamescope || steamDeck
}

internal object SteamDeck {
    const val WIDTH = 1280
    const val HEIGHT = 800

    fun detect(
        env: (String) -> String? = System::getenv,
        screenWidth: Int = 0,
        screenHeight: Int = 0,
        osName: String = System.getProperty("os.name").orEmpty(),
    ): SteamDeckEnv {
        val linux = osName.lowercase().let { it.contains("linux") || it.contains("nux") }
        val steamDeck = envFlag(env, "SteamDeck") || envFlag(env, "STEAM_DECK")
        val steamos = steamDeck ||
            env("SteamOS") == "1" ||
            env("STEAMOS") == "1" ||
            env("ID").equals("steamos", ignoreCase = true)
        val gamescope = !env("GAMESCOPE_WAYLAND_DISPLAY").isNullOrBlank() ||
            env("GAMESCOPE") == "1"
        val viewport = linux && isHandheldViewport(screenWidth, screenHeight)
        return SteamDeckEnv(
            steamDeck = steamDeck,
            steamos = steamos,
            gamescope = gamescope,
            handheldViewport = viewport && (steamDeck || steamos || gamescope),
        )
    }

    fun isHandheldViewport(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val w = minOf(width, height)
        val h = maxOf(width, height)
        // Native panel and the common 1280×800 / 800×1280 Gamescope sizes, with a little slack.
        return w in 760..860 && h in 1200..1360 || width in 1200..1360 && height in 760..860
    }

    private fun envFlag(env: (String) -> String?, key: String): Boolean {
        val value = env(key)?.trim().orEmpty()
        return value == "1" || value.equals("true", ignoreCase = true)
    }
}
