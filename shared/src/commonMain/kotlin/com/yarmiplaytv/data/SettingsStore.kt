package com.yarmiplaytv.data

import com.yarmiplaytv.screenshot.Screenshots

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.yarmiplaytv.DevicePlatform
import com.yarmiplaytv.media.anilist.AniListAccount
import com.yarmiplaytv.media.anilist.AniListQueued
import com.yarmiplaytv.media.jellyfin.JellyfinClient
import com.yarmiplaytv.media.jellyfin.JellyfinSession
import com.yarmiplaytv.media.jellyfin.JellyfinSource
import com.yarmiplaytv.media.mal.MalAccount
import com.yarmiplaytv.media.mal.MalMapping
import com.yarmiplaytv.media.mal.MalQueued
import com.yarmiplaytv.media.plex.PlexSession
import com.yarmiplaytv.media.plex.PlexSource
import com.yarmiplaytv.media.subtitles.OpenSubtitlesAccount
import com.yarmiplaytv.media.subtitles.SubtitleLanguages
import com.yarmiplaytv.player.SubtitleScale
import com.yarmiplaytv.player.SubtitleStyleOverride
import com.yarmiplaytv.sync.TrustedDomains
import com.yarmiplaytv.syncplay.Constants
import com.yarmiplaytv.syncplay.SyncSettings
import com.yarmiplaytv.syncplay.SyncplayConfig
import com.yarmiplaytv.syncplay.UnpauseMode
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * How the mic is gated when sending voice.
 * Android TV/phone/tablet always use [TOGGLE] (one press open, next press close). Desktop uses the
 * saved preference ([OPEN_MIC], [PUSH_TO_TALK], or [TOGGLE]).
 */
enum class VoiceTalkMode { OPEN_MIC, PUSH_TO_TALK, TOGGLE }

/**
 * Capture noise suppression mode for lobby voice.
 * Exactly one filter runs at a time: [OFF], standard platform/WebRTC ([STANDARD]),
 * or neural [AI] via DeepFilterNet3 (default).
 */
enum class VoiceNoiseMode(val label: String) {
    OFF("Off"),
    STANDARD("Standard"),
    AI("AI (DeepFilterNet)"),
}

/** Local-only mute and volume for one Syncplay username's voice. */
@Serializable
data class VoicePeerPrefs(
    val muted: Boolean = false,
    /** 0–2, 1 = unity. */
    val volume: Float = 1f,
)

data class SyncplayProfile(
    val host: String = "syncplay.pl",
    val port: Int = Constants.DEFAULT_PORT,
    val username: String = "",
    val room: String = "",
    val password: String = "",
    val useTls: Boolean = true,
) {
    fun toConfig() = SyncplayConfig(
        host = host.trim(),
        port = port,
        username = username.trim(),
        room = room.trim(),
        password = password.ifEmpty { null },
        useTls = useTls,
    )

    val isComplete: Boolean get() = host.isNotBlank() && username.isNotBlank() && room.isNotBlank()
}

/**
 * A room joined before: a recent one (kept automatically, the newest [SavedRooms.MAX_RECENT]) or, when [saved], one
 * the user chose to keep, under [label] if they named it.
 */
data class SavedRoom(
    val host: String,
    val port: Int,
    val useTls: Boolean,
    val username: String,
    val room: String,
    val password: String = "",
    val label: String = "",
    val saved: Boolean = false,
    val lastUsedMillis: Long = 0,
    /**
     * Skip openings and endings in this room: what this device last chose there. Joining it when [saved] turns the
     * room's shared setting on; on servers without shared room settings it is this device's setting for the room.
     */
    val autoSkip: Boolean = false,
) {
    /** Identifies the room: the same room on the same server is one entry. */
    val key: String get() = "${host.trim().lowercase()}:$port/$room"

    fun toProfile() = SyncplayProfile(host, port, username, room, password, useTls)

    companion object {
        fun of(profile: SyncplayProfile, now: Long) =
            SavedRoom(profile.host.trim(), profile.port, profile.useTls, profile.username.trim(), profile.room.trim(), profile.password, lastUsedMillis = now)
    }
}

@kotlinx.serialization.Serializable
data class SavedPlaylist(
    val id: String,
    val name: String,
    val entries: List<String>,
    val createdAt: Long = 0L,
)

/** Default name when saving the current playlist: today's date and the first entry's file name. */
fun defaultSavedPlaylistName(
    entries: List<String>,
    today: String = java.time.LocalDate.now().toString(),
): String {
    val first = entries.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { it.substringAfterLast('/').substringAfterLast('\\') }
        .firstOrNull()
        ?.take(48)
    return if (first != null) "$today · $first" else today
}

/** Short date for a saved playlist's [SavedPlaylist.createdAt] (local calendar day). */
fun formatSavedPlaylistDate(createdAt: Long): String {
    if (createdAt <= 0L) return ""
    return runCatching {
        java.time.Instant.ofEpochMilli(createdAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
    }.getOrDefault("")
}

/**
 * The `sp_saved_rooms` format: one room per line, tab-separated fields (tabs and newlines in values become spaces).
 * Fields added later go at the end, so older lines still read.
 */
internal object SavedRooms {
    /** How many recent (not saved) rooms are kept. */
    const val MAX_RECENT = 15

    fun decode(text: String): List<SavedRoom> = text.lines().mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 9) return@mapNotNull null
        val port = f[1].toIntOrNull() ?: return@mapNotNull null
        SavedRoom(f[0], port, f[2] == "1", f[3], f[4], f[5], f[6], f[7] == "1", f[8].toLongOrNull() ?: 0, autoSkip = f.getOrNull(9) == "1")
    }

    fun encode(rooms: List<SavedRoom>): String = rooms.joinToString("\n") { r ->
        listOf(
            r.host, r.port.toString(), if (r.useTls) "1" else "0", r.username, r.room, r.password, r.label, if (r.saved) "1" else "0",
            r.lastUsedMillis.toString(), if (r.autoSkip) "1" else "0",
        )
            .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }
    }

    /** Saved rooms first (by name), then recents newest first; recents beyond [MAX_RECENT] are dropped. */
    fun normalize(rooms: List<SavedRoom>): List<SavedRoom> {
        val unique = rooms.groupBy { it.key }.map { (_, same) -> same.maxBy { it.lastUsedMillis } }
        val saved = unique.filter { it.saved }.sortedByDescending { it.lastUsedMillis }
        val recent = unique.filterNot { it.saved }.sortedByDescending { it.lastUsedMillis }.take(MAX_RECENT)
        return saved + recent
    }

    /** [rooms] after joining [visit]: a known room keeps its name, saved state and choices, a new one becomes a recent. */
    fun visited(rooms: List<SavedRoom>, visit: SavedRoom): List<SavedRoom> {
        val known = rooms.firstOrNull { it.key == visit.key }
        val updated = known?.copy(
            host = visit.host, useTls = visit.useTls, username = visit.username, password = visit.password, lastUsedMillis = visit.lastUsedMillis,
        ) ?: visit
        return normalize(rooms.filterNot { it.key == visit.key } + updated)
    }
}

const val DEFAULT_TV_PLAYER_SCALE: Float = 0.85f

data class PlaybackPrefs(
    val hardwareDecoding: Boolean = true,
    /** Android: pass supported Dolby/DTS bitstreams through to an HDMI receiver; false decodes to PCM. */
    val hdmiPassthrough: Boolean = true,
    val audioLanguages: String = "jpn,ja",
    val subtitleLanguages: String = "eng,en",
    val seekStepSeconds: Int = 10,
    /** TV: how long the player's controls stay up while a video plays; 0 keeps them up. */
    val controlsHideSeconds: Int = 3,
    /** TV: scale of menus, controls, and overlays inside the player. */
    val tvPlayerScale: Float = DEFAULT_TV_PLAYER_SCALE,
    /** Android: leaving the app while a video plays shrinks it to a picture-in-picture window. */
    val pictureInPicture: Boolean = !DevicePlatform.isTv,
    /** Keep playback and room sync running in background with notification controls when minimized. */
    val stayConnectedMinimized: Boolean = !DevicePlatform.isTv,
    /** Skip anime openings and endings automatically when watching alone (in a room, the room decides). */
    val autoSkipAlone: Boolean = false,
    /** Offer a Skip button for a few seconds as an opening or ending starts, when it isn't skipped automatically. */
    val showSkipButton: Boolean = true,
    /** When nothing else says where they are, find openings and endings by comparing the episodes' sound. */
    val detectSkips: Boolean = true,
    /** Also read Jellyfin and Plex episodes for that on mobile data (a metered network), not only on Wi-Fi or Ethernet. */
    val detectOnAnyNetwork: Boolean = false,
    /** mpv `sub-scale`. 1 is the normal size; G and F change it by a tenth. */
    val subtitleScale: Double = SubtitleScale.DEFAULT,
    /**
     * Desktop: smaller video readback (1280 edge), lighter demux cache. Helps mid/low GPUs
     * (e.g. GTX 1060) where GL→CPU frame copy dominates latency. Takes effect after restart.
     */
    val lowEndPerformance: Boolean = false,
    /** Desktop: show dropped-frame / A-V offset / display-latency under the seek bar. */
    val showPlaybackStats: Boolean = false,
    /**
     * Rewind and forward on the player. Off by default. Keyboard, gesture and bar seeking still work when the
     * buttons are hidden. Previous and next have their own switch.
     */
    val showSeekButtons: Boolean = false,
    /** The screenshot camera button. Off by default; a screenshot shortcut still takes one where the device has it. */
    val showScreenshotButton: Boolean = false,
    /**
     * The download button that saves a copy of a file playing through the room's file relay. Off by default;
     * Advanced mode turns it on with the other extras.
     */
    val showDownloadButton: Boolean = false,
    /** Desktop player: the Hide (H) button. Off by default; H still hides and shows the controls. */
    val showHideControlsButton: Boolean = false,
    /** The picture-in-picture button. Off by default; picture-in-picture can still open from a shortcut where the device has one. */
    val showPipButton: Boolean = false,
    /**
     * Desktop Syncplay-style windows: also put Ready on the player. Off by default; Ready stays on the room window.
     * One-window layout always keeps Ready on the player.
     */
    val showReadyOnPlayer: Boolean = true,
    /**
     * Desktop Syncplay-style windows: also put Join / Leave voice on the player. Off by default; voice stays on
     * the room window. One-window layout always keeps it on the player.
     */
    val showVoiceOnPlayer: Boolean = true,
    /**
     * Kept so older saves still read. Advanced mode is derived from the extras it owns; this is the inverse of
     * that preset. Off means the extras are on.
     */
    val simpleMode: Boolean = true,
    /**
     * Previous and Next on the player. On by default on Android TV, phones and tablets, including while Advanced
     * mode is off. A computer starts with them off. Skip keys still change playlist entries when the buttons are hidden.
     */
    val showPrevNextButtons: Boolean = true,
    /**
     * The player's room readout (room name, who's watching, who's ready). Off by default. On, it appears for a few
     * seconds when the connection, the room, the viewers, or the ready count changes.
     */
    val showRoomStatus: Boolean = false,
    /**
     * A dark background behind the player clock and the room readout. Off by default: the text sits on the picture
     * with a light shadow.
     */
    val labelBackground: Boolean = false,
    /** Opt-in online subtitle search (OpenSubtitles / Subdl). Off by default. */
    val onlineSubtitlesSearch: Boolean = false,
    /** Preferred language code for online subtitle search (default: English `"en"`). */
    val onlineSubtitlesLanguage: String = SubtitleLanguages.DEFAULT,
    /**
     * Android: a panel over the video with the player's state, the device's audio outputs and the app's log (what
     * `adb logcat` would show), and a debug report to save, for bug reports without a computer.
     */
    val debugMode: Boolean = false,
    /** ASS/SSA only. Off leaves the script's position and style. SRT placement is unchanged. */
    val subtitleOverride: SubtitleStyleOverride = SubtitleStyleOverride.OFF,
)

