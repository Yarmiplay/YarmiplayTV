package com.yarmiplaytv.media

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayTitleTest {
    @Test
    fun episodeTitlesSeparateTheShowEpisodeAndNameWithDashes() {
        val episode = MediaItem(
            id = "ep1",
            name = "The Goddess (Neptune) Of Planeptune",
            type = MediaItemType.EPISODE,
            isFolder = false,
            indexNumber = 1,
            parentIndexNumber = 1,
        )
        assertEquals("S01E01 - The Goddess (Neptune) Of Planeptune", episode.displayTitle)
        assertEquals("Orbit Station", episode.copy(type = MediaItemType.MOVIE, name = "Orbit Station").displayTitle)
    }
}
