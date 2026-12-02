package com.yarmiplaytv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleLayoutTest {
    @Test
    fun positionMovesPlainTextOnlyUnlessAssOverrideAsksForIt() {
        assertTrue(subtitlePositionApplies(subtitleKind("subrip"), SubtitleStyleOverride.OFF))
        assertTrue(subtitlePositionApplies(subtitleKind("srt"), SubtitleStyleOverride.OFF))
        assertTrue(subtitlePositionApplies(subtitleKind(null), SubtitleStyleOverride.OFF))
        assertFalse(subtitlePositionApplies(subtitleKind("ass"), SubtitleStyleOverride.OFF))
        assertFalse(subtitlePositionApplies(subtitleKind("ssa"), SubtitleStyleOverride.STYLE))
        assertTrue(subtitlePositionApplies(subtitleKind("ass"), SubtitleStyleOverride.POSITION))
        assertTrue(subtitlePositionApplies(subtitleKind("ssa"), SubtitleStyleOverride.BOTH))
        assertFalse(subtitlePositionApplies(subtitleKind("hdmv_pgs_subtitle"), SubtitleStyleOverride.BOTH))
        assertFalse(subtitlePositionApplies(subtitleKind("vobsub"), SubtitleStyleOverride.POSITION))
        assertFalse(subtitlePositionApplies(subtitleKind("dvd_subtitle"), SubtitleStyleOverride.OFF))
    }

    @Test
    fun assOverrideMatchesTheSettingAndLeavesOtherKindsAlone() {
        assertEquals("no", subtitleAssOverride(subtitleKind("ass"), SubtitleStyleOverride.OFF))
        assertEquals("yes", subtitleAssOverride(subtitleKind("ass"), SubtitleStyleOverride.POSITION))
        assertEquals("scale", subtitleAssOverride(subtitleKind("ass"), SubtitleStyleOverride.STYLE))
        assertEquals("yes", subtitleAssOverride(subtitleKind("ssa"), SubtitleStyleOverride.BOTH))
        assertEquals("no", subtitleAssOverride(subtitleKind("subrip"), SubtitleStyleOverride.BOTH))
        assertEquals("no", subtitleAssOverride(subtitleKind("pgs"), SubtitleStyleOverride.BOTH))
    }

    @Test
    fun externalSubtitlesAreListedBeforeEmbeddedOnes() {
        val video = track(0, TrackType.VIDEO, external = false)
        val embedded = track(1, TrackType.SUBTITLE, external = false, codec = "subrip")
        val external = track(2, TrackType.SUBTITLE, external = true, codec = "ass")
        val audio = track(3, TrackType.AUDIO, external = false)
        val ordered = listOf(video, embedded, audio, external).withExternalSubtitlesFirst()
        assertEquals(listOf(video, external, audio, embedded), ordered)
        assertEquals(listOf(video, embedded), listOf(video, embedded).withExternalSubtitlesFirst())
    }

    private fun track(id: Int, type: TrackType, external: Boolean, codec: String = "h264") = Track(
        id = id,
        type = type,
        title = null,
        language = null,
        codec = codec,
        selected = false,
        isDefault = false,
        isExternal = external,
    )
}
