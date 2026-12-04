package com.yarmiplaytv.libraries

import com.yarmiplaytv.Logger
import com.yarmiplaytv.media.SharedHttp
import com.yarmiplaytv.relay.SessionDns
import com.yarmiplaytv.relay.await
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.syncplay.YarmiplaySession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** Shown while a library request is waiting on the server. */
const val SERVER_LIBRARY_WAIT = "Please wait"

/** Shown when a room request was accepted. The room playlist arrives through the normal sync. */
const val SERVER_LIBRARY_ADDED = "Added to the playlist"

/** Shown when the server sends no message of its own. */
const val SERVER_LIBRARY_ERROR = "The server couldn't do that."

/** Shown when a play request is still waiting after [ServerLibraryActions.soloTimeoutMs]. */
const val SERVER_LIBRARY_TIMEOUT = "The server took too long. Try again."

/** Shown when the extension session is gone, so the request cannot be authenticated. */
const val SERVER_LIBRARY_UNAVAILABLE = "The server isn't available."

private const val TAG = "ServerLibraries"
private const val MAX_BODY = 1_000_000
private const val MAX_TEXT = 300

/** A relay id the existing file URL can carry unchanged: one path segment, no reserved characters. */
internal val RELAY_FILE_ID = Regex("[A-Za-z0-9._~:-]{1,200}")

private val json = Json { ignoreUnknownKeys = true }

/**
 * The Libraries entry is shown only while this room's server has advertised libraries (version 1 or newer)
 * and the extension session the file relay already uses is up. Any other server, including a default
 * connection, leaves it hidden.
 */
fun serverLibrariesVisible(room: RoomState): Boolean =
    room.status == ConnectionStatus.CONNECTED && room.yarmiplay.session && room.yarmiplay.libraries >= 1

/** One library the connected server offers. */
data class ServerLibrary(val id: String, val name: String, val searchable: Boolean)

enum class ServerLibraryKind { FOLDER, VIDEO }

/** One row in a library. Folders open another listing; videos can be requested. */
data class ServerLibraryItem(
    val id: String,
    val title: String,
    val subtitle: String?,
    val imageUrl: String?,
    val kind: ServerLibraryKind,
    val durationSeconds: Double?,
)

data class ServerLibraryPage(val items: List<ServerLibraryItem>, val nextCursor: String?)

enum class ServerLibraryMode(val wire: String) {
    /** The server places the item on the room playlist itself. */
    ROOM("room"),

    /** Play on this device once the server names a relay file. */
    SOLO("solo"),
}

enum class ServerLibraryState { PENDING, READY, FAILED }

data class ServerLibraryFile(val name: String, val relayId: String)

data class ServerLibraryStatus(
    val state: ServerLibraryState,
    val file: ServerLibraryFile? = null,
    val message: String? = null,
)

sealed interface LibraryActionResult {
    data object Added : LibraryActionResult
    data class Ready(val name: String, val relayId: String, val sizeBytes: Long) : LibraryActionResult
    data class Failed(val message: String) : LibraryActionResult
}

class ServerLibraryException(message: String) : Exception(message)

/**
 * HTTP API for one connected server's libraries. Every call uses the extension session
 * (the same host, port, and bearer token as `/yarmiplay/files`). Redirects are not followed.
 */
interface ServerLibraryApi {
    suspend fun libraries(): List<ServerLibrary>
    suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?): ServerLibraryPage
    suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode): String
    suspend fun status(libraryId: String, ticket: String): ServerLibraryStatus

    /** Length of a relay file, from the same file endpoint playback already uses. */
    suspend fun relaySize(relayId: String): Long
}

fun serverLibraryHttpClient(): OkHttpClient = SharedHttp.base.newBuilder()
    .dns(SessionDns)
    .followRedirects(false)
    .followSslRedirects(false)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .writeTimeout(20, TimeUnit.SECONDS)
    .retryOnConnectionFailure(false)
    .build()

