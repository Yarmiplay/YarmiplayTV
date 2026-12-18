package com.yarmiplaytv.syncplay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.selects.select

/** How many voice frames may wait behind a JSON line. Older frames are dropped. */
internal const val VOICE_MUX_QUEUE = 8

internal fun newVoiceQueue(): Channel<ByteArray> =
    Channel(VOICE_MUX_QUEUE, onBufferOverflow = BufferOverflow.DROP_OLDEST)

/**
 * One writer for the Syncplay connection. Pending JSON lines (State replies, pings, chat) are written
 * before any voice frame. Voice is a small queue: a burst cannot fill the TCP window ahead of a heartbeat.
 * A failed write closes [transport] so the reader wakes up and the session reconnects.
 */
@OptIn(DelicateCoroutinesApi::class)
internal suspend fun writePrioritized(
    transport: Transport,
    json: Channel<String>,
    voice: Channel<ByteArray>,
    onLine: (String) -> Unit = {},
) {
    try {
        while (true) {
            val line = json.tryReceive().getOrNull()
            if (line != null) {
                writeJson(transport, json, line, onLine)
                continue
            }
            if (json.isClosedForReceive) {
                flushVoice(transport, voice)
                return
            }
            val packet = voice.tryReceive().getOrNull()
            if (packet != null) {
                val pending = json.tryReceive().getOrNull()
                if (pending != null) writeJson(transport, json, pending, onLine)
                transport.writeVoicePacket(packet)
                continue
            }
            select {
                json.onReceive { incoming -> writeJson(transport, json, incoming, onLine) }
                voice.onReceive { incoming ->
                    val pending = json.tryReceive().getOrNull()
                    if (pending != null) writeJson(transport, json, pending, onLine)
                    transport.writeVoicePacket(incoming)
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: ClosedReceiveChannelException) {
        // The session closed the queues. That is the writer stopping, not a failed send.
    } catch (e: Throwable) {
        runCatching { transport.close() }
        throw e
    }
}

private suspend fun writeJson(transport: Transport, json: Channel<String>, first: String, onLine: (String) -> Unit) {
    var line: String? = first
    while (line != null) {
        onLine(line)
        transport.writeLine(line)
        line = json.tryReceive().getOrNull()
    }
}

private suspend fun flushVoice(transport: Transport, voice: Channel<ByteArray>) {
    while (true) {
        val packet = voice.tryReceive().getOrNull() ?: return
        transport.writeVoicePacket(packet)
    }
}
