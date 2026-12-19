package com.yarmiplaytv.sync

import java.io.BufferedReader
import java.io.PrintWriter
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlin.concurrent.thread

/**
 * A Syncplay room with one client: the playlist [files] with the first selected; selections are echoed back.
 * [sendState] also speaks the play state, paused at 0 unless a test starts it playing, and follows a
 * pause or play the client sends.
 */
internal class ScriptedRoom(
    files: List<String>,
    private val sendState: Boolean = false,
    startPaused: Boolean = true,
) : AutoCloseable {
    private val socket = ServerSocket(0)
    val port: Int get() = socket.localPort
    val selections: MutableList<Int> = Collections.synchronizedList(ArrayList())
    @Volatile var paused: Boolean = startPaused
        private set
    @Volatile private var playlist: List<String> = files
    @Volatile private var out: PrintWriter? = null

    init {
        thread(isDaemon = true) {
            runCatching {
                val client: Socket = socket.accept()
                val reader: BufferedReader = client.getInputStream().bufferedReader()
                val writer = PrintWriter(client.getOutputStream().writer(), true)
                out = writer
                while (true) {
                    val line = reader.readLine() ?: break
                    when {
                        line.contains("\"Hello\"") -> {
                            send(
                                """{"Hello":{"username":"ana","room":{"name":"movie night"},"version":"1.2.255","realversion":"1.7.0",""" +
                                    """"features":{"sharedPlaylists":true,"chat":true,"readiness":true},"motd":""}}""",
                            )
                            val list = playlist.joinToString(",") { "\"$it\"" }
                            send("""{"Set":{"playlistChange":{"user":"bob","files":[$list]}}}""")
                            select(0, by = "bob")
                            if (sendState) {
                                sendPlayState(setBy = "bob")
                                thread(isDaemon = true) {
                                    while (!socket.isClosed) {
                                        Thread.sleep(250)
                                        sendPlayState(setBy = if (paused) "bob" else "ana")
                                    }
                                }
                            }
                        }
                        line.contains("\"playlistChange\"") -> {
                            val files = Regex("\"files\":\\[(.*?)]").find(line)?.groupValues?.get(1).orEmpty()
                            playlist = Regex("\"(.*?)\"").findAll(files).map { it.groupValues[1] }.toList()
                            val list = playlist.joinToString(",") { "\"$it\"" }
                            send("""{"Set":{"playlistChange":{"user":"ana","files":[$list]}}}""")
                        }
                        line.contains("\"playlistIndex\"") -> {
                            val index = Regex("\"index\":\\s*(\\d+)").find(line)!!.groupValues[1].toInt()
                            selections += index
                            select(index, by = "ana")
                        }
                        sendState && line.contains("\"State\"") -> {
                            val reported = Regex("\"paused\":\\s*(true|false)").find(line)?.groupValues?.get(1)
                            val clientIgnore = Regex("\"client\":\\s*(\\d+)").find(line)?.groupValues?.get(1)
                            val next = reported?.let { it == "true" }
                            val changed = next != null && next != paused
                            if (next != null) paused = next
                            // Ack a play or pause the client sent. A real server echoes ignoringOnTheFly
                            // so the client applies the following State.
                            if (changed || clientIgnore != null) {
                                sendPlayState(setBy = "ana", clientIgnore = clientIgnore)
                            }
                        }
                    }
                }
            }
        }
    }

    fun select(index: Int, by: String) = send("""{"Set":{"playlistIndex":{"user":"$by","index":$index}}}""")

    fun sendPlayState(setBy: String, position: Double = 0.0, clientIgnore: String? = null) {
        val ignore = clientIgnore?.let { ""","ignoringOnTheFly":{"client":$it}""" } ?: ""
        send("""{"State":{"playstate":{"position":$position,"paused":$paused,"doSeek":false,"setBy":"$setBy"},"ping":{}$ignore}}""")
    }

    @Synchronized
    private fun send(json: String) {
        out?.apply { print(json + "\r\n"); flush() }
    }

    override fun close() = socket.close()
}