class ServerLibraryClient(
    private val session: () -> YarmiplaySession?,
    private val http: OkHttpClient = serverLibraryHttpClient(),
) : ServerLibraryApi {
    override suspend fun libraries(): List<ServerLibrary> {
        val text = get(sessionUrl { addPathSegments("yarmiplay/libraries") })
        return parseLibraries(text)
    }

    override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?): ServerLibraryPage {
        val text = get(sessionUrl {
            addPathSegments("yarmiplay/libraries")
            addPathSegment(pathId(libraryId))
            addPathSegment("items")
            queryValue(parentId)?.let { parent -> addQueryParameter("parent", parent) }
            queryValue(query)?.let { q -> addQueryParameter("q", q) }
            queryValue(cursor)?.let { c -> addQueryParameter("cursor", c) }
        })
        return parseLibraryPage(text, currentSession().baseUrl)
    }

    override suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode): String {
        val url = sessionUrl {
            addPathSegments("yarmiplay/libraries")
            addPathSegment(pathId(libraryId))
            addPathSegment("items")
            addPathSegment(pathId(itemId))
            addPathSegment("request")
        }
        val body = buildJsonObject { put("mode", mode.wire) }.toString()
            .toRequestBody(JSON)
        val text = call(Request.Builder().url(url).header("Authorization", currentSession().authorization).post(body).build(), setOf(202))
        return parseTicket(text)
    }

    override suspend fun status(libraryId: String, ticket: String): ServerLibraryStatus {
        val text = get(sessionUrl {
            addPathSegments("yarmiplay/libraries")
            addPathSegment(pathId(libraryId))
            addPathSegment("requests")
            addPathSegment(pathId(ticket))
        })
        return parseStatus(text)
    }

    override suspend fun relaySize(relayId: String): Long {
        if (!RELAY_FILE_ID.matches(relayId)) throw ServerLibraryException(SERVER_LIBRARY_ERROR)
        val url = sessionUrl {
            addPathSegments("yarmiplay/files")
            addPathSegment(relayId)
            addQueryParameter("mode", "stream")
        }
        val request = Request.Builder()
            .url(url)
            .header("Authorization", currentSession().authorization)
            .header("Range", "bytes=0-0")
            .build()
        return withContext(Dispatchers.IO) {
            http.newCall(request).await().use { response ->
                val length = relayLength(response.code, response.header("Content-Range"), response.header("Content-Length")?.toLongOrNull() ?: -1)
                if (length == null) {
                    Logger.w(TAG, "Relay file length was not in the response (HTTP ${response.code})")
                    throw ServerLibraryException(SERVER_LIBRARY_ERROR)
                }
                length
            }
        }
    }

    private suspend fun get(url: okhttp3.HttpUrl): String =
        call(Request.Builder().url(url).header("Authorization", currentSession().authorization).build(), setOf(200))

    private suspend fun call(request: Request, ok: Set<Int>): String = withContext(Dispatchers.IO) {
        val response = try {
            http.newCall(request).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Library request failed: ${e.javaClass.simpleName}")
            throw ServerLibraryException(SERVER_LIBRARY_UNAVAILABLE)
        }
        response.use {
            val text = it.readLimited()
            if (it.code !in ok) {
                Logger.w(TAG, "Library request HTTP ${it.code}")
                throw ServerLibraryException(messageOf(text) ?: SERVER_LIBRARY_ERROR)
            }
            text
        }
    }

    private fun currentSession(): YarmiplaySession = session() ?: throw ServerLibraryException(SERVER_LIBRARY_UNAVAILABLE)

    private fun sessionUrl(build: okhttp3.HttpUrl.Builder.() -> Unit): okhttp3.HttpUrl {
        val base = currentSession().baseUrl.toHttpUrlOrNull() ?: throw ServerLibraryException(SERVER_LIBRARY_UNAVAILABLE)
        return base.newBuilder().apply(build).build()
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}

/**
 * Add to playlist and Play. Room mode polls only long enough to report a failure; still pending is accepted,
 * because the server places the item on the room playlist itself. Solo mode polls until the server names a
 * relay file, then reads that file's length. Cancelling the coroutine (leaving the screen) stops the poll.
 */
