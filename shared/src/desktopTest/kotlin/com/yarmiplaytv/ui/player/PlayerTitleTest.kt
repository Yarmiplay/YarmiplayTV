package com.yarmiplaytv.ui.player

import com.yarmiplaytv.sync.NowPlaying
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerTitleTest {
    @Test
    fun middleDotsBetweenTitlePartsBecomeDashes() {
        val fromServer = NowPlaying(
            title = "Hyperdimension Neptunia · S01E01 · The Goddess",
            fileName = "Hyperdimension Neptunia - S01E01 - The Goddess.mkv",
            sizeBytes = 1,
            durationHint = 10.0,
            url = "file://ep.mkv",
        )
        assertEquals("Hyperdimension Neptunia - S01E01 - The Goddess", playerTitle(fromServer))

        val plainFile = fromServer.copy(
            title = "Hyperdimension Neptunia · S01E01 · The Goddess.mkv",
            fileName = "Hyperdimension Neptunia · S01E01 · The Goddess.mkv",
        )
        assertEquals("Hyperdimension Neptunia - S01E01 - The Goddess", playerTitle(plainFile))
    }
}
