package com.yarmiplaytv.sync

import com.yarmiplaytv.FakePlayer
import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.local.FileLocalLibrary
import com.yarmiplaytv.media.CompositeMediaSource
import com.yarmiplaytv.media.MediaSource
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.SyncplayConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.Executors

/**
 * "Instantly start playing after adding to playlist" has to unpause, not only switch.
 * A paused room otherwise leaves the new file paused: it opens paused, and the load applies the room pause.
 */
class InstantPlaylistPlayTest {
    @get:Rule val tmp = TemporaryFolder()

    private val files = listOf("One.mkv", "Two.mkv")
    private lateinit var main: ExecutorCoroutineDispatcher
    private lateinit var scope: CoroutineScope
    private lateinit var local: FileLocalLibrary
    private lateinit var server: ScriptedRoom
    private lateinit var player: TrackingPlayer
    private lateinit var sync: SyncController
    private val jellyfin = FakeMediaSource(JF, exact = files.associateWith { 10L })

    @Before
    fun setUp() {
        main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
        scope = CoroutineScope(SupervisorJob() + main)
        local = FileLocalLibrary(desktopSettingsStore(tmp.newFolder("config")), scope, emptyList(), watchForChanges = false)
        server = ScriptedRoom(listOf("One.mkv"), sendState = true, startPaused = true)
        player = TrackingPlayer()
    }

    @After
    fun tearDown() {
        if (::sync.isInitialized) onMain { sync.disconnect() }
        server.close()
        local.close()
        scope.cancel()
        main.close()
    }

    private fun <T> onMain(block: () -> T): T = runBlocking { withContext(main) { block() } }

    private fun awaitTrue(what: String, condition: () -> Boolean) = runBlocking {
        runCatching { withTimeout(10_000) { while (!onMain(condition)) delay(20) } }
            .onFailure { throw AssertionError("Timed out waiting for $what") }
    }

    private fun join(instantPlay: Boolean): Pair<SyncController, PlaylistController> {
        val store = desktopSettingsStore(tmp.newFolder("settings"), scope)
        runBlocking { store.saveInstantPlayAfterAdd(instantPlay) }
        sync = SyncController(scope, player)
        val servers = MutableStateFlow<List<MediaSource>>(listOf(jellyfin))
        val playlist = PlaylistController(
            scope, sync, player, MutableStateFlow(CompositeMediaSource(servers.value)), local, MediaLocator(local, servers),
            settingsStore = store,
        )
        onMain { sync.connect(SyncplayConfig("127.0.0.1", server.port, "ana", "movie night", useTls = false)) }
        awaitTrue("the room") { sync.room.value.status == ConnectionStatus.CONNECTED && sync.room.value.playlistIndex == 0 }
        awaitTrue("the first entry to load") { player.loaded == "http://$JF/One.mkv" }
        onMain { player.finishLoading(100.0) }
        awaitTrue("the first entry to open") { playlist.status.value == PlaylistStatus.Idle }
        awaitTrue("the room pause") { sync.room.value.globalPaused }
        assertTrue(onMain { player.isPaused })
        return sync to playlist
    }

    @Test
    fun `instant play switches to the added file and unpauses a paused room`() {
        val (sync, playlist) = join(instantPlay = true)
        onMain { playlist.addFilenameToRoomPlaylist("Two.mkv") }
        awaitTrue("the room to switch") { sync.room.value.playlistIndex == 1 }
        awaitTrue("the new file to load") { player.loaded == "http://$JF/Two.mkv" }
        onMain { player.finishLoading(100.0) }
        awaitTrue("the new file to open") { playlist.status.value == PlaylistStatus.Idle }
        awaitTrue("playback to start") { !player.isPaused }
        awaitTrue("the room to unpause") { !server.paused && !sync.room.value.globalPaused }
        assertEquals("Two.mkv", onMain { playlist.nowPlaying.value?.fileName })
    }

