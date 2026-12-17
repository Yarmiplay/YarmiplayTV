package com.yarmiplaytv.playback

/**
 * Whether the playback service should stay in the foreground.
 * Audio keeps playing when the app is in the background, including when the room-sync setting is off.
 * Voice on a phone or tablet stays up on its own. Anything else follows the stay-connected setting.
 */
object PlaybackPresence {
    fun keepAlive(
        stayConnected: Boolean,
        fileLoaded: Boolean,
        inRoom: Boolean,
        voiceActive: Boolean,
        audioOnly: Boolean,
    ): Boolean = voiceActive || (audioOnly && fileLoaded) || (stayConnected && (fileLoaded || inRoom))
}
