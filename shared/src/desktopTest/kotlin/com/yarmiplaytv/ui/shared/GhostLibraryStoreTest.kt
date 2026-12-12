package com.yarmiplaytv.ui.shared

import com.yarmiplaytv.libraries.ServerLibrary
import com.yarmiplaytv.libraries.ServerLibraryAccepted
import com.yarmiplaytv.libraries.ServerLibraryApi
import com.yarmiplaytv.libraries.ServerLibraryImageFreshness
import com.yarmiplaytv.libraries.ServerLibraryItem
import com.yarmiplaytv.libraries.ServerLibraryKind
import com.yarmiplaytv.libraries.ServerLibraryMode
import com.yarmiplaytv.libraries.ServerLibraryPage
import com.yarmiplaytv.libraries.ServerLibraryStatus
import com.yarmiplaytv.libraries.ServerLibraryStyle
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.syncplay.YarmiplayInfo
import com.yarmiplaytv.syncplay.YarmiplaySession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

private fun item(id: String, image: String?) =
    ServerLibraryItem(id = id, title = id, subtitle = null, imageUrl = image, kind = ServerLibraryKind.FOLDER, durationSeconds = null)

class GhostLibraryStoreTest {
    private class Api : ServerLibraryApi {
        val listCalls = AtomicInteger()
        val itemCalls = AtomicInteger()
        /** Set: the server stops answering, so what shows can only come from memory. */
        @Volatile var silent = false

        @Volatile var libraries = listOf(
            ServerLibrary("anime", "Anime", true, style = ServerLibraryStyle.ANIME),
            ServerLibrary("twitch", "Twitch", false, style = ServerLibraryStyle.CHANNELS),
            ServerLibrary("files", "Files", false),
        )

        override suspend fun libraries(): List<ServerLibrary> {
            if (silent) awaitCancellation()
            listCalls.incrementAndGet()
            return libraries
        }

        override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?): ServerLibraryPage {
            itemCalls.incrementAndGet()
            return ServerLibraryPage(listOf(item("$libraryId-1", "http://server/$libraryId.jpg")), null)
        }

