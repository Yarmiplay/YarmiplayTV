package com.yarmiplaytv.ui.player

import com.yarmiplaytv.media.FileNames
import com.yarmiplaytv.media.TITLE_SEPARATOR
import com.yarmiplaytv.player.PlaybackState
import com.yarmiplaytv.syncplay.FileDifference
import com.yarmiplaytv.syncplay.FileInfo
import com.yarmiplaytv.syncplay.FileMatch
import com.yarmiplaytv.syncplay.Filenames
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.syncplay.RoomUser
import com.yarmiplaytv.ui.mobile.formatSize

/**
 * The player's heading for [np]: the media server's title, or for a plain file its name without the extension
 * ("Orbit Station S01E02" for "Orbit Station S01E02.mp4"); the full file name stays under the expanded title.
 */
fun playerTitle(np: com.yarmiplaytv.sync.NowPlaying): String {
    val raw = if (np.title != np.fileName) {
        np.title
    } else {
        val ext = np.title.substringAfterLast('.', "")
        if (ext.length in 2..4 && ext.all { it.isLetterOrDigit() }) np.title.substringBeforeLast('.').ifBlank { np.title } else np.title
    }
    return raw.replace(" · ", TITLE_SEPARATOR)
}

fun formatClock(seconds: Double): String {
    if (seconds.isNaN() || seconds < 0) return "0:00"
    val total = seconds.toLong()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/**
 * True when picture-in-picture should treat this as a video. Audio-only files stay out of the
 * video window even if a leftover picture size is still on the player state.
 * [forcedAudio] is a file the server already called audio, before the player has seen its tracks.
 */
fun playbackShowsVideo(state: PlaybackState, name: String = state.url.orEmpty(), forcedAudio: Boolean = false): Boolean =
    !forcedAudio && state.fileLoaded && !state.audioOnly &&
        (state.videoWidth > 0 || state.displayAspect > 0.0 || !FileNames.isAudio(name))

/**
 * Under the seek bar, between the clocks: the speed when not 1×, and with Show playback details on, the codec, height,
 * hardware or software decoding and (where the player reports them) dropped frames and timing.
 */
fun playbackInfo(state: PlaybackState, showStats: Boolean = false): String = listOfNotNull(
    if (!showStats || state.audioOnly) null else state.videoCodec?.substringBefore(' ')?.uppercase(),
    if (showStats && !state.audioOnly && state.videoHeight > 0) "${state.videoHeight}p" else null,
    if (!showStats || state.audioOnly) null else (state.hwdec?.takeIf { it.isNotBlank() && it != "no" }?.let { "HW" } ?: if (state.fileLoaded) "SW" else null),
    if (state.speed != 1.0) "%.2fx".format(state.speed) else null,
    if (showStats) playbackStats(state) else null,
).joinToString(" · ")

/** Dropped frames / A-V offset / display latency when the player reports them (desktop). */
fun playbackStats(state: PlaybackState): String? {
    val parts = listOfNotNull(
        state.frameDrops?.let { "drop $it" },
        state.decoderFrameDrops?.takeIf { it > 0 }?.let { "dec-drop $it" },
        state.avSync?.let { "A/V %+.0fms".format(it * 1000) },
        state.displayLatencyMs?.takeIf { it > 0 }?.let { "disp %.0fms".format(it) },
    )
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/** Under a room member's file: how it differs from ours, like Syncplay's warning, or null when it looks the same. */
fun fileDifferenceNote(theirs: FileInfo?, mine: FileInfo?): String? {
    if (theirs == null || mine == null) return null
    val differences = FileMatch.differences(theirs, mine).ifEmpty { return null }
    val what = joinWords(differences.sorted().map { it.name.lowercase() })
    val sizes = if (FileDifference.SIZE in differences) sizesText(theirs, mine)?.let { (a, b) -> ": $a vs $b" } else null
    return "Different $what than yours${sizes.orEmpty()}"
}

/** Others in the room playing [entry] from a file whose size differs from ours; empty unless we play [entry] too. */
fun RoomState.sizeMismatches(entry: String): List<RoomUser> {
    val mine = users.firstOrNull { it.name == username }?.file ?: return emptyList()
    if (!Filenames.same(mine.name, entry)) return emptyList()
    return others.filter { user ->
        val theirs = user.file ?: return@filter false
        Filenames.same(theirs.name, entry) && !FileMatch.sameSize(theirs, mine)
    }
}

/** The shared playlist's warning on [entry] when someone plays it from a file of a different size than ours. */
fun RoomState.sizeWarning(entry: String): String? {
    val mismatched = sizeMismatches(entry).ifEmpty { return null }
    val mine = users.first { it.name == username }.file ?: return null
    val whose = joinWords(mismatched.map { "${it.name}'s" })
    val sizes = mismatched.singleOrNull()?.file?.let { sizesText(it, mine) }
    return "File size differs from $whose" + (sizes?.let { (a, b) -> ": $a vs your $b" } ?: "")
}

/** Both sizes, precise enough to tell apart; null unless both are known. */
private fun sizesText(theirs: FileInfo, mine: FileInfo): Pair<String, String>? {
    if (theirs.size <= 0 || mine.size <= 0) return null
    val short = formatSize(theirs.size) to formatSize(mine.size)
    return if (short.first != short.second) short else "%,d bytes".format(theirs.size) to "%,d bytes".format(mine.size)
}

private fun joinWords(words: List<String>): String =
    if (words.size <= 1) words.joinToString() else words.dropLast(1).joinToString(", ") + " and " + words.last()
