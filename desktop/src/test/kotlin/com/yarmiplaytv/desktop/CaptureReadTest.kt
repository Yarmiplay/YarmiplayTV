package com.yarmiplaytv.desktop

import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.sound.sampled.TargetDataLine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A stopped or closed Java Sound line returns 0 from read() at once and swallows interrupts. The capture loop
 * used to spin a whole core on that until the app quit, once for every mute, auto-mute on play, or reconnect.
 */
class CaptureReadTest {
    /** A line whose read() hands out [data] and then returns 0, like Java Sound's line after stop() or close(). */
    private class FakeLine(private val data: ByteArray = ByteArray(0)) {
        val open = AtomicBoolean(true)
        val reads = AtomicLong()
        private var offset = 0

        val line: TargetDataLine = Proxy.newProxyInstance(
            TargetDataLine::class.java.classLoader,
            arrayOf(TargetDataLine::class.java),
        ) { _, method, args ->
            when (method.name) {
                "read" -> {
                    reads.incrementAndGet()
                    val buf = args[0] as ByteArray
                    val off = args[1] as Int
                    val len = args[2] as Int
                    val n = minOf(len, data.size - offset)
                    if (!open.get() || n <= 0) {
                        0
                    } else {
                        System.arraycopy(data, offset, buf, off, n)
                        offset += n
                        n
                    }
                }
                "isOpen" -> open.get()
                "isActive", "isRunning" -> open.get()
                "stop", "close" -> { open.set(false); null }
                "hashCode" -> System.identityHashCode(this)
                "equals" -> false
                "toString" -> "FakeLine"
                else -> null
            }
        } as TargetDataLine
    }

    @Test
    fun fillsTheBufferFromAnOpenLine() {
        val data = ByteArray(1920) { it.toByte() }
        val fake = FakeLine(data)
        val buf = ByteArray(1920)
        assertTrue(readCaptureFrame(fake.line, buf, stopped = { false }))
        assertArrayEquals(data, buf)
    }

    @Test
    fun endsWhenTheLineIsClosed() {
        val fake = FakeLine()
        fake.line.close()
        val result = AtomicBoolean(true)
        // On a daemon thread with a deadline: the old loop never returns here, and must fail the test, not hang it.
        val t = Thread { result.set(readCaptureFrame(fake.line, ByteArray(1920), stopped = { false })) }
        t.isDaemon = true
        t.start()
        t.join(750)
        assertFalse("the read kept going on a closed line", t.isAlive)
        assertFalse(result.get())
    }

    @Test
    fun endsOnStopWithoutSpinning() {
        // Open but silent (read() keeps returning 0) until the stop flag is set.
        val fake = FakeLine()
        val stop = AtomicBoolean(false)
        val result = AtomicBoolean(true)
        val t = Thread { result.set(readCaptureFrame(fake.line, ByteArray(1920), stopped = { stop.get() })) }
        t.isDaemon = true // a regression must fail the test, not keep the test JVM spinning
        t.start()
        Thread.sleep(200)
        stop.set(true)
        t.join(750)
        assertFalse("the read did not end after the stop request", t.isAlive)
        assertFalse(result.get())
        // A spinning loop makes millions of calls in 200 ms; waiting between empty reads keeps it to about 100.
        assertTrue("read() was called ${fake.reads.get()} times in 200 ms", fake.reads.get() < 1_000)
    }

    @Test
    fun captureThreadExitsWhenTheLineIsClosedUnderIt() {
        // The engine's loop: interrupt and close from another thread, then join for 750 ms, as stopCapture() does.
        val fake = FakeLine(ByteArray(1920 * 4))
        val stop = AtomicBoolean(false)
        val frames = AtomicLong()
        val t = Thread {
            val buf = ByteArray(1920)
            val stopped = { stop.get() || Thread.currentThread().isInterrupted }
            while (!stopped()) {
                if (!readCaptureFrame(fake.line, buf, stopped)) return@Thread
                frames.incrementAndGet()
            }
        }
        t.isDaemon = true
        t.start()
        Thread.sleep(100)
        stop.set(true)
        t.interrupt()
        fake.line.stop()
        fake.line.close()
        t.join(750)
        assertFalse("the capture thread outlived stopCapture()'s join", t.isAlive)
        assertTrue(frames.get() >= 4)
    }
}
