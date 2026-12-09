package com.yarmiplaytv.ui.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class ClassicSplitsTest {
    @Test
    fun `sizes are kept per layout and read back`() {
        val splits = ClassicSplits(columnWidth = 0.35f, columnPeople = 0.6f, syncplayChat = 0.3f, syncplayPeople = 0.25f)
        assertEquals("column:0.350,0.600;syncplay:0.300,0.250", splits.encode())
        assertEquals(splits, ClassicSplits.parse(splits.encode()))
    }

    @Test
    fun `nothing saved, a bad value or one out of range keeps the panels usable`() {
        assertEquals(ClassicSplits.DEFAULT, ClassicSplits.parse(""))
        assertEquals(ClassicSplits.DEFAULT, ClassicSplits.parse("garbage;column:x,NaN"))
        val clamped = ClassicSplits.parse("column:0.01,2;syncplay:0.5")
        assertEquals(ClassicSplits.MIN, clamped.columnWidth)
        assertEquals(ClassicSplits.MAX, clamped.columnPeople)
        assertEquals(0.5f, clamped.syncplayChat)
        assertEquals(ClassicSplits.DEFAULT.syncplayPeople, clamped.syncplayPeople)
    }

    @Test
    fun `each pane keeps its least size, and a small window splits in proportion`() {
        assertEquals(0.44f..0.68f, shareRange(1000f, 440f, 320f))
        assertEquals(0.2f..0.8f, shareRange(1000f, 0f, 0f))
        val tight = shareRange(500f, 440f, 320f)
        assertEquals(440f / 760f, tight.start, 0.0001f)
        assertEquals(tight.start, tight.endInclusive, 0f)
    }
}
