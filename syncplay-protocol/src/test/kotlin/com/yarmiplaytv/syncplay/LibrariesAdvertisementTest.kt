package com.yarmiplaytv.syncplay

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class LibrariesAdvertisementTest {
    private fun block(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test
    fun `absent and non numeric values advertise nothing`() {
        assertEquals(0, advertisedLibraries(null))
        assertEquals(0, advertisedLibraries(block("""{"server":"YarmiplayServerTV"}""")))
        assertEquals(0, advertisedLibraries(block("""{"libraries":true}""")))
        assertEquals(0, advertisedLibraries(block("""{"libraries":"1"}""")))
        assertEquals(0, advertisedLibraries(block("""{"capabilities":{"libraries":false}}""")))
    }

    @Test
    fun `the hello field wins and capabilities are the fallback`() {
        assertEquals(1, advertisedLibraries(block("""{"libraries":1}""")))
        assertEquals(2, advertisedLibraries(block("""{"libraries":2,"capabilities":{"libraries":0}}""")))
        assertEquals(1, advertisedLibraries(block("""{"capabilities":{"fileRelay":true,"libraries":1}}""")))
        assertEquals(0, advertisedLibraries(block("""{"libraries":0,"capabilities":{"libraries":1}}""")))
    }
}
