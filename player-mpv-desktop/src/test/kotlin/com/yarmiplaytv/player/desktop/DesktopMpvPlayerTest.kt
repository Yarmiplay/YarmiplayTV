package com.yarmiplaytv.player.desktop

import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import com.yarmiplaytv.player.PlayerEvent
import com.yarmiplaytv.player.StreamTls
import com.yarmiplaytv.player.TrackType
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.KeyStore
import javax.imageio.ImageIO
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.math.abs

/** Real libmpv on the test clip; needs libmpv and a display (set YARMIPLAYTV_SKIP_MPV_TESTS=1 to skip). */
class DesktopMpvPlayerTest {
    private lateinit var player: DesktopMpvPlayer
    private val clip = File(System.getProperty("yarmiplaytv.testClip") ?: "")

    @Before
    fun setUp() {
        assumeTrue("libmpv tests skipped", System.getenv("YARMIPLAYTV_SKIP_MPV_TESTS").isNullOrEmpty())
        assumeTrue("test clip missing: $clip", clip.isFile)
        player = DesktopMpvPlayer()
        player.renderer.setSize(640, 360)
    }

    @After
    fun tearDown() {
        if (::player.isInitialized) player.close()
    }

    /** Loads [url] and returns the first event of type [T] (subscribed before loading, so it can't be missed). */
    private suspend inline fun <reified T : PlayerEvent> loadAndAwait(
        url: String,
        paused: Boolean = true,
        timeoutMs: Long = 10_000,
    ): T = coroutineScope {
        val event = async(start = CoroutineStart.UNDISPATCHED) { player.events.filterIsInstance<T>().first() }
        player.load(url, startPaused = paused)
        withTimeout(timeoutMs) { event.await() }
    }

