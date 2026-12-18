package com.yarmiplaytv.player.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MpvBackgroundLoadTest {
    @Test
    fun tryRunSkipsWhenBusy() {
        MpvBackgroundLoad.setPlayerActive(false)
        var nested: Int? = -1
        val outer = MpvBackgroundLoad.tryRun {
            nested = MpvBackgroundLoad.tryRun { 1 }
            2
        }
        assertEquals(2, outer)
        assertNull(nested)
    }

    @Test
    fun runExclusiveSerializes() {
        val order = mutableListOf<Int>()
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        val first = Thread {
            MpvBackgroundLoad.runExclusive {
                order += 1
                holding.countDown()
                assertTrue(release.await(5, TimeUnit.SECONDS))
                order += 2
            }
        }
        val second = Thread {
            assertTrue(holding.await(5, TimeUnit.SECONDS))
            MpvBackgroundLoad.runExclusive {
                order += 3
            }
        }
        first.start()
        assertTrue(holding.await(5, TimeUnit.SECONDS))
        second.start()
        release.countDown()
        first.join(5_000)
        second.join(5_000)
        assertEquals(listOf(1, 2, 3), order)
    }

    @Test
    fun playerActiveFlag() {
        MpvBackgroundLoad.setPlayerActive(true)
        assertTrue(MpvBackgroundLoad.isPlayerActive())
        MpvBackgroundLoad.setPlayerActive(false)
        assertFalse(MpvBackgroundLoad.isPlayerActive())
    }
}
