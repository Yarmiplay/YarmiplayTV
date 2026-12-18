package com.yarmiplaytv.syncplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections

class SyncplayWriteLoopTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `json lines are written before voice and a full voice queue keeps only the newest frames`() = runBlocking {
        val json = Channel<String>(Channel.UNLIMITED)
        val voice = newVoiceQueue()
        val order = Collections.synchronizedList(mutableListOf<String>())
        val transport = RecordingTransport(order)
        json.trySend("""{"State":0}""")
        json.trySend("""{"State":1}""")
        repeat(30) { i -> voice.trySend(ByteArray(VOICE_MUX_MIN_PACKET) { i.toByte() }) }
        val job = scope.launch { writePrioritized(transport, json, voice) }
        eventually { order.count { it.startsWith("json") } == 2 && order.count { it.startsWith("voice") } == VOICE_MUX_QUEUE }
        job.cancel()
        val voices = order.filter { it.startsWith("voice") }
        assertEquals(VOICE_MUX_QUEUE, voices.size)
        assertTrue(order.indexOfFirst { it.startsWith("voice") } > order.indexOfLast { it.startsWith("json") })
        assertEquals("voice:22", voices.first())
        assertEquals("voice:29", voices.last())
    }

    @Test
    fun `a failed write closes the transport`() = runBlocking {
        val json = Channel<String>(Channel.UNLIMITED)
        val voice = newVoiceQueue()
        val transport = RecordingTransport(mutableListOf(), failLines = true)
        val job = scope.launch {
            runCatching { writePrioritized(transport, json, voice) }
        }
        json.trySend("""{"State":1}""")
        job.join()
        assertTrue(transport.closed)
    }

    @Test
    fun `a failed voice write closes the transport`() = runBlocking {
        val json = Channel<String>(Channel.UNLIMITED)
        val voice = newVoiceQueue()
        val transport = RecordingTransport(mutableListOf(), failVoice = true)
        json.close()
        voice.trySend(ByteArray(VOICE_MUX_MIN_PACKET))
        val job = scope.launch {
            runCatching { writePrioritized(transport, json, voice) }
        }
        job.join()
        assertTrue(transport.closed)
    }

    private fun eventually(timeoutMs: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out")
            Thread.sleep(15)
        }
    }

    private class RecordingTransport(
        private val order: MutableList<String>,
        private val failLines: Boolean = false,
        private val failVoice: Boolean = false,
    ) : Transport {
        @Volatile var closed = false
        override val isTls = false
        override suspend fun connect() = Unit
        override suspend fun readLine(): String? = null
        override suspend fun writeLine(line: String) {
            if (failLines) throw IOException("broken pipe")
            order += "json:$line"
        }
        override suspend fun writeVoicePacket(packet: ByteArray) {
            if (failVoice) throw IOException("broken pipe")
            order += "voice:${packet[0].toInt() and 0xff}"
        }
        override suspend fun startTls() = Unit
        override fun close() {
            closed = true
        }
    }
}
