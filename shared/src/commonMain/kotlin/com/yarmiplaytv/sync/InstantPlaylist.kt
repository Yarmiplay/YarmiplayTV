package com.yarmiplaytv.sync

/**
 * In a room, selecting a playable item adds it to the shared playlist instead of opening the choices
 * (play, add, queue). Folders and other containers never use this: their screens still open the contents.
 * Outside a room the choices stay, because that dialog is how playback starts when there is no playlist.
 */
fun skipsItemChoices(inRoom: Boolean, instantAdd: Boolean): Boolean = inRoom && instantAdd

/**
 * What adding one file to the room playlist does.
 * Bulk adds (a season, a folder, a dropped list) do not use this.
 */
enum class SinglePlaylistAdd {
    /** It was inserted. Playback stays where it is. */
    ADD,

    /** It was already there. Playback stays where it is. */
    ALREADY,

    /** The room switches to it. A missing entry is inserted in that same edit. */
    PLAY,
}

/** [instantPlay] wins on its own: the choices dialog can stay up, and Add still starts the new entry. */
fun singlePlaylistAdd(added: Boolean, instantPlay: Boolean): SinglePlaylistAdd = when {
    instantPlay -> SinglePlaylistAdd.PLAY
    added -> SinglePlaylistAdd.ADD
    else -> SinglePlaylistAdd.ALREADY
}

const val INSTANT_ADD_TITLE = "Instantly add to playlist"
const val INSTANT_ADD_NOTE =
    "In a room, choosing a video adds it to the playlist instead of asking. Folders still open, and whatever is playing keeps playing."
const val INSTANT_PLAY_TITLE = "Instantly start playing after adding to playlist"
const val INSTANT_PLAY_NOTE =
    "Start an item as soon as it is added to the room playlist. On its own the choices stay; with instant add, choosing a video adds it and plays it."