/** Player extras after reading a save, including migration from older Simple mode. */
internal data class MigratedPlayerChrome(
    val showSeekButtons: Boolean,
    val showScreenshotButton: Boolean,
    val showDownloadButton: Boolean,
    val showHideControlsButton: Boolean,
    val showPipButton: Boolean,
    val showPrevNextButtons: Boolean,
    val iconLabels: Boolean,
    val simpleMode: Boolean,
)

data class AppSettings(
    val syncplay: SyncplayProfile = SyncplayProfile(),
    val autoConnect: Boolean = false,
    val sync: SyncSettings = SyncSettings(),
    val autoReadyOnLoad: Boolean = true,
    val playback: PlaybackPrefs = PlaybackPrefs(),
    /** Signed-in Jellyfin servers, one per server, in the order they were added. */
    val jellyfinServers: List<JellyfinSession> = emptyList(),
    val lastJellyfinUrl: String = "",
    /** Signed-in Plex servers, one per server, in the order they were added. */
    val plexServers: List<PlexSession> = emptyList(),
    /** Which server streams a room's file when several have it (a [com.yarmiplaytv.media.MediaSource.key]); empty = the first. */
    val preferredServer: String = "",
    /** Send playback progress and watched state to the servers that have the playing file. */
    val reportPlayback: Boolean = true,
    /** Persisted URIs of the user's media folders (content:// trees on Android, file:// on desktop). */
    val localFolders: List<String> = emptyList(),
    /** Syncplay's trusted domains: the room may switch everyone to URLs on these without asking. */
    val trustedDomains: List<String> = TrustedDomains.DEFAULT,
    /** Syncplay's "Only switch to trusted domains" (when off, any URL the room picks is opened). */
    val onlySwitchToTrustedDomains: Boolean = true,
    /** Remember each room's playlist and put it back when rejoining the room finds it empty. */
    val autosavePlaylists: Boolean = true,
    /**
     * In a room, choosing a playable item adds it to the shared playlist instead of opening the choices.
     * Folders still open. Outside a room the choices stay. See [com.yarmiplaytv.sync.skipsItemChoices].
     */
    val instantAddToPlaylist: Boolean = false,
    /**
     * After one item is added to the room playlist, start it. Independent of [instantAddToPlaylist]:
     * on its own, Add in the choices dialog plays the new entry. Bulk adds are unchanged.
     * See [com.yarmiplaytv.sync.singlePlaylistAdd].
     */
    val instantPlayAfterAdd: Boolean = false,
    /** Look for a newer version on the download page when the app starts (not in Play builds). */
    val checkForUpdates: Boolean = true,
    /** Automatic updates, on the installed Windows app: install a new version before the window opens. */
    val installUpdatesOnLaunch: Boolean = false,
    /** The update version the user dismissed; it isn't shown again. */
    val dismissedUpdate: String = "",
    /**
     * The newest version whose "What's new" was seen (or that was installed fresh); empty before the first launch,
     * [SettingsStore.USED_BEFORE_WHATS_NEW] for an app used before this setting existed.
     */
    val lastSeenVersion: String = "",
    /** Show other people's chat in rooms; off hides all of it, whatever names they use. */
    val showRoomChat: Boolean = true,
    /** Connect in plain text without asking when a Syncplay server with TLS on doesn't set it up. */
    val syncplayPlainText: Boolean = false,
    /** Chat messages pop up over the video as they arrive; off keeps them to the chat panel. */
    val chatOnVideo: Boolean = false,
    /**
     * Desktop only: Syncplay-style windows. A join form first, then the room in the main window (chat, who's playing
     * what, the playlist) with the player in a window of its own.
     */
    val classicMode: Boolean = false,
    /**
     * Desktop only, with [classicMode]: closing either the room window or the player window quits, like Syncplay
     * (default on). Off, closing one only hides it while the other stays, and the other brings it back.
     */
    val classicCloseTogether: Boolean = true,
    /**
     * Desktop only, with [classicMode]: the room window's layout. On (default), Playlist column: who's playing what
     * above the chat on the left, the shared playlist down the whole right side. Off, Syncplay style: the chat on the
     * left, who's playing what above the playlist on the right.
     */
    val classicPlaylistColumn: Boolean = true,
    /** Desktop only: where the room window's panel dividers were dragged to, per layout (see ClassicSplits). */
    val classicSplits: String = "",
    /**
     * Client-side "Enable voice" master switch (default on). Off fully disables room voice:
     * no join, capture, remote audio, sounds, or voice UI. Preference key `voice_chat` unchanged.
     */
    val voiceChat: Boolean = true,
    /**
     * When on (default), join voice automatically on entering a room that offers it.
     * When off, stay out until the user taps Join voice. Still respects [voiceChat] and the server toggle.
     */
    val voiceAutoJoin: Boolean = true,
    /**
     * When on (default), entering a room that was empty before joining doesn't connect voice
     * until someone else connects to the room. When off, voice connects immediately even if
     * the room is empty.
     */
    val voiceWaitToJoinEmptyRoom: Boolean = true,
    /**
     * Noise suppression mode for voice capture ([VoiceNoiseMode.OFF], [VoiceNoiseMode.STANDARD],
     * or [VoiceNoiseMode.AI] DeepFilterNet3, default AI).
     */
    val voiceNoiseMode: VoiceNoiseMode = VoiceNoiseMode.AI,
    /**
     * Capture noise suppression (default on): WebRTC/platform NS on lobby voice (or spectral NS on
     * legacy relay). Mutually exclusive with [voiceAiNoiseSuppression] when AI NS is active.
     */
    val voiceNoiseSuppression: Boolean = voiceNoiseMode != VoiceNoiseMode.OFF,
    /**
     * Capture echo cancellation (default on): WebRTC AEC3 with playback reference on desktop,
     * Android platform AcousticEchoCanceler on Android/TV.
     */
    val voiceEchoCancellation: Boolean = true,
    /**
     * Capture automatic gain control (default on): WebRTC digital adaptive AGC on desktop,
     * Android platform AutomaticGainControl on Android/TV.
     */
    val voiceAgc: Boolean = true,
    /**
     * Client-side AI noise suppression via DeepFilterNet3 (default on). When on, replaces
     * WebRTC/platform noise suppression (mutually exclusive); AEC and AGC stay governed by their own toggles.
     */
    val voiceAiNoiseSuppression: Boolean = voiceNoiseMode == VoiceNoiseMode.AI,
    /**
     * Preferred Opus bitrate for lobby voice in bps (32_000..128_000, default 128_000).
     * Clamps/negotiates against the server relay cap on connect.
     */
    val voiceBitrate: Int = 128_000,
    /**
     * Stereo voice mode for the lobby voice path (default on = stereo).
     * Falls back cleanly to mono on the legacy relay or with older clients.
     */
    val voiceStereo: Boolean = true,
    /**
     * When on (default), mute the mic when playback starts or resumes.
     * Independent of [voiceAutoUnmuteWhenPaused].
     */
    val voiceAutoMuteWhenPlaying: Boolean = true,
    /**
     * When on (default), unmute the mic when playback pauses — but only if auto-mute
     * (or an equivalent auto path) muted it; never overrides a mute the user set themselves.
     */
    val voiceAutoUnmuteWhenPaused: Boolean = true,
    /** How we send mic audio: open mic with VAD, or push-to-talk (TV is always toggle). */
    val voiceTalkMode: VoiceTalkMode = VoiceTalkMode.OPEN_MIC,
    /** Local mic gain for voice (0–2, 1 = unity). */
    val voiceInputGain: Float = 1f,
    /** Playback gain for others' voice (0–2, 1 = unity). */
    val voiceOutputGain: Float = 1f,
    /** Platform mic device id; empty means the default. */
    val voiceInputDeviceId: String = "",
    /** Platform output device id for voice; empty means the default. */
    val voiceOutputDeviceId: String = "",
    /** Play a short sound when someone joins or leaves voice. */
    val voiceJoinLeaveSounds: Boolean = true,
    /** Volume of join/leave sounds (0–1). */
    val voiceJoinLeaveVolume: Float = 0.5f,
    /**
     * Per Syncplay username: local voice mute and volume. Persists across reconnects.
     * Separate from chat block.
     */
    val voicePeerPrefs: Map<String, VoicePeerPrefs> = emptyMap(),
    /** TV: the one-time “how to talk” mic hint has been shown. */
    val voiceTvMicHintShown: Boolean = false,
    /** TV: friendly label of a remote key that successfully toggled the mic, when known. */
    val voiceTvRemoteKeyLabel: String = "",
    /** The look: one of com.yarmiplaytv.ui.theme.AppTheme's keys, e.g. "lilac", "dark", "light" or "system". */
    val theme: String = "lilac",
    /** A short name under the icon-only buttons (player bar, menu tabs, playlist tools); off leaves just the icons. Starts off; Advanced mode turns it on with the other extras. */
    val iconLabels: Boolean = false,
    /** Shared playlist entries on one short line each; off gives each entry more room (and the thumbnail on desktop). */
    val compactPlaylist: Boolean = true,
    /**
     * Phone, tablet and desktop navigation. Off leaves Home, Library, Room and Settings.
     * Desktop starts with Player on the side list; phone, tablet and TV start with it off.
     * Playback still opens the player, and the now-playing bar does too.
     */
    val showPlayerTab: Boolean = false,
    /**
     * Desktop side list. Off (the default) puts Playlist, Chat and Room there as separate items while in a room.
     * On folds them back into one Room item, which then shows the three sections together.
     */
    val mergeRoomSidebar: Boolean = false,
    /** The user agreed to the community rules, asked once before the first room join. */
    val acceptedRoomRules: Boolean = false,
    /** The name YarmiplayServerTV hosts see when approving this device; empty uses the platform's. */
    val deviceName: String = "",
    /** Add the Jellyfin a YarmiplayServerTV host shares with their room. */
    val addSharedServers: Boolean = true,
    /** Offer the room's YarmiplayServerTV file relay the playlist files in this device's media folders. */
    val shareFiles: Boolean = true,
    /** Folder URI that saved copies of relayed files go to; empty asks where each time. */
    val downloadDirectory: String = "",
    /** Folder URI that screenshots are saved to without asking; empty uses the platform's Pictures/Comfyplay. */
    val screenshotDirectory: String = "",
    /** The screenshot button's file format: "png" (lossless, the default) or "jpg" (smaller files). */
    val screenshotFormat: String = "png",
    /** What each Syncplay server ("host:port") turned out to be when last joined. */
    val knownServers: Map<String, KnownServer> = emptyMap(),
    /** The signed-in MyAnimeList account; null when signed out. */
    val mal: MalAccount? = null,
    /** Update the MyAnimeList list when an episode has been watched. */
    val malAutoUpdate: Boolean = true,
    /** Ask before each MyAnimeList update instead of updating and offering Undo. */
    val malAskFirst: Boolean = false,
    /** Shows matched to a MyAnimeList entry by hand (or surely), by [MalTracking.mappingKey]. */
    val malMappings: Map<String, MalMapping> = emptyMap(),
    /** Shows ([com.yarmiplaytv.media.EpisodeInfo.seriesKey]) never tracked on MyAnimeList. */
    val malIgnored: Set<String> = emptySet(),
    /** The shows' names for [malIgnored], to list them. */
    val malIgnoredNames: Map<String, String> = emptyMap(),
    /** MyAnimeList updates that couldn't be sent yet (offline, or MyAnimeList busy). */
    val malQueue: List<MalQueued> = emptyList(),
    /** Optional OpenSubtitles.com account token for higher daily subtitle download limits. */
    val openSubtitlesAccount: OpenSubtitlesAccount? = null,
    /** Pre-download upcoming playlist entries in the background on Wi-Fi / Ethernet (default: on). */
    val preDownloadPlaylistWifi: Boolean = true,
    /** Also pre-download upcoming playlist entries on mobile data / metered networks (default: off). */
    val preDownloadPlaylistMobile: Boolean = false,
    /** Pre-download cache cap in GiB (clamped to half of usable free space). */
    val preDownloadCacheGb: Int = 4,
    /** The signed-in AniList account; null when signed out. */
    val anilist: AniListAccount? = null,
    /** Update AniList automatically when an episode is 90% watched. */
    val anilistAutoUpdate: Boolean = true,
    /** Ask before each AniList update instead of updating and offering Undo. */
    val anilistAskFirst: Boolean = false,
    /** Shows matched to an AniList entry by hand (or surely). */
    val anilistMappings: Map<String, MalMapping> = emptyMap(),
    /** Shows never tracked on AniList. */
    val anilistIgnored: Set<String> = emptySet(),
    val anilistIgnoredNames: Map<String, String> = emptyMap(),
    /** AniList updates waiting to be sent (offline or rate-limited). */
    val anilistQueue: List<AniListQueued> = emptyList(),
    /** Saved rooms (chosen by the user) first, then the rooms joined recently. */
    val savedRooms: List<SavedRoom> = emptyList(),
    /**
     * Windows desktop Skiko renderer. Read before the first window; a change applies on the next launch.
     * Android, macOS and Linux keep this at [WindowsRenderer.OPENGL] and never apply it.
     * A saved "auto" or "on" from 3.4.6 is read as OpenGL; "off" is Direct3D.
     */
    val windowsRenderer: WindowsRenderer = WindowsRenderer.OPENGL,
)


