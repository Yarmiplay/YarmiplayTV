package com.yarmiplaytv.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class FtpStreamTest {
    @Test
    fun listsAndReadsWithoutFollowingAPasvAddress() {
        val server = MiniFtp(mapOf("movie.mkv" to "0123456789".toByteArray(), "movie.srt" to "hi".toByteArray()))
        server.use {
            val client = FtpClient(it.host, it.port, "guest", "secret")
            client.use { ftp ->
                val names = ftp.list("").map { entry -> entry.name }
                assertTrue(names.contains("movie.mkv"))
                assertEquals("0123456789", String(ftp.readFully("movie.mkv", 1000)))
                val reader = ftp.reader("movie.mkv", 10)
                val buffer = ByteArray(4)
                assertEquals(4, reader.read(6, buffer, 4))
                assertEquals("6789", String(buffer))
            }
        }
    }

    @Test
    fun parseListLines() {
        val unix = FtpClient.parseListLine("-rw-r--r-- 1 owner group 12 Nov 19 16:31 movie.mkv")
        assertEquals(FtpListEntry("movie.mkv", false, 12), unix)
        val dir = FtpClient.parseListLine("drwxr-xr-x 2 owner group 4096 Nov 19 16:31 Season 1")
        assertEquals(FtpListEntry("Season 1", true, 4096), dir)
        val windows = FtpClient.parseListLine("01-02-23  03:04PM             1234 clip.mp4")
        assertEquals(FtpListEntry("clip.mp4", false, 1234), windows)
        val selinux = FtpClient.parseListLine("-rw-r--r--. 1 owner group 20 Dec  2 18:00 movie.en.hi.srt")
        assertEquals(FtpListEntry("movie.en.hi.srt", false, 20), selinux)
        val link = FtpClient.parseListLine("lrwxrwxrwx 1 owner group 11 Dec  2 18:00 movie.ssa -> /other/movie.ssa")
        assertEquals(FtpListEntry("movie.ssa", false, 11), link)
        val spaced = FtpClient.parseListLine("01-02-23  03:04 PM             20 [Local] Amrum.ass")
        assertEquals(FtpListEntry("[Local] Amrum.ass", false, 20), spaced)
        val mlsd = FtpClient.parseListLine("type=file;size=42;modify=20261205134200; [Local] Amrum 2025.srt")
        assertEquals(FtpListEntry("[Local] Amrum 2025.srt", false, 42), mlsd)
        assertEquals(null, FtpClient.parseListLine("type=cdir; [Local]"))
    }

    @Test
    fun loopbackServesOnlyThePublishedToken() {
        val stream = LoopbackStream()
        assertTrue(stream.port > 0)
        val url = stream.publish("clip.mkv", 5, RemoteReader { offset, buffer, length ->
            val data = "abcde".toByteArray()
            if (offset >= data.size) return@RemoteReader 0
            val n = minOf(length, data.size - offset.toInt())
            data.copyInto(buffer, 0, offset.toInt(), offset.toInt() + n)
            n
        })
        val body = http(url, "bytes=1-3")
        assertTrue(body.startsWith("HTTP/1.1 206"))
        assertTrue(body.contains("bcd"))
        val missing = http(url.replace("/t/", "/t/nope"), null)
        assertTrue(missing.startsWith("HTTP/1.1 404"))
    }

    @Test
    fun emptyFileIs200WithNoBodyAndAnyRangeIs416() {
        val stream = LoopbackStream()
        val url = stream.publish("empty.bin", 0, RemoteReader { _, _, _ -> 0 })
        val whole = http(url, null)
        assertTrue(whole, whole.startsWith("HTTP/1.1 200"))
        assertTrue(whole, whole.contains("Content-Length: 0"))
        assertFalse(whole, whole.contains("Content-Length: 1"))
        val ranged = http(url, "bytes=0-0")
        assertTrue(ranged, ranged.startsWith("HTTP/1.1 416"))
        val suffix = http(url, "bytes=-1")
        assertTrue(suffix, suffix.startsWith("HTTP/1.1 416"))
    }

    @Test
    fun overflowRangeEndIsUnsatisfiable() {
        val stream = LoopbackStream()
        val url = stream.publish("clip.bin", 4, RemoteReader { offset, buffer, length ->
            val data = "abcd".toByteArray()
            if (offset >= data.size) return@RemoteReader 0
            val n = minOf(length, data.size - offset.toInt())
            data.copyInto(buffer, 0, offset.toInt(), offset.toInt() + n)
            n
        })
        val overflow = http(url, "bytes=0-9999999999999999999")
        assertTrue(overflow, overflow.startsWith("HTTP/1.1 416"))
        val ok = http(url, "bytes=1-2")
        assertTrue(ok, ok.startsWith("HTTP/1.1 206"))
        assertTrue(ok, ok.contains("bc"))
    }

    @Test
    fun releaseDoesNotRunWhileAReadHoldsTheReader() {
        val stream = LoopbackStream()
        val entered = CountDownLatch(1)
        val finishRead = CountDownLatch(1)
        val released = AtomicBoolean(false)
        val url = stream.publish("clip.bin", 4, RemoteReader { _, buffer, length ->
            entered.countDown()
            assertTrue(finishRead.await(5, TimeUnit.SECONDS))
            val n = minOf(length, 4)
            "abcd".toByteArray().copyInto(buffer, 0, 0, n)
            n
        }) { released.set(true) }
        val reader = Thread { http(url, null) }
        reader.start()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val releaser = Thread { stream.release() }
        releaser.start()
        Thread.sleep(200)
        assertFalse(released.get())
        finishRead.countDown()
        releaser.join(5_000)
        reader.join(5_000)
        assertFalse(releaser.isAlive)
        assertFalse(reader.isAlive)
        assertTrue(released.get())
    }

    @Test(timeout = 15_000)
    fun closingATransferLetsTheNextFileOpen() {
        val server = MiniFtp(
            mapOf("a.mkv" to ByteArray(64) { 1 }, "b.mkv" to ByteArray(32) { 2 }),
            sessions = 2,
            holdRetr = true,
        )
        server.use {
            val first = FtpClient(it.host, it.port, "guest", "secret")
            val remote = first.reader("a.mkv", 64)
            val started = CountDownLatch(1)
            val finished = CountDownLatch(1)
            Thread {
                started.countDown()
                remote.read(0, ByteArray(16), 16)
                finished.countDown()
            }.apply { isDaemon = true; start() }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertTrue(it.retrStarted.await(5, TimeUnit.SECONDS))
            remote.cancel()
            assertTrue("the stuck transfer did not end", finished.await(5, TimeUnit.SECONDS))
            (remote as Closeable).close()
            first.close()
            val second = FtpClient(it.host, it.port, "guest", "secret")
            second.use { ftp ->
                assertEquals(32, ftp.readFully("b.mkv", 1000).size)
            }
        }
    }

    @Test
    fun aSubtitleIsReadWhenTheServerHasNoSizeCommand() {
        val text = "1\n00:00:01,000 --> 00:00:02,000\nHi\n".toByteArray()
        val server = MiniFtp(mapOf("movie.srt" to text), rejectSize = true)
        server.use {
            val client = FtpClient(it.host, it.port, "guest", "secret")
            client.use { ftp ->
                assertEquals(String(text), String(ftp.readFully("movie.srt", 1000, listedSize = text.size.toLong())))
            }
        }
    }

    @Test
    fun anFtpVideoPicksUpTheSubtitleBesideItWithoutSize() {
        val text = "1\n00:00:01,000 --> 00:00:02,000\nHi\n".toByteArray()
        val server = MiniFtp(
            mapOf("movie.mkv" to "0123456789".toByteArray(), "movie.srt" to text),
            rejectSize = true,
        )
        server.use {
            val backend = JvmNetworkBackend(File("."))
            val place = NetworkLocation(
                id = "share",
                protocol = NetworkLocations.FTP,
                host = it.host,
                port = it.port,
                username = "guest",
                password = "secret",
                name = "Films",
            )
            val opened = runBlocking { backend.open(place, "movie.mkv") }
            opened.use { remote ->
                assertEquals(1, remote.sidecars.size)
                assertEquals("movie.srt", remote.sidecars[0].name)
                assertEquals(String(text), String(remote.sidecars[0].bytes))
            }
        }
    }

    @Test
    fun anFtpVideoPicksUpLanguageAndFlagSidecars() {
        val text = "1\n00:00:01,000 --> 00:00:02,000\nHi\n".toByteArray()
        val server = MiniFtp(
            mapOf(
                "movie.mkv" to "0123456789".toByteArray(),
                "movie.en.hi.srt" to text,
                "movie.eng.forced.ssa" to text,
                "movie.2020.srt" to text,
            ),
            rejectSize = true,
        )
        server.use {
            val backend = JvmNetworkBackend(File("."))
            val place = NetworkLocation(
                id = "share",
                protocol = NetworkLocations.FTP,
                host = it.host,
                port = it.port,
                username = "guest",
                password = "secret",
                name = "Films",
            )
            val opened = runBlocking { backend.open(place, "movie.mkv") }
            opened.use { remote ->
                assertEquals(setOf("movie.en.hi.srt", "movie.eng.forced.ssa"), remote.sidecars.map { it.name }.toSet())
            }
        }
    }

    @Test
    fun anFtpVideoWithSpacesServesSrtAndAssOnLocalhost() {
        val video = "[Local] Amrum 2025 1080p BluRay x264 Dual-TURKO.mkv"
        val srtName = "[Local] Amrum 2025 1080p BluRay x264 Dual-TURKO.srt"
        val assName = "[Local] Amrum 2025 1080p BluRay x264 Dual-TURKO.ass"
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nHi\n".toByteArray()
        val ass = "[Script Info]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Hello\n".toByteArray()
        val server = MiniFtp(mapOf(video to "0123456789".toByteArray(), srtName to srt, assName to ass), rejectSize = true)
        server.use {
            val backend = JvmNetworkBackend(File("."))
            val place = NetworkLocation(
                id = "share",
                protocol = NetworkLocations.FTP,
                host = it.host,
                port = it.port,
                username = "guest",
                password = "secret",
                name = "Films",
            )
            val opened = runBlocking { backend.open(place, video) }
            val url = backend.publish(video, opened.size, opened.reader, opened.sidecars) { opened.close() }
            assertTrue(url.startsWith("http://127.0.0.1:"))
            assertEquals(setOf(srtName, assName), opened.sidecars.map { named -> named.name }.toSet())
            val srtUrl = backend.publishedSidecarUrl(srtName)
            val assUrl = backend.publishedSidecarUrl(assName)
            assertTrue(srtUrl!!.startsWith("http://127.0.0.1:") && srtUrl.contains("/s/"))
            assertTrue(assUrl!!.contains("/s/"))
            assertFalse(srtUrl.contains("secret"))
            assertFalse(srtUrl.contains("ftp://"))
            assertTrue(http(srtUrl, null).contains("Hi"))
            assertTrue(http(assUrl, null).contains("Hello"))
            backend.releasePublished()
        }
    }

    @Test
    fun pyftpdlibListsBracketedSubtitlesBesideTheVideo() {
        val python = listOf("python3", "python").firstOrNull { cmd ->
            runCatching {
                ProcessBuilder(cmd, "-c", "import pyftpdlib").redirectErrorStream(true).start().waitFor() == 0
            }.getOrDefault(false)
        }
        org.junit.Assume.assumeTrue("pyftpdlib is not installed", python != null)
        val root = java.nio.file.Files.createTempDirectory("yarmiplay-ftp").toFile()
        val video = "[Local] Amrum 2025 1080p BluRay x264 Dual-TURKO.mkv"
        val srtName = "[Local] Amrum 2025 1080p BluRay x264 Dual-TURKO.en.srt"
        val assName = "[Local] Amrum 2025 1080p BluRay x264 Dual-TURKO.ass"
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nFrom ftp\n".toByteArray()
        File(root, video).writeBytes(byteArrayOf(0, 1, 2, 3))
        File(root, srtName).writeBytes(srt)
        File(root, assName).writeBytes("[Script Info]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Ass line\n".toByteArray())
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val script = File(root, "serve.py")
        script.writeText(
            """
            import sys
            from pyftpdlib.authorizers import DummyAuthorizer
            from pyftpdlib.handlers import FTPHandler
            from pyftpdlib.servers import FTPServer
            auth = DummyAuthorizer()
            auth.add_user("guest", "secret", sys.argv[1], perm="elr")
            handler = FTPHandler
            handler.authorizer = auth
            FTPServer(("127.0.0.1", int(sys.argv[2])), handler).serve_forever()
            """.trimIndent(),
        )
        val process = ProcessBuilder(python, script.absolutePath, root.absolutePath, port.toString())
            .redirectErrorStream(true)
            .start()
        try {
            val up = java.util.concurrent.atomic.AtomicBoolean(false)
            repeat(50) {
                if (up.get()) return@repeat
                runCatching {
                    Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 200) }
                    up.set(true)
                }
                if (!up.get()) Thread.sleep(100)
            }
            assertTrue("pyftpdlib did not accept a connection", up.get())
            val backend = JvmNetworkBackend(File("."))
            val place = NetworkLocation(
                id = "pyftp",
                protocol = NetworkLocations.FTP,
                host = "127.0.0.1",
                port = port,
                username = "guest",
                password = "secret",
                name = "Films",
            )
            val opened = runBlocking { backend.open(place, video) }
            opened.use { remote ->
                assertEquals(setOf(srtName, assName), remote.sidecars.map { it.name }.toSet())
                assertTrue(String(remote.sidecars.first { it.name == srtName }.bytes).contains("From ftp"))
            }
        } finally {
            process.destroyForcibly()
            root.deleteRecursively()
        }
    }

    @Test
    fun releaseCancelsTheReaderBeforeClosingIt() {
        val stream = LoopbackStream()
        val cancelled = AtomicBoolean(false)
        stream.publish("a.bin", 1, object : RemoteReader {
            override fun read(offset: Long, buffer: ByteArray, length: Int) = 0
            override fun cancel() { cancelled.set(true) }
        }) {
            assertTrue(cancelled.get())
        }
        stream.release()
        assertTrue(cancelled.get())
    }

    private fun http(url: String, range: String?): String {
        val parsed = java.net.URI(url)
        Socket().use { socket ->
            socket.connect(InetSocketAddress(parsed.host, parsed.port), 2000)
            val out = socket.getOutputStream().bufferedWriter()
            val rangeLine = if (range == null) "" else "Range: $range\r\n"
            out.write("GET ${parsed.path} HTTP/1.1\r\nHost: 127.0.0.1\r\n${rangeLine}Connection: close\r\n\r\n")
            out.flush()
            return socket.getInputStream().readBytes().toString(StandardCharsets.ISO_8859_1)
        }
    }
}

