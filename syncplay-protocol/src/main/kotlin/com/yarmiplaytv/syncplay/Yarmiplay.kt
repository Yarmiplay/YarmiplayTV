package com.yarmiplaytv.syncplay

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * The YarmiplayServerTV extensions to Syncplay 1.7 (extension protocol 1): device access, the file relay and
 * Jellyfin sharing. A stock Syncplay server, or YarmiplayServerTV in vanilla mode, never sees any of it beyond
 * the `yarmiplay` entry in the Hello's features.
 */
object Yarmiplay {
    const val PROTOCOL = 1
    const val SERVER_NAME = "YarmiplayServerTV"
    const val SIGNED_PREFIX = "YarmiplayServerTV-device-auth-v1"
    const val MAX_OFFERED_FILES = 200

    /** The DER header of a P-256 SubjectPublicKeyInfo, before the uncompressed point. */
    const val P256_SPKI_PREFIX = "3059301306072a8648ce3d020106082a8648ce3d030107034200"

    private val serverIdPattern = Regex("[0-9a-f]{32}")

    fun isValidServerId(id: String): Boolean = serverIdPattern.matches(id)

    /** What a device signs to answer a challenge. */
    fun signedMessage(serverId: String, nonce: String): ByteArray = "$SIGNED_PREFIX\n$serverId\n$nonce".toByteArray(Charsets.UTF_8)

    /** SHA-256 of the SubjectPublicKeyInfo DER: the first 16 hex digits in uppercase, in groups of four. */
    fun fingerprint(spki: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(spki).take(8)
            .joinToString("") { "%02X".format(it) }
            .chunked(4).joinToString("-")
}

/** Who the connected server is, as far as this connection can tell. */
enum class ServerKind {
    /** The server hasn't answered yet. */
    UNKNOWN,

    /** A stock Syncplay server, or YarmiplayServerTV in vanilla mode: no extensions. */
    SYNCPLAY,
    YARMIPLAY,
}

/** Where this device stands with a YarmiplayServerTV that admits approved devices. */
sealed interface DeviceState {
    data object None : DeviceState
    data class Pending(val fingerprint: String) : DeviceState
    data object Approved : DeviceState
    data object Denied : DeviceState
    data object Expired : DeviceState
    /** The key isn't approved and this connection didn't ask for access. */
    data object Required : DeviceState
    /** The host removed this device while it was in a room. */
    data object Revoked : DeviceState

    /** States after which the client stops instead of reconnecting. */
    val refused: Boolean get() = this is Denied || this is Expired || this is Required || this is Revoked
}

/**
 * This device's key for one server. The private key never leaves the implementation; [publicKey] and [sign] are
 * all the protocol needs.
 */
interface DeviceAuth {
    /** Shown to the host; the server keeps 60 characters. */
    val deviceName: String

    /** The SubjectPublicKeyInfo DER of the P-256 key for [serverId], created on first use. */
    fun publicKey(serverId: String): ByteArray

