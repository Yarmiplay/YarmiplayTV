package com.yarmiplaytv

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yarmiplaytv.support.AppState
import com.yarmiplaytv.support.AppState.Companion.waitUntil
import com.yarmiplaytv.support.FakeSyncplayServer
import com.yarmiplaytv.sync.SyncController
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Syncplay's managed rooms in the Room tab: identifying as operator, marking others ready, creating a room. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ManagedRoomUiTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val container get() = TestSupport.container
    private var activity: ActivityScenario<MainActivity>? = null
    private val created = mutableListOf<String>()

    @Before
    fun setUp() {
        syncplay.reset()
        state.baseline()
    }

    @After
    fun tearDown() {
        activity?.close()
        val server = SyncController.serverKey("127.0.0.1", syncplay.port)
        runBlocking { created.forEach { container.settingsStore.saveRoomPassword("$server/$it", null) } }
        container.sync.disconnect()
    }

    private fun openRoomSheet() {
        activity = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilExactlyOneExists(hasTestTag("home"), 10_000)
        compose.onNodeWithTag("tab_Room").performClick()
    }

    private fun openRoomPane() {
        compose.waitUntilExactlyOneExists(hasTestTag("room_tabs"), 10_000)
        compose.onNodeWithTag("room_tab_room").performClick()
    }

    @Test
    fun identifyingWithThePasswordMakesUsAnOperatorWhoCanMarkOthersReady() {
        val managed = syncplay.makeManaged("movie night", "AB-123-456")
        created += managed
        syncplay.addPeer("Alex", ready = true, operator = true)
        state.joinRoom(syncplay, managed)
        openRoomSheet()
        openRoomPane()

        compose.waitUntilAtLeastOneExists(hasText("Managed room · only operators control playback and the playlist"), 10_000)
        compose.onNodeWithText("Alex ★ operator").assertExists()
        compose.onNodeWithText("🔒 movie night").assertExists()
        assertTrue(container.sync.room.value.followsOperators)

        compose.waitUntilExactlyOneExists(hasTestTag("operator_password_field"), 10_000)
        compose.waitForIdle()
        runCatching { compose.onNodeWithTag("operator_password_field").performScrollTo() }
        compose.onNodeWithTag("operator_password_field").performTextInput("ab-123-456")
        compose.onNodeWithTag("identify_operator").performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(10_000) { container.sync.room.value.isOperator }
        compose.waitUntilAtLeastOneExists(hasText("Operator password: AB-123-456"), 10_000)
        assertTrue("Sam" in syncplay.operatorNames)
        assertTrue(container.sync.feed.value.any { it.text == "You are now a room operator" })

        compose.onNodeWithTag("mark_ready_Alex").performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(10_000) { container.sync.feed.value.any { it.text == "Sam marked Alex not ready" } }
        waitUntil(5_000) { container.sync.room.value.users.first { it.name == "Alex" }.isReady == false }
    }

    @Test
    fun aWrongPasswordSaysSoAndChangesNothing() {
        val managed = syncplay.makeManaged("movie night", "AB-123-456")
        created += managed
        state.joinRoom(syncplay, managed)
        openRoomSheet()
        openRoomPane()
        compose.waitUntilExactlyOneExists(hasTestTag("operator_password_field"), 10_000)
        compose.waitForIdle()
        runCatching { compose.onNodeWithTag("operator_password_field").performScrollTo() }
        compose.onNodeWithTag("operator_password_field").performTextInput("ZZ-000-000")
        compose.onNodeWithTag("identify_operator").performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(10_000) { container.sync.feed.value.any { it.text == "Wrong room password" } }
        assertTrue(!container.sync.room.value.isOperator)
    }

    @Test
    fun creatingAManagedRoomJoinsItAsItsOperator() {
        state.joinRoom(syncplay)
        openRoomSheet()
        openRoomPane()
        compose.waitUntilExactlyOneExists(hasTestTag("managed_create_field"), 10_000)
        compose.waitForIdle()
        runCatching { compose.onNodeWithTag("managed_create_field").performScrollTo() }
        compose.onNodeWithTag("managed_create_field").performTextInput("film club")
        compose.onNodeWithTag("managed_create").performSemanticsAction(SemanticsActions.OnClick)

        val room = "+film club:${FakeSyncplayServer.MANAGED_HASH}"
        created += room
        waitUntil(10_000) { container.sync.room.value.room == room && container.sync.room.value.isOperator }
        val password = container.sync.savedOperatorPassword(room)!!
        assertTrue(password, Regex("[A-Z]{2}-\\d{3}-\\d{3}").matches(password))
        assertEquals(room, syncplay.room)
        compose.waitUntilAtLeastOneExists(hasText("Managed room · you're an operator"), 10_000)
        compose.waitUntilAtLeastOneExists(hasText("Operator password: $password"), 10_000)
        assertTrue(container.sync.feed.value.any { it.text.startsWith("Created managed room 'film club'") })
    }

    @Test
    fun theJoinFormCreatesAManagedRoomAndRemembersIt() {
        openRoomSheet()
        compose.waitUntilExactlyOneExists(hasTestTag("field_host"), 10_000)
        compose.onNodeWithTag("field_host").performTextReplacement("127.0.0.1")
        compose.onNodeWithTag("field_port").performTextReplacement(syncplay.port.toString())
        compose.onNodeWithTag("field_name").performTextReplacement("Sam")
        compose.onNodeWithTag("field_room").performTextReplacement("film club")
        compose.waitForIdle()
        runCatching { compose.onNodeWithTag("connect_create_managed").performScrollTo() }
        compose.onNodeWithTag("connect_create_managed").performSemanticsAction(SemanticsActions.OnClick)

        val room = "+film club:${FakeSyncplayServer.MANAGED_HASH}"
        created += room
        waitUntil(10_000) { container.sync.room.value.room == room && container.sync.room.value.isOperator }
        // Saved with the full name, so the next connection goes straight back to it.
        waitUntil(5_000) { container.settings.value.syncplay.room == room }
        assertEquals(room, syncplay.room)
        val password = container.sync.savedOperatorPassword(room)!!

        openRoomPane()
        compose.waitUntilAtLeastOneExists(hasText("Managed room · you're an operator"), 10_000)
        // Each has its own copy button. Not clicked: the emulator shares its clipboard with the host's.
        compose.onNodeWithText("Room: $room").assertExists()
        compose.onNodeWithTag("copy_room_name").assertExists().assertContentDescriptionEquals("Copy the room name")
        compose.onNodeWithTag("operator_password").assertTextEquals("Operator password: $password")
        compose.onNodeWithTag("copy_operator_password").assertExists().assertContentDescriptionEquals("Copy the operator password")
    }

    @Test
    fun theRoomTabShowsThePlaylistChatUsersAndThenSwitching() {
        val managed = syncplay.makeManaged("movie night", "AB-123-456")
        created += managed
        openRoomSheet()
        compose.waitUntilExactlyOneExists(hasTestTag("field_host"), 10_000)
        compose.onNodeWithTag("room_tabs").assertDoesNotExist()

        state.joinRoom(syncplay, managed)
        compose.waitUntilExactlyOneExists(hasTestTag("room_tabs"), 10_000)
        compose.onNodeWithTag("room_tab_playlist").assertExists()
        compose.onNodeWithTag("room_tab_chat").assertExists()
        compose.onNodeWithTag("room_tab_room").assertExists()
        compose.onNodeWithText("Shared playlist").assertExists()
        compose.onNodeWithTag("room_pane_playlist").assertExists()

        compose.onNodeWithTag("room_tab_chat").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("toggle_chat"), 5_000)

        openRoomPane()
        compose.waitUntilExactlyOneExists(hasTestTag("managed_room_info"), 10_000)
        val order = listOf(
            compose.onNodeWithTag("ready_toggle"),
            compose.onNodeWithText("Switch room"),
            compose.onNodeWithTag("managed_room_info"),
            compose.onNodeWithTag("managed_create_field"),
            compose.onNodeWithTag("disconnect"),
        ).map { it.fetchSemanticsNode().positionInRoot.y }
        assertEquals(order.sorted(), order)

        // Below the fold on a phone. performClick injects a touch at the node's position, which misses
        // a control that is scrolled out of view; the action itself is what Disconnect runs.
        runCatching { compose.onNodeWithTag("disconnect").performScrollTo() }
        compose.onNodeWithTag("disconnect").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntilExactlyOneExists(hasTestTag("field_host"), 10_000)
        compose.onNodeWithTag("room_tabs").assertDoesNotExist()
        compose.onNodeWithTag("chat_field").assertDoesNotExist()
    }

    companion object {
        private val state = AppState()
        private lateinit var syncplay: FakeSyncplayServer

        @BeforeClass
        @JvmStatic
        fun setUpClass() {
            assumeTrue("phone/tablet only", DeviceUi.kind(TestSupport.app) != DeviceKind.TV)
            syncplay = FakeSyncplayServer()
            state.snapshot()
        }

        @AfterClass
        @JvmStatic
        fun tearDownClass() {
            if (!::syncplay.isInitialized) return
            syncplay.close()
            state.restore()
        }
    }
}
