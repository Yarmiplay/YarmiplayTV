package com.yarmiplaytv.ui.browse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GridFocusTest {
    @Test
    fun `down and up stay in the same column`() {
        assertEquals(7, sameColumnTarget(focused = 2, columns = 5, rowsDelta = 1, count = 20))
        assertEquals(2, sameColumnTarget(focused = 7, columns = 5, rowsDelta = -1, count = 20))
        // Last column of a 6-wide grid, three rows down: 5 → 11 → 17 → 23.
        var index = 5
        repeat(3) { index = sameColumnTarget(index, columns = 6, rowsDelta = 1, count = 40)!! }
        assertEquals(23, index)
    }

    @Test
    fun `a step off the grid is left to the header`() {
        assertNull(sameColumnTarget(focused = 2, columns = 5, rowsDelta = -1, count = 20))
        assertNull(sameColumnTarget(focused = 17, columns = 5, rowsDelta = 1, count = 20))
        // Column 3 has no poster on a last row that only filled column 0.
        assertNull(sameColumnTarget(focused = 8, columns = 5, rowsDelta = 1, count = 11))
        assertEquals(10, sameColumnTarget(focused = 5, columns = 5, rowsDelta = 1, count = 11))
    }

    @Test
    fun `a grid that is not laid out yet does not move`() {
        assertNull(sameColumnTarget(focused = 0, columns = 0, rowsDelta = 1, count = 20))
        assertNull(sameColumnTarget(focused = 0, columns = 5, rowsDelta = 0, count = 20))
        assertNull(sameColumnTarget(focused = -1, columns = 5, rowsDelta = 1, count = 20))
    }

    @Test
    fun `scroll delta brings a clipped item fully on screen`() {
        // Viewport 0..500; item mostly below the fold.
        assertEquals(80, scrollDeltaToShowFully(itemTop = 400, itemHeight = 180, viewportStart = 0, viewportEnd = 500))
        // Item clipped at the top.
        assertEquals(-40, scrollDeltaToShowFully(itemTop = -40, itemHeight = 180, viewportStart = 0, viewportEnd = 500))
        // Already fully visible.
        assertEquals(0, scrollDeltaToShowFully(itemTop = 100, itemHeight = 180, viewportStart = 0, viewportEnd = 500))
        // Edge padding for a focused scale bump.
        assertEquals(20, scrollDeltaToShowFully(itemTop = 400, itemHeight = 100, viewportStart = 0, viewportEnd = 500, edgePadding = 20))
    }

    @Test
    fun `category sections keep the same column and cross into the next section`() {
        val sections = listOf(8, 3, 1)
        assertEquals(5, categoryGridTarget(index = 0, columns = 5, rowsDelta = 1, sections = sections))
        // Column 4 has no poster on the short second row, so Down lands on that row's last poster.
        assertEquals(7, categoryGridTarget(index = 4, columns = 5, rowsDelta = 1, sections = sections))
        // Last poster of Sports, same column in the next section.
        assertEquals(10, categoryGridTarget(index = 7, columns = 5, rowsDelta = 1, sections = sections))
        // Next section's first row is shorter than this column, so focus lands on its only poster.
        assertEquals(11, categoryGridTarget(index = 10, columns = 5, rowsDelta = 1, sections = sections))
        assertNull(categoryGridTarget(index = 11, columns = 5, rowsDelta = 1, sections = sections))
        // Up from the first poster of a section returns to the previous section's last row, same column.
        assertEquals(5, categoryGridTarget(index = 8, columns = 5, rowsDelta = -1, sections = sections))
        assertNull(categoryGridTarget(index = 0, columns = 5, rowsDelta = -1, sections = sections))
        assertEquals(1, categoryPosterGridIndex(posterIndex = 0, sections = sections))
        assertEquals(4, categoryPosterGridIndex(posterIndex = 3, sections = sections))
        assertEquals(10, categoryPosterGridIndex(posterIndex = 8, sections = sections))
    }

    @Test
    fun `restore focus prefers the item that was opened`() {
        val keys = listOf("a", "b", "c", "d")
        assertEquals(2, restoreFocusIndex(keys, "c"))
        assertEquals(0, restoreFocusIndex(keys, null))
        assertEquals(0, restoreFocusIndex(keys, "gone"))
        assertEquals(0, restoreFocusIndex(emptyList(), "c"))
    }
}
