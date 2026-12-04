package com.yarmiplaytv.libraries

import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.syncplay.YarmiplayInfo
import com.yarmiplaytv.syncplay.YarmiplaySession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ServerLibrariesTest {
    @Test
    fun `libraries stay hidden unless the connected server advertises them and has a session`() {
        val offered = RoomState(
            status = ConnectionStatus.CONNECTED,
            yarmiplay = YarmiplayInfo(session = true, libraries = 1),
        )
        assertTrue(serverLibrariesVisible(offered))
        assertTrue(serverLibrariesVisible(offered.copy(yarmiplay = offered.yarmiplay.copy(libraries = 2))))
        assertFalse(serverLibrariesVisible(offered.copy(yarmiplay = offered.yarmiplay.copy(libraries = 0))))
        assertFalse(serverLibrariesVisible(offered.copy(yarmiplay = offered.yarmiplay.copy(session = false))))
        assertFalse(serverLibrariesVisible(offered.copy(status = ConnectionStatus.DISCONNECTED)))
        assertFalse(serverLibrariesVisible(offered.copy(status = ConnectionStatus.CONNECTING)))
        assertFalse(serverLibrariesVisible(RoomState()))
    }

    @Test
    fun `listings parse and drop anything that is not a folder or a video`() {
        val libraries = parseLibraries(
            """[{"id":"films","name":"Films","searchable":true},{"id":"","name":"no"},{"name":"missing id"},{"id":"shorts","name":"Shorts"}]""",
        )
        assertEquals(listOf(ServerLibrary("films", "Films", true), ServerLibrary("shorts", "Shorts", false)), libraries)

        val page = parseLibraryPage(
            """
            {"items":[
              {"id":"a","title":"Folder","kind":"folder"},
              {"id":"b","title":"Clip","subtitle":"Extra","image_url":"http://media.example:8999/cover.jpg","kind":"video","duration_seconds":125},
              {"id":"c","title":"Elsewhere","image_url":"https://other.example/cover.jpg","kind":"video"},
              {"id":"d","title":"Skip","kind":"audio"},
              {"title":"No id","kind":"video"}
            ],"next_cursor":"n2"}
            """.trimIndent(),
            "http://media.example:8999",
        )
        assertEquals("n2", page.nextCursor)
        assertEquals(3, page.items.size)
        assertEquals(ServerLibraryKind.FOLDER, page.items[0].kind)
        assertNull(page.items[0].imageUrl)
        assertEquals("Extra", page.items[1].subtitle)
        assertEquals("http://media.example:8999/cover.jpg", page.items[1].imageUrl)
        assertEquals(125.0, page.items[1].durationSeconds!!, 0.0)
        assertNull(page.items[2].imageUrl)
    }

    @Test
    fun `images stay on the connected server`() {
        val base = "http://media.example:8999"
        assertEquals("$base/covers/a.jpg", serverLibraryImageUrl(base, "/covers/a.jpg"))
        assertEquals("$base/covers/a.jpg", serverLibraryImageUrl(base, "$base/covers/a.jpg"))
        assertNull(serverLibraryImageUrl(base, "https://media.example:8999/covers/a.jpg"))
        assertNull(serverLibraryImageUrl(base, "http://media.example/covers/a.jpg"))
        assertNull(serverLibraryImageUrl(base, "http://other.example:8999/covers/a.jpg"))
        assertNull(serverLibraryImageUrl(base, "covers/a.jpg"))
        assertNull(serverLibraryImageUrl(base, ""))
    }

    @Test
    fun `relay length comes from the range response`() {
        assertEquals(2048L, relayLength(206, "bytes 0-0/2048", 1))
        assertEquals(2048L, relayLength(200, "bytes 0-0/2048", 2048))
        assertEquals(4096L, relayLength(200, null, 4096))
        assertNull(relayLength(206, "bytes 0-0/*", 1))
        assertNull(relayLength(200, null, 1))
        assertNull(relayLength(416, null, -1))
    }

    @Test
    fun `a failure message is the server's when it sent one`() {
        assertEquals("Not in this room", userMessage("  Not in this room  "))
        assertEquals(SERVER_LIBRARY_ERROR, userMessage("  "))
        assertEquals(SERVER_LIBRARY_ERROR, userMessage(null))
        assertTrue(userMessage("x".repeat(500)).length <= 300)
        val status = parseStatus("""{"status":"failed","message":"Not in this room"}""")
        assertEquals(ServerLibraryState.FAILED, status.state)
        assertEquals("Not in this room", status.message)
        assertEquals(ServerLibraryFile("clip.mkv", "abc123"), parseStatus("""{"status":"ready","file":{"name":"clip.mkv","relay_id":"abc123"}}""").file)
        assertEquals("t1", parseTicket("""{"ticket":"t1"}"""))
    }

    @Test
    fun `requests use the session and the poll follows the ticket`() = runBlocking {
        val server = MockWebServer()
        val seen = CopyOnWriteArrayList<RecordedRequest>()
        val polls = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                val path = request.path.orEmpty()
                return when {
                    path == "/yarmiplay/libraries" -> json("""[{"id":"films","name":"Films","searchable":true}]""")
                    path.startsWith("/yarmiplay/libraries/films/items/v1/request") && request.method == "POST" -> {
                        assertTrue(request.body.readUtf8().contains(""""mode":"solo""""))
                        MockResponse().setResponseCode(202).setBody("""{"ticket":"t1"}""")
                    }
                    path.startsWith("/yarmiplay/libraries/films/requests/t1") -> {
                        if (polls.getAndIncrement() == 0) json("""{"status":"pending"}""")
                        else json("""{"status":"ready","file":{"name":"clip.mkv","relay_id":"abc123"}}""")
                    }
                    path.startsWith("/yarmiplay/libraries/films/items") -> {
                        assertTrue(path, path.contains("parent=folder%201") || path.contains("q=clip"))
                        json("""{"items":[{"id":"v1","title":"Clip","kind":"video"}],"next_cursor":null}""")
                    }
                    path.startsWith("/yarmiplay/files/abc123") -> MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-0/1000").setBody("x")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val session = YarmiplaySession("secret-token", 1, server.url("/").toString().trimEnd('/'))
            val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
            val client = ServerLibraryClient({ session }, http)
            assertEquals(listOf(ServerLibrary("films", "Films", true)), client.libraries())
            val folder = client.items("films", "folder 1", null, null)
            assertEquals("v1", folder.items.single().id)
            val found = client.items("films", null, "clip", null)
            assertEquals("v1", found.items.single().id)

            var time = 0L
            val actions = ServerLibraryActions(client, intervalMs = 1_000, soloTimeoutMs = 10_000, now = { time }, wait = { time += it })
            val ready = actions.play("films", "v1")
            assertEquals(LibraryActionResult.Ready("clip.mkv", "abc123", 1000), ready)
            assertTrue(seen.all { it.getHeader("Authorization") == "Bearer secret-token" })
            assertTrue(seen.none { it.path?.startsWith("http") == true })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `add to playlist accepts a pending room request and reports a failure`() = runBlocking {
        val api = ScriptedApi()
        var time = 0L
        val actions = ServerLibraryActions(
            api,
            intervalMs = 1_000,
            roomTimeoutMs = 2_000,
            now = { time },
            wait = { time += it },
        )
        api.statuses += ServerLibraryStatus(ServerLibraryState.PENDING)
        api.statuses += ServerLibraryStatus(ServerLibraryState.PENDING)
        api.statuses += ServerLibraryStatus(ServerLibraryState.PENDING)
        assertEquals(LibraryActionResult.Added, actions.addToPlaylist("lib", "item"))
        assertEquals(ServerLibraryMode.ROOM, api.modes.single())

        api.modes.clear()
        api.statuses.clear()
        api.statuses += ServerLibraryStatus(ServerLibraryState.FAILED, message = "Not in this room")
        time = 0
        val failed = actions.addToPlaylist("lib", "item")
        assertEquals(LibraryActionResult.Failed("Not in this room"), failed)
    }

    @Test
    fun `play reports a timeout and stops when cancelled`() = runBlocking {
        val api = ScriptedApi()
        var time = 0L
        val actions = ServerLibraryActions(
            api,
            intervalMs = 1_000,
            soloTimeoutMs = 2_000,
            now = { time },
            wait = { time += it },
        )
        repeat(5) { api.statuses += ServerLibraryStatus(ServerLibraryState.PENDING) }
        assertEquals(LibraryActionResult.Failed(SERVER_LIBRARY_TIMEOUT), actions.play("lib", "item"))
        assertEquals(ServerLibraryMode.SOLO, api.modes.single())

        val parked = ScriptedApi()
        val gate = CompletableDeferred<Unit>()
        parked.hold = gate
        val slow = ServerLibraryActions(parked, intervalMs = 1_000, soloTimeoutMs = 60_000)
        val running = async { slow.play("lib", "item") }
        delay(50)
        assertTrue(parked.polls.get() >= 1)
        running.cancel()
        var cancelled = false
        try {
            running.await()
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertFalse(gate.isCompleted)
    }

    @Test
    fun `a redirect is not followed`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://other.example/yarmiplay/libraries"))
        server.start()
        try {
            val session = YarmiplaySession("t", 1, server.url("/").toString().trimEnd('/'))
            val client = ServerLibraryClient({ session }, OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build())
            val failed = runCatching { client.libraries() }.exceptionOrNull()
            assertTrue(failed is ServerLibraryException)
            assertEquals(SERVER_LIBRARY_ERROR, failed?.message)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    private fun json(body: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    private class ScriptedApi : ServerLibraryApi {
        val modes = mutableListOf<ServerLibraryMode>()
        val statuses = ArrayDeque<ServerLibraryStatus>()
        val polls = AtomicInteger()
        var hold: CompletableDeferred<Unit>? = null

        override suspend fun libraries(): List<ServerLibrary> = emptyList()
        override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?) = ServerLibraryPage(emptyList(), null)
        override suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode): String {
            modes += mode
            return "ticket"
        }
        override suspend fun status(libraryId: String, ticket: String): ServerLibraryStatus {
            polls.incrementAndGet()
            hold?.await()
            return if (statuses.isEmpty()) ServerLibraryStatus(ServerLibraryState.PENDING) else statuses.removeFirst()
        }
        override suspend fun relaySize(relayId: String) = 10L
    }
}
