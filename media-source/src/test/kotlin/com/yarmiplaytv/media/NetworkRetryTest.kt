package com.yarmiplaytv.media

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.net.ssl.SSLException

class NetworkRetryTest {
    @Test
    fun androidTlsOnPort8096IsNotTreatedAsTheNetworkBeingDown() {
        val error = MediaSourceException(
            "Cannot reach 192.168.1.5:8096 (Unable to parse TLS packet header)",
            cause = SSLException("Unable to parse TLS packet header"),
        )
        assertFalse(isNetworkNotReady(error))
        assertFalse(isConnectTimeout(error))
    }

    @Test
    fun aRefusedConnectionIsNotRetried() = runBlocking {
        var calls = 0
        val thrown = runCatching {
            retryWhileNetworkDown(listOf(0, 0, 0)) {
                calls++
                throw MediaSourceException("Cannot reach 192.168.1.5:8096 (Connection refused)")
            }
        }
        assertEquals(1, calls)
        assertTrue(thrown.isFailure)
    }

    @Test
    fun anUnreachableNetworkIsRetriedUntilItAnswers() = runBlocking {
        var calls = 0
        val value = retryWhileNetworkDown(listOf(0, 0, 0)) {
            calls++
            if (calls < 3) throw MediaSourceException("Cannot reach 192.168.1.5:8096 (Network is unreachable)")
            "libraries"
        }
        assertEquals("libraries", value)
        assertEquals(3, calls)
    }

    @Test
    fun aConnectTimeoutIsTriedOnceMore() = runBlocking {
        var calls = 0
        val thrown = runCatching {
            retryWhileNetworkDown(listOf(0, 0, 0)) {
                calls++
                throw MediaSourceException("Cannot reach 192.168.1.5:8096 (failed to connect after 8000ms)")
            }
        }
        assertEquals(2, calls)
        assertTrue(thrown.isFailure)
    }
}