class ServerLibraryActions(
    private val api: ServerLibraryApi,
    private val intervalMs: Long = 1_500,
    private val soloTimeoutMs: Long = 90_000,
    private val roomTimeoutMs: Long = 20_000,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun addToPlaylist(libraryId: String, itemId: String): LibraryActionResult = guard {
        val ticket = api.request(libraryId, itemId, ServerLibraryMode.ROOM)
        val deadline = now() + roomTimeoutMs
        while (coroutineContext.isActive) {
            val status = api.status(libraryId, ticket)
            when (status.state) {
                ServerLibraryState.FAILED -> return@guard LibraryActionResult.Failed(userMessage(status.message))
                ServerLibraryState.READY -> return@guard LibraryActionResult.Added
                ServerLibraryState.PENDING -> {
                    // Still waiting is not a failure: the server adds the item when it is ready.
                    if (now() >= deadline) return@guard LibraryActionResult.Added
                    wait(intervalMs)
                }
            }
        }
        throw CancellationException()
    }

    suspend fun play(libraryId: String, itemId: String): LibraryActionResult = guard {
        val ticket = api.request(libraryId, itemId, ServerLibraryMode.SOLO)
        val deadline = now() + soloTimeoutMs
        while (coroutineContext.isActive) {
            val status = api.status(libraryId, ticket)
            when (status.state) {
                ServerLibraryState.FAILED -> return@guard LibraryActionResult.Failed(userMessage(status.message))
                ServerLibraryState.READY -> {
                    val file = status.file ?: return@guard LibraryActionResult.Failed(SERVER_LIBRARY_ERROR)
                    val size = api.relaySize(file.relayId)
                    val name = file.name.ifBlank { return@guard LibraryActionResult.Failed(SERVER_LIBRARY_ERROR) }
                    return@guard LibraryActionResult.Ready(name, file.relayId, size)
                }
                ServerLibraryState.PENDING -> {
                    if (now() >= deadline) return@guard LibraryActionResult.Failed(SERVER_LIBRARY_TIMEOUT)
                    wait(intervalMs)
                }
            }
        }
        throw CancellationException()
    }

    private suspend fun guard(block: suspend () -> LibraryActionResult): LibraryActionResult = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: ServerLibraryException) {
        LibraryActionResult.Failed(userMessage(e.message))
    } catch (e: Exception) {
        Logger.w(TAG, "Library action failed: ${e.javaClass.simpleName}")
        LibraryActionResult.Failed(SERVER_LIBRARY_ERROR)
    }
}

/** The server's own short message, or [fallback] when it did not send one. */
fun userMessage(raw: String?, fallback: String = SERVER_LIBRARY_ERROR): String {
    val text = raw?.replace(Regex("[\\p{Cntrl}]"), " ")?.trim()?.take(MAX_TEXT).orEmpty()
    return text.ifEmpty { fallback }
}

/**
 * An image URL is used only when it is http(s) on the same scheme, host, and port as the session.
 * Anything else is dropped so the app does not request another host.
 */
fun serverLibraryImageUrl(baseUrl: String, imageUrl: String?): String? {
    if (imageUrl.isNullOrBlank()) return null
    val base = baseUrl.toHttpUrlOrNull() ?: return null
    val resolved = when {
        imageUrl.startsWith("https://") || imageUrl.startsWith("http://") -> imageUrl.toHttpUrlOrNull()
        imageUrl.startsWith("/") -> base.resolve(imageUrl)
        else -> null
    } ?: return null
    if (!resolved.scheme.equals(base.scheme, ignoreCase = true)) return null
    if (!resolved.host.equals(base.host, ignoreCase = true)) return null
    if (resolved.port != base.port) return null
    return resolved.toString()
}

/**
 * Total length from a one-byte range response. Prefers `Content-Range: bytes 0-0/<total>`.
 * A full `200` with `Content-Length` greater than the single requested byte is accepted too.
 */
fun relayLength(code: Int, contentRange: String?, contentLength: Long): Long? {
    val ranged = contentRange?.let { CONTENT_RANGE.find(it) }?.groupValues?.getOrNull(1)?.toLongOrNull()
    if (ranged != null && ranged > 0) return ranged
    if (code == 200 && contentLength > 1) return contentLength
    return null
}

private val CONTENT_RANGE = Regex("""bytes \d+-\d+/(\d+)""")

