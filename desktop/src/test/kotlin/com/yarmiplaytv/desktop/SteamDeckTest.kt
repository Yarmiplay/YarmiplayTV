package com.yarmiplaytv.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamDeckTest {
    @Test
    fun detectsSteamDeckAndGamescopeFromTheEnvironment() {
        val deck = SteamDeck.detect(env = mapOf("SteamDeck" to "1")::get, osName = "Linux")
        assertTrue(deck.steamDeck)
        assertTrue(deck.handheld)
        assertTrue(deck.openFullscreen)

        val scope = SteamDeck.detect(env = mapOf("GAMESCOPE_WAYLAND_DISPLAY" to "gamescope-0")::get, osName = "Linux")
        assertTrue(scope.gamescope)
        assertTrue(scope.openFullscreen)

        val steamos = SteamDeck.detect(env = mapOf("SteamOS" to "1")::get, osName = "Linux")
        assertTrue(steamos.steamos)
        assertTrue(steamos.handheld)
        assertFalse(steamos.openFullscreen)
    }

    @Test
    fun ignoresAPlainDesktopAndALone1280x800Laptop() {
        val desktop = SteamDeck.detect(env = { null }, screenWidth = 1920, screenHeight = 1080, osName = "Linux")
        assertFalse(desktop.handheld)
        assertFalse(desktop.openFullscreen)

        val laptop = SteamDeck.detect(env = { null }, screenWidth = 1280, screenHeight = 800, osName = "Linux")
        assertFalse("a 1280×800 laptop is not a Deck by size alone", laptop.handheld)
        assertTrue(SteamDeck.isHandheldViewport(1280, 800))
        assertTrue(SteamDeck.isHandheldViewport(800, 1280))
    }

    @Test
    fun handheldViewportCountsWhenGamescopeIsPresent() {
        val env = SteamDeck.detect(
            env = mapOf("GAMESCOPE_WAYLAND_DISPLAY" to "gamescope-0")::get,
            screenWidth = 1280,
            screenHeight = 800,
            osName = "Linux",
        )
        assertTrue(env.handheldViewport)
        assertTrue(env.handheld)
    }
}
