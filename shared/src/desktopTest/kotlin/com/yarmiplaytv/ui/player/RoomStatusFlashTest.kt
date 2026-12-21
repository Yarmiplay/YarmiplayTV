package com.yarmiplaytv.ui.player

import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.syncplay.RoomUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomStatusFlashTest {
    private fun room(vararg ready: Boolean) = RoomState(
        status = ConnectionStatus.CONNECTED,
        room = "yarmiplay",
        users = ready.mapIndexed { index, isReady -> RoomUser("u$index", "yarmiplay", isReady = isReady) },
    )

    @Test
    fun staysHiddenUntilTheRoomViewersOrReadyCountChanges() {
        val flash = RoomStatusFlash()
        val open = room(false)
        assertFalse(flash.visible(open.roomStatusCue(), 1_000))
        assertFalse(flash.visible(open.copy(rttMillis = 42.0).roomStatusCue(), 1_500))

        val joined = room(false, true)
        assertTrue(flash.visible(joined.roomStatusCue(), 2_000))
        assertEquals(4_000L, flash.remaining(2_000))
        assertTrue(flash.visible(joined.roomStatusCue(), 5_999))
        assertFalse(flash.visible(joined.roomStatusCue(), 6_000))

        assertTrue(flash.visible(joined.copy(status = ConnectionStatus.DISCONNECTED).roomStatusCue(), 7_000))
    }
}
