package com.yarmiplaytv.voice

import com.yarmiplaytv.syncplay.VoiceMediaParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class Yv1WsTransportTest {
    private val client = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(2, TimeUnit.SECONDS)
        .build()

    @Test
    fun remoteCloseNotifiesOnceAndLocalCloseDoesNot() = runBlocking {
        val server = MockWebServer()
        val remote = CompletableDeferred<WebSocket>()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                remote.complete(webSocket)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
            }
        }))
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
            }
        }))
        server.start()
        var transport: Yv1WsTransport? = null
        var local: Yv1WsTransport? = null
        try {
            val drops = AtomicInteger()
            transport = newTransport(server, drops, this)
            assertTrue(transport.start())
            transport.armClosedCallback()
            remote.await().close(1001, "gone")
            withTimeout(5_000) { while (drops.get() == 0) delay(20) }
            assertEquals(1, drops.get())
            delay(100)
            assertEquals(1, drops.get())

            val quiet = AtomicInteger()
            local = newTransport(server, quiet, this)
            assertTrue(local.start())
            local.armClosedCallback()
            local.close()
            delay(200)
            assertEquals(0, quiet.get())
        } finally {
            transport?.close()
            local?.close()
            server.shutdown()
        }
    }

    @Test
    fun failedOpenDoesNotNotify() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(404))
        server.start()
        try {
            val drops = AtomicInteger()
            val transport = newTransport(server, drops, this)
            assertFalse(transport.start())
            transport.armClosedCallback()
            assertEquals(0, drops.get())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun sessionRunningFollowsTheLiveSocket() = runBlocking {
        val server = MockWebServer()
        val remote = CompletableDeferred<WebSocket>()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                remote.complete(webSocket)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
            }
        }))
        server.start()
        try {
            val lost = AtomicInteger()
            val session = VoiceMediaSession(this)
            session.onTransportLost = { lost.incrementAndGet() }
            val key = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 7 })
            val connected = session.connect(
                VoiceMediaParams(
                    host = server.hostName,
                    token = "0123456789abcdef",
                    key = key,
                    provider = "yv1",
                    syncplayPort = server.port,
                    syncplayMediaOnly = true,
                ),
            )
            assertTrue(connected)
            assertTrue(session.running)
            remote.await().close(1001, "gone")
            withTimeout(5_000) { while (lost.get() == 0) delay(20) }
            assertFalse(session.running)
            session.disconnect()
            assertEquals(1, lost.get())
            assertFalse(session.running)
        } finally {
            server.shutdown()
        }
    }

    private fun newTransport(server: MockWebServer, drops: AtomicInteger, scope: CoroutineScope) = Yv1WsTransport(
        host = server.hostName,
        syncplayPort = server.port,
        secure = false,
        wsPath = "/yarmiplay/voice",
        tokenHex = "0123456789abcdef",
        token = 1L,
        key = ByteArray(32) { 3 },
        scope = scope,
        onAudio = { _, _, _, _ -> },
        client = client,
        onClosed = { drops.incrementAndGet() },
    )
}