        override suspend fun liveChannels(libraryId: String) = ServerLibraryPage(listOf(item("$libraryId-live", null)), null)
        override suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode): ServerLibraryAccepted = error("unused")
        override suspend fun status(libraryId: String, ticket: String): ServerLibraryStatus = error("unused")
        override suspend fun relaySize(relayId: String): Long = error("unused")
    }

    private val connected = RoomState(status = ConnectionStatus.CONNECTED, yarmiplay = YarmiplayInfo(session = true, libraries = 3))

    private fun session(url: String) = YarmiplaySession(token = "t", protocol = 1, baseUrl = url)

    /** [GhostLibraryStore.refresh] does nothing while a load is still running, so try until one starts. */
    private suspend fun reload(store: GhostLibraryStore, api: Api) {
        val before = api.listCalls.get()
        withTimeout(5_000) {
            while (api.listCalls.get() == before) {
                store.refresh(0)
                kotlinx.coroutines.delay(10)
            }
        }
    }

    @Test
    fun `posters load once the server offers them and stay through a dropped connection`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val room = MutableStateFlow(RoomState())
            val session = MutableStateFlow<YarmiplaySession?>(null)
            val api = Api()
            val store = GhostLibraryStore(scope, room, session, api)
            assertFalse("nothing is offered yet", store.home.value.showTile)

            session.value = session("http://a")
            room.value = connected
            val home = withTimeout(5_000) { store.home.first { h -> h.posters.isNotEmpty() && h.posters.all { it.imageUrl != null } } }
            assertEquals(listOf("anime", "twitch", "files"), home.posters.map { it.library.id })
            assertEquals(ServerLibraryStyle.LIST, home.posters[2].style)
            assertFalse("every listed library has a card", home.showTile)
            assertEquals(1, store.cachedPage("anime")?.items?.size)
            withTimeout(5_000) { while (store.cachedLive("twitch") == null) kotlinx.coroutines.delay(10) }

            // A recent list is not loaded again when the home screen comes back.
            store.refresh()
            assertEquals(1, api.listCalls.get())

            // Dropped: the cards hide but are kept, and come back from memory for the same server.
            room.value = RoomState()
            withTimeout(5_000) { store.home.first { it.posters.isEmpty() } }
            api.silent = true
            room.value = connected
            val back = withTimeout(5_000) { store.home.first { it.posters.isNotEmpty() } }
            assertEquals(
                listOf("http://server/anime.jpg", "http://server/twitch.jpg", "http://server/files.jpg"),
                back.posters.map { it.imageUrl },
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a library card uses the server picture and an older server keeps the first item`() = runBlocking {
        ServerLibraryImageFreshness.reset()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val card = "http://server/yarmiplay/libraries/anime/images/card"
            val next = "http://server/yarmiplay/libraries/anime/images/next"
            val room = MutableStateFlow(connected)
            val session = MutableStateFlow<YarmiplaySession?>(session("http://a"))
            val api = Api()
            api.libraries = listOf(
                ServerLibrary("anime", "Shows", true, card, style = ServerLibraryStyle.ANIME),
                ServerLibrary("twitch", "Channels", false, style = ServerLibraryStyle.CHANNELS),
                ServerLibrary("files", "Files", false),
            )
            var time = 0L
            val store = GhostLibraryStore(scope, room, session, api, now = { time })
            val home = withTimeout(5_000) { store.home.first { h -> h.posters.size == 3 && h.posters.all { it.imageUrl != null } } }
            assertEquals(card, home.posters[0].imageUrl)
            assertEquals("http://server/twitch.jpg", home.posters[1].imageUrl)

            api.libraries = listOf(
                ServerLibrary("anime", "Shows", true, next, style = ServerLibraryStyle.ANIME),
                ServerLibrary("twitch", "Channels", false, style = ServerLibraryStyle.CHANNELS),
            )
            time = 1_000
            reload(store, api)
            val replaced = withTimeout(5_000) { store.home.first { it.posters[0].imageUrl == next } }
            assertEquals(next, replaced.posters[0].imageUrl)
            assertEquals("http://server/twitch.jpg", replaced.posters[1].imageUrl)

            ServerLibraryImageFreshness.note(next, "public, max-age=60", 1_000)
            time = 30_000
            reload(store, api)
            assertEquals(next, store.home.value.posters[0].imageUrl)

            time = 61_000
            reload(store, api)
            val expired = withTimeout(5_000) { store.home.first { it.posters[0].imageUrl == "$next#1" } }
            assertEquals("$next#1", expired.posters[0].imageUrl)
        } finally {
            ServerLibraryImageFreshness.reset()
            scope.cancel()
        }
    }

    @Test
    fun `another server starts empty`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val room = MutableStateFlow(connected)
            val session = MutableStateFlow<YarmiplaySession?>(session("http://a"))
            val api = Api()
            val store = GhostLibraryStore(scope, room, session, api)
            withTimeout(5_000) { store.home.first { it.posters.isNotEmpty() } }
            withTimeout(5_000) { while (store.cachedPage("anime") == null) kotlinx.coroutines.delay(10) }

            api.silent = true
            session.value = session("http://b")
            val other = withTimeout(5_000) { store.home.first { it.posters.isEmpty() } }
            assertTrue("until b answers, only the Libraries tile shows", other.showTile)
            assertNull(store.cachedPage("anime"))
            assertNull(store.cachedLive("twitch"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a library with no style follows its items and a live probe`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val room = MutableStateFlow(connected)
            val session = MutableStateFlow<YarmiplaySession?>(session("http://a"))
            val api = object : ServerLibraryApi {
                override suspend fun libraries() = listOf(
                    ServerLibrary("future", "Future", false),
                    ServerLibrary("radio", "Radio", false, audioOnly = true),
                    ServerLibrary("sports", "Sports", false),
                    ServerLibrary("docs", "Docs", true),
                )
                override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?) =
                    when (libraryId) {
                        "future" -> ServerLibraryPage(listOf(item("f", "http://server/f.jpg").copy(live = true, liveDeclared = true, category = "News")), null)
                        "radio" -> ServerLibraryPage(listOf(item("r", "http://server/r.jpg").copy(liveDeclared = true, audioOnly = true)), null)
                        else -> ServerLibraryPage(listOf(item(libraryId, "http://server/$libraryId.jpg")), null)
                    }
                override suspend fun liveChannels(libraryId: String): ServerLibraryPage {
                    val channel = libraryId == "sports"
                    return ServerLibraryPage(listOf(item("$libraryId-live", null).copy(live = channel, liveDeclared = channel)), null)
                }
                override suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode) = error("unused")
                override suspend fun status(libraryId: String, ticket: String) = error("unused")
                override suspend fun relaySize(relayId: String) = error("unused")
            }
            val store = GhostLibraryStore(scope, room, session, api)
            val home = withTimeout(5_000) {
                store.home.first { h ->
                    h.posters.size == 4 && h.posters.all { it.imageUrl != null } && h.posters[2].style == ServerLibraryStyle.CHANNELS
                }
            }
            assertEquals(listOf("future", "radio", "sports", "docs"), home.posters.map { it.library.id })
            assertEquals(ServerLibraryStyle.CHANNELS, home.posters[0].style)
            assertEquals(ServerLibraryStyle.CHANNELS, home.posters[1].style)
            assertTrue(home.posters[1].audioOnly)
            assertEquals(ServerLibraryStyle.CHANNELS, home.posters[2].style)
            assertEquals(ServerLibraryStyle.LIST, home.posters[3].style)
            assertFalse(home.showTile)
            withTimeout(5_000) { while (store.cachedLive("future") == null || store.cachedLive("sports") == null) kotlinx.coroutines.delay(10) }
            assertNull(store.cachedLive("docs"))
        } finally {
            scope.cancel()
        }
    }
}