/**
 * One-connection FTP server. PASV advertises 203.0.113.9, which is not this machine; a client that followed
 * that address would miss the transfer.
 */
private class MiniFtp(
    private val files: Map<String, ByteArray>,
    private val sessions: Int = 1,
    private val rejectSize: Boolean = false,
    private val holdRetr: Boolean = false,
) : AutoCloseable {
    private val control = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    val port: Int = control.localPort
    val host: String = "127.0.0.1"
    val retrStarted = CountDownLatch(1)
    private var heldRetr = false
    private val thread = Thread {
        repeat(sessions) {
            if (control.isClosed) return@Thread
            val socket = try {
                control.accept()
            } catch (_: Exception) {
                return@Thread
            }
            socket.use { serve(it) }
        }
    }.apply { isDaemon = true; start() }

    private fun serve(socket: Socket) {
        val reader = socket.getInputStream().bufferedReader()
        val writer = socket.getOutputStream().bufferedWriter()
        reply(writer, "220 ready")
        var data: ServerSocket? = null
        var restart = 0
        while (true) {
            val line = reader.readLine() ?: break
            val command = line.substringBefore(' ').uppercase()
            val argument = line.substringAfter(' ', "")
            when (command) {
                "USER" -> reply(writer, "331 password")
                "PASS" -> reply(writer, "230 logged in")
                "TYPE" -> reply(writer, "200 type")
                "PASV" -> {
                    data?.close()
                    data = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
                    val p = data.localPort
                    reply(writer, "227 Entering Passive Mode (203,0,113,9,${p / 256},${p % 256})")
                }
                "LIST" -> {
                    val server = data ?: continue
                    reply(writer, "150 listing")
                    val accepted = server.accept()
                    accepted.use {
                        val listing = files.keys.joinToString("") { name -> "-rw-r--r-- 1 o g ${files.getValue(name).size} Nov 19 16:31 $name\r\n" }
                        it.getOutputStream().write(listing.toByteArray())
                    }
                    reply(writer, "226 done")
                }
                "SIZE" -> {
                    if (rejectSize) {
                        reply(writer, "502 no")
                    } else {
                        val bytes = files[argument]
                        if (bytes == null) reply(writer, "550 missing") else reply(writer, "213 ${bytes.size}")
                    }
                }
                "REST" -> {
                    restart = argument.toIntOrNull() ?: 0
                    reply(writer, "350 restart")
                }
                "RETR" -> {
                    val server = data ?: continue
                    val bytes = files[argument]
                    if (bytes == null) {
                        reply(writer, "550 missing")
                    } else if (holdRetr && !heldRetr) {
                        heldRetr = true
                        reply(writer, "150 file")
                        val accepted = server.accept()
                        retrStarted.countDown()
                        try {
                            accepted.getInputStream().read()
                        } catch (_: Exception) {
                        }
                        accepted.close()
                        reply(writer, "426 closed")
                        reply(writer, "226 done")
                    } else {
                        reply(writer, "150 file")
                        val from = restart.coerceIn(0, bytes.size)
                        restart = 0
                        val accepted = server.accept()
                        accepted.use { it.getOutputStream().write(bytes, from, bytes.size - from) }
                        reply(writer, "226 done")
                    }
                }
                "QUIT" -> {
                    reply(writer, "221 bye")
                    break
                }
                else -> reply(writer, "502 no")
            }
        }
        data?.close()
    }

    private fun reply(writer: BufferedWriter, line: String) {
        writer.write(line)
        writer.write("\r\n")
        writer.flush()
    }

    override fun close() {
        control.close()
        thread.join(2000)
    }
}