/** What a Syncplay server was last time: a YarmiplayServerTV (with its id and access mode) or a stock one. */
data class KnownServer(
    val yarmiplay: Boolean,
    /** The server's id from its device challenge; this device has a key for it. */
    val serverId: String = "",
    /** `open`, `password` or `approved`. */
    val access: String = "",
    /** The name on the server's TLS certificate, when it has one. */
    val tlsName: String? = null,
    /** The server's own addresses inside its network (`ip:port`), tried at home. */
    val lanAddresses: List<String> = emptyList(),
)

/**
 * The `sp_known_servers` format: one server per line, tab-separated: `host:port`, kind, id, access, then (since
 * 1.7.7) the certificate's name and the space-separated LAN addresses. Older lines without those still parse.
 */
internal object KnownServers {
    fun decode(text: String): Map<String, KnownServer> = text.lines().mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 4 || f[0].isEmpty()) return@mapNotNull null
        f[0] to KnownServer(
            yarmiplay = f[1] == "yarmiplay",
            serverId = f[2],
            access = f[3],
            tlsName = f.getOrNull(4)?.takeIf { it.isNotEmpty() },
            lanAddresses = f.getOrNull(5)?.split(' ')?.filter { it.isNotEmpty() }.orEmpty(),
        )
    }.toMap()

    fun encode(map: Map<String, KnownServer>): String = map.entries.joinToString("\n") { (server, k) ->
        listOf(server, if (k.yarmiplay) "yarmiplay" else "syncplay", k.serverId, k.access, k.tlsName.orEmpty(), k.lanAddresses.joinToString(" "))
            .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }
    }
}

private val malMappingsSerializer = MapSerializer(String.serializer(), MalMapping.serializer())
private val malQueueSerializer = ListSerializer(MalQueued.serializer())
private val anilistQueueSerializer = ListSerializer(AniListQueued.serializer())
private val voicePeerPrefsSerializer = MapSerializer(String.serializer(), VoicePeerPrefs.serializer())