fun parseLibraries(text: String): List<ServerLibrary> {
    val array = parseJson(text) as? JsonArray ?: throw ServerLibraryException(SERVER_LIBRARY_ERROR)
    return array.mapNotNull { element ->
        val o = element as? JsonObject ?: return@mapNotNull null
        val id = o.text("id") ?: return@mapNotNull null
        val name = o.text("name") ?: return@mapNotNull null
        ServerLibrary(id, name, o.bool("searchable") == true)
    }
}

fun parseLibraryPage(text: String, baseUrl: String): ServerLibraryPage {
    val root = parseJson(text) as? JsonObject ?: throw ServerLibraryException(SERVER_LIBRARY_ERROR)
    val items = (root["items"] as? JsonArray).orEmpty().mapNotNull { element ->
        val o = element as? JsonObject ?: return@mapNotNull null
        val id = o.text("id") ?: return@mapNotNull null
        val title = o.text("title") ?: return@mapNotNull null
        val kind = when (o.text("kind")) {
            "folder" -> ServerLibraryKind.FOLDER
            "video" -> ServerLibraryKind.VIDEO
            else -> return@mapNotNull null
        }
        ServerLibraryItem(
            id = id,
            title = title,
            subtitle = o.text("subtitle"),
            imageUrl = serverLibraryImageUrl(baseUrl, o.text("image_url")),
            kind = kind,
            durationSeconds = o.number("duration_seconds")?.takeIf { it >= 0 },
        )
    }
    return ServerLibraryPage(items, root.text("next_cursor"))
}

fun parseTicket(text: String): String {
    val root = parseJson(text) as? JsonObject ?: throw ServerLibraryException(SERVER_LIBRARY_ERROR)
    return root.text("ticket") ?: throw ServerLibraryException(messageOf(text) ?: SERVER_LIBRARY_ERROR)
}

fun parseStatus(text: String): ServerLibraryStatus {
    val root = parseJson(text) as? JsonObject ?: throw ServerLibraryException(SERVER_LIBRARY_ERROR)
    val state = when (root.text("status")) {
        "pending" -> ServerLibraryState.PENDING
        "ready" -> ServerLibraryState.READY
        "failed" -> ServerLibraryState.FAILED
        else -> throw ServerLibraryException(messageOf(text) ?: SERVER_LIBRARY_ERROR)
    }
    val file = (root["file"] as? JsonObject)?.let { f ->
        val name = f.text("name") ?: return@let null
        val id = f.text("relay_id") ?: return@let null
        ServerLibraryFile(name, id)
    }
    return ServerLibraryStatus(state, file, root.text("message"))
}

private fun messageOf(text: String): String? =
    runCatching { (parseJson(text) as? JsonObject)?.text("message") }.getOrNull()?.let { userMessage(it) }?.takeIf { it != SERVER_LIBRARY_ERROR }

private fun parseJson(text: String): kotlinx.serialization.json.JsonElement =
    try {
        json.parseToJsonElement(text)
    } catch (_: Exception) {
        throw ServerLibraryException(SERVER_LIBRARY_ERROR)
    }

private fun pathId(value: String): String {
    val v = value.trim()
    if (v.isEmpty() || v.length > 500 || v.any { it.isISOControl() }) throw ServerLibraryException(SERVER_LIBRARY_ERROR)
    return v
}

private fun queryValue(value: String?): String? {
    val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (v.length > 500 || v.any { it.isISOControl() }) throw ServerLibraryException(SERVER_LIBRARY_ERROR)
    return v
}

private fun Response.readLimited(): String {
    val body = body ?: return ""
    return body.byteStream().use { input ->
        val bytes = ByteArray(MAX_BODY + 1)
        var n = 0
        while (n < bytes.size) {
            val r = input.read(bytes, n, bytes.size - n)
            if (r < 0) break
            n += r
        }
        if (n > MAX_BODY) throw ServerLibraryException(SERVER_LIBRARY_ERROR)
        bytes.copyOf(n).toString(Charsets.UTF_8)
    }
}

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.number(key: String): Double? {
    val p = this[key] as? JsonPrimitive ?: return null
    return p.doubleOrNull ?: p.longOrNull?.toDouble() ?: p.intOrNull?.toDouble()
}
