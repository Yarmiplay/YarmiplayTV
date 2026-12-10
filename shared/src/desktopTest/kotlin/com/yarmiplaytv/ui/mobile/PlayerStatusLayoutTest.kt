package com.yarmiplaytv.ui.mobile

import com.yarmiplaytv.libraries.ServerLibraryItem
import com.yarmiplaytv.libraries.ServerLibraryKind
import com.yarmiplaytv.libraries.ServerLibraryPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerStatusLayoutTest {
    @Test
    fun `buttons that fit share one row`() {
        assertEquals(listOf(listOf(0, 1, 2)), wrapRows(listOf(100, 120, 80), maxWidth = 316, spacing = 8))
    }

    @Test
    fun `buttons that don't fit wrap at their own width instead of stacking`() {
        // Pick file, Search servers, Dismiss on a narrow phone card.
        assertEquals(listOf(listOf(0, 1), listOf(2)), wrapRows(listOf(110, 160, 110), maxWidth = 300, spacing = 8))
    }

    @Test
    fun `a button wider than the card gets a row of its own`() {
        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), wrapRows(listOf(50, 400, 50), maxWidth = 300, spacing = 8))
        assertEquals(emptyList<List<Int>>(), wrapRows(emptyList(), maxWidth = 300, spacing = 8))
    }
}

class OnlyVideoTest {
    private fun item(id: String, kind: ServerLibraryKind = ServerLibraryKind.VIDEO) =
        ServerLibraryItem(id, "Title $id", null, null, kind, null)

    @Test
    fun `a channel holding one video opens that video`() {
        assertEquals("v", onlyVideo(ServerLibraryPage(listOf(item("v")), null))?.id)
    }

    @Test
    fun `anything else opens the folder page`() {
        assertNull(onlyVideo(ServerLibraryPage(emptyList(), null)))
        assertNull(onlyVideo(ServerLibraryPage(listOf(item("a"), item("b")), null)))
        assertNull(onlyVideo(ServerLibraryPage(listOf(item("f", ServerLibraryKind.FOLDER)), null)))
        // One item on the first page of several is not the only one.
        assertNull(onlyVideo(ServerLibraryPage(listOf(item("v")), "next")))
    }

    @Test
    fun `the video borrows the channel's picture and overview when it has none`() {
        val folder = item("f", ServerLibraryKind.FOLDER).copy(imageUrl = "folder.jpg", overview = "About")
        val shown = item("v").inFolder(folder)
        assertEquals("folder.jpg", shown.imageUrl)
        assertEquals("About", shown.overview)
        assertEquals("own.jpg", item("v").copy(imageUrl = "own.jpg").inFolder(folder).imageUrl)
    }

    @Test
    fun `the video is shown under the channel's name`() {
        val channel = item("f", ServerLibraryKind.FOLDER).copy(title = "C4 en Alerta")
        // A live stream titled just "Live", with the same subtitle.
        val live = item("v").copy(title = "Live", subtitle = "Live").inFolder(channel)
        assertEquals("C4 en Alerta", live.title)
        assertEquals("Live", live.subtitle)
        // A past broadcast keeps its own title and date as the subtitle.
        val vod = item("v").copy(title = "WE ROBBIN", subtitle = "10 Dec 2026").inFolder(channel)
        assertEquals("WE ROBBIN · 10 Dec 2026", vod.subtitle)
        // Nothing left once the channel's name is dropped.
        assertNull(item("v").copy(title = "c4 en alerta", subtitle = null).inFolder(channel).subtitle)
        // A folder with no name keeps the video's own title.
        assertEquals("Live", item("v").copy(title = "Live").inFolder(channel.copy(title = " ")).title)
    }
}
