package com.yarmiplaytv.sync

import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.local.FileLocalLibrary
import com.yarmiplaytv.player.PlaybackState
import com.yarmiplaytv.player.Player
import com.yarmiplaytv.player.PlayerEvent
import com.yarmiplaytv.player.Track
import com.yarmiplaytv.player.TrackType
import com.yarmiplaytv.relay.RelayManager
import com.yarmiplaytv.syncplay.GrowingMedia
import com.yarmiplaytv.syncplay.RelayFile
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.syncplay.YarmiplayCapabilities
import com.yarmiplaytv.syncplay.YarmiplayInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.Executors

/**
 * A solo library play of a live relay file uses the growing proxy, the same way a playlist entry does.
 */
class PlaylistLibraryPlayTest {
    @get:Rule val tmp = TemporaryFolder()

    private class RecordingPlayer : Player {
        override val state = MutableStateFlow(PlaybackState())
        override val tracks = MutableStateFlow<List<Track>>(emptyList())
        override val events = MutableSharedFlow<PlayerEvent>(extraBufferCapacity = 16)
        override fun load(url: String, mediaTitle: String?, startPaused: Boolean, startPosition: Double) = Unit
        override fun stop() = Unit
        override fun setPaused(paused: Boolean) = Unit
        override fun seek(position: Double) = Unit
        override fun seekRelative(offset: Double) = Unit
        override fun setSpeed(speed: Double) = Unit
        override fun selectTrack(type: TrackType, id: Int?) = Unit
        override fun showText(text: String, durationMs: Int) = Unit
        override val isFileLoaded get() = state.value.fileLoaded
        override val isPaused get() = state.value.paused
        override val duration get() = state.value.duration
        override fun currentPosition() = state.value.position
    }

    private lateinit var main: ExecutorCoroutineDispatcher
    private lateinit var scope: CoroutineScope
    private lateinit var local: FileLocalLibrary
    private lateinit var sync: SyncController
    private lateinit var relay: RelayManager
    private lateinit var playlist: PlaylistController

    @Before
    fun setUp() {
        main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
        scope = CoroutineScope(SupervisorJob() + main)
        local = FileLocalLibrary(desktopSettingsStore(tmp.newFolder("config")), scope, emptyList(), watchForChanges = false)
        val player = RecordingPlayer()
        sync = SyncController(scope, player)
        relay = RelayManager(scope, sync, player, local, tmp.newFolder("cache"))
        playlist = PlaylistController(
            scope, sync, player, MutableStateFlow(null), local, MediaLocator(local, MutableStateFlow(emptyList())), relay,
        )
    }

    @After
    fun tearDown() {
        if (::relay.isInitialized) relay.close()
        local.close()
        scope.cancel()
        main.close()
    }

    private fun awaitTrue(condition: () -> Boolean) = runBlocking { withTimeout(10_000) { while (!condition()) delay(20) } }

    @Test
    fun soloLiveRelayFilePlaysGrowing() {
        val entry = RelayFile(
            id = "relay-live",
            name = "🔴 Live: shroud",
            size = 10L * 1024 * 1024 * 1024,
            duration = 0.0,
            quickHash = "growing-token",
            sources = 1,
            cachedBytes = 1_000_000,
            rate = 0,
            media = GrowingMedia(growing = true, live = true, contentType = "video/mp2t", length = 1_000_000),
        )
        sync.setTestRoom(
            RoomState(
                yarmiplay = YarmiplayInfo(
                    capabilities = YarmiplayCapabilities(fileRelay = true, growingFiles = true),
                    relayFiles = listOf(entry),
                    session = true,
                ),
            ),
        )

        playlist.playServerLibraryFile("Shroud", entry.name, entry.id, entry.size)

        awaitTrue { playlist.nowPlaying.value?.url?.endsWith("index.m3u8") == true }
        val playing = playlist.nowPlaying.value!!
        assertTrue(playing.growing)
        assertTrue(playing.url.endsWith("index.m3u8"))
        assertEquals(entry.size, playing.sizeBytes)
        assertEquals(entry.duration, playing.durationHint, 0.0)
    }
}
