package com.yarmiplaytv.relay

import com.yarmiplaytv.syncplay.GrowingMedia
import com.yarmiplaytv.syncplay.YarmiplaySession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Plays a live file from a real server through the client's own relay (index, transfer, proxy), with ffmpeg reading
 * the proxy's playlist at real time the way the player does. Manual: start NoireServerTV's `serve_a_live_station`
 * test, then set LIVE_E2E="port token id" and FFMPEG=path and run this one.
 */
class LiveRelayPlaybackTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `a live file plays at real time through the relay`() {
        val spec = System.getenv("LIVE_E2E")?.trim()?.split(' ')
        assumeTrue(spec != null && spec.size == 3)
        val (port, token, id) = spec!!
        val ffmpeg = System.getenv("FFMPEG")!!
        val secs = System.getenv("LIVE_SECS")?.toLongOrNull() ?: 180
        val size = 10L shl 30
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val proxy = RelayProxy(scope)
        try {
            val session = YarmiplaySession(token, 1, "http://127.0.0.1:$port")
            val source = { RelaySource(session, id) }
            val http = relayHttpClient()
            val index = GrowingIndex(GrowingMedia(growing = true, live = true, contentType = "video/mp2t", length = 0), http, source)
            val cache = RelayCache(tmp.newFolder("relay")).open("live", size, partialBlocks = true)
            val transfer = RelayTransfer("live", "Live: test", size, cache, http, scope, index, source)
            transfer.demand(0)
            transfer.start()
            val url = proxy.url(transfer)
            val progress = File(tmp.root, "progress.txt")
            val log = File(tmp.root, "ffmpeg.txt")
            val p = ProcessBuilder(ffmpeg, "-hide_banner", "-loglevel", "warning", "-re", "-i", url, "-f", "null", "-", "-progress", progress.path)
                .redirectErrorStream(true).redirectOutput(log).start()
            val start = System.currentTimeMillis()
            var lastOut = -1.0
            var stuckSince = start
            while (System.currentTimeMillis() - start < secs * 1000 && p.isAlive) {
                Thread.sleep(5_000)
                val out = progress.takeIf { it.exists() }?.readLines()?.lastOrNull { it.startsWith("out_time_us=") }
                    ?.substringAfter('=')?.toDoubleOrNull()?.div(1e6) ?: 0.0
                val wall = (System.currentTimeMillis() - start) / 1000.0
                if (out > lastOut + 0.5) { lastOut = out; stuckSince = System.currentTimeMillis() }
                val snap = index.state.value
                println("E2E wall=%5.0fs played=%6.1fs stuck=%3ds indexed=%6.1fs segs=%d length=%d cached=%d err=%s".format(
                    wall, out, (System.currentTimeMillis() - stuckSince) / 1000, snap.indexedSeconds, snap.segments.size,
                    snap.length, cache.cachedBytes, transfer.lastError))
            }
            println("E2E alive=${p.isAlive}")
            p.destroy()
            println("E2E ffmpeg log:\n" + log.readText().lines().take(30).joinToString("\n"))
            transfer.stop()
        } finally {
            proxy.close()
            scope.cancel()
        }
    }
}
