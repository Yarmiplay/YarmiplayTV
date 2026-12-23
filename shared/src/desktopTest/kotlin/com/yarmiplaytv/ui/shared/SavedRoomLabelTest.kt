package com.yarmiplaytv.ui.shared

import com.yarmiplaytv.data.SavedRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SavedRoomLabelTest {
    private fun room(name: String, host: String, port: Int = 8999, label: String = "") =
        SavedRoom(host, port, true, "Sam", name, label = label)

    @Test
    fun serverLabelsIncludeHostAndPort() {
        assertEquals("syncplay.pl:8999", savedRoomServerLabel(room("club", "syncplay.pl")))
        assertEquals("syncplay.pl:8997", savedRoomServerLabel("syncplay.pl", 8997))
        assertEquals("[::1]:8999", savedRoomServerLabel(room("club", "::1")))
        assertEquals("[2a02:6b8::20]:8995", savedRoomServerLabel("2a02:6b8::20", 8995))
    }

    @Test
    fun sameRoomNameOnTwoServersGetsDistinctPlaceLabels() {
        val a = room("yarmiplay", "syncplay.pl", 8999)
        val b = room("yarmiplay", "home.example", 8999)
        assertEquals("yarmiplay", savedRoomLabel(a))
        assertEquals("yarmiplay", savedRoomLabel(b))
        assertEquals("yarmiplay · syncplay.pl:8999", savedRoomPlaceLabel(a))
        assertEquals("yarmiplay · home.example:8999", savedRoomPlaceLabel(b))
        assertNotEquals(savedRoomPlaceLabel(a), savedRoomPlaceLabel(b))
        assertNotEquals(savedRoomTestId(a), savedRoomTestId(b))
    }

    @Test
    fun aNamedSavedRoomKeepsItsNameAndStillShowsTheServer() {
        val named = room("club", "syncplay.pl", label = "Friday")
        assertEquals("Friday", savedRoomLabel(named))
        assertEquals("Friday · syncplay.pl:8999", savedRoomPlaceLabel(named))
    }
}
