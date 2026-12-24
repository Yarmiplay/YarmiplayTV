package com.yarmiplaytv.desktop

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MicrosoftStoreTest {
    @Test
    fun `offers an update only when the Store says it has one`() = runBlocking {
        for (answer in listOf(true, false, null)) assertEquals(answer, MicrosoftStore { answer }.check())
    }

    @Test
    fun `outside a Store package there's never an update`() {
        assertNotEquals(true, storeHasUpdate(timeoutMillis = 10_000))
    }
}