    /** A DER ECDSA (SHA256withECDSA) signature over [message] with [serverId]'s key. */
    fun sign(serverId: String, message: ByteArray): ByteArray
}

data class YarmiplayCapabilities(
    val fileRelay: Boolean = false,
    val jellyfin: Boolean = false,
    val https: Boolean = false,
    /**
     * The relay takes `mode=prefetch` reads: the start of the playlist's next file, fetched ahead at the lowest
     * priority. Older servers get `mode=download` for those reads instead.
     */
    val prefetch: Boolean = false,
    /** Room-wide settings everyone in the room shares ([RoomSettings]); older servers lack them. */
    val roomSettings: Boolean = false,
    /** Room voice chat on this server (YarmiplayServerTV 2.0+). Older servers omit it. */
    val voice: Boolean = false,
    /**
     * Host turned voice off while Yarmiplay extensions stay on (server 2.1.0+).
     * Older servers omit it; clients treat absent as false.
     */
    val voiceDisabled: Boolean = false,
    /**
     * The relay lists files the server is still writing ([RelayFile.media]) and serves a segment index for them
     * (`/yarmiplay/files/<id>/segments`). Servers without it never list such files.
     */
    val growingFiles: Boolean = false,
    /** The server offers the `/yarmiplay/subs/...` online subtitle passthrough for browser clients. */
    val subtitles: Boolean = false,
) {
    /** Vanilla mode: the host switched every extension off, and the session token is revoked. */
    val allOff: Boolean get() = !fileRelay && !jellyfin && !https
}

/**
 * How to join voice when [YarmiplayCapabilities.voice] is true, or the short
 * `{enabled:false,message}` object when the host turned voice off (server 2.1.0+).
 *
 * Preferred media (2.1.0+ / [mux] = `syncplay`): yv1 frames on the Syncplay connection
 * (`0x1E` + length + packet, or binary WebSocket on `/yarmiplay/ws`).
 * Legacy (server 2.0.x): UDP/TCP 9000 or `/yarmiplay/voice`.
 * See docs/VOICE_PROTOCOL.md / docs/plans/VOICE_PROTOCOL.md.
 */
data class VoiceDescriptor(
    val version: Int = 1,
    /** False when the host disabled voice; [message] is shown as-is. */
    val enabled: Boolean = true,
    /** Exact server copy when [enabled] is false (e.g. `voice disabled on this server`). */
    val message: String? = null,
    /** Voice provider: "discord-lobby" (Discord Application Lobbies) or legacy "yv1". */
    val provider: String = "discord-lobby",
    /** Discord Application ID (default PuddingBot: 1210325027023753307). */
    val appId: String = "1210325027023753307",
    val codec: String = "opus",
    val clockRate: Int = 48_000,
    val channels: Int = 1,
    val ptimeMs: Int = 20,
    val maxBitrate: Int = 32_000,
    val fec: Boolean = true,
    val dtx: Boolean = true,
    /** Wire name: `yv1` (version 1). Older draft values are ignored; clients still use yv1. */
    val transport: String = "yv1",
    /**
     * `syncplay` when media rides the Syncplay connection (server 2.1.0+).
     * Absent on older servers that used UDP/TCP 9000.
     */
    val mux: String? = null,
    /** Syncplay port hint from the descriptor (same port the client is already on). */
    val port: Int? = null,
    val udpPort: Int = 9000,
    val tcpPort: Int = 9000,
    /** Legacy browser media socket path on the Syncplay port (`/yarmiplay/voice`). */
    val wsPath: String = "/yarmiplay/voice",
    val maxParticipants: Int = 8,
    /** Lower-case hex SHA-256 of the voice TLS certificate (DER). Empty until the server sends it. */
    val fingerprint: String = "",
) {
    val isDiscordLobby: Boolean
        get() = provider.equals("discord-lobby", ignoreCase = true)

    /** Prefer Syncplay-connection mux (TCP `0x1E` frames / binary `/yarmiplay/ws`). */
    val usesSyncplayMux: Boolean
        get() = mux.equals("syncplay", ignoreCase = true) ||
            transport.equals("yv1-syncplay", ignoreCase = true)
}

/**
 * Sends/receives sealed yv1 packets on the existing Syncplay connection (native TCP mux or
 * binary WebSocket on `/yarmiplay/ws`). Implemented by [SyncplayClient].
 */
interface SyncplayVoiceMux {
    fun send(packet: ByteArray)
    fun setOnPacket(handler: ((ByteArray) -> Unit)?)
}

/** One other person in the voice room, as the server last told us. */
data class VoicePeer(
    val participantId: String,
    val username: String,
    /** Last speaking flag from [voicePeers] / [voiceActivity]. */
    val speaking: Boolean = false,
)

/**
 * Secrets and ports from `voiceJoined` for opening the `yv1` media path.
 *
 * Preferred (server 2.1.0+ / [syncplayMux] set): yv1 on the Syncplay connection.
 * Fallback: `/yarmiplay/voice` WebSocket on [syncplayPort], then legacy UDP/TCP 9000.
 */
data class VoiceMediaParams(
    val host: String,
    val token: String,
    val key: String,
    val provider: String = "discord-lobby",
    val appId: String = "1210325027023753307",
    val lobbyId: String = "",
    val lobbySecret: String = "",
    val udpPort: Int = 9000,
    val tcpPort: Int = 9000,
    val fingerprint: String = "",
    val wsPath: String = "/yarmiplay/voice",
    val maxBitrate: Int = 32_000,
    val fec: Boolean = true,
    val dtx: Boolean = true,
    val clockRate: Int = 48_000,
    val channels: Int = 1,
    val ptimeMs: Int = 20,
    /**
     * Skip UDP and open the fingerprint-pinned TLS TCP path immediately.
     * Used when UDP is known blocked, and by e2e tests of the fallback.
     */
    val forceTcp: Boolean = false,
    /**
     * Syncplay TCP port (default 8999). When > 0 and [syncplayMux] is null, try
     * `/yarmiplay/voice` on this port before legacy UDP/TCP 9000.
     */
    val syncplayPort: Int = 0,
    /** Use `wss` when the Syncplay session is already TLS. */
    val secure: Boolean = false,
    /**
     * When true (server advertises Syncplay mux / media-only), skip legacy 9000
     * after a Syncplay-port path failure.
     */
    val syncplayMediaOnly: Boolean = false,
    /**
     * When non-null, send/receive yv1 on the Syncplay connection (TCP `0x1E` mux or
     * binary `/yarmiplay/ws`) instead of opening a second socket.
     */
    val syncplayMux: SyncplayVoiceMux? = null,
) {
    val isDiscordLobby: Boolean
        get() = provider.equals("discord-lobby", ignoreCase = true)
}

/** Why the server closed our voice seat. */
enum class VoiceClosedReason {
    LEFT, DISABLED, VANILLA, FULL, ROOM, REPLACED, VERSION, ERROR, UNKNOWN;

