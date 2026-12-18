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
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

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

    @Test
    fun `a direct player change discards a command that was queued earlier`() {
        val player = RevisingPlayer()
        val exec = HoldingExecutor()
        val control = LatestPlayerControl(player, exec)
        control.setPaused(true)
        assertTrue("the queued pause is visible before it runs", control.isPaused)
        player.setPaused(false)
        exec.hold.countDown()
        eventually { !player.isPaused && !control.isPaused && player.pauses == listOf(false) }
        control.close()
        exec.shutdownNow()
    }

    @Test
    fun `a command queued after the player changed still applies`() {
        val player = RevisingPlayer()
        val exec = HoldingExecutor()
        val control = LatestPlayerControl(player, exec)
        control.setPaused(true)
        player.setPaused(false)
        control.setPaused(true)
        exec.hold.countDown()
        eventually { player.isPaused && player.pauses == listOf(false, true) }
        control.close()
        exec.shutdownNow()
    }

    @Test
    fun `applying a command does not make the next one look stale`() {
        val player = RevisingPlayer()
        val control = LatestPlayerControl(player)
        control.setPaused(false)
        control.seek(4.0)
        eventually { !player.isPaused && player.position == 4.0 }
        control.setSpeed(1.5)
        eventually { player.playbackSpeed == 1.5 && player.position == 4.0 }
        control.close()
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

    /** Holds queued player commands until [hold] is released, so a test can change the player first. */
    private class HoldingExecutor : AbstractExecutorService() {
        private val delegate: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-player").apply { isDaemon = true }
        }
        val hold = CountDownLatch(1)

        override fun execute(command: Runnable) {
            delegate.execute {
                hold.await()
                command.run()
            }
        }

        override fun shutdown() = delegate.shutdown()
        override fun shutdownNow(): MutableList<Runnable> = delegate.shutdownNow()
        override fun isShutdown(): Boolean = delegate.isShutdown
        override fun isTerminated(): Boolean = delegate.isTerminated
        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean =
            delegate.awaitTermination(timeout, unit)
    }

    private class RevisingPlayer : PlayerAdapter {
        private val revision = AtomicLong()
        override val controlRevision: Long get() = revision.get()
        override var isFileLoaded: Boolean = true
        override var duration: Double = 100.0
        @Volatile override var position: Double = 0.0
        @Volatile private var paused = true
        override val isPaused: Boolean get() = paused
        @Volatile var playbackSpeed: Double = 1.0
        val pauses: MutableList<Boolean> = Collections.synchronizedList(mutableListOf())

        override fun setPaused(paused: Boolean) {
            revision.incrementAndGet()
            this.paused = paused
            pauses += paused
        }

        override fun seek(position: Double) {
            revision.incrementAndGet()
            this.position = position
        }

        override fun setSpeed(speed: Double) {
            revision.incrementAndGet()
            playbackSpeed = speed
        }
    }
}