class SettingsStore(
    private val dataStore: DataStore<Preferences>,
    val isTv: Boolean = DevicePlatform.isTv,
    val isDesktop: Boolean = false,
) {
    private object Keys {
        val host = stringPreferencesKey("sp_host")
        val port = intPreferencesKey("sp_port")
        val username = stringPreferencesKey("sp_username")
        val room = stringPreferencesKey("sp_room")
        val password = stringPreferencesKey("sp_password")
        val tls = booleanPreferencesKey("sp_tls")
        val autoConnect = booleanPreferencesKey("sp_auto_connect")

        val rewind = booleanPreferencesKey("sync_rewind")
        val slowdown = booleanPreferencesKey("sync_slowdown")
        val unpause = stringPreferencesKey("sync_unpause_mode")
        val readyAtStart = booleanPreferencesKey("sync_ready_at_start")
        val autoReady = booleanPreferencesKey("sync_auto_ready")
        val sharedPlaylists = booleanPreferencesKey("sync_shared_playlists")
        val loopPlaylist = booleanPreferencesKey("sync_loop_playlist")
        val loopSingleFile = booleanPreferencesKey("sync_loop_single_file")
        val trustedDomains = stringPreferencesKey("trusted_domains")
        val onlyTrusted = booleanPreferencesKey("only_trusted_domains")
        val autosavePlaylists = booleanPreferencesKey("autosave_playlists")
        val instantAddToPlaylist = booleanPreferencesKey("instant_add_to_playlist")
        val instantPlayAfterAdd = booleanPreferencesKey("instant_play_after_add")
        val checkForUpdates = booleanPreferencesKey("update_check")
        val installUpdatesOnLaunch = booleanPreferencesKey("update_install_on_launch")
        val dismissedUpdate = stringPreferencesKey("update_dismissed")
        val lastSeenVersion = stringPreferencesKey("last_seen_version")
        val showRoomChat = booleanPreferencesKey("chat_show")
        val syncplayPlainText = booleanPreferencesKey("syncplay_plain_text")
        val chatOnVideo = booleanPreferencesKey("chat_on_video")
        val classicMode = booleanPreferencesKey("classic_mode")
        val classicCloseTogether = booleanPreferencesKey("classic_close_together")
        val classicPlaylistColumn = booleanPreferencesKey("classic_playlist_column")
        val classicSplits = stringPreferencesKey("classic_splits")
        val windowsRenderer = stringPreferencesKey("windows_renderer")
        val voiceChat = booleanPreferencesKey("voice_chat")
        val voiceAutoJoin = booleanPreferencesKey("voice_auto_join")
        val voiceWaitToJoinEmptyRoom = booleanPreferencesKey("voice_wait_to_join_empty_room")
        val voiceNoiseMode = stringPreferencesKey("voice_noise_mode")
        val voiceNoiseSuppression = booleanPreferencesKey("voice_noise_suppression")
        val voiceEchoCancellation = booleanPreferencesKey("voice_echo_cancellation")
        val voiceAgc = booleanPreferencesKey("voice_agc")
        val voiceAiNoiseSuppression = booleanPreferencesKey("voice_ai_noise_suppression")
        val voiceBitrate = intPreferencesKey("voice_bitrate")
        val voiceStereo = booleanPreferencesKey("voice_stereo")
        val voiceAutoMuteWhenPlaying = booleanPreferencesKey("voice_auto_mute_when_playing")
        val voiceAutoUnmuteWhenPaused = booleanPreferencesKey("voice_auto_unmute_when_paused")
        val voiceTalkMode = stringPreferencesKey("voice_talk_mode")
        val voiceInputGain = floatPreferencesKey("voice_input_gain")
        val voiceOutputGain = floatPreferencesKey("voice_output_gain")
        val voiceInputDeviceId = stringPreferencesKey("voice_input_device")
        val voiceOutputDeviceId = stringPreferencesKey("voice_output_device")
        val voiceJoinLeaveSounds = booleanPreferencesKey("voice_join_leave_sounds")
        val voiceJoinLeaveVolume = floatPreferencesKey("voice_join_leave_volume")
        val voicePeerPrefs = stringPreferencesKey("voice_peer_prefs")
        val voiceTvMicHintShown = booleanPreferencesKey("voice_tv_mic_hint_shown")
        val voiceTvRemoteKeyLabel = stringPreferencesKey("voice_tv_remote_key_label")
        val theme = stringPreferencesKey("app_theme")
        val themeDefaultMigrated = booleanPreferencesKey("theme_default_migrated")
        val iconLabels = booleanPreferencesKey("icon_labels")
        val compactPlaylist = booleanPreferencesKey("compact_playlist")
        val showPlayerTab = booleanPreferencesKey("show_player_tab")
        val mergeRoomSidebar = booleanPreferencesKey("merge_room_sidebar")
        val acceptedRoomRules = booleanPreferencesKey("room_rules_accepted")
        /** Followed by "host:port/room"; the value is the playlist, one entry per line. */
        const val ROOM_PLAYLIST_PREFIX = "room_playlist:"
        fun roomPlaylist(key: String) = stringPreferencesKey(ROOM_PLAYLIST_PREFIX + key)
        const val ROOM_PASSWORD_PREFIX = "room_password:"
        fun roomPassword(key: String) = stringPreferencesKey(ROOM_PASSWORD_PREFIX + key)
        const val SEEK_POSITION_PREFIX = "seek_pos:"
        fun seekPosition(fileName: String) = doublePreferencesKey(SEEK_POSITION_PREFIX + fileName.lowercase())

        val hwdec = booleanPreferencesKey("pb_hwdec")
        val hdmiPassthrough = booleanPreferencesKey("pb_hdmi_passthrough")
        val pip = booleanPreferencesKey("pb_pip")
        val stayConnectedMinimized = booleanPreferencesKey("stay_connected_minimized")
        val alang = stringPreferencesKey("pb_alang")
        val slang = stringPreferencesKey("pb_slang")
        val seekStep = intPreferencesKey("pb_seek_step")
        val controlsHide = intPreferencesKey("pb_controls_hide")
        val tvPlayerScale = floatPreferencesKey("tv_player_scale")
        val autoSkipAlone = booleanPreferencesKey("pb_auto_skip")
        val skipButton = booleanPreferencesKey("pb_skip_button")
        val detectSkips = booleanPreferencesKey("pb_detect_skips")
        val detectAnyNetwork = booleanPreferencesKey("pb_detect_any_network")
        val subScale = doublePreferencesKey("pb_sub_scale")
        val subOverride = stringPreferencesKey("pb_sub_override")
        val lowEndPerformance = booleanPreferencesKey("pb_low_end")
        val showPlaybackStats = booleanPreferencesKey("pb_show_stats")
        val showSeekButtons = booleanPreferencesKey("pb_show_seek_buttons")
        val showScreenshotButton = booleanPreferencesKey("pb_show_screenshot_button")
        val showDownloadButton = booleanPreferencesKey("pb_show_download_button")
        val showHideControlsButton = booleanPreferencesKey("pb_show_hide_controls")
        val showPipButton = booleanPreferencesKey("pb_show_pip_button")
        val showReadyOnPlayer = booleanPreferencesKey("pb_show_ready_on_player")
        val showVoiceOnPlayer = booleanPreferencesKey("pb_show_voice_on_player")
        val simpleMode = booleanPreferencesKey("pb_simple_mode")
        val chromeMigrated = booleanPreferencesKey("pb_chrome_v2")
        val showPrevNextButtons = booleanPreferencesKey("pb_show_prev_next")
        val showRoomStatus = booleanPreferencesKey("pb_show_room_status")
        val labelBackground = booleanPreferencesKey("pb_label_background")
        val debugMode = booleanPreferencesKey("pb_debug_mode")
        val onlineSubtitlesSearch = booleanPreferencesKey("pb_online_subs")
        val onlineSubtitlesLanguage = stringPreferencesKey("pb_online_subs_lang")
        val openSubtitlesAccount = stringPreferencesKey("opensubtitles_account")
        val preDownloadWifi = booleanPreferencesKey("predownload_wifi")
        val preDownloadMobile = booleanPreferencesKey("predownload_mobile")
        val preDownloadCacheGb = intPreferencesKey("predownload_cache_gb")

        /** JSON lists of [JellyfinSession] and [PlexSession]. */
        val jfServers = stringPreferencesKey("jf_servers")
        val pxServers = stringPreferencesKey("px_servers")

        // Single-server keys from before several servers were supported; read once, removed on the next save.
        val jfUrl = stringPreferencesKey("jf_url")
        val jfServerName = stringPreferencesKey("jf_server_name")
        val jfServerId = stringPreferencesKey("jf_server_id")
        val jfUserId = stringPreferencesKey("jf_user_id")
        val jfUserName = stringPreferencesKey("jf_user_name")
        val jfToken = stringPreferencesKey("jf_token")
        val jfLastUrl = stringPreferencesKey("jf_last_url")

        val pxUrl = stringPreferencesKey("px_url")
        val pxServerName = stringPreferencesKey("px_server_name")
        val pxMachineId = stringPreferencesKey("px_machine_id")
        val pxUserName = stringPreferencesKey("px_user_name")
        val pxServerToken = stringPreferencesKey("px_server_token")
        val pxAccountToken = stringPreferencesKey("px_account_token")

        val preferredServer = stringPreferencesKey("preferred_server")
        val reportPlayback = booleanPreferencesKey("report_playback")

        val deviceId = stringPreferencesKey("device_id")
        val localFolders = stringPreferencesKey("local_folders")
        val networkLocations = stringPreferencesKey("network_locations")

        val deviceName = stringPreferencesKey("device_name")
        val addSharedServers = booleanPreferencesKey("add_shared_servers")
        val shareFiles = booleanPreferencesKey("share_files")
        val downloadDirectory = stringPreferencesKey("download_directory")
        val screenshotDirectory = stringPreferencesKey("screenshot_directory")
        val screenshotFormat = stringPreferencesKey("screenshot_format")
        /** One [KnownServer] per line: "host:port", "yarmiplay" or "syncplay", server id and access, tab-separated. */
        val knownServers = stringPreferencesKey("sp_known_servers")
        val malAccount = stringPreferencesKey("mal_account")
        val malAuto = booleanPreferencesKey("mal_auto")
        val malAsk = booleanPreferencesKey("mal_ask")
        val malMappings = stringPreferencesKey("mal_mappings")
        val malIgnored = stringSetPreferencesKey("mal_ignored")
        val malIgnoredNames = stringSetPreferencesKey("mal_ignored_names")
        val malQueue = stringPreferencesKey("mal_queue")
        val savedRooms = stringPreferencesKey("sp_saved_rooms")
        val savedPlaylists = stringPreferencesKey("saved_playlists")
        val malKeys = listOf(malAccount, malAuto, malAsk, malMappings, malIgnored, malIgnoredNames, malQueue)
        val anilistAccount = stringPreferencesKey("al_account")
        val anilistAuto = booleanPreferencesKey("al_auto")
        val anilistAsk = booleanPreferencesKey("al_ask")
        val anilistMappings = stringPreferencesKey("al_mappings")
        val anilistIgnored = stringSetPreferencesKey("al_ignored")
        val anilistIgnoredNames = stringSetPreferencesKey("al_ignored_names")
        val anilistQueue = stringPreferencesKey("al_queue")
        val anilistKeys = listOf(anilistAccount, anilistAuto, anilistAsk, anilistMappings, anilistIgnored, anilistIgnoredNames, anilistQueue)
    }

    /**
     * The settings, decoded off the main thread: every write (a playback position every few seconds too) makes the
     * store emit again, and decoding all of them is too much work for the UI thread. Unchanged settings aren't
     * emitted again.
     */
    val settings: Flow<AppSettings> = dataStore.data.map(::read).distinctUntilChanged().flowOn(Dispatchers.Default)

    suspend fun current(): AppSettings = settings.first()

    /**
     * Lilac is the default for a fresh install only. An existing install that never saved a theme
     * is pinned to Dark before [deviceId] or any other startup write. Idempotent.
     */
    suspend fun pinThemeForExistingInstall() {
        dataStore.edit { prefs ->
            if (prefs[Keys.themeDefaultMigrated] == true) return@edit
            val hadOtherSettings = prefs.asMap().keys.any { it.name != Keys.themeDefaultMigrated.name }
            if (prefs[Keys.theme] == null && hadOtherSettings) {
                prefs[Keys.theme] = "dark"
            }
            prefs[Keys.themeDefaultMigrated] = true
        }
    }

    private fun read(p: Preferences): AppSettings {
        val defaults = AppSettings(
            playback = PlaybackPrefs(
                pictureInPicture = !isTv,
                stayConnectedMinimized = !isTv,
                showSeekButtons = false,
                showScreenshotButton = false,
                showDownloadButton = false,
                showHideControlsButton = false,
                showPipButton = false,
                showReadyOnPlayer = !isDesktop,
                showVoiceOnPlayer = !isDesktop,
                simpleMode = true,
                showPrevNextButtons = !isDesktop,
            ),
            showPlayerTab = isDesktop,
            iconLabels = false,
        )
        val chrome = migratedPlayerChrome(p, defaults)
        val jellyfinServers = (p[Keys.jfServers]?.let { decode(it, jellyfinList) } ?: listOfNotNull(legacyJellyfin(p)))
            .map { JellyfinClient.migratePreferHttps(it) }
        val plexServers = p[Keys.pxServers]?.let { decode(it, plexList) } ?: listOfNotNull(legacyPlex(p))
        val preferredRaw = when (val saved = p[Keys.preferredServer] ?: "") {
            JellyfinSource.KIND -> jellyfinServers.firstOrNull()?.let(JellyfinSource::keyOf) ?: ""
            PlexSource.KIND -> plexServers.firstOrNull()?.let(PlexSource::keyOf) ?: ""
            else -> saved
        }
        // 2.8.7+: Jellyfin keys are by URL; rewrite preferred / MAL keys still stored as jellyfin:<ServerId>.
        val preferred = JellyfinSource.migrateStoredKey(preferredRaw, jellyfinServers)
        val malMappingsRaw = p[Keys.malMappings]?.let { runCatching { json.decodeFromString(malMappingsSerializer, it) }.getOrNull() } ?: emptyMap()
        val malIgnoredRaw = p[Keys.malIgnored] ?: emptySet()
        val malIgnoredNamesRaw = p[Keys.malIgnoredNames]?.associate { it.substringBefore('\t') to it.substringAfter('\t', "") } ?: emptyMap()
        val malMappings = malMappingsRaw.mapKeys { (k, _) -> JellyfinSource.migrateStoredKey(k, jellyfinServers) }
        val malIgnored = malIgnoredRaw.map { JellyfinSource.migrateStoredKey(it, jellyfinServers) }.toSet()
        val malIgnoredNames = malIgnoredNamesRaw.mapKeys { (k, _) -> JellyfinSource.migrateStoredKey(k, jellyfinServers) }
        return AppSettings(
            syncplay = SyncplayProfile(
                host = p[Keys.host] ?: defaults.syncplay.host,
                port = p[Keys.port] ?: defaults.syncplay.port,
                username = p[Keys.username] ?: "",
                room = p[Keys.room] ?: "",
                password = p[Keys.password] ?: "",
                useTls = p[Keys.tls] ?: true,
            ),
            autoConnect = p[Keys.autoConnect] ?: false,
            sync = SyncSettings(
                rewindOnDesync = p[Keys.rewind] ?: true,
                slowOnDesync = p[Keys.slowdown] ?: true,
                unpauseMode = p[Keys.unpause]?.let { runCatching { UnpauseMode.valueOf(it) }.getOrNull() } ?: UnpauseMode.IF_OTHERS_READY,
                readyAtStart = p[Keys.readyAtStart] ?: false,
                sharedPlaylists = p[Keys.sharedPlaylists] ?: true,
                loopPlaylist = p[Keys.loopPlaylist] ?: false,
                loopSingleFile = p[Keys.loopSingleFile] ?: false,
            ),
            autoReadyOnLoad = p[Keys.autoReady] ?: true,
            playback = PlaybackPrefs(
                hardwareDecoding = p[Keys.hwdec] ?: true,
                hdmiPassthrough = p[Keys.hdmiPassthrough] ?: true,
                pictureInPicture = p[Keys.pip] ?: !isTv,
                stayConnectedMinimized = p[Keys.stayConnectedMinimized] ?: !isTv,
                audioLanguages = p[Keys.alang] ?: defaults.playback.audioLanguages,
                subtitleLanguages = p[Keys.slang] ?: defaults.playback.subtitleLanguages,
                seekStepSeconds = p[Keys.seekStep] ?: 10,
                controlsHideSeconds = p[Keys.controlsHide] ?: defaults.playback.controlsHideSeconds,
                tvPlayerScale = p[Keys.tvPlayerScale] ?: defaults.playback.tvPlayerScale,
                autoSkipAlone = p[Keys.autoSkipAlone] ?: defaults.playback.autoSkipAlone,
                showSkipButton = p[Keys.skipButton] ?: defaults.playback.showSkipButton,
                detectSkips = p[Keys.detectSkips] ?: defaults.playback.detectSkips,
                detectOnAnyNetwork = p[Keys.detectAnyNetwork] ?: defaults.playback.detectOnAnyNetwork,
                subtitleScale = p[Keys.subScale] ?: defaults.playback.subtitleScale,
                subtitleOverride = p[Keys.subOverride]?.let { runCatching { SubtitleStyleOverride.valueOf(it) }.getOrNull() }
                    ?: defaults.playback.subtitleOverride,
                lowEndPerformance = p[Keys.lowEndPerformance] ?: false,
                showPlaybackStats = p[Keys.showPlaybackStats] ?: false,
                showSeekButtons = chrome.showSeekButtons,
                showScreenshotButton = chrome.showScreenshotButton,
                showDownloadButton = chrome.showDownloadButton,
                showHideControlsButton = chrome.showHideControlsButton,
                showPipButton = chrome.showPipButton,
                showReadyOnPlayer = p[Keys.showReadyOnPlayer] ?: defaults.playback.showReadyOnPlayer,
                showVoiceOnPlayer = p[Keys.showVoiceOnPlayer] ?: defaults.playback.showVoiceOnPlayer,
                simpleMode = chrome.simpleMode,
                showPrevNextButtons = chrome.showPrevNextButtons,
                showRoomStatus = p[Keys.showRoomStatus] ?: false,
                labelBackground = p[Keys.labelBackground] ?: false,
                debugMode = p[Keys.debugMode] ?: false,
                onlineSubtitlesSearch = p[Keys.onlineSubtitlesSearch] ?: false,
                onlineSubtitlesLanguage = p[Keys.onlineSubtitlesLanguage]?.takeIf { it.isNotBlank() } ?: SubtitleLanguages.DEFAULT,
            ),
            jellyfinServers = jellyfinServers,
            lastJellyfinUrl = p[Keys.jfLastUrl] ?: "",
            plexServers = plexServers,
            preferredServer = preferred,
            reportPlayback = p[Keys.reportPlayback] ?: true,
            localFolders = p[Keys.localFolders]?.split('\n')?.filter { it.isNotBlank() } ?: emptyList(),
            trustedDomains = p[Keys.trustedDomains]?.split('\n')?.filter { it.isNotBlank() } ?: defaults.trustedDomains,
            onlySwitchToTrustedDomains = p[Keys.onlyTrusted] ?: true,
            autosavePlaylists = p[Keys.autosavePlaylists] ?: true,
            instantAddToPlaylist = p[Keys.instantAddToPlaylist] ?: false,
            instantPlayAfterAdd = p[Keys.instantPlayAfterAdd] ?: false,
            checkForUpdates = p[Keys.checkForUpdates] ?: true,
            installUpdatesOnLaunch = p[Keys.installUpdatesOnLaunch] ?: false,
            dismissedUpdate = p[Keys.dismissedUpdate] ?: "",
            lastSeenVersion = p[Keys.lastSeenVersion] ?: if (p.asMap().isEmpty()) "" else USED_BEFORE_WHATS_NEW,
            showRoomChat = p[Keys.showRoomChat] ?: true,
            syncplayPlainText = p[Keys.syncplayPlainText] ?: false,
            chatOnVideo = p[Keys.chatOnVideo] ?: false,
            classicMode = p[Keys.classicMode] ?: false,
            classicCloseTogether = p[Keys.classicCloseTogether] ?: true,
            classicPlaylistColumn = p[Keys.classicPlaylistColumn] ?: true,
            classicSplits = p[Keys.classicSplits] ?: "",
            voiceChat = p[Keys.voiceChat] ?: true,
            voiceAutoJoin = p[Keys.voiceAutoJoin] ?: true,
            voiceWaitToJoinEmptyRoom = p[Keys.voiceWaitToJoinEmptyRoom] ?: true,
            voiceNoiseMode = run {
                val savedMode = p[Keys.voiceNoiseMode]?.let { runCatching { VoiceNoiseMode.valueOf(it) }.getOrNull() }
                if (savedMode != null) return@run savedMode
                val savedAi = p[Keys.voiceAiNoiseSuppression]
                val savedNs = p[Keys.voiceNoiseSuppression]
                when {
                    savedAi == true -> VoiceNoiseMode.AI
                    savedNs == false -> VoiceNoiseMode.OFF
                    savedNs == true -> VoiceNoiseMode.STANDARD
                    else -> VoiceNoiseMode.AI
                }
            },
            voiceNoiseSuppression = run {
                val savedMode = p[Keys.voiceNoiseMode]?.let { runCatching { VoiceNoiseMode.valueOf(it) }.getOrNull() }
                if (savedMode != null) savedMode != VoiceNoiseMode.OFF
                else {
                    val savedNs = p[Keys.voiceNoiseSuppression]
                    val savedAi = p[Keys.voiceAiNoiseSuppression]
                    if (savedNs == false) false else true
                }
            },
            voiceEchoCancellation = p[Keys.voiceEchoCancellation] ?: true,
            voiceAgc = p[Keys.voiceAgc] ?: true,
            voiceAiNoiseSuppression = run {
                val savedMode = p[Keys.voiceNoiseMode]?.let { runCatching { VoiceNoiseMode.valueOf(it) }.getOrNull() }
                if (savedMode != null) savedMode == VoiceNoiseMode.AI
                else {
                    val savedAi = p[Keys.voiceAiNoiseSuppression]
                    val savedNs = p[Keys.voiceNoiseSuppression]
                    if (savedAi != null) savedAi
                    else if (savedNs == false || savedNs == true) false
                    else true
                }
            },
            voiceBitrate = (p[Keys.voiceBitrate] ?: 128_000).coerceIn(24_000, 128_000),
            voiceStereo = p[Keys.voiceStereo] ?: true,
            voiceAutoMuteWhenPlaying = p[Keys.voiceAutoMuteWhenPlaying] ?: true,
            voiceAutoUnmuteWhenPaused = p[Keys.voiceAutoUnmuteWhenPaused] ?: true,
            voiceTalkMode = p[Keys.voiceTalkMode]?.let { runCatching { VoiceTalkMode.valueOf(it) }.getOrNull() } ?: VoiceTalkMode.OPEN_MIC,
            voiceInputGain = p[Keys.voiceInputGain] ?: 1f,
            voiceOutputGain = p[Keys.voiceOutputGain] ?: 1f,
            voiceInputDeviceId = p[Keys.voiceInputDeviceId] ?: "",
            voiceOutputDeviceId = p[Keys.voiceOutputDeviceId] ?: "",
            voiceJoinLeaveSounds = p[Keys.voiceJoinLeaveSounds] ?: true,
            voiceJoinLeaveVolume = p[Keys.voiceJoinLeaveVolume] ?: 0.5f,
            voicePeerPrefs = p[Keys.voicePeerPrefs]?.let { runCatching { json.decodeFromString(voicePeerPrefsSerializer, it) }.getOrNull() } ?: emptyMap(),
            voiceTvMicHintShown = p[Keys.voiceTvMicHintShown] ?: false,
            voiceTvRemoteKeyLabel = p[Keys.voiceTvRemoteKeyLabel] ?: "",
            // "noire" is the previous name of Lilac. Unknown keys stay as saved; the UI falls back to Lilac.
            theme = (p[Keys.theme] ?: defaults.theme).let { if (it == "noire") "lilac" else it },
            iconLabels = chrome.iconLabels,
            compactPlaylist = p[Keys.compactPlaylist] ?: true,
            showPlayerTab = p[Keys.showPlayerTab] ?: defaults.showPlayerTab,
            mergeRoomSidebar = p[Keys.mergeRoomSidebar] ?: false,
            acceptedRoomRules = p[Keys.acceptedRoomRules] ?: false,
            deviceName = p[Keys.deviceName] ?: "",
            addSharedServers = p[Keys.addSharedServers] ?: true,
            shareFiles = p[Keys.shareFiles] ?: true,
            downloadDirectory = p[Keys.downloadDirectory] ?: "",
            screenshotDirectory = p[Keys.screenshotDirectory] ?: "",
            screenshotFormat = p[Keys.screenshotFormat]?.takeIf { it in Screenshots.FORMATS } ?: "png",
            knownServers = p[Keys.knownServers]?.let(KnownServers::decode) ?: emptyMap(),
            mal = p[Keys.malAccount]?.let { runCatching { json.decodeFromString(MalAccount.serializer(), it) }.getOrNull() },
            malAutoUpdate = p[Keys.malAuto] ?: defaults.malAutoUpdate,
            malAskFirst = p[Keys.malAsk] ?: defaults.malAskFirst,
            malMappings = malMappings,
            malIgnored = malIgnored,
            malIgnoredNames = malIgnoredNames,
            malQueue = p[Keys.malQueue]?.let { runCatching { json.decodeFromString(malQueueSerializer, it) }.getOrNull() } ?: emptyList(),
            openSubtitlesAccount = p[Keys.openSubtitlesAccount]?.let { runCatching { json.decodeFromString(OpenSubtitlesAccount.serializer(), it) }.getOrNull() },
            preDownloadPlaylistWifi = p[Keys.preDownloadWifi] ?: true,
            preDownloadPlaylistMobile = p[Keys.preDownloadMobile] ?: false,
            preDownloadCacheGb = (p[Keys.preDownloadCacheGb] ?: 4).coerceIn(1, 32),
            anilist = p[Keys.anilistAccount]?.let { runCatching { json.decodeFromString(AniListAccount.serializer(), it) }.getOrNull() },
            anilistAutoUpdate = p[Keys.anilistAuto] ?: true,
            anilistAskFirst = p[Keys.anilistAsk] ?: false,
            anilistMappings = p[Keys.anilistMappings]?.let { runCatching { json.decodeFromString(malMappingsSerializer, it) }.getOrNull() } ?: emptyMap(),
            anilistIgnored = p[Keys.anilistIgnored] ?: emptySet(),
            anilistIgnoredNames = p[Keys.anilistIgnoredNames]?.associate { it.substringBefore('\t') to it.substringAfter('\t', "") } ?: emptyMap(),
            anilistQueue = p[Keys.anilistQueue]?.let { runCatching { json.decodeFromString(anilistQueueSerializer, it) }.getOrNull() } ?: emptyList(),
            savedRooms = p[Keys.savedRooms]?.let(SavedRooms::decode) ?: emptyList(),
            windowsRenderer = WindowsRenderer.fromKey(p[Keys.windowsRenderer]),
        )
    }

    /**
     * Writes remapped Jellyfin preferred / MAL keys (ServerId → URL) back to disk once after upgrading to 2.8.7+,
     * and sets preferHttps on `http://` entries 2.9.1 may have rewritten from `https://`.
     * Safe to call every launch; no-ops when nothing needs rewriting.
     */
    suspend fun migrateJellyfinKeysIfNeeded() = dataStore.edit { prefs ->
        val loaded = prefs[Keys.jfServers]?.let { decode(it, jellyfinList) } ?: listOfNotNull(legacyJellyfin(prefs))
        if (loaded.isEmpty()) return@edit
        val jellyfin = loaded.map { JellyfinClient.migratePreferHttps(it) }
        if (jellyfin != loaded) prefs[Keys.jfServers] = json.encodeToString(jellyfinList, jellyfin)
        val preferred = prefs[Keys.preferredServer]
        if (preferred != null) {
            val migrated = JellyfinSource.migrateStoredKey(preferred, jellyfin)
            if (migrated != preferred) prefs[Keys.preferredServer] = migrated
        }
        val mappingsRaw = prefs[Keys.malMappings]?.let { runCatching { json.decodeFromString(malMappingsSerializer, it) }.getOrNull() }
        if (mappingsRaw != null) {
            val migrated = mappingsRaw.mapKeys { (k, _) -> JellyfinSource.migrateStoredKey(k, jellyfin) }
            if (migrated != mappingsRaw) prefs[Keys.malMappings] = json.encodeToString(malMappingsSerializer, migrated)
        }
        val ignoredRaw = prefs[Keys.malIgnored]
        if (ignoredRaw != null) {
            val migrated = ignoredRaw.map { JellyfinSource.migrateStoredKey(it, jellyfin) }.toSet()
            if (migrated != ignoredRaw) prefs[Keys.malIgnored] = migrated
        }
        val namesRaw = prefs[Keys.malIgnoredNames]
        if (namesRaw != null) {
            val parsed = namesRaw.associate { it.substringBefore('\t') to it.substringAfter('\t', "") }
            val migrated = parsed.mapKeys { (k, _) -> JellyfinSource.migrateStoredKey(k, jellyfin) }
            if (migrated != parsed) {
                prefs[Keys.malIgnoredNames] = migrated.map { (k, v) -> "$k\t${v.replace('\t', ' ')}" }.toSet()
            }
        }
    }

    // --- MyAnimeList: everything under mal_*, on this device only -------------------------------

    suspend fun saveMalAccount(account: MalAccount?) = dataStore.edit {
        if (account == null) it.remove(Keys.malAccount) else it[Keys.malAccount] = json.encodeToString(MalAccount.serializer(), account)
    }

    suspend fun saveMalPrefs(autoUpdate: Boolean, askFirst: Boolean) = dataStore.edit {
        it[Keys.malAuto] = autoUpdate
        it[Keys.malAsk] = askFirst
    }

    /** Remembers (or with null forgets) which entry the show [key] is. */
    suspend fun saveMalMapping(key: String, mapping: MalMapping?) = dataStore.edit {
        val map = read(it).malMappings.toMutableMap()
        if (mapping == null) map.remove(key) else map[key] = mapping
        it[Keys.malMappings] = json.encodeToString(malMappingsSerializer, map)
    }

    suspend fun clearMalMappings() = dataStore.edit { it.remove(Keys.malMappings) }

    suspend fun saveMalIgnored(seriesKeys: Set<String>, names: Map<String, String> = emptyMap()) = dataStore.edit {
        it[Keys.malIgnored] = seriesKeys
        it[Keys.malIgnoredNames] = names.filterKeys { k -> k in seriesKeys }.map { (k, v) -> "$k	${v.replace('	', ' ')}" }.toSet()
    }

    suspend fun saveMalQueue(queue: List<MalQueued>) = dataStore.edit {
        if (queue.isEmpty()) it.remove(Keys.malQueue) else it[Keys.malQueue] = json.encodeToString(malQueueSerializer, queue)
    }

    /** Signing out of MyAnimeList: deletes every MyAnimeList key (account, choices, matches and queue). */
    suspend fun clearMal() = dataStore.edit { p -> Keys.malKeys.forEach { p.remove(it) } }

    // --- Online subtitles & pre-download playlist -----------------------------------------------

    suspend fun saveOnlineSubtitlesSearch(on: Boolean) = dataStore.edit { it[Keys.onlineSubtitlesSearch] = on }

    suspend fun saveOnlineSubtitlesLanguage(lang: String) = dataStore.edit {
        it[Keys.onlineSubtitlesLanguage] = lang.trim().lowercase().ifEmpty { SubtitleLanguages.DEFAULT }
    }

    suspend fun saveOpenSubtitlesAccount(account: OpenSubtitlesAccount?) = dataStore.edit {
        if (account == null) it.remove(Keys.openSubtitlesAccount)
        else it[Keys.openSubtitlesAccount] = json.encodeToString(OpenSubtitlesAccount.serializer(), account)
    }

    suspend fun savePreDownloadPrefs(wifi: Boolean, mobile: Boolean, cacheGb: Int = 4) = dataStore.edit {
        it[Keys.preDownloadWifi] = wifi
        it[Keys.preDownloadMobile] = mobile
        it[Keys.preDownloadCacheGb] = cacheGb.coerceIn(1, 32)
    }

    // --- AniList: everything under al_*, on this device only ------------------------------------

    suspend fun saveAniListAccount(account: AniListAccount?) = dataStore.edit {
        if (account == null) it.remove(Keys.anilistAccount)
        else it[Keys.anilistAccount] = json.encodeToString(AniListAccount.serializer(), account)
    }

    suspend fun saveAniListPrefs(autoUpdate: Boolean, askFirst: Boolean) = dataStore.edit {
        it[Keys.anilistAuto] = autoUpdate
        it[Keys.anilistAsk] = askFirst
    }

    suspend fun saveAniListMapping(key: String, mapping: MalMapping?) = dataStore.edit {
        val map = read(it).anilistMappings.toMutableMap()
        if (mapping == null) map.remove(key) else map[key] = mapping
        it[Keys.anilistMappings] = json.encodeToString(malMappingsSerializer, map)
    }

    suspend fun saveAniListIgnored(seriesKeys: Set<String>, names: Map<String, String> = emptyMap()) = dataStore.edit {
        it[Keys.anilistIgnored] = seriesKeys
        it[Keys.anilistIgnoredNames] = names.filterKeys { k -> k in seriesKeys }.map { (k, v) -> "$k\t${v.replace('\t', ' ')}" }.toSet()
    }

    suspend fun saveAniListQueue(queue: List<AniListQueued>) = dataStore.edit {
        if (queue.isEmpty()) it.remove(Keys.anilistQueue)
        else it[Keys.anilistQueue] = json.encodeToString(anilistQueueSerializer, queue)
    }

    suspend fun clearAniList() = dataStore.edit { p -> Keys.anilistKeys.forEach { p.remove(it) } }


    suspend fun saveDeviceName(name: String) = dataStore.edit { it[Keys.deviceName] = name.take(60) }

    suspend fun saveAddSharedServers(on: Boolean) = dataStore.edit { it[Keys.addSharedServers] = on }

    suspend fun saveShareFiles(on: Boolean) = dataStore.edit { it[Keys.shareFiles] = on }

    /** Empty goes back to asking where to save each time. */
    suspend fun saveDownloadDirectory(uri: String) = dataStore.edit { it[Keys.downloadDirectory] = uri }

    /** Empty goes back to the default Pictures/Comfyplay. */
    suspend fun saveScreenshotDirectory(uri: String) = dataStore.edit { it[Keys.screenshotDirectory] = uri }
    suspend fun saveScreenshotFormat(format: String) = dataStore.edit { it[Keys.screenshotFormat] = format }

    /** Remembers what [server] ("host:port") is; null forgets it. */
    suspend fun saveKnownServer(server: String, known: KnownServer?) = dataStore.edit {
        val map = read(it).knownServers.toMutableMap()
        if (known == null) map.remove(server) else map[server] = known
        it[Keys.knownServers] = KnownServers.encode(map)
    }

    /** Records joining a room: a recent room, or an update of a saved one. */
    suspend fun saveRoomVisit(visit: SavedRoom) = dataStore.edit {
        it[Keys.savedRooms] = SavedRooms.encode(SavedRooms.visited(read(it).savedRooms, visit))
    }

    /** Keeps the room [key] (with [label]) among the saved rooms, or with [saved] false makes it a recent one again. */
    suspend fun setRoomSaved(key: String, saved: Boolean, label: String = "") = dataStore.edit { p ->
        val rooms = read(p).savedRooms.map { if (it.key == key) it.copy(saved = saved, label = if (saved) label.trim() else "") else it }
        p[Keys.savedRooms] = SavedRooms.encode(SavedRooms.normalize(rooms))
    }

    /** Adds [room] to the saved rooms (e.g. "Save this room" on a room not joined yet). */
    suspend fun saveRoom(room: SavedRoom) = dataStore.edit { p ->
        val rooms = read(p).savedRooms
        val kept = rooms.firstOrNull { it.key == room.key }?.let { it.copy(saved = true, label = room.label.ifBlank { it.label }, autoSkip = it.autoSkip || room.autoSkip) }
            ?: room.copy(saved = true)
        p[Keys.savedRooms] = SavedRooms.encode(SavedRooms.normalize(rooms.filterNot { it.key == room.key } + kept))
    }

    /** Remembers [on] as this device's choice for skipping openings and endings in room [key]. */
    suspend fun setRoomAutoSkip(key: String, on: Boolean) = dataStore.edit { p ->
        p[Keys.savedRooms] = SavedRooms.encode(read(p).savedRooms.map { if (it.key == key) it.copy(autoSkip = on) else it })
    }

    suspend fun forgetSavedRoom(key: String) = dataStore.edit { p ->
        p[Keys.savedRooms] = SavedRooms.encode(read(p).savedRooms.filterNot { it.key == key })
    }

    suspend fun saveSyncplay(profile: SyncplayProfile, autoConnect: Boolean? = null) {
        dataStore.edit {
            it[Keys.host] = profile.host.trim()
            it[Keys.port] = profile.port
            it[Keys.username] = profile.username.trim()
            it[Keys.room] = profile.room.trim()
            it[Keys.password] = profile.password
            it[Keys.tls] = profile.useTls
            if (autoConnect != null) it[Keys.autoConnect] = autoConnect
        }
    }

    suspend fun setAutoConnect(value: Boolean) = dataStore.edit { it[Keys.autoConnect] = value }

    suspend fun saveSync(sync: SyncSettings, autoReady: Boolean) {
        dataStore.edit {
            it[Keys.rewind] = sync.rewindOnDesync
            it[Keys.slowdown] = sync.slowOnDesync
            it[Keys.unpause] = sync.unpauseMode.name
            it[Keys.readyAtStart] = sync.readyAtStart
            it[Keys.autoReady] = autoReady
            it[Keys.sharedPlaylists] = sync.sharedPlaylists
            it[Keys.loopPlaylist] = sync.loopPlaylist
            it[Keys.loopSingleFile] = sync.loopSingleFile
        }
    }

    /** Just the playlist options of [SyncSettings], e.g. from the playlist panel's menu. */
    suspend fun savePlaylistOptions(sharedPlaylists: Boolean, loopPlaylist: Boolean, loopSingleFile: Boolean) {
        dataStore.edit {
            it[Keys.sharedPlaylists] = sharedPlaylists
            it[Keys.loopPlaylist] = loopPlaylist
            it[Keys.loopSingleFile] = loopSingleFile
        }
    }

    suspend fun saveTrustedDomains(domains: List<String>, onlySwitchToTrusted: Boolean) {
        dataStore.edit {
            it[Keys.trustedDomains] = domains.map { d -> d.trim() }.filter { d -> d.isNotEmpty() }.distinct().joinToString("\n")
            it[Keys.onlyTrusted] = onlySwitchToTrusted
        }
    }

    suspend fun saveAutosavePlaylists(on: Boolean) = dataStore.edit { it[Keys.autosavePlaylists] = on }

    suspend fun saveInstantAddToPlaylist(on: Boolean) = dataStore.edit { it[Keys.instantAddToPlaylist] = on }

    suspend fun saveInstantPlayAfterAdd(on: Boolean) = dataStore.edit { it[Keys.instantPlayAfterAdd] = on }

    val savedPlaylists: Flow<List<SavedPlaylist>> = dataStore.data.map { p ->
        val raw = p[Keys.savedPlaylists] ?: return@map emptyList()
        runCatching { json.decodeFromString(ListSerializer(SavedPlaylist.serializer()), raw) }.getOrDefault(emptyList())
    }

    suspend fun savePlaylist(name: String, entries: List<String>): SavedPlaylist {
        val cleanEntries = entries.map { it.trim() }.filter { it.isNotEmpty() }
        val cleanName = name.trim().ifEmpty { "Playlist" }
        val playlist = SavedPlaylist(
            id = "pl_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}",
            name = cleanName,
            entries = cleanEntries,
            createdAt = System.currentTimeMillis(),
        )
        dataStore.edit { p ->
            val existing = p[Keys.savedPlaylists]?.let { raw ->
                runCatching { json.decodeFromString(ListSerializer(SavedPlaylist.serializer()), raw) }.getOrNull()
            } ?: emptyList()
            val updated = listOf(playlist) + existing.filter { it.name != cleanName }
            p[Keys.savedPlaylists] = json.encodeToString(ListSerializer(SavedPlaylist.serializer()), updated)
        }
        return playlist
    }

    suspend fun deleteSavedPlaylist(id: String) {
        dataStore.edit { p ->
            val existing = p[Keys.savedPlaylists]?.let { raw ->
                runCatching { json.decodeFromString(ListSerializer(SavedPlaylist.serializer()), raw) }.getOrNull()
            } ?: emptyList()
            val updated = existing.filter { it.id != id }
            p[Keys.savedPlaylists] = json.encodeToString(ListSerializer(SavedPlaylist.serializer()), updated)
        }
    }

    suspend fun renameSavedPlaylist(id: String, name: String): Boolean {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return false
        var renamed = false
        dataStore.edit { p ->
            val existing = p[Keys.savedPlaylists]?.let { raw ->
                runCatching { json.decodeFromString(ListSerializer(SavedPlaylist.serializer()), raw) }.getOrNull()
            } ?: emptyList()
            val updated = existing.map { sp ->
                if (sp.id != id) sp else sp.copy(name = cleanName).also { renamed = true }
            }
            if (renamed) {
                p[Keys.savedPlaylists] = json.encodeToString(ListSerializer(SavedPlaylist.serializer()), updated)
            }
        }
        return renamed
    }

    suspend fun saveUpdatePrefs(check: Boolean, installOnLaunch: Boolean) = dataStore.edit {
        it[Keys.checkForUpdates] = check
        it[Keys.installUpdatesOnLaunch] = installOnLaunch
    }

    suspend fun saveDismissedUpdate(version: String) = dataStore.edit { it[Keys.dismissedUpdate] = version }

    suspend fun saveLastSeenVersion(version: String) = dataStore.edit { it[Keys.lastSeenVersion] = version }

    suspend fun saveShowRoomChat(on: Boolean) = dataStore.edit { it[Keys.showRoomChat] = on }

    suspend fun saveSyncplayPlainText(on: Boolean) = dataStore.edit { it[Keys.syncplayPlainText] = on }

    suspend fun saveChatOnVideo(on: Boolean) = dataStore.edit { it[Keys.chatOnVideo] = on }

    suspend fun saveClassicMode(on: Boolean) = dataStore.edit { it[Keys.classicMode] = on }

    suspend fun saveClassicCloseTogether(on: Boolean) = dataStore.edit { it[Keys.classicCloseTogether] = on }

    /** The desktop window layout: one window, or Syncplay-style windows with or without the playlist column. */
    suspend fun saveWindowLayout(classic: Boolean, playlistColumn: Boolean) = dataStore.edit {
        it[Keys.classicMode] = classic
        it[Keys.classicPlaylistColumn] = playlistColumn
    }

    suspend fun saveClassicPlaylistColumn(on: Boolean) = dataStore.edit { it[Keys.classicPlaylistColumn] = on }

    suspend fun saveClassicSplits(splits: String) = dataStore.edit { it[Keys.classicSplits] = splits }

    suspend fun saveWindowsRenderer(mode: WindowsRenderer) = dataStore.edit { it[Keys.windowsRenderer] = mode.key }

    suspend fun saveVoiceChat(on: Boolean) = dataStore.edit { it[Keys.voiceChat] = on }

    suspend fun saveVoiceAutoJoin(on: Boolean) = dataStore.edit { it[Keys.voiceAutoJoin] = on }

    suspend fun saveVoiceWaitToJoinEmptyRoom(on: Boolean) = dataStore.edit { it[Keys.voiceWaitToJoinEmptyRoom] = on }

    suspend fun saveVoiceNoiseMode(mode: VoiceNoiseMode) = dataStore.edit {
        it[Keys.voiceNoiseMode] = mode.name
        it[Keys.voiceNoiseSuppression] = mode != VoiceNoiseMode.OFF
        it[Keys.voiceAiNoiseSuppression] = mode == VoiceNoiseMode.AI
    }

    suspend fun saveVoiceNoiseSuppression(on: Boolean) = dataStore.edit {
        val next = if (on) VoiceNoiseMode.STANDARD else VoiceNoiseMode.OFF
        it[Keys.voiceNoiseMode] = next.name
        it[Keys.voiceNoiseSuppression] = on
        it[Keys.voiceAiNoiseSuppression] = false
    }

    suspend fun saveVoiceEchoCancellation(on: Boolean) = dataStore.edit { it[Keys.voiceEchoCancellation] = on }

    suspend fun saveVoiceAgc(on: Boolean) = dataStore.edit { it[Keys.voiceAgc] = on }

    suspend fun saveVoiceAiNoiseSuppression(on: Boolean) = dataStore.edit {
        val next = if (on) VoiceNoiseMode.AI else VoiceNoiseMode.STANDARD
        it[Keys.voiceNoiseMode] = next.name
        it[Keys.voiceNoiseSuppression] = true
        it[Keys.voiceAiNoiseSuppression] = on
    }

    suspend fun saveVoiceBitrate(bitrateBps: Int) = dataStore.edit {
        it[Keys.voiceBitrate] = bitrateBps.coerceIn(24_000, 128_000)
    }

    suspend fun saveVoiceStereo(on: Boolean) = dataStore.edit { it[Keys.voiceStereo] = on }

    suspend fun saveVoiceAutoMuteWhenPlaying(on: Boolean) = dataStore.edit { it[Keys.voiceAutoMuteWhenPlaying] = on }

    suspend fun saveVoiceAutoUnmuteWhenPaused(on: Boolean) = dataStore.edit { it[Keys.voiceAutoUnmuteWhenPaused] = on }

    suspend fun saveVoiceTalkMode(mode: VoiceTalkMode) = dataStore.edit { it[Keys.voiceTalkMode] = mode.name }

    suspend fun saveVoiceInputGain(gain: Float) = dataStore.edit { it[Keys.voiceInputGain] = gain.coerceIn(0f, 2f) }

    suspend fun saveVoiceOutputGain(gain: Float) = dataStore.edit { it[Keys.voiceOutputGain] = gain.coerceIn(0f, 2f) }

    suspend fun saveVoiceInputDeviceId(id: String) = dataStore.edit { it[Keys.voiceInputDeviceId] = id }

    suspend fun saveVoiceOutputDeviceId(id: String) = dataStore.edit { it[Keys.voiceOutputDeviceId] = id }

    suspend fun saveVoiceJoinLeaveSounds(on: Boolean) = dataStore.edit { it[Keys.voiceJoinLeaveSounds] = on }

    suspend fun saveVoiceJoinLeaveVolume(volume: Float) = dataStore.edit { it[Keys.voiceJoinLeaveVolume] = volume.coerceIn(0f, 1f) }

    suspend fun saveVoicePeerPrefs(prefs: Map<String, VoicePeerPrefs>) = dataStore.edit {
        if (prefs.isEmpty()) it.remove(Keys.voicePeerPrefs)
        else it[Keys.voicePeerPrefs] = json.encodeToString(voicePeerPrefsSerializer, prefs)
    }

    suspend fun saveVoicePeerPref(username: String, pref: VoicePeerPrefs) {
        val key = username.trim()
        if (key.isEmpty()) return
        val next = current().voicePeerPrefs.toMutableMap()
        if (!pref.muted && pref.volume == 1f) next.remove(key) else next[key] = pref
        saveVoicePeerPrefs(next)
    }

    suspend fun saveVoiceTvMicHintShown(shown: Boolean) = dataStore.edit { it[Keys.voiceTvMicHintShown] = shown }

    suspend fun saveVoiceTvRemoteKeyLabel(label: String) = dataStore.edit { it[Keys.voiceTvRemoteKeyLabel] = label }

    suspend fun saveTheme(key: String) = dataStore.edit { it[Keys.theme] = if (key == "noire") "lilac" else key }

    suspend fun saveIconLabels(on: Boolean) = dataStore.edit {
        it[Keys.iconLabels] = on
        it[Keys.chromeMigrated] = true
    }

    /**
     * Advanced mode turns rewind, forward, screenshot, download, picture-in-picture and labels under icons on or off
     * together. Previous and next stay as they are. The switch itself is derived from those extras.
     */
    suspend fun saveAdvancedMode(on: Boolean) {
        val current = current()
        savePlayback(
            current.playback.copy(
                showSeekButtons = on,
                showScreenshotButton = on,
                showDownloadButton = on,
                showPipButton = on,
                simpleMode = !on,
            ),
        )
        saveIconLabels(on)
    }

    /**
     * Older Android saves used Simple mode to hide extras even when the unused button keys still said on.
     * After this version the player reads the individual keys, so those saves are rewritten in memory.
     * A computer already stored its own button keys.
     */
    private fun migratedPlayerChrome(p: Preferences, defaults: AppSettings): MigratedPlayerChrome {
        val storedSeek = p[Keys.showSeekButtons]
        val storedScreenshot = p[Keys.showScreenshotButton]
        val storedDownload = p[Keys.showDownloadButton]
        val storedPip = p[Keys.showPipButton]
        val storedHide = p[Keys.showHideControlsButton]
        val storedPrev = p[Keys.showPrevNextButtons]
        val storedLabels = p[Keys.iconLabels]
        val storedSimple = p[Keys.simpleMode]
        val chromeMigrated = p[Keys.chromeMigrated] == true
        val extrasMissing = storedSeek == null && storedScreenshot == null && storedPip == null
        val extrasAtOldAndroidDefaults = storedSeek != false && storedScreenshot != false && storedPip != false
        val oldSimpleOn = storedSimple ?: true
        val migrateAndroid = !isDesktop && !chromeMigrated && (extrasMissing || (oldSimpleOn && extrasAtOldAndroidDefaults))
        val extrasOn = if (migrateAndroid) !oldSimpleOn else null
        val showSeekButtons = if (migrateAndroid) extrasOn!! else storedSeek ?: defaults.playback.showSeekButtons
        val showScreenshotButton = if (migrateAndroid) extrasOn!! else storedScreenshot ?: defaults.playback.showScreenshotButton
        val showPipButton = if (migrateAndroid) extrasOn!! else storedPip ?: defaults.playback.showPipButton
        val showHideControlsButton = storedHide ?: defaults.playback.showHideControlsButton
        val showPrevNextButtons = storedPrev ?: if (isDesktop) (storedSeek ?: false) else true
        val iconLabels = when {
            migrateAndroid && oldSimpleOn -> false
            storedLabels != null -> storedLabels
            !isDesktop && !chromeMigrated && !oldSimpleOn -> true
            else -> defaults.iconLabels
        }
        // Saves from before the download switch: keep Advanced mode as it was. On TV, picture-in-picture is
        // often missing, so Advanced mode there did not require that extra.
        val previousAdvanced = showSeekButtons && showScreenshotButton && iconLabels && (isTv || showPipButton)
        val showDownloadButton = storedDownload ?: previousAdvanced
        val advanced = previousAdvanced && showDownloadButton
        return MigratedPlayerChrome(
            showSeekButtons = showSeekButtons,
            showScreenshotButton = showScreenshotButton,
            showDownloadButton = showDownloadButton,
            showHideControlsButton = showHideControlsButton,
            showPipButton = showPipButton,
            showPrevNextButtons = showPrevNextButtons,
            iconLabels = iconLabels,
            simpleMode = !advanced,
        )
    }

    suspend fun saveCompactPlaylist(on: Boolean) = dataStore.edit { it[Keys.compactPlaylist] = on }

    suspend fun saveShowPlayerTab(on: Boolean) = dataStore.edit { it[Keys.showPlayerTab] = on }

    suspend fun saveMergeRoomSidebar(on: Boolean) = dataStore.edit { it[Keys.mergeRoomSidebar] = on }

    suspend fun saveAcceptedRoomRules(accepted: Boolean) = dataStore.edit { it[Keys.acceptedRoomRules] = accepted }

    /** The playlist saved for [room] ("host:port/room"), or empty. */
    suspend fun roomPlaylist(room: String): List<String> =
        dataStore.data.first()[Keys.roomPlaylist(room)]?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()

    /** Saves [room]'s playlist; an empty one forgets it. */
    suspend fun saveRoomPlaylist(room: String, files: List<String>) = dataStore.edit {
        if (files.isEmpty()) it.remove(Keys.roomPlaylist(room)) else it[Keys.roomPlaylist(room)] = files.joinToString("\n")
    }

    /** Every saved room playlist by room; with [replaceRoomPlaylists], tests put the user's back. */
    suspend fun roomPlaylists(): Map<String, List<String>> =
        dataStore.data.first().asMap().entries
            .filter { it.key.name.startsWith(Keys.ROOM_PLAYLIST_PREFIX) }
            .associate { (key, value) -> key.name.removePrefix(Keys.ROOM_PLAYLIST_PREFIX) to (value as String).split('\n').filter { it.isNotEmpty() } }

    suspend fun replaceRoomPlaylists(playlists: Map<String, List<String>>) = dataStore.edit { prefs ->
        prefs.asMap().keys.filter { it.name.startsWith(Keys.ROOM_PLAYLIST_PREFIX) }.forEach { prefs.remove(it) }
        playlists.filterValues { it.isNotEmpty() }.forEach { (room, files) -> prefs[Keys.roomPlaylist(room)] = files.joinToString("\n") }
    }

    /** Operator passwords of managed rooms by "host:port/+name:HASH", like room playlists. */
    suspend fun roomPasswords(): Map<String, String> =
        dataStore.data.first().asMap().entries
            .filter { it.key.name.startsWith(Keys.ROOM_PASSWORD_PREFIX) }
            .associate { (key, value) -> key.name.removePrefix(Keys.ROOM_PASSWORD_PREFIX) to value as String }

    /** Saves [key]'s operator password; null forgets it. */
    suspend fun saveRoomPassword(key: String, password: String?) = dataStore.edit {
        if (password.isNullOrEmpty()) it.remove(Keys.roomPassword(key)) else it[Keys.roomPassword(key)] = password
    }

    suspend fun saveSeekPosition(fileName: String, position: Double) {
        if (fileName.isBlank() || position <= 0.0) return
        dataStore.edit { it[Keys.seekPosition(fileName)] = position }
    }

    suspend fun getSeekPosition(fileName: String): Double {
        if (fileName.isBlank()) return 0.0
        return dataStore.data.first()[Keys.seekPosition(fileName)] ?: 0.0
    }

    /** Replaces every remembered position with [positions] (by file name), like [replaceRoomPlaylists]. */
    suspend fun replaceSeekPositions(positions: Map<String, Double>) = dataStore.edit { prefs ->
        prefs.asMap().keys.filter { it.name.startsWith(Keys.SEEK_POSITION_PREFIX) }.forEach { prefs.remove(it) }
        positions.filterValues { it > 0.0 }.forEach { (name, pos) -> prefs[Keys.seekPosition(name)] = pos }
    }

    suspend fun allSeekPositions(): Map<String, Double> {
        val p = dataStore.data.first()
        val result = mutableMapOf<String, Double>()
        for ((key, value) in p.asMap()) {
            if (key.name.startsWith(Keys.SEEK_POSITION_PREFIX) && value is Double) {
                val name = key.name.removePrefix(Keys.SEEK_POSITION_PREFIX)
                result[name] = value
            }
        }
        return result
    }

    suspend fun savePlayback(prefs: PlaybackPrefs) {
        dataStore.edit {
            it[Keys.hwdec] = prefs.hardwareDecoding
            it[Keys.hdmiPassthrough] = prefs.hdmiPassthrough
            it[Keys.pip] = prefs.pictureInPicture
            it[Keys.stayConnectedMinimized] = prefs.stayConnectedMinimized
            it[Keys.alang] = prefs.audioLanguages
            it[Keys.slang] = prefs.subtitleLanguages
            it[Keys.seekStep] = prefs.seekStepSeconds
            it[Keys.controlsHide] = prefs.controlsHideSeconds
            it[Keys.tvPlayerScale] = prefs.tvPlayerScale
            it[Keys.autoSkipAlone] = prefs.autoSkipAlone
            it[Keys.skipButton] = prefs.showSkipButton
            it[Keys.detectSkips] = prefs.detectSkips
            it[Keys.detectAnyNetwork] = prefs.detectOnAnyNetwork
            it[Keys.subScale] = prefs.subtitleScale
            it[Keys.subOverride] = prefs.subtitleOverride.name
            it[Keys.lowEndPerformance] = prefs.lowEndPerformance
            it[Keys.showPlaybackStats] = prefs.showPlaybackStats
            it[Keys.showSeekButtons] = prefs.showSeekButtons
            it[Keys.showScreenshotButton] = prefs.showScreenshotButton
            it[Keys.showDownloadButton] = prefs.showDownloadButton
            it[Keys.showHideControlsButton] = prefs.showHideControlsButton
            it[Keys.showPipButton] = prefs.showPipButton
            it[Keys.showReadyOnPlayer] = prefs.showReadyOnPlayer
            it[Keys.showVoiceOnPlayer] = prefs.showVoiceOnPlayer
            it[Keys.simpleMode] = prefs.simpleMode
            it[Keys.showPrevNextButtons] = prefs.showPrevNextButtons
            it[Keys.showRoomStatus] = prefs.showRoomStatus
            it[Keys.labelBackground] = prefs.labelBackground
            it[Keys.debugMode] = prefs.debugMode
            it[Keys.onlineSubtitlesSearch] = prefs.onlineSubtitlesSearch
            it[Keys.onlineSubtitlesLanguage] = prefs.onlineSubtitlesLanguage.ifBlank { SubtitleLanguages.DEFAULT }
            it[Keys.chromeMigrated] = true
        }
    }

    suspend fun savePreDownloadPlaylist(wifi: Boolean, mobile: Boolean) = dataStore.edit {
        it[Keys.preDownloadWifi] = wifi
        it[Keys.preDownloadMobile] = mobile
    }

    suspend fun savePreDownloadCacheGb(gb: Int) = dataStore.edit {
        it[Keys.preDownloadCacheGb] = gb.coerceIn(1, 32)
    }

    suspend fun saveSubtitleScale(scale: Double) = dataStore.edit { it[Keys.subScale] = scale }

    suspend fun saveTvPlayerScale(scale: Float) = dataStore.edit { it[Keys.tvPlayerScale] = scale }

    suspend fun saveStayConnectedMinimized(on: Boolean) = dataStore.edit { it[Keys.stayConnectedMinimized] = on }

    /** Saves every signed-in server in one edit, replacing the saved lists (and any single-server keys from older versions). */
    suspend fun saveServers(jellyfin: List<JellyfinSession>, plex: List<PlexSession>) {
        dataStore.edit {
            val preferred = read(it).preferredServer
            it[Keys.jfServers] = json.encodeToString(jellyfinList, jellyfin)
            it[Keys.pxServers] = json.encodeToString(plexList, plex)
            LEGACY_SERVER_KEYS.forEach { k -> it.remove(k) }
            if (it[Keys.preferredServer] != null) it[Keys.preferredServer] = preferred
        }
    }

    suspend fun saveLastJellyfinUrl(url: String) = dataStore.edit { it[Keys.jfLastUrl] = url }

    private fun legacyJellyfin(p: Preferences): JellyfinSession? {
        val token = p[Keys.jfToken] ?: return null
        return JellyfinSession(
            serverUrl = p[Keys.jfUrl] ?: "",
            serverName = p[Keys.jfServerName] ?: "",
            serverId = p[Keys.jfServerId] ?: "",
            userId = p[Keys.jfUserId] ?: "",
            userName = p[Keys.jfUserName] ?: "",
            accessToken = token,
        )
    }

    private fun legacyPlex(p: Preferences): PlexSession? {
        val token = p[Keys.pxServerToken] ?: return null
        return PlexSession(
            serverUrl = p[Keys.pxUrl] ?: "",
            serverName = p[Keys.pxServerName] ?: "",
            machineId = p[Keys.pxMachineId] ?: "",
            userName = p[Keys.pxUserName] ?: "",
            serverToken = token,
            accountToken = p[Keys.pxAccountToken] ?: token,
        )
    }

    private fun <T> decode(text: String, serializer: KSerializer<List<T>>): List<T> =
        runCatching { json.decodeFromString(serializer, text) }.getOrDefault(emptyList())

    companion object {
        /** [AppSettings.lastSeenVersion] of an app that was used before it kept one: older than any version. */
        const val USED_BEFORE_WHATS_NEW = "0"

        private val json = Json { ignoreUnknownKeys = true }
        private val jellyfinList = ListSerializer(JellyfinSession.serializer())
        private val plexList = ListSerializer(PlexSession.serializer())
        private val networkLocationList = ListSerializer(com.yarmiplaytv.network.NetworkLocation.serializer())
        private val LEGACY_SERVER_KEYS = listOf(
            Keys.jfUrl, Keys.jfServerName, Keys.jfServerId, Keys.jfUserId, Keys.jfUserName, Keys.jfToken,
            Keys.pxUrl, Keys.pxServerName, Keys.pxMachineId, Keys.pxUserName, Keys.pxServerToken, Keys.pxAccountToken,
        )
    }

    suspend fun saveServerPrefs(preferredServer: String, reportPlayback: Boolean) = dataStore.edit {
        it[Keys.preferredServer] = preferredServer
        it[Keys.reportPlayback] = reportPlayback
    }

    suspend fun saveLocalFolders(uris: List<String>) = dataStore.edit { it[Keys.localFolders] = uris.joinToString("\n") }

    suspend fun loadNetworkLocations(): List<com.yarmiplaytv.network.NetworkLocation> =
        dataStore.data.first()[Keys.networkLocations]?.let { decode(it, networkLocationList) } ?: emptyList()

    suspend fun saveNetworkLocations(locations: List<com.yarmiplaytv.network.NetworkLocation>) = dataStore.edit {
        it[Keys.networkLocations] = json.encodeToString(networkLocationList, locations)
    }

    suspend fun deviceId(): String {
        var id: String? = null
        dataStore.edit {
            id = it[Keys.deviceId] ?: UUID.randomUUID().toString().also { new -> it[Keys.deviceId] = new }
        }
        return id!!
    }
}