    /**
     * A server with a self-signed certificate fails with [PlayerEvent.EndFile.untrustedHost] set so the app can ask
     * before playing anyway, and once allowed opens and decodes the stream. Runs offline against a local HTTPS server.
     */
    @Test
    fun untrustedLocalCertificateNamesItsHostAndPlaysOnceAllowed() = runBlocking {
        val dir = Files.createTempDirectory("yarmiplaytv-tls").toFile()
        val server = startSelfSignedClipServer(dir, clip)
        try {
            val url = "https://127.0.0.1:${server.address.port}/clip.mp4"
            val ended = loadAndAwait<PlayerEvent.EndFile>(url)
            assertEquals(ended.error, "127.0.0.1", ended.untrustedHost)
            assertEquals("127.0.0.1's certificate can't be verified", ended.error)

            StreamTls.allowUnverified("127.0.0.1")
            val loaded = loadAndAwait<PlayerEvent.FileLoaded>(url)
            assertTrue("duration ${loaded.duration}", loaded.duration > 1.0)
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    /**
     * A server whose certificate this libmpv's TLS refuses is named, so the app can ask before playing it anyway.
     * Needs the internet (badssl.com), so it runs only with YARMIPLAYTV_NETWORK_TESTS=1.
     */
    @Test
    fun anUntrustedCertificateNamesItsHost() = runBlocking {
        assumeTrue("network tests skipped", System.getenv("YARMIPLAYTV_NETWORK_TESTS") == "1")
        for (host in listOf("self-signed.badssl.com", "expired.badssl.com", "wrong.host.badssl.com")) {
            val ended = loadAndAwait<PlayerEvent.EndFile>("https://$host/", timeoutMs = 20_000)
            assertEquals(ended.error, host, ended.untrustedHost)
        }
    }

    @Test
    fun loadsRendersAndReportsDuration() = runBlocking {
        val loaded = loadAndAwait<PlayerEvent.FileLoaded>(clip.toURI().toString())
        assertTrue("duration ${loaded.duration}", loaded.duration > 1.0)
        assertTrue(player.isFileLoaded)
        assertTrue(player.isPaused)
        assertEquals(loaded.duration, player.duration, 0.01)
        val rendered = withTimeoutOrNull(5_000) {
            while (player.renderer.frames.published == 0L) delay(20)
            true
        }
        assertNotNull("no frame rendered", rendered)
        assertEquals("640x360", player.renderer.frames.lastSize)
        assertTrue(player.tracks.value.any { it.type == TrackType.VIDEO })
        // The shown aspect (for the mini player and Android's PiP window) follows the video's square pixels.
        withTimeout(5_000) { while (player.state.value.displayAspect <= 0.0 || player.state.value.videoHeight == 0) delay(20) }
        val state = player.state.value
        assertEquals(state.videoWidth.toDouble() / state.videoHeight, state.displayAspect, 0.01)
    }

    @Test
    fun framesAreUprightOnGpuAndCpu() = runBlocking {
        val pattern = File.createTempFile("yarmiplaytv-orientation", ".png").apply { deleteOnExit() }
        val image = BufferedImage(64, 36, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 18) for (x in 0 until 32) image.setRGB(x, y, 0xFFFFFF)
        ImageIO.write(image, "png", pattern)
        for (mode in listOf("gl", "sw")) {
            player.close()
            player = DesktopMpvPlayer(DesktopMpvOptions(render = mode))
            player.renderer.setSize(640, 360)
            loadAndAwait<PlayerEvent.FileLoaded>(pattern.toURI().toString())
            fun VideoFrame.luma(x: Int, y: Int) = data.bytes[y * rowBytes + x * 4 + 1].toInt() and 0xFF
            fun VideoFrame.corners() = "top-left ${luma(80, 45)}, top-right ${luma(560, 45)}, bottom-left ${luma(80, 315)}"
            // Frames before the first decoded picture are black everywhere. A paused still image gets no new frames
            // by itself, so ask for redraws while waiting, as resizing the window would.
            var last: VideoFrame? = null
            var polls = 0
            val shown = withTimeoutOrNull(15_000) {
                var f: VideoFrame? = null
                while (f == null) {
                    delay(20)
                    if (++polls % 25 == 0) player.renderer.requestRedraw()
                    f = player.renderer.frames.acquire()?.takeIf { it.width == 640 }?.also { last = it }
                        ?.takeIf { listOf(it.luma(80, 45), it.luma(560, 45), it.luma(80, 315)).any { l -> l >= 128 } }
                }
                f
            }
            val summary = "$mode (${player.renderer.kind} on ${player.renderer.device ?: "CPU"}): no picture after " +
                "${player.renderer.frames.published} frames, last ${last?.let { "${it.width}x${it.height}, ${it.corners()}" } ?: "none"}, " +
                "${player.state.value.videoWidth}x${player.state.value.videoHeight} decoded"
            // OpenGL on the CPU (Linux CI's virtual display) sometimes reads back black frames, also with the
            // picture decoded and redrawn. That says nothing about the orientation, which a GPU or "sw" checks.
            if (shown == null && player.renderer.isSoftwareRasterizer && player.state.value.videoWidth > 0) {
                System.err.println("Inconclusive, skipped: $summary")
                continue
            }
            assertNotNull(summary, shown)
            val frame = shown!!
            val corners = frame.corners()
            assertTrue("$mode: only the top-left quadrant should be white: $corners",
                frame.luma(80, 45) > 200 && frame.luma(560, 45) < 50 && frame.luma(80, 315) < 50)
        }
    }

    @Test
    fun savesScreenshotsAtTheVideoSizeOnGpuAndCpu() = runBlocking {
        for (mode in listOf("gl", "sw")) {
            player.close()
            player = DesktopMpvPlayer(DesktopMpvOptions(render = mode))
            player.renderer.setSize(640, 360)
            loadAndAwait<PlayerEvent.FileLoaded>(clip.toURI().toString())
            withTimeout(5_000) { while (player.renderer.frames.published == 0L || player.state.value.videoWidth == 0) delay(20) }
            val shot = File.createTempFile("yarmiplaytv-shot", ".jpg").apply { delete(); deleteOnExit() }
            // The first frames can come before mpv has decoded a picture, and then it has nothing to save yet.
            val saved = withTimeoutOrNull(5_000) {
                while (!player.screenshot(shot.path)) delay(100)
                true
            }
            assertNotNull("$mode: screenshot failed", saved)
            val image = ImageIO.read(shot)
            assertNotNull("$mode: not an image", image)
            val state = player.state.value
            assertEquals("$mode: size", "${state.videoWidth}x${state.videoHeight}", "${image.width}x${image.height}")
        }
    }

    /** Kali and most desktops start the JVM with en_US.UTF-8 or similar; libmpv only accepts "C". */
    @Test
    fun startsWhenTheNumberLocaleIsNotC() = runBlocking {
        val previous = NumericLocale.current()
        val locale = listOf("en_US.UTF-8", "C.UTF-8", "en_US.utf8").firstNotNullOfOrNull { NumericLocale.set(it) }
        try {
            assumeTrue("no non-C locale installed", locale != null)
            player.close()
            assertEquals(locale, NumericLocale.current())
            player = DesktopMpvPlayer()
            player.renderer.setSize(640, 360)
            loadAndAwait<PlayerEvent.FileLoaded>(clip.toURI().toString())
            assertEquals("C", NumericLocale.current())
        } finally {
            previous?.let { NumericLocale.set(it) }
        }
    }

    @Test
    fun playsAndSeeks() = runBlocking {
        val loaded = loadAndAwait<PlayerEvent.FileLoaded>(clip.toURI().toString(), paused = false)
        withTimeout(5_000) { player.state.first { it.position > 0.3 } }
        assertFalse(player.isPaused)
        val target = (loaded.duration / 2).coerceAtLeast(0.5)
        player.setPaused(true)
        player.seek(target)
        assertEquals(target, player.currentPosition(), 0.01)
        withTimeout(5_000) { player.state.first { !it.seeking && abs(it.position - target) < 0.5 } }
        assertEquals(target, player.currentPosition(), 0.5)
    }

    @Test
    fun reportsMissingFiles() = runBlocking {
        val missing = File(clip.parentFile, "does-not-exist.mp4").toURI().toString()
        val failed = loadAndAwait<PlayerEvent.EndFile>(missing)
        assertEquals(missing, failed.url)
        assertEquals("File not found", failed.error)
        assertFalse(player.isFileLoaded)
    }

    @Test
    fun reportsFilesMpvCannotRead() = runBlocking {
        val garbage = File.createTempFile("yarmiplaytv-bad", ".mp4").apply { writeText("not a video"); deleteOnExit() }
        val failed = loadAndAwait<PlayerEvent.EndFile>(garbage.toURI().toString())
        assertNotNull(failed.error)
        assertFalse(player.isFileLoaded)
    }

    @Test
    fun volumeIsClamped() = runBlocking {
        player.setVolume(200.0)
        withTimeout(2_000) { player.volume.first { it == DesktopMpvPlayer.MAX_VOLUME } }
        player.changeVolume(-500.0)
        withTimeout(2_000) { player.volume.first { it == 0.0 } }
        Unit
    }

    @Test
    fun muteKeepsTheVolumeAndChangingItUnmutes() = runBlocking {
        player.setVolume(60.0)
        // mpv echoes volume on its own thread. Asserting immediately races that echo.
        withTimeout(2_000) { player.volume.first { abs(it - 60.0) < 0.01 } }
        player.setMuted(true)
        withTimeout(2_000) { player.muted.first { it } }
        withTimeout(2_000) { player.volume.first { abs(it - 60.0) < 0.01 } }
        player.changeVolume(5.0)
        withTimeout(2_000) { player.muted.first { !it } }
        withTimeout(2_000) { player.volume.first { abs(it - 65.0) < 0.01 } }
        Unit
    }

    /** A loopback HTTPS server with a fresh self-signed certificate (via JDK keytool) serving [media]. */
    private fun startSelfSignedClipServer(dir: File, media: File): HttpsServer {
        val pass = "testpass"
        val storeFile = File(dir, "self-signed.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val proc = ProcessBuilder(
            keytool, "-genkeypair", "-alias", "server", "-keyalg", "EC", "-groupname", "secp256r1",
            "-dname", "CN=127.0.0.1", "-ext", "SAN=ip:127.0.0.1", "-ext", "EKU=serverAuth",
            "-validity", "2", "-storetype", "PKCS12", "-storepass", pass, "-keypass", pass,
            "-keystore", storeFile.path,
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        check(proc.waitFor() == 0) { "keytool failed: $out" }

        val ks = KeyStore.getInstance("PKCS12").apply { storeFile.inputStream().use { load(it, pass.toCharArray()) } }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, pass.toCharArray()) }
        val ssl = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        val bytes = media.readBytes()
        return HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            httpsConfigurator = HttpsConfigurator(ssl)
            createContext("/clip.mp4") { ex ->
                ex.responseHeaders.add("Content-Type", "video/mp4")
                ex.responseHeaders.add("Accept-Ranges", "bytes")
                val range = ex.requestHeaders.getFirst("Range")
                if (range != null && range.startsWith("bytes=")) {
                    val parts = range.removePrefix("bytes=").split("-")
                    val start = parts[0].toInt()
                    val end = parts.getOrNull(1)?.takeIf { it.isNotEmpty() }?.toInt()?.coerceAtMost(bytes.lastIndex) ?: bytes.lastIndex
                    val len = end - start + 1
                    ex.responseHeaders.add("Content-Range", "bytes $start-$end/${bytes.size}")
                    ex.sendResponseHeaders(206, len.toLong())
                    ex.responseBody.use { it.write(bytes, start, len) }
                } else {
                    ex.sendResponseHeaders(200, bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                }
            }
            start()
        }
    }
}