    companion object {
        fun parse(value: String?): VoiceClosedReason = when (value) {
            "left" -> LEFT
            "disabled", "toggle", "off" -> DISABLED
            "vanilla" -> VANILLA
            "full" -> FULL
            "room" -> ROOM
            "replaced" -> REPLACED
            "version" -> VERSION
            "error" -> ERROR
            else -> UNKNOWN
        }
    }
}

/** Settings that are the room's, the same for everyone in it, as the server keeps them. */
data class RoomSettings(
    /** Skip anime openings and endings automatically (the room jumps, as when anyone seeks). */
    val autoSkip: Boolean = false,
    /** Who last changed them; null when nobody has in this room yet. */
    val setBy: String? = null,
)

/** The host's Jellyfin, as the server shares it. */
data class SharedJellyfin(
    val available: Boolean = false,
    val serverId: String = "",
    val serverName: String = "",
    /** Jellyfin also answers on the Syncplay host and port. */
    val proxy: Boolean = false,
    val addresses: List<String> = emptyList(),
)

/** A file another viewer in the room can serve through the server. */
data class RelayFile(
    /** The file's id in this room, for `/yarmiplay/files/<id>`. */
    val id: String,
    val name: String,
    val size: Long,
    val duration: Double,
    val quickHash: String,
    /** Connected viewers offering it; with 0 the entry is only what the server has cached. */
    val sources: Int,
    val cachedBytes: Long,
    /** Bytes per second the server currently receives from seeders for this file. */
    val rate: Long,
    /** Set when the server is still writing the file (or wrote it while it was being played); null for normal files. */
    val media: GrowingMedia? = null,
) {
    /** Whether all of the file can be read: someone seeds it, or the server has every byte. */
    val readable: Boolean get() = sources > 0 || (size > 0 && cachedBytes >= size)

    /**
     * The size to weigh against other copies of the same name: a growing file's [size] is only a bound, so it never
     * counts as a larger (more complete) copy.
     */
    val comparableSize: Long get() = if (media != null) 0 else size
}

/**
 * A relay file whose bytes are still being written on the server, such as a live recording or a download in
 * progress. Only its first [length] bytes exist; [RelayFile.size] is a fixed upper bound that identifies the file,
 * never its length. Where each stretch of its timeline starts comes from its segment index.
 */
data class GrowingMedia(
    /** Still being written; false once the server finished it, and [length] is final. */
    val growing: Boolean,
    /** Open-ended: no end is known while it grows, and [RelayFile.duration] is 0. */
    val live: Boolean,
    /** MIME type of the bytes, e.g. `video/mp2t`. */
    val contentType: String,
    /** Bytes written from offset 0 so far. */
    val length: Long,
)

/** A local file this device can serve to the room. */
data class RelayOffer(val name: String, val size: Long, val duration: Double, val quickHash: String)

/** The server asks a seeder for bytes `[offset, offset + length)` of the file matching [size] and [quickHash]. */
data class UploadRequest(
    val id: String,
    val file: String,
    val size: Long,
    val quickHash: String,
    val offset: Long,
    val length: Long,
)

/** The extension state of the current connection (no secrets: the token is in [YarmiplaySession]). */
data class YarmiplayInfo(
    val serverKind: ServerKind = ServerKind.UNKNOWN,
    val serverVersion: String? = null,
    /** The negotiated extension protocol, 0 without a session. */
    val protocol: Int = 0,
    /** The server's id from its device challenge (32 hex digits), when it sent one. */
    val serverId: String? = null,
    /** `open`, `password` or `approved`, from the Hello's marker. */
    val access: String? = null,
    /** Whether this login used an approved device key. */
    val approvedDevice: Boolean = false,
    val device: DeviceState = DeviceState.None,
    val capabilities: YarmiplayCapabilities = YarmiplayCapabilities(),
    val jellyfin: SharedJellyfin = SharedJellyfin(),
    /** The room's relay list; empty without a session or with the relay off. */
    val relayFiles: List<RelayFile> = emptyList(),
    /** Whether this connection has a live session token. */
    val session: Boolean = false,
    /** The server's certificate name and LAN addresses; null without a certificate (or in vanilla mode). */
    val tls: ServerTls? = null,
    /** The current room's shared settings; null until the server sent them (or when it doesn't keep any). */
    val roomSettings: RoomSettings? = null,
    /** Codec/ports when [capabilities].voice is true; or `{enabled:false,message}` when disabled. */
    val voice: VoiceDescriptor? = null,
    /**
     * Library API version from Hello `features.yarmiplay.libraries` (or a later message that sets it).
     * 0 means this server does not offer libraries. This client speaks version 1.
     */
    val libraries: Int = 0,
) {
    val relayActive: Boolean get() = session && capabilities.fileRelay

    /** Whether the room's settings are shared through the server (else each device decides for itself). */
    val roomSettingsShared: Boolean get() = session && capabilities.roomSettings

    /** Whether this session offers room voice (server capability + enabled descriptor). */
    val voiceAvailable: Boolean
        get() = session && capabilities.voice && voice != null && voice.enabled

    /**
     * Exact notice when the host turned voice off (`voice disabled on this server`),
     * or null when voice is available / the server never offered it.
     */
    val voiceDisabledMessage: String?
        get() = when {
            voice != null && !voice.enabled ->
                voice.message?.takeIf { it.isNotBlank() } ?: "voice disabled on this server"
            session && capabilities.voiceDisabled -> "voice disabled on this server"
            else -> null
        }
}

/**
 * The HTTP side of an extension session: base URL on the Syncplay host and port, and the bearer token. Valid
 * only while the connection that got it stays logged in.
 */
class YarmiplaySession(
    val token: String,
    val protocol: Int,
    val baseUrl: String,
    /**
     * The address the Syncplay connection reached when [baseUrl]'s host is a name that leads elsewhere from here
     * (the server's LAN address at home): HTTP clients resolve the name to it, and still verify the certificate
     * against the name.
     */
    val resolveTo: String? = null,
) {
    /** [baseUrl]'s host name. */
    val host: String get() = runCatching { java.net.URI(baseUrl).host }.getOrNull().orEmpty().removePrefix("[").removeSuffix("]")

    val authorization: String get() = "Bearer $token"

    override fun toString(): String = "YarmiplaySession(protocol=$protocol, baseUrl=$baseUrl, token=…)"
}

/**
 * Library API version advertised on a Hello `features.yarmiplay` object, or on a later `Yarmiplay` message.
 * The contract field is `libraries` on that object (an integer, `1` to offer them). When that field is absent,
 * `capabilities.libraries` is read instead, because the server's other feature flags live there.
 * Anything that is not a non-negative integer is ignored. This client speaks version 1 and treats any
 * advertised version of at least 1 as "libraries are offered".
 */
fun advertisedLibraries(block: JsonObject?): Int {
    if (block == null) return 0
    block.libraryNumber("libraries")?.let { return it }
    val caps = block["capabilities"] as? JsonObject ?: return 0
    return caps.libraryNumber("libraries") ?: 0
}

private fun JsonObject.libraryNumber(key: String): Int? {
    val p = this[key] as? JsonPrimitive ?: return null
    // A JSON number only. A string or a boolean is not the advertisement.
    if (p.isString) return null
    val n = p.intOrNull ?: p.longOrNull?.takeIf { it in 0..Int.MAX_VALUE }?.toInt() ?: return null
    return n.coerceAtLeast(0)
}

/**
 * SHA-256 over the first `min(1 MiB, size)` bytes, the last `min(1 MiB, size)` bytes, and [size] as an unsigned
 * 64-bit little-endian integer, in lowercase hex; files under 1 MiB go in twice. [read] fills its buffer from the
 * given offset.
 */
object QuickHash {
    private const val MIB = 1 shl 20

    fun of(size: Long, read: (offset: Long, buffer: ByteArray) -> Unit): String {
        require(size > 0) { "Empty file" }
        val n = minOf(MIB.toLong(), size).toInt()
        val sha = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(n)
        read(0, buf)
        sha.update(buf)
        read(size - n, buf)
        sha.update(buf)
        sha.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(size).array())
        return sha.digest().joinToString("") { "%02x".format(it) }
    }
}
