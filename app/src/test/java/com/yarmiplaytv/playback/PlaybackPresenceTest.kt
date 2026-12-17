package com.yarmiplaytv.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackPresenceTest {
    @Test
    fun audioKeepsTheServiceUpWithoutTheRoomSetting() {
        assertTrue(PlaybackPresence.keepAlive(stayConnected = false, fileLoaded = true, inRoom = false, voiceActive = false, audioOnly = true))
        assertFalse(PlaybackPresence.keepAlive(stayConnected = false, fileLoaded = false, inRoom = false, voiceActive = false, audioOnly = true))
        assertFalse(PlaybackPresence.keepAlive(stayConnected = false, fileLoaded = true, inRoom = false, voiceActive = false, audioOnly = false))
    }

    @Test
    fun videoStillFollowsTheRoomSetting() {
        assertTrue(PlaybackPresence.keepAlive(stayConnected = true, fileLoaded = true, inRoom = false, voiceActive = false, audioOnly = false))
        assertTrue(PlaybackPresence.keepAlive(stayConnected = true, fileLoaded = false, inRoom = true, voiceActive = false, audioOnly = false))
        assertFalse(PlaybackPresence.keepAlive(stayConnected = true, fileLoaded = false, inRoom = false, voiceActive = false, audioOnly = false))
        assertTrue(PlaybackPresence.keepAlive(stayConnected = false, fileLoaded = false, inRoom = false, voiceActive = true, audioOnly = false))
    }
}
