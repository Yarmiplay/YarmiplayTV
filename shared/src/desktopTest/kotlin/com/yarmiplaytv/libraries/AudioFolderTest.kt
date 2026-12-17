package com.yarmiplaytv.libraries

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFolderTest {
    private fun item(id: String, title: String, kind: ServerLibraryKind, audioOnly: Boolean = false) = ServerLibraryItem(
        id = id,
        title = title,
        subtitle = null,
        imageUrl = null,
        kind = kind,
        durationSeconds = 10.0,
        audioOnly = audioOnly,
    )

    @Test
    fun audioFolderActionsFollowTheFolderNotALibraryId() {
        val tracks = listOf(item("a", "First", ServerLibraryKind.VIDEO, audioOnly = true), item("b", "Second", ServerLibraryKind.VIDEO))
        val albums = listOf(item("album", "Collection", ServerLibraryKind.FOLDER, audioOnly = true))
        assertTrue(showAudioFolderActions(audioOnly = true, parentId = "album", style = ServerLibraryStyle.LIST, items = tracks))
        assertFalse(showAudioFolderActions(audioOnly = false, parentId = "album", style = ServerLibraryStyle.LIST, items = tracks))
        assertFalse(showAudioFolderActions(audioOnly = true, parentId = null, style = ServerLibraryStyle.CHANNELS, items = tracks))
        assertFalse(showAudioFolderActions(audioOnly = true, parentId = "album", style = ServerLibraryStyle.LIST, items = albums))
        assertEquals(listOf("a", "b"), audioFolderTracks(tracks + albums).map { it.id })
    }

    @Test
    fun soloQueuePlaysInOrderAndADifferentLoadClearsIt() {
        val queue = SoloLibraryQueue()
        val first = item("a", "First", ServerLibraryKind.VIDEO).toSoloTrack("lib", "folder", pageAudioOnly = true)
        val second = item("b", "Second", ServerLibraryKind.VIDEO).toSoloTrack("lib", "folder", pageAudioOnly = true)
        queue.replace(listOf(first, second))
        queue.onLoad(keep = true)
        assertEquals("a", queue.poll()?.itemId)
        queue.onLoad(keep = false)
        assertTrue(queue.isEmpty())
        queue.replace(listOf(second))
        assertEquals("b", queue.poll()?.itemId)
        assertEquals(null, queue.poll())
    }
}