    @Test
    fun `instant play unpauses when the added file is already the one loaded`() {
        val (sync, playlist) = join(instantPlay = true)
        onMain { playlist.addFilenameToRoomPlaylist("One.mkv") }
        awaitTrue("playback to start") { !player.isPaused }
        awaitTrue("the room to unpause") { !server.paused && !sync.room.value.globalPaused }
        assertEquals(0, onMain { sync.room.value.playlistIndex })
    }

    @Test
    fun `with instant play off adding a file leaves the paused room where it is`() {
        val (sync, playlist) = join(instantPlay = false)
        onMain { playlist.addFilenameToRoomPlaylist("Two.mkv") }
        awaitTrue("the add") { sync.room.value.playlist.contains("Two.mkv") }
        runBlocking { delay(800) }
        assertEquals(0, onMain { sync.room.value.playlistIndex })
        assertEquals("http://$JF/One.mkv", player.loaded)
        assertTrue(onMain { player.isPaused })
        assertTrue(server.paused)
    }

    @Test
    fun `a pause after instant play stays paused`() {
        val (_, playlist) = join(instantPlay = true)
        onMain { playlist.addFilenameToRoomPlaylist("Two.mkv") }
        awaitTrue("the new file to load") { player.loaded == "http://$JF/Two.mkv" }
        onMain { player.finishLoading(100.0) }
        awaitTrue("playback to start") { !player.isPaused }
        onMain { player.setPaused(true) }
        awaitTrue("the room to pause again") { server.paused }
        runBlocking { delay(400) }
        assertTrue(onMain { player.isPaused })
    }

    @Test
    fun `try again looks the room's entry up again and opens it`() {
        val (_, playlist) = join(instantPlay = true)
        onMain { playlist.addFilenameToRoomPlaylist("Two.mkv") }
        awaitTrue("the new file to load") { player.loaded == "http://$JF/Two.mkv" }
        // As the real players do when a file doesn't open: nothing is loaded any more, then the event.
        onMain {
            player.state.value = player.state.value.copy(fileLoaded = false)
            player.events.tryEmit(com.yarmiplaytv.player.PlayerEvent.EndFile("http://$JF/Two.mkv", "Connection reset"))
        }
        awaitTrue("the error") { playlist.status.value is PlaylistStatus.Failed }
        onMain { player.loaded = null; playlist.retryFailed() }
        awaitTrue("the file to load again") { player.loaded == "http://$JF/Two.mkv" }
        onMain { player.finishLoading(100.0) }
        awaitTrue("the file to open") { playlist.status.value == PlaylistStatus.Idle }
        assertEquals("Two.mkv", onMain { playlist.nowPlaying.value?.fileName })
    }

    @Test
    fun `switching away before the added file opens cancels instant play`() {
        val (_, playlist) = join(instantPlay = true)
        onMain { playlist.addFilenameToRoomPlaylist("Two.mkv") }
        awaitTrue("the new file to load") { player.loaded == "http://$JF/Two.mkv" }
        // Two never opens: the room goes back to One, then returns to Two later.
        server.select(0, by = "bob")
        awaitTrue("the first entry to load again") { player.loaded == "http://$JF/One.mkv" }
        onMain { player.finishLoading(100.0) }
        awaitTrue("the first entry to open") { playlist.status.value == PlaylistStatus.Idle }
        server.select(1, by = "bob")
        awaitTrue("the added file to load again") { player.loaded == "http://$JF/Two.mkv" }
        onMain { player.finishLoading(100.0) }
        awaitTrue("the added file to open") { playlist.status.value == PlaylistStatus.Idle }
        runBlocking { delay(800) }
        assertTrue("the player stays paused", onMain { player.isPaused })
        assertTrue("the room stays paused", server.paused)
    }

    /** Real players bump [controlRevision] on pause, so a local play wins over a late room pause. */
    private class TrackingPlayer : FakePlayer() {
        @Volatile private var revision = 0L
        override val controlRevision: Long get() = revision
        override fun setPaused(paused: Boolean) {
            super.setPaused(paused)
            revision++
        }
        override fun seek(position: Double) {
            super.seek(position)
            revision++
        }
        override fun applyIfRevision(expected: Long, block: () -> Unit): Boolean {
            if (revision != expected) return false
            block()
            return true
        }
    }
}
