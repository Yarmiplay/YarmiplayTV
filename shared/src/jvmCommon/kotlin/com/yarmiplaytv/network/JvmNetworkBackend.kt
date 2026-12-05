package com.yarmiplaytv.network

import com.yarmiplaytv.Logger
import com.yarmiplaytv.media.subtitleSiblings
import java.io.File

internal class JvmNetworkBackend(@Suppress("UNUSED_PARAMETER") cacheDir: File) : NetworkBackend {
    private val stream = LoopbackStream()

    override suspend fun list(location: NetworkLocation, directory: String): List<NetworkEntry> =
        when (location.protocol) {
            NetworkLocations.FTP -> ftp(location).use { client ->
                client.list(directory).map { NetworkEntry(it.name, it.directory, it.size) }
            }
            NetworkLocations.SMB -> smb(location).use { files ->
                files.list(directory).map { NetworkEntry(it.name, it.directory, it.size) }
            }
            else -> throw IllegalArgumentException("Unknown network type")
        }

    override suspend fun open(location: NetworkLocation, path: String): OpenedRemote {
        val directory = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        return when (location.protocol) {
            NetworkLocations.FTP -> {
                val client = ftp(location)
                val entries = runCatching { client.list(directory) }.getOrElse {
                    client.close()
                    throw it
                }
                val file = entries.firstOrNull { !it.directory && it.name == name }
                    ?: entries.firstOrNull { !it.directory && it.name.equals(name, ignoreCase = true) }
                    ?: run { client.close(); throw java.io.IOException("That file isn't there") }
                val files = entries.filter { !it.directory }.map { it.name to it.size }
                // Download sidecars before the video transfer exists. One data connection at a time.
                val sidecars = sidecarBytes(files, name) { sidecar, listed ->
                    client.readFully(join(directory, sidecar), MAX_SUBTITLE, listed)
                }
                val reader = client.reader(join(directory, file.name), file.size)
                OpenedRemote(file.size, reader, sidecars) {
                    (reader as? java.io.Closeable)?.close()
                    client.close()
                }
            }
            NetworkLocations.SMB -> {
                val files = smb(location)
                val entries = runCatching { files.list(directory) }.getOrElse {
                    files.close()
                    throw it
                }
                val file = entries.firstOrNull { !it.directory && it.name == name }
                    ?: entries.firstOrNull { !it.directory && it.name.equals(name, ignoreCase = true) }
                    ?: run { files.close(); throw java.io.IOException("That file isn't there") }
                val listed = entries.filter { !it.directory }.map { it.name to it.size }
                val sidecars = sidecarBytes(listed, name) { sidecar, _ ->
                    files.readFully(join(directory, sidecar), MAX_SUBTITLE)
                }
                val reader = files.reader(path)
                OpenedRemote(file.size, reader, sidecars) {
                    reader.cancel()
                    files.close()
                }
            }
            else -> throw IllegalArgumentException("Unknown network type")
        }
    }

    override fun publish(
        fileName: String,
        size: Long,
        reader: RemoteReader,
        sidecars: List<NamedBytes>,
        release: () -> Unit,
    ): String = stream.publish(fileName, size, reader, sidecars, release)

    override fun publishedSidecarUrl(name: String): String? = stream.sidecarUrl(name)

    override fun releasePublished() = stream.release()

    private fun ftp(location: NetworkLocation) = FtpClient(
        location.host,
        location.port,
        location.username,
        location.password,
    )

    private fun smb(location: NetworkLocation) = SmbFiles(
        location.host,
        location.port,
        location.username,
        location.password,
        location.share,
    )

    private fun join(directory: String, name: String): String =
        if (directory.isEmpty()) name else "$directory/$name"

    private fun sidecarBytes(
        files: List<Pair<String, Long>>,
        videoName: String,
        read: (String, Long) -> ByteArray,
    ): List<NamedBytes> {
        val names = files.map { it.first }
        val indexes = subtitleSiblings(videoName, names)
        val bitmaps = indexes.mapNotNull { name ->
            if (!name.endsWith(".idx", ignoreCase = true)) return@mapNotNull null
            val sub = name.dropLast(3) + "sub"
            names.firstOrNull { it.equals(sub, ignoreCase = true) }
        }
        val matching = indexes + bitmaps
        return matching.mapNotNull { name ->
            val listed = files.firstOrNull { it.first == name }?.second ?: -1L
            runCatching { NamedBytes(name, read(name, listed)) }
                .onFailure { Logger.w(TAG, "Couldn't read subtitle $name", it) }
                .getOrNull()
        }
    }

    private companion object {
        const val TAG = "NetworkBackend"
        const val MAX_SUBTITLE = 8L * 1024 * 1024
    }
}
