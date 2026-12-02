package com.yarmiplaytv.player

/** How a subtitle track is drawn. Position and style overrides apply differently to each. */
enum class SubtitleKind { TEXT, ASS, BITMAP }

/**
 * Kodi's "Override ASS/SSA subtitle styles", off unless the user asks.
 * Image subtitles (PGS, VobSub) keep their own placement either way.
 */
enum class SubtitleStyleOverride { OFF, POSITION, STYLE, BOTH }

/** [codec] is mpv's track codec, such as `subrip`, `ass`, or `hdmv_pgs_subtitle`. */
fun subtitleKind(codec: String?): SubtitleKind {
    val name = codec?.lowercase()?.substringBefore(' ').orEmpty()
    return when (name) {
        "ass", "ssa" -> SubtitleKind.ASS
        "hdmv_pgs_subtitle", "pgssub", "pgs", "vobsub", "dvd_subtitle", "dvdsub", "dvb_subtitle" -> SubtitleKind.BITMAP
        else -> when {
            name.contains("pgs") || name.contains("vobsub") || name.contains("dvd_sub") -> SubtitleKind.BITMAP
            else -> SubtitleKind.TEXT
        }
    }
}

/** On-screen placement (`sub-pos`) moves plain text. ASS only when the user overrides position. Never bitmaps. */
fun subtitlePositionApplies(kind: SubtitleKind, override: SubtitleStyleOverride): Boolean = when (kind) {
    SubtitleKind.TEXT -> true
    SubtitleKind.BITMAP -> false
    SubtitleKind.ASS -> override == SubtitleStyleOverride.POSITION || override == SubtitleStyleOverride.BOTH
}

/**
 * mpv `sub-ass-override`. `yes` lets `sub-pos` move ASS. `scale` changes size and leaves the script's position.
 * Anything that is not ASS is left alone.
 */
fun subtitleAssOverride(kind: SubtitleKind, override: SubtitleStyleOverride): String {
    if (kind != SubtitleKind.ASS) return "no"
    return when (override) {
        SubtitleStyleOverride.OFF -> "no"
        SubtitleStyleOverride.STYLE -> "scale"
        SubtitleStyleOverride.POSITION, SubtitleStyleOverride.BOTH -> "yes"
    }
}

/** External subtitle files first, then tracks embedded in the video. Other track types stay where they are. */
fun List<Track>.withExternalSubtitlesFirst(): List<Track> {
    if (none { it.type == TrackType.SUBTITLE && it.isExternal }) return this
    val ordered = filter { it.type == TrackType.SUBTITLE && it.isExternal } +
        filter { it.type == TrackType.SUBTITLE && !it.isExternal }
    var index = 0
    return map { track -> if (track.type == TrackType.SUBTITLE) ordered[index++] else track }
}
