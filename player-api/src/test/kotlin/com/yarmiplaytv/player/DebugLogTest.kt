package com.yarmiplaytv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugLogTest {
    @Test
    fun `keeps only the newest lines, oldest first`() {
        val log = DebugLog(capacity = 3)
        (1..5).forEach { log.add("line $it") }
        assertEquals(listOf("line 3", "line 4", "line 5"), log.all())
        assertEquals(listOf("line 4", "line 5"), log.tail(2))
        log.clear()
        assertEquals(emptyList<String>(), log.all())
    }

    @Test
    fun `tokens never reach the report`() {
        val log = DebugLog()
        log.add("[cplayer] Playing: https://jf.example/Videos/1/stream?api_key=abc123&Static=true\n")
        log.add("   ")
        assertEquals(listOf("[cplayer] Playing: https://jf.example/Videos/1/stream?api_key=REDACTED&Static=true"), log.all())
    }

    @Test
    fun `the report lists the header, the facts and the log`() {
        val text = DebugLog.report(listOf("YarmiplayTV 3.3.8"), listOf("AO" to "audiotrack"), "logcat", listOf("a", "b"))
        assertTrue(text.startsWith("YarmiplayTV 3.3.8\n"))
        assertTrue("AO: audiotrack\n" in text)
        assertTrue(text.endsWith("== Log (logcat, 2 lines) ==\na\nb\n"))
    }
}
