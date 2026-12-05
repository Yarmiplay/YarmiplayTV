package com.yarmiplaytv.network

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal data class FtpListEntry(val name: String, val directory: Boolean, val size: Long)

/**
 * A small FTP client. Data connections go back to the same host as the control connection: the address in a
 * PASV reply is ignored, so a server can't point the transfer at some other machine.
 */
internal class FtpClient(
    private val host: String,
    private val port: Int,
    username: String,
    password: String,
    private val timeoutMs: Int = 15_000,
) : Closeable {
    private val control = Socket()
    private val reader: BufferedReader
    private val writer: BufferedWriter
    private val lock = Any()

    init {
        control.connect(InetSocketAddress(host, port), timeoutMs)
        control.soTimeout = timeoutMs
        reader = control.getInputStream().bufferedReader(StandardCharsets.UTF_8)
        writer = control.getOutputStream().bufferedWriter(StandardCharsets.UTF_8)
        val greet = readReply()
        if (greet.code != 220) throw java.io.IOException("FTP server refused the connection")
        val user = command("USER ${sanitize(username.ifBlank { "anonymous" })}")
        if (user.code == 331) {
            val pass = command("PASS ${sanitize(password.ifBlank { "yarmiplaytv" })}")
            if (pass.code != 230) throw java.io.IOException("FTP login failed")
        } else if (user.code != 230) {
            throw java.io.IOException("FTP login failed")
        }
        command("TYPE I")
        // Names in LIST are otherwise whatever charset the server prefers, so a subtitle beside the video
        // does not match the name we browsed. A server that doesn't know the option just refuses it.
        runCatching { command("OPTS UTF8 ON") }
    }

    fun list(path: String): List<FtpListEntry> = synchronized(lock) {
        val listed = transferText(if (path.isEmpty()) "LIST" else "LIST ${sanitize(path)}")
        val parsed = listed.lineSequence().mapNotNull(::parseListLine).filter { it.name != "." && it.name != ".." }.toList()
        // A listing that came back but did not match LIST (some servers only speak MLSD) is read again as facts.
        if (parsed.isNotEmpty() || listed.isBlank()) return@synchronized parsed.take(MAX_LIST)
        val facts = runCatching { transferText(if (path.isEmpty()) "MLSD" else "MLSD ${sanitize(path)}") }.getOrNull()
            ?: return@synchronized emptyList()
        facts.lineSequence().mapNotNull(::parseListLine).filter { it.name != "." && it.name != ".." }.take(MAX_LIST).toList()
    }

    /**
     * Reads a whole small file, such as a subtitle. [listedSize] is the size from LIST, used when the server
     * has no SIZE command. The read still stops at [maxBytes] if that listing was wrong.
     */
    fun readFully(path: String, maxBytes: Long, listedSize: Long = -1L): ByteArray = synchronized(lock) {
        val known = runCatching { quotedSize(path) }.getOrNull()
        val expected = known ?: listedSize.takeIf { it >= 0 }
        if (expected != null && expected > maxBytes) throw java.io.IOException("Subtitle is too large")
        val data = openData()
        val reply = command("RETR ${sanitize(path)}")
        if (reply.code != 150 && reply.code != 125) {
            data.close()
            throw java.io.IOException("FTP can't read that file")
        }
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        var overflow = false
        data.getInputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (total + n > maxBytes) {
                    val room = (maxBytes - total).toInt()
                    if (room > 0) out.write(buf, 0, room)
                    overflow = true
                    break
                }
                out.write(buf, 0, n)
                total += n
            }
        }
        if (overflow) {
            runCatching { abandonTransfer() }
            throw java.io.IOException("Subtitle is too large")
        }
        finishTransfer()
        out.toByteArray()
    }

    fun size(path: String): Long = synchronized(lock) { quotedSize(path) }

    private fun quotedSize(path: String): Long {
        val reply = command("SIZE ${sanitize(path)}")
        if (reply.code != 213) throw java.io.IOException("FTP can't tell how big that file is")
        return reply.message.trim().substringBefore(' ').toLongOrNull()
            ?: throw java.io.IOException("FTP can't tell how big that file is")
    }

    /**
     * Reads [length] bytes at [offset]. Keeps one transfer open while the player reads straight through,
     * and starts a new one when it seeks.
     */
    fun reader(path: String, size: Long): RemoteReader {
        val client = this
        return object : RemoteReader, Closeable {
            private var stream: InputStream? = null
            private val socket = AtomicReference<Socket?>(null)
            private val transfer = AtomicBoolean(false)
            private val cancelled = AtomicBoolean(false)
            private var position = -1L

            /**
             * Ends a transfer another thread is blocked in. Closing the data socket returns at once, but a
             * blocked read does not always wake up until its own timeout, so the read loop also watches this flag.
             */
            override fun cancel() {
                cancelled.set(true)
                val data = socket.get() ?: return
                runCatching { data.shutdownInput() }
                runCatching { data.close() }
            }

            override fun close() {
                synchronized(lock) { endTransfer() }
            }

            override fun read(offset: Long, buffer: ByteArray, length: Int): Int = synchronized(lock) {
                if (cancelled.get() || offset >= size) return 0
                val current = stream
                if (current == null || offset != position) {
                    if (current != null) endTransfer()
                    stream = try {
                        openRetr(path, offset)
                    } catch (e: java.io.IOException) {
                        endTransfer()
                        if (cancelled.get()) return 0
                        throw e
                    }
                    position = offset
                }
                val input = stream ?: return 0
                var got = 0
                while (got < length) {
                    if (cancelled.get()) {
                        endTransfer()
                        return if (got > 0) got else 0
                    }
                    val n = try {
                        input.read(buffer, got, length - got)
                    } catch (_: java.net.SocketTimeoutException) {
                        // No bytes arrived. A cancel flag set while this read was blocked is handled on the next check.
                        continue
                    } catch (_: java.io.IOException) {
                        endTransfer()
                        return if (got > 0) got else 0
                    }
                    if (n < 0) {
                        stream = null
                        transfer.set(false)
                        socket.set(null)
                        runCatching { input.close() }
                        try {
                            finishTransfer()
                        } catch (_: java.io.IOException) {
                            // A server that answers 426 has already ended the transfer.
                        }
                        break
                    }
                    got += n
                }
                position += got
                got
            }

            private fun openRetr(path: String, offset: Long): InputStream {
                val data = client.openData()
                // Set the poll timeout before publishing the socket. Cancel can close it the moment it is visible,
                // and setSoTimeout on a socket that already closed throws.
                data.soTimeout = DATA_POLL_MS
                socket.set(data)
                if (offset > 0) {
                    val rest = client.command("REST $offset")
                    if (rest.code != 350) {
                        data.close()
                        socket.set(null)
                        throw java.io.IOException("FTP server can't resume")
                    }
                }
                val reply = client.command("RETR ${sanitize(path)}")
                if (reply.code != 150 && reply.code != 125) {
                    data.close()
                    socket.set(null)
                    throw java.io.IOException("FTP can't read that file")
                }
                transfer.set(true)
                return data.getInputStream()
            }

            /** Closes the data socket and reads the server's 426, once. A finished file already consumed its 226. */
            private fun endTransfer() {
                if (!transfer.compareAndSet(true, false)) {
                    runCatching { stream?.close() }
                    stream = null
                    socket.set(null)
                    return
                }
                runCatching { stream?.close() }
                stream = null
                socket.set(null)
                runCatching { abandonTransfer() }
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            runCatching { command("QUIT") }
            control.close()
        }
    }

    private fun openData(): Socket {
        val reply = command("PASV")
        if (reply.code != 227) throw java.io.IOException("FTP server has no passive transfer")
        val numbers = Regex("""\(([\d,]+)\)""").find(reply.message)?.groupValues?.get(1)?.split(',')
            ?: throw java.io.IOException("FTP server has no passive transfer")
        if (numbers.size != 6) throw java.io.IOException("FTP server has no passive transfer")
        val dataPort = numbers[4].toInt() * 256 + numbers[5].toInt()
        if (dataPort !in 1..65535) throw java.io.IOException("FTP server has no passive transfer")
        return Socket().apply {
            connect(InetSocketAddress(host, dataPort), timeoutMs)
            soTimeout = timeoutMs
        }
    }

    private fun finishTransfer() {
        val done = readReply()
        if (done.code != 226 && done.code != 250) throw java.io.IOException("FTP transfer didn't finish")
    }

    /** The server answers 426, sometimes followed by 226, when the data connection closes before the file ends. */
    private fun abandonTransfer() {
        val done = readReply()
        if (done.code == 426) {
            val next = readReply()
            if (next.code != 226 && next.code != 250) throw java.io.IOException("FTP transfer didn't finish")
        }
    }

    private fun command(line: String): Reply {
        writer.write(line)
        writer.write("\r\n")
        writer.flush()
        return readReply()
    }

    private fun readReply(): Reply {
        val first = reader.readLine() ?: throw java.io.IOException("FTP server closed the connection")
        if (first.length < 4) throw java.io.IOException("FTP server sent a reply that can't be read")
        val code = first.take(3).toIntOrNull() ?: throw java.io.IOException("FTP server sent a reply that can't be read")
        if (first[3] != '-') return Reply(code, first.substring(4))
        val lines = StringBuilder(first.substring(4))
        while (true) {
            val line = reader.readLine() ?: throw java.io.IOException("FTP server closed the connection")
            if (line.startsWith("$code ")) return Reply(code, lines.toString())
            lines.append('\n').append(line.removePrefix("$code-"))
        }
    }

    private data class Reply(val code: Int, val message: String)

    companion object {
        private const val MAX_LIST = 5_000

        /** How long a streaming read waits before it looks again for [cancel]. */
        private const val DATA_POLL_MS = 500

        /** A command argument with no line break, so it can't smuggle a second command. */
        fun sanitize(value: String): String {
            if (value.any { it == '\r' || it == '\n' || it == '\u0000' }) throw java.io.IOException("That name can't be used")
            return value
        }

        fun parseListLine(line: String): FtpListEntry? {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("total ")) return null
            parseUnix(trimmed)?.let { return it }
            parseWindows(trimmed)?.let { return it }
            return parseMlsd(trimmed)
        }

        private fun parseUnix(line: String): FtpListEntry? {
            // Nine permission letters, then an optional SELinux '.' or ACL '+'. Symlinks are listed too:
            // the name is the link, not the target, so it can match the file that was opened.
            val match = Regex("""^([dl\-l])[A-Za-z\-]{9}[+.]?\s+\d+\s+\S+\s+\S+\s+(\d+)\s+\S+\s+\S+\s+\S+\s+(.+)$""").matchEntire(line)
                ?: return null
            val raw = match.groupValues[3].trim()
            val name = raw.substringBefore(" -> ").trim().trimEnd('*', '@', '|', '/')
            if (name.isEmpty()) return null
            val directory = match.groupValues[1] == "d"
            return FtpListEntry(name, directory, match.groupValues[2].toLongOrNull() ?: 0L)
        }

        private fun parseWindows(line: String): FtpListEntry? {
            // `03:04PM` and `03:04 PM`, and a two- or four-digit year. The name may contain spaces.
            val match = Regex(
                """^\d{2}-\d{2}-\d{2,4}\s+\d{1,2}:\d{2}\s*(?:AM|PM)?\s+(<DIR>|\d+)\s+(.+)$""",
                RegexOption.IGNORE_CASE,
            ).matchEntire(line) ?: return null
            val marker = match.groupValues[1]
            val directory = marker.equals("<DIR>", ignoreCase = true)
            return FtpListEntry(match.groupValues[2].trim(), directory, if (directory) 0L else marker.toLongOrNull() ?: 0L)
        }

        /** `type=file;size=12; filename with spaces.ass` — the name is everything after the first space. */
        private fun parseMlsd(line: String): FtpListEntry? {
            val space = line.indexOf(' ')
            val facts: String
            val name: String
            if (space > 0 && '=' in line.substring(0, space)) {
                facts = line.substring(0, space)
                name = line.substring(space + 1).trim()
            } else {
                return null
            }
            if (name.isEmpty() || name == "." || name == "..") return null
            var type = ""
            var size = 0L
            for (fact in facts.split(';')) {
                val key = fact.substringBefore('=').trim().lowercase()
                val value = fact.substringAfter('=', "")
                if (key == "type") type = value.lowercase()
                if (key == "size") size = value.toLongOrNull() ?: size
            }
            if (type == "cdir" || type == "pdir") return null
            val directory = type == "dir"
            return FtpListEntry(name, directory, if (directory) 0L else size)
        }
    }

    private fun transferText(commandLine: String): String {
        val data = openData()
        val reply = command(commandLine)
        if (reply.code != 150 && reply.code != 125) {
            data.close()
            throw java.io.IOException("FTP can't list that folder")
        }
        val text = data.use { it.getInputStream().bufferedReader(StandardCharsets.UTF_8).readText() }
        finishTransfer()
        return text
    }
}
