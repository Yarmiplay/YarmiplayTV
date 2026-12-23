package com.yarmiplaytv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yarmiplaytv.support.AppState
import com.yarmiplaytv.support.FakeJellyfin
import com.yarmiplaytv.ui.shared.serverTag
import com.yarmiplaytv.update.Update
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class MobileUiTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val container get() = TestSupport.container
    private lateinit var restoreRoom: () -> Unit

    @Before
    fun setUp() {
        restoreRoom = TestSupport.isolateFromRoom()
        runBlocking { container.settingsStore.saveShowPlayerTab(false) }
        compose.waitUntilExactlyOneExists(hasTestTag("home"), 10_000)
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasTestTag("tab_Player")).fetchSemanticsNodes().isEmpty()
        }
    }

    @After
    fun tearDown() {
        compose.runOnUiThread { container.updates.dismiss(remember = false) }
        restoreRoom()
    }

    @Test
    fun phoneGetsTouchUiWithBottomNavigation() {
        assertNotEquals(DeviceKind.TV, compose.activity.deviceKind)
        listOf("Home", "Library", "Room", "Settings").forEach { compose.onNodeWithTag("tab_$it").assertIsDisplayed() }
        assertTrue(compose.onAllNodes(hasTestTag("tab_Player")).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("card_room").assertIsDisplayed()
        compose.onNodeWithTag("card_local").assertIsDisplayed()
    }

    @Test
    fun tabsSwitchScreensAndBackReturnsHome() {
        compose.onNodeWithTag("tab_Settings").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("settings"), 5_000)
        compose.onNodeWithTag("tab_Room").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("field_host"), 5_000)
        compose.onNodeWithTag("tab_Library").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("library"), 5_000)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntilExactlyOneExists(hasTestTag("home"), 5_000)
        compose.onNodeWithTag("top_search").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("search_field"), 5_000)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntilExactlyOneExists(hasTestTag("home"), 5_000)
    }

    @Test
    fun playerTabOpensThePlayerAndBackReturnsToTheScreenBefore() {
        runBlocking { container.settingsStore.saveShowPlayerTab(true) }
        compose.waitUntilExactlyOneExists(hasTestTag("tab_Player"), 5_000)
        compose.onNodeWithTag("tab_Settings").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("settings"), 5_000)
        compose.onNodeWithTag("tab_Player").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("player"), 5_000)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntilExactlyOneExists(hasTestTag("settings"), 5_000)
    }

    @Test
    fun homeCardsOpenLocalFilesJellyfinAndPlex() {
        compose.onNodeWithTag("card_local").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("open_video"), 5_000)
        compose.onNodeWithTag("add_folder").assertIsDisplayed()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        // Jellyfin and Plex share the Media servers card; its screen has an Add for each.
        compose.onNodeWithTag("card_servers").performScrollTo().performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("servers"), 5_000)
        compose.onNodeWithTag("add_jellyfin").performScrollTo().performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("jellyfin_url"), 5_000)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntilExactlyOneExists(hasTestTag("servers"), 5_000)
        compose.onNodeWithTag("add_plex").performScrollTo().performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("plex_link"), 5_000)
    }

    @Test
    fun settingsOpensMediaServers() {
        openSettings("media")
        compose.waitUntilExactlyOneExists(hasTestTag("settings_servers"), 5_000)
        compose.onNodeWithTag("settings_servers").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("servers"), 5_000)
        compose.onNodeWithTag("add_jellyfin").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("add_plex").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun addTwoServersAndSignOutOfOne() {
        val first = FakeJellyfin()
        val second = FakeJellyfin(FakeJellyfin.PORT + 1, serverId = "fake-server-2", serverName = "Bedroom Server")
        val state = AppState()
        try {
            state.signInJellyfin(first)
            state.signInJellyfin(second)
            compose.onNodeWithTag("card_servers").performClick()
            compose.waitUntilExactlyOneExists(hasTestTag("servers"), 5_000)
            compose.onNodeWithTag("server_${serverTag(first.key)}").assertIsDisplayed()
            compose.onNodeWithTag("server_${serverTag(second.key)}").assertIsDisplayed()

            compose.onNodeWithTag("signout_${serverTag(first.key)}").performClick()
            compose.waitUntilDoesNotExist(hasTestTag("server_${serverTag(first.key)}"), 5_000)
            compose.onNodeWithTag("server_${serverTag(second.key)}").assertIsDisplayed()
            compose.waitUntil(5_000) {
                val ids = container.settings.value.jellyfinServers.map { it.serverId }
                first.session.serverId !in ids && second.session.serverId in ids
            }
        } finally {
            compose.runOnUiThread { listOf(first.key, second.key).forEach(container::removeServer) }
            first.close()
            second.close()
        }
    }

    @Test
    fun advancedModeAndPrevNextTogglesArePersisted() {
        runBlocking { container.settingsStore.saveAdvancedMode(false) }
        compose.waitUntil(5_000) {
            !container.settings.value.playback.showSeekButtons && container.settings.value.playback.showPrevNextButtons
        }
        openSettings("appearance")
        compose.onNodeWithTag("toggle_advanced_mode").performScrollTo().performClick()
        compose.waitUntil(5_000) {
            container.settings.value.playback.showSeekButtons &&
                container.settings.value.playback.showScreenshotButton &&
                container.settings.value.playback.showDownloadButton &&
                container.settings.value.playback.showPipButton &&
                container.settings.value.iconLabels
        }
        compose.onNodeWithTag("toggle_prev_next").performScrollTo().performClick()
        compose.waitUntil(5_000) { !container.settings.value.playback.showPrevNextButtons }
        compose.onNodeWithTag("toggle_download_button").performScrollTo().performClick()
        compose.waitUntil(5_000) { !container.settings.value.playback.showDownloadButton }
        compose.onNodeWithTag("toggle_screenshot_button").performScrollTo().performClick()
        compose.waitUntil(5_000) { !container.settings.value.playback.showScreenshotButton }
        compose.onNodeWithTag("toggle_seek_buttons").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("toggle_advanced_mode").performScrollTo().performClick()
        compose.waitUntil(5_000) {
            container.settings.value.playback.showScreenshotButton && container.settings.value.playback.showDownloadButton
        }
        compose.onNodeWithTag("toggle_advanced_mode").performClick()
        compose.waitUntil(5_000) {
            !container.settings.value.playback.showSeekButtons &&
                !container.settings.value.playback.showDownloadButton &&
                !container.settings.value.iconLabels
        }
        compose.onNodeWithTag("toggle_prev_next").performClick()
        compose.waitUntil(5_000) { container.settings.value.playback.showPrevNextButtons }
    }

    @Test
    fun appearanceThemesSubmenuShowsTheCurrentTheme() {
        openSettings("appearance")
        compose.onNodeWithTag("settings_themes").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("theme_dark").assertDoesNotExist()
        compose.onNodeWithTag("settings_themes").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("theme_dark"), 5_000)
        compose.onNodeWithTag("theme_light").performClick()
        compose.waitUntil(5_000) { container.settings.value.theme == "light" }
        compose.onNodeWithTag("settings_themes_back").performClick()
        compose.onNodeWithTag("settings_themes").assertIsDisplayed()
        compose.onNodeWithTag("theme_light").assertDoesNotExist()
        runBlocking { container.settingsStore.saveTheme("dark") }
    }

    @Test
    fun reportingToggleIsPersisted() {
        openSettings("media")
        val before = container.settings.value.reportPlayback
        compose.onNodeWithTag("toggle_report_playback").performScrollTo().performClick()
        compose.waitUntil(5_000) { container.settings.value.reportPlayback == !before }
        compose.onNodeWithTag("toggle_report_playback").performClick()
        compose.waitUntil(5_000) { container.settings.value.reportPlayback == before }
    }

    @Test
    fun connectFormValidatesAndPersistsProfile() {
        val accepted = container.settings.value.acceptedRoomRules
        runBlocking { container.settingsStore.saveAcceptedRoomRules(false) }
        compose.waitUntil(5_000) { !container.settings.value.acceptedRoomRules }
        compose.onNodeWithTag("tab_Room").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("field_room"), 5_000)

        compose.onNodeWithTag("field_room").performTextReplacement("")
        compose.onNodeWithTag("connect").performScrollTo().performClick()
        compose.onNodeWithText("Enter a room name").performScrollTo().assertIsDisplayed()

        compose.onNodeWithTag("field_host").performTextReplacement("127.0.0.1")
        compose.onNodeWithTag("field_port").performTextReplacement("9")
        compose.onNodeWithTag("field_name").performTextReplacement("Instrumented")
        compose.onNodeWithTag("field_room").performTextReplacement("instrumented-room")
        compose.onNodeWithTag("connect").performScrollTo().performClick()
        // The first join asks for the community rules; nothing is saved or joined until they're agreed to.
        compose.waitUntilExactlyOneExists(hasTestTag("agree_rules"), 5_000)
        compose.onNodeWithTag("agree_rules").performClick()
        compose.waitUntil(5_000) {
            val p = container.settings.value.syncplay
            p.host == "127.0.0.1" && p.port == 9 && p.username == "Instrumented" && p.room == "instrumented-room" &&
                container.settings.value.acceptedRoomRules
        }
        container.sync.disconnect()
        runBlocking { container.settingsStore.saveAcceptedRoomRules(accepted) }
    }

    @Test
    fun connectFormShowsWhyItIsntInTheRoom() {
        val accepted = container.settings.value.acceptedRoomRules
        runBlocking { container.settingsStore.saveAcceptedRoomRules(true) }
        compose.waitUntil(5_000) { container.settings.value.acceptedRoomRules }
        compose.onNodeWithTag("tab_Room").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("field_host"), 5_000)
        compose.onNodeWithTag("field_host").performTextReplacement("127.0.0.1")
        compose.onNodeWithTag("field_port").performTextReplacement("9")
        compose.onNodeWithTag("field_name").performTextReplacement("Instrumented")
        compose.onNodeWithTag("field_room").performTextReplacement("instrumented-room")
        compose.onNodeWithTag("connect").performScrollTo().performClick()

        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("connection_status") and hasText("Reconnecting: ", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("connect_cancel").performScrollTo().performClick()
        compose.waitUntilDoesNotExist(hasTestTag("connection_status"), 5_000)
        runBlocking { container.settingsStore.saveAcceptedRoomRules(accepted) }
    }

    @Test
    fun hidingChatIsPersisted() {
        openSettings("syncing")
        val before = container.settings.value.showRoomChat
        compose.onNodeWithTag("toggle_show_chat").performScrollTo().performClick()
        compose.waitUntil(5_000) { container.settings.value.showRoomChat == !before && container.sync.showChat == !before }
        compose.onNodeWithTag("toggle_show_chat").performClick()
        compose.waitUntil(5_000) { container.settings.value.showRoomChat == before && container.sync.showChat == before }
    }

    @Test
    fun licensesOpenFromSettings() {
        openSettings("about")
        compose.onNodeWithText("Open-source licenses").performScrollTo().performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("licenses"), 5_000)
        compose.onNodeWithText("FFmpeg").assertIsDisplayed()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntilExactlyOneExists(hasTestTag("settings"), 5_000)
    }

    @Test
    fun settingsToggleIsPersisted() {
        openSettings("syncing")
        compose.waitUntilExactlyOneExists(hasTestTag("toggle_ready_at_start"), 5_000)
        val before = container.settings.value.sync.readyAtStart
        compose.onNodeWithTag("toggle_ready_at_start").performScrollTo().performClick()
        compose.waitUntil(5_000) { container.settings.value.sync.readyAtStart == !before }
        compose.onNodeWithTag("toggle_ready_at_start").performClick()
        compose.waitUntil(5_000) { container.settings.value.sync.readyAtStart == before }
    }

    @Test
    fun updateNoticeShowsAndIsDismissed() {
        val dismissed = container.settings.value.dismissedUpdate
        compose.runOnUiThread { container.updates.show(TEST_UPDATE) }
        compose.waitUntilExactlyOneExists(hasTestTag("update_banner"), 5_000)
        compose.onNodeWithText("YarmiplayTV 99.0 is available").assertIsDisplayed()
        // The download-page build installs it itself.
        compose.onNodeWithText(if (container.updates.installer != null) "Install" else "Download page").assertIsDisplayed()
        compose.onNodeWithText("Not now").performClick()
        compose.waitUntilDoesNotExist(hasTestTag("update_banner"), 5_000)
        compose.waitUntil(5_000) { container.settings.value.dismissedUpdate == "99.0" }
        runBlocking { container.settingsStore.saveDismissedUpdate(dismissed) }
    }

    @Test
    fun updateCheckCanBeTurnedOff() {
        openSettings("updates")
        val before = container.settings.value.checkForUpdates
        compose.onNodeWithTag("toggle_check_updates").performScrollTo().performClick()
        compose.waitUntil(5_000) { container.settings.value.checkForUpdates == !before }
        compose.onNodeWithTag("toggle_check_updates").performClick()
        compose.waitUntil(5_000) { container.settings.value.checkForUpdates == before }
    }

    private companion object {
        val TEST_UPDATE = Update("99.0", "https://tv.yarmiplay.com/", "https://tv.yarmiplay.com/YarmiplayTV.apk", null)
    }

    /** Settings > [category]: a page of its own on phones, beside the list on wide screens. */
    private fun openSettings(category: String) {
        compose.onNodeWithTag("tab_Settings").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("settings_category_$category"), 5_000)
        // Builds with every account category (AniList, MyAnimeList) push the last ones below a phone's screen.
        compose.onNodeWithTag("settings_category_$category").performScrollTo().performClick()
        compose.waitForIdle()
    }
}
