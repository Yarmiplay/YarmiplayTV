package com.yarmiplaytv.syncplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LatestPlayerControlTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `commands return while the player is blocked and only the latest seek is applied`() {
        val player = BlockingPlayer()
        val control = LatestPlayerControl(player)
        val started = System.nanoTime()
        control.setPaused(false)
        assertTrue("pause was queued", player.entered.await(2, TimeUnit.SECONDS))
        assertTrue("setPaused returned before the player did", System.nanoTime() - started < 500_000_000L)
        assertFalse("the commanded pause is visible immediately", control.isPaused)
        control.seek(1.0)
        control.seek(2.0)
        control.seek(3.0)
        assertEquals(3.0, control.position, 0.5)
        player.release.countDown()
        eventually { player.seeks == listOf(3.0) && !player.isPaused }
        control.close()
    }

    @Test
    fun `a blocked player does not delay the Syncplay State reply`() {
        val player = BlockingPlayer()
        val transport = ScriptedTransport()
        val client = SyncplayClient(
            SyncplayConfig("127.0.0.1", 9, "ana", "room", useTls = false, autoReconnect = false),
            player,
            parentScope = scope,
            transportFactory = { _, _, _ -> transport },
            localAddresses = { emptySet() },
        )
        client.start()
        transport.receive(
            """{"Hello":{"username":"ana","room":{"name":"room"},"version":"1.2.255","realversion":"1.7.6","features":{"readiness":true}}}""",
        )
        eventually { client.state.value.status == ConnectionStatus.CONNECTED }
        transport.receive(
            """{"State":{"playstate":{"position":12.0,"paused":false,"doSeek":true},"ping":{"clientLatencyCalculation":1.0}}}""",
        )
        assertTrue(player.entered.await(3, TimeUnit.SECONDS))
        eventually { transport.sent.any { "\"State\"" in it } }
        assertEquals("the player call is still blocked", 1, player.release.count)
        player.release.countDown()
        client.close()
    }

    private fun eventually(timeoutMs: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out")
            Thread.sleep(15)
        }
    }

    private class BlockingPlayer : PlayerAdapter {
        override var isFileLoaded: Boolean = true
        override var duration: Double = 100.0
        override var position: Double = 0.0
        private var paused: Boolean = true
        override val isPaused: Boolean get() = paused
        override var userSeeked: Boolean = false
        val seeks: MutableList<Double> = Collections.synchronizedList(mutableListOf())
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        private val pauses = AtomicInteger(0)

        override fun setPaused(paused: Boolean) {
            if (pauses.getAndIncrement() == 0) {
                entered.countDown()
                if (!release.await(5, TimeUnit.SECONDS)) error("player was not released")
            }
            this.paused = paused
        }

        override fun seek(position: Double) {
            seeks += position
            this.position = position
        }

        override fun setSpeed(speed: Double) = Unit
    }
}
