package com.yarmiplaytv.libraries

import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.Logger
import com.yarmiplaytv.media.SharedHttp
import com.yarmiplaytv.relay.SessionDns
import com.yarmiplaytv.relay.await
import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.syncplay.YarmiplaySession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap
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

/** Shown while the play request itself is in flight. */
const val SERVER_LIBRARY_FINDING = "Finding the video…"

/** Shown while the server still has the ticket and has not reported a failure. */
const val SERVER_LIBRARY_PREPARING = "Getting it ready…"

/** Shown when a play attempt is retried without an error on screen. */
const val SERVER_LIBRARY_STILL = "Still getting it ready…"

/** Shown once a file or stream is named, while playback is handed to the player. */
const val SERVER_LIBRARY_STARTING = "Starting playback…"

/**
 * What to show instead of a bare spinner. [fraction] is 0..1 when the server reports progress.
 * [message] is the server's own short text when it sent one.
 */
data class LibraryProgress(val message: String, val fraction: Float? = null)

/** Shown when the extension session is gone, so the request cannot be authenticated. */
const val SERVER_LIBRARY_UNAVAILABLE = "The server isn't available."

/** Shown when the server answers 404: the library is off, unknown, or not searchable. */
const val SERVER_LIBRARY_NOT_FOUND = "This library isn't available."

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

/**
 * One library the connected server offers.
 * [imageUrl] is the picture for the library card (`image`, or `image_url` when `image` is absent): a
 * same-host http(s) URL, or null when the server did not send one or it pointed somewhere else.
 */
data class ServerLibrary(
    val id: String,
    val name: String,
    val searchable: Boolean,
    val imageUrl: String? = null,
    /**
     * How to draw this library, from the server's `style`. Null when the server omitted it
     * (or sent a value this client does not know); the items then decide.
     */
    val style: ServerLibraryStyle? = null,
    /** The server says every item in this library is audio. Null when the field was omitted. */
    val audioOnly: Boolean? = null,
    /**
     * Hint for the search box (`search_placeholder`). Null when the server omitted it, including every
     * server that does not offer search. Shown only while [searchable] is true.
     */
    val searchPlaceholder: String? = null,
)

enum class ServerLibraryKind { FOLDER, VIDEO }

/**
 * How a library is drawn. [LIST] is the plain text list. [ANIME] is a poster grid.
 * [CHANNELS] is the live-channel grid. The server names this with `style`
 * (`list`, `poster_grid`, `live_grid`). When that field is missing, the items decide.
 */
enum class ServerLibraryStyle { LIST, ANIME, CHANNELS }

/** A MyAnimeList status the server copied from the account linked on the server. The client does not ask MAL. */
enum class MalListStatus(val wire: String, val label: String) {
    WATCHING("watching", "Watching"),
    COMPLETED("completed", "Completed"),
    ON_HOLD("on_hold", "On hold"),
    DROPPED("dropped", "Dropped"),
    PLAN_TO_WATCH("plan_to_watch", "Plan to watch"),
    ;

    companion object {
        fun parse(raw: String?): MalListStatus? {
            val wire = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.wire == wire }
        }
    }
}

/** The `style` the server sent. A library with no `style` is [ServerLibraryStyle.LIST] until its items say otherwise. */
fun serverLibraryStyle(library: ServerLibrary): ServerLibraryStyle = library.style ?: ServerLibraryStyle.LIST

/** `style` on a library. An unknown or missing value is null so the items can decide. */
fun parseLibraryStyle(raw: String?): ServerLibraryStyle? = when (raw?.trim()?.lowercase()) {
    "live_grid" -> ServerLibraryStyle.CHANNELS
    "poster_grid" -> ServerLibraryStyle.ANIME
    "list" -> ServerLibraryStyle.LIST
    else -> null
}

/**
 * How to draw a library whose server did not send `style`, from the items it did send.
 * A live, audio, or categorized item is the channel grid. Show fields are the poster grid.
 * Anything else, including an empty page, stays a text list.
 */
fun inferLibraryStyle(items: List<ServerLibraryItem>): ServerLibraryStyle {
    if (items.any { it.live || it.audioOnly || it.liveDeclared || !it.category.isNullOrBlank() }) {
        return ServerLibraryStyle.CHANNELS
    }
    if (items.any { item ->
            item.malStatus != null || item.episodeCount != null || item.episodeNumber != null ||
                item.year != null || !item.overview.isNullOrBlank() || isListFolderId(item.id)
        }
    ) {
        return ServerLibraryStyle.ANIME
    }
    return ServerLibraryStyle.LIST
}

/** A watching-list folder id such as `list:watching`, including a library prefix. `playlist:` is not one. */
private fun isListFolderId(id: String): Boolean =
    id.trim().substringAfterLast('/').lowercase().startsWith("list:")

/** Live rows are read from the library's own id. The older channel alias still uses the channels route. */
internal fun liveLibraryId(libraryId: String): String {
    val id = libraryId.trim()
    return if (id.equals("twitch", ignoreCase = true)) "channels" else id
}

/** One row in a library. Folders open another listing; videos can be requested. Newer fields are optional. */
data class ServerLibraryItem(
    val id: String,
    val title: String,
    val subtitle: String?,
    val imageUrl: String?,
    val kind: ServerLibraryKind,
    val durationSeconds: Double?,
    val malStatus: MalListStatus? = null,
    val malEpisodesWatched: Int? = null,
    val malScore: Int? = null,
    val episodeCount: Int? = null,
    val overview: String? = null,
    val year: Int? = null,
    val episodeNumber: Int? = null,
    val played: Boolean = false,
    val live: Boolean = false,
    val liveTitle: String? = null,
    val liveGame: String? = null,
    val liveImageUrl: String? = null,
    /** Set by a server that categorizes live channels. Omitted by older servers, which stay a flat list. */
    val category: String? = null,
    /** The server says this row is audio (a station). `kind: audio` sets it too. */
    val audioOnly: Boolean = false,
    /** The JSON included `live`, even when the value is false, so an offline station still counts as a channel. */
    val liveDeclared: Boolean = false,
)

/**
 * One page from the server, or several pages the client has already followed.
 * [total] is the server's count of the whole list when it sends one. Older servers omit it.
 */
data class ServerLibraryPage(
    val items: List<ServerLibraryItem>,
    val nextCursor: String?,
    val total: Int? = null,
)

enum class ServerLibraryMode(val wire: String) {
    /** The server places the item on the room playlist itself. */
    ROOM("room"),

    /** Play on this device once the server names a relay file. */
    SOLO("solo"),
}

enum class ServerLibraryState { PENDING, READY, FAILED }

data class ServerLibraryFile(val name: String, val relayId: String, val sizeBytes: Long? = null)

data class ServerLibraryStatus(
    val state: ServerLibraryState,
    val file: ServerLibraryFile? = null,
    val message: String? = null,
    /** 0..1 when the server reports how far along a prepare is. */
    val fraction: Float? = null,
    /**
     * The server named work in progress (`preparing`, a progress value, or a progress message).
     * A bare `pending` from an older server leaves this false.
     */
    val working: Boolean = false,
)

/** `POST .../request` accepted the call. Older servers send only [ticket]. A cached file may already be [status]. */
data class ServerLibraryAccepted(val ticket: String?, val status: ServerLibraryStatus? = null)

sealed interface LibraryActionResult {
    data object Added : LibraryActionResult
    data class Ready(val name: String, val relayId: String, val sizeBytes: Long) : LibraryActionResult
    data class Failed(val message: String) : LibraryActionResult
}

class ServerLibraryException(message: String, val httpCode: Int? = null) : Exception(message)

/**
 * HTTP API for one connected server's libraries. Every call uses the extension session
 * (the same host, port, and bearer token as `/yarmiplay/files`). Redirects are not followed.
 */
interface ServerLibraryApi {
    suspend fun libraries(): List<ServerLibrary>
    suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?): ServerLibraryPage

    /**
     * [limit] asks the server for a page of that size (`limit` on the query). A server that does not know the
     * parameter keeps its own page size; the extra field is ignored.
     */
    suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?, limit: Int?): ServerLibraryPage =
        items(libraryId, parentId, query, cursor)

    suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode): ServerLibraryAccepted
    suspend fun status(libraryId: String, ticket: String): ServerLibraryStatus

    /** Length of a relay file, from the same file endpoint playback already uses. */
    suspend fun relaySize(relayId: String): Long

    /**
     * Live rows for one library (`/yarmiplay/libraries/{id}/live`).
     * Older servers that don't have this route fail the call; the grid still shows.
     */
    suspend fun liveChannels(libraryId: String): ServerLibraryPage

    /**
     * Search one library the server marked searchable (`GET /yarmiplay/libraries/{id}/search?q=`).
     * A blank query is not a search. The default asks [items] with the query, which is what a server
     * without this route already did.
     */
    suspend fun search(libraryId: String, query: String): ServerLibraryPage =
        search(libraryId, query, null, null, null)

    /**
     * [parentId] limits the search to that folder. A server that does not understand it searches the whole library.
     * [cursor] asks for the next page of the same search. [limit] is the same optional page size as [items].
     */
    suspend fun search(
        libraryId: String,
        query: String,
        parentId: String?,
        cursor: String?,
        limit: Int?,
    ): ServerLibraryPage = items(libraryId, parentId, query, cursor, limit)
}

/**
 * Library API calls use their own dispatcher. Poster loads share [SharedHttp.base]'s dispatcher, and OkHttp only
 * runs a few calls per host at once, so a series of uncached images was able to hold the play request in that queue.
 * The connection pool stays the shared one, so a socket that browsing already opened is reused.
 */
private val libraryApiDispatcher = Dispatcher().apply {
    maxRequests = 16
    maxRequestsPerHost = 8
}

fun serverLibraryHttpClient(): OkHttpClient = SharedHttp.base.newBuilder()
    .dispatcher(libraryApiDispatcher)
    .dns(SessionDns)
    .followRedirects(false)
    .followSslRedirects(false)
    .connectTimeout(10, TimeUnit.SECONDS)
    // A 1.8.4 server resolves the episode (including its metadata) before it returns the ticket.
    .readTimeout(30, TimeUnit.SECONDS)
    .writeTimeout(20, TimeUnit.SECONDS)
    .callTimeout(45, TimeUnit.SECONDS)
    .retryOnConnectionFailure(true)
    .build()

class ServerLibraryClient(
    private val session: () -> YarmiplaySession?,
    private val http: OkHttpClient = serverLibraryHttpClient(),
) : ServerLibraryApi {
    /** Status polls stay short so one stalled read is retried instead of consuming the whole wait. */
    private val statusHttp: OkHttpClient = http.newBuilder()
        .callTimeout(12, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
    override suspend fun libraries(): List<ServerLibrary> {
        val baseUrl = currentSession().baseUrl
        val text = get(sessionUrl { addPathSegments("yarmiplay/libraries") })
        return parseLibraries(text, baseUrl)
    }

    override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?): ServerLibraryPage =
        items(libraryId, parentId, query, cursor, null)

    override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?, limit: Int?): ServerLibraryPage {
        val text = get(sessionUrl {
            addPathSegments("yarmiplay/libraries")
            addPathSegment(pathId(libraryId))
            addPathSegment("items")
            queryValue(parentId)?.let { parent -> addQueryParameter("parent", parent) }
            queryValue(query)?.let { q -> addQueryParameter("q", q) }
            queryValue(cursor)?.let { c -> addQueryParameter("cursor", c) }
            limitValue(limit)?.let { addQueryParameter("limit", it) }
        })
        return parseLibraryListing(text, currentSession().baseUrl)
    }

    override suspend fun search(
        libraryId: String,
        query: String,
        parentId: String?,
        cursor: String?,
        limit: Int?,
    ): ServerLibraryPage {
        val q = queryValue(query) ?: return ServerLibraryPage(emptyList(), null)
        return try {
            val text = get(sessionUrl {
                addPathSegments("yarmiplay/libraries")
                addPathSegment(pathId(libraryId))
                addPathSegment("search")
                addQueryParameter("q", q)
                queryValue(parentId)?.let { parent -> addQueryParameter("parent", parent) }
                queryValue(cursor)?.let { c -> addQueryParameter("cursor", c) }
                limitValue(limit)?.let { addQueryParameter("limit", it) }
            })
            parseLibraryListing(text, currentSession().baseUrl)
        } catch (e: ServerLibraryException) {
            // A server older than the search route answers 404. It still searches through items?q=.
            // Parent, cursor and limit go along, so a folder search stays in that folder when the items route understands them.
            // A library that is actually off 404s there too, and that error is shown.
            if (e.httpCode == 404) items(libraryId, parentId, q, cursor, limit) else throw e
        }
    }

    override suspend fun liveChannels(libraryId: String): ServerLibraryPage {
        val text = get(sessionUrl {
            addPathSegments("yarmiplay/libraries")
            addPathSegment(pathId(liveLibraryId(libraryId)))
            addPathSegment("live")
        })
        return parseLibraryListing(text, currentSession().baseUrl)
    }

    override suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode): ServerLibraryAccepted {
        val url = sessionUrl {
            addPathSegments("yarmiplay/libraries")
            addPathSegment(pathId(libraryId))
            addPathSegment("items")
            addPathSegment(pathId(itemId))
            addPathSegment("request")
        }
        val body = buildJsonObject { put("mode", mode.wire) }.toString()
            .toRequestBody(JSON)
        val text = call(Request.Builder().url(url).header("Authorization", currentSession().authorization).post(body).build(), setOf(200, 202))
        return parseAccepted(text, currentSession().baseUrl)
    }

    override suspend fun status(libraryId: String, ticket: String): ServerLibraryStatus {
        val text = get(sessionUrl {
            addPathSegments("yarmiplay/libraries")
            addPathSegment(pathId(libraryId))
            addPathSegment("requests")
            addPathSegment(pathId(ticket))
        }, statusHttp)
        return parseStatus(text, currentSession().baseUrl)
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

    private suspend fun get(url: okhttp3.HttpUrl, client: OkHttpClient = http): String =
        call(Request.Builder().url(url).header("Authorization", currentSession().authorization).build(), setOf(200), client)

    private suspend fun call(request: Request, ok: Set<Int>, client: OkHttpClient = http): String = withContext(Dispatchers.IO) {
        val response = try {
            client.newCall(request).await()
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
                val fallback = if (it.code == 404) SERVER_LIBRARY_NOT_FOUND else SERVER_LIBRARY_ERROR
                throw ServerLibraryException(messageOf(text) ?: fallback, it.code)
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
 * because the server places the item on the room playlist itself.
 *
 * Solo mode asks for a ticket, then polls until the server names a relay file. Playback starts as soon as that
 * file is present, including while the status is still `pending` or `preparing`. A length included on the file
 * is used as-is; otherwise one ranged read learns it. A dropped call is retried quietly ([httpRetries] more
 * times) before an error is shown. Still pending at [soloTimeoutMs], or at [workingCapMs] when the server is
 * reporting progress (`phase`, a message, or a fraction), shows [SERVER_LIBRARY_TIMEOUT].
 *
 * Cancelling the coroutine stops this wait. A [ServerLibraryPrep] kept on another scope keeps resolving.
 */
class ServerLibraryActions(
    private val api: ServerLibraryApi,
    private val intervalMs: Long = 1_500,
    private val soloTimeoutMs: Long = 120_000,
    private val workingCapMs: Long = 180_000,
    private val roomTimeoutMs: Long = 20_000,
    private val httpRetries: Int = 2,
    private val retryPauseMs: Long = 400,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun addToPlaylist(libraryId: String, itemId: String): LibraryActionResult = guard {
        val accepted = api.request(libraryId, itemId, ServerLibraryMode.ROOM)
        when (accepted.status?.state) {
            ServerLibraryState.FAILED -> return@guard LibraryActionResult.Failed(userMessage(accepted.status.message))
            ServerLibraryState.READY -> return@guard LibraryActionResult.Added
            else -> Unit
        }
        val ticket = accepted.ticket ?: return@guard LibraryActionResult.Failed(SERVER_LIBRARY_ERROR)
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

    suspend fun play(
        libraryId: String,
        itemId: String,
        onProgress: (LibraryProgress) -> Unit = {},
    ): LibraryActionResult = guard {
        resolve(libraryId, itemId, onProgress)
    }

    private suspend fun resolve(
        libraryId: String,
        itemId: String,
        onProgress: (LibraryProgress) -> Unit,
    ): LibraryActionResult {
        var ticket: String? = null
        var httpFailures = 0
        var sizeFailures = 0
        var polls = 0
        var sawWork = false
        val started = now()
        onProgress(LibraryProgress(SERVER_LIBRARY_FINDING))
        while (coroutineContext.isActive) {
            val limit = started + if (sawWork) workingCapMs else soloTimeoutMs
            if (now() >= limit) return LibraryActionResult.Failed(SERVER_LIBRARY_TIMEOUT)
            if (ticket == null) {
                val accepted = try {
                    api.request(libraryId, itemId, ServerLibraryMode.SOLO)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ServerLibraryException) {
                    httpFailures++
                    if (httpFailures > httpRetries) return LibraryActionResult.Failed(userMessage(e.message))
                    onProgress(LibraryProgress(SERVER_LIBRARY_STILL))
                    wait(retryPauseMs)
                    continue
                }
                httpFailures = 0
                val immediate = accepted.status
                if (immediate != null) {
                    if (immediate.working) sawWork = true
                    when (val played = take(immediate, onProgress) { sizeFailures++ }) {
                        null -> Unit
                        else -> return played
                    }
                }
                ticket = accepted.ticket ?: return LibraryActionResult.Failed(SERVER_LIBRARY_ERROR)
                onProgress(LibraryProgress(if (sawWork) progressText(immediate) else SERVER_LIBRARY_PREPARING, immediate?.fraction))
                continue
            }
            val status = try {
                api.status(libraryId, ticket)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ServerLibraryException) {
                httpFailures++
                if (httpFailures > httpRetries) return LibraryActionResult.Failed(userMessage(e.message))
                onProgress(LibraryProgress(SERVER_LIBRARY_STILL))
                wait(retryPauseMs)
                continue
            }
            httpFailures = 0
            if (status.working) sawWork = true
            when (status.state) {
                ServerLibraryState.FAILED -> return LibraryActionResult.Failed(userMessage(status.message))
                ServerLibraryState.READY, ServerLibraryState.PENDING -> {
                    when (val played = take(status, onProgress) { sizeFailures++ }) {
                        null -> {
                            if (sizeFailures > httpRetries && status.state == ServerLibraryState.READY) {
                                return LibraryActionResult.Failed(SERVER_LIBRARY_ERROR)
                            }
                            onProgress(LibraryProgress(progressText(status), status.fraction))
                            if (now() >= limit) return LibraryActionResult.Failed(SERVER_LIBRARY_TIMEOUT)
                            wait(gap(polls))
                            polls++
                        }
                        else -> return played
                    }
                }
            }
        }
        throw CancellationException()
    }

    /**
     * A file that is already named can play, even if the status is still `pending` or `preparing`.
     * Returns null when there is nothing to play yet, or when the length read has to be tried again.
     */
    private suspend fun take(
        status: ServerLibraryStatus,
        onProgress: (LibraryProgress) -> Unit,
        onSizeFailure: () -> Unit,
    ): LibraryActionResult? {
        if (status.state == ServerLibraryState.FAILED) return LibraryActionResult.Failed(userMessage(status.message))
        val file = status.file ?: return if (status.state == ServerLibraryState.READY) {
            LibraryActionResult.Failed(SERVER_LIBRARY_ERROR)
        } else {
            null
        }
        if (file.name.isBlank()) return LibraryActionResult.Failed(SERVER_LIBRARY_ERROR)
        onProgress(LibraryProgress(SERVER_LIBRARY_STARTING, status.fraction))
        val size = file.sizeBytes?.takeIf { it > 0 } ?: readSize(file.relayId, onSizeFailure) ?: return null
        return LibraryActionResult.Ready(file.name, file.relayId, size)
    }

    private suspend fun readSize(relayId: String, onSizeFailure: () -> Unit): Long? = try {
        api.relaySize(relayId).takeIf { it > 0 }
    } catch (e: CancellationException) {
        throw e
    } catch (e: ServerLibraryException) {
        onSizeFailure()
        Logger.w(TAG, "Relay length was not ready")
        null
    }

    /** The first polls are short so a file that is already there starts without a 1.5 s gap. */
    private fun gap(poll: Int): Long = when (poll) {
        0 -> minOf(300L, intervalMs)
        1 -> minOf(700L, intervalMs)
        else -> intervalMs
    }.coerceAtLeast(1L)

    private fun progressText(status: ServerLibraryStatus?): String =
        status?.message?.takeIf { it.isNotBlank() } ?: SERVER_LIBRARY_PREPARING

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

/**
 * Starts resolving a solo play before the button is pressed, and lets Play join that same request.
 * A failure is not kept: the next Play asks again. A ready file is kept so Play can start from it.
 */
class ServerLibraryPrep(
    private val actions: ServerLibraryActions,
    private val scope: CoroutineScope,
) {
    private class Slot(
        val progress: MutableStateFlow<LibraryProgress>,
    ) {
        lateinit var job: Deferred<LibraryActionResult>
        @Volatile var result: LibraryActionResult? = null
    }

    private val slots = ConcurrentHashMap<String, Slot>()

    fun warm(libraryId: String, itemId: String) {
        if (libraryId.isBlank() || itemId.isBlank()) return
        slot(libraryId, itemId)
    }

    suspend fun play(
        libraryId: String,
        itemId: String,
        onProgress: (LibraryProgress) -> Unit,
    ): LibraryActionResult {
        val current = slot(libraryId, itemId)
        return coroutineScope {
            val watch = launch { current.progress.collect { onProgress(it) } }
            try {
                current.job.await()
            } finally {
                watch.cancel()
            }
        }
    }

    /** Drops a finished result so the next play asks the server for a fresh file. */
    fun forget(libraryId: String, itemId: String) {
        slots.remove(key(libraryId, itemId))
    }

    private fun slot(libraryId: String, itemId: String): Slot {
        val key = key(libraryId, itemId)
        while (true) {
            val current = slots[key]
            if (current != null && usable(current)) return current
            if (current != null) slots.remove(key, current)
            val fresh = newSlot(libraryId, itemId)
            val raced = slots.putIfAbsent(key, fresh)
            if (raced == null) return fresh
            fresh.job.cancel()
        }
    }

    private fun usable(slot: Slot): Boolean {
        if (!slot.job.isCompleted) return true
        val result = slot.result
        return result != null && result !is LibraryActionResult.Failed
    }

    private fun newSlot(libraryId: String, itemId: String): Slot {
        val progress = MutableStateFlow(LibraryProgress(SERVER_LIBRARY_FINDING))
        val slot = Slot(progress)
        // The slot exists before the job runs, so a request that finishes inline can record its result.
        slot.job = scope.async {
            val result = actions.play(libraryId, itemId) { progress.value = it }
            slot.result = result
            result
        }
        return slot
    }

    private fun key(libraryId: String, itemId: String) = "$libraryId\n$itemId"
}

/** Spinner caption. A fraction from the server is shown as a percent when the message does not already contain one. */
fun libraryWaitLabel(progress: LibraryProgress?): String {
    val base = progress?.message?.takeIf { it.isNotBlank() } ?: SERVER_LIBRARY_PREPARING
    val fraction = progress?.fraction ?: return base
    if ('%' in base) return base
    return "$base ${(fraction * 100).toInt().coerceIn(0, 100)}%"
}

/** The server's own short message, or [fallback] when it did not send one. */
fun userMessage(raw: String?, fallback: String = SERVER_LIBRARY_ERROR): String {
    val text = raw?.replace(Regex("[\\p{Cntrl}]"), " ")?.trim()?.take(MAX_TEXT).orEmpty()
    return text.ifEmpty { fallback }
}

/**
 * The session the image loader may attach to a same-host library image. Updated with the extension session.
 * Images on any other host stay anonymous.
 */
object ServerLibraryImages {
    @Volatile var baseUrl: String? = null
        private set
    @Volatile var authorization: String? = null
        private set

    fun use(session: YarmiplaySession?) {
        baseUrl = session?.baseUrl
        authorization = session?.authorization
    }
}

/**
 * `Authorization` for an image request, or null when [requestUrl] is not on the session's own host.
 * Library images also load without the token.
 */
fun sessionImageAuthorization(baseUrl: String?, authorization: String?, requestUrl: String): String? {
    if (baseUrl.isNullOrBlank() || authorization.isNullOrBlank()) return null
    if (serverLibraryImageUrl(baseUrl, requestUrl) == null) return null
    return authorization
}

/**
 * Adds the session token to library image requests that stay on the session host, and remembers
 * `Cache-Control` so a library card can load the picture again once that lifetime has passed.
 * A `#generation` left on the URL by the card is not sent: the server's path is the cache key.
 */
class ServerLibraryImageAuth : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val cleaned = chain.request().url.newBuilder().fragment(null).build()
        val auth = sessionImageAuthorization(ServerLibraryImages.baseUrl, ServerLibraryImages.authorization, cleaned.toString())
        val builder = chain.request().newBuilder().url(cleaned)
        if (auth != null) builder.header("Authorization", auth)
        val response = chain.proceed(builder.build())
        ServerLibraryImageFreshness.note(cleaned.toString(), response.header("Cache-Control"))
        return response
    }
}

/**
 * How long a library picture may stay cached, from the server's `Cache-Control`.
 * The card keeps one URL while that time still covers the bytes. After it, the next load uses a
 * new fragment so the previous bitmap is not shown again. The fragment is not part of the request.
 */
object ServerLibraryImageFreshness {
    private data class Entry(val generation: Int, val freshUntilMs: Long)

    private val entries = java.util.concurrent.ConcurrentHashMap<String, Entry>()
    private val maxAge = Regex("""(?:^|,\s*)max-age=(\d+)""", RegexOption.IGNORE_CASE)

    /** Records the lifetime of a response for [url]. No `Cache-Control` leaves the previous entry as it is. */
    fun note(url: String, cacheControl: String?, nowMs: Long = System.currentTimeMillis()) {
        val seconds = maxAgeSeconds(cacheControl) ?: return
        val base = canonicalUrl(url)
        synchronized(entries) {
            val generation = entries[base]?.generation ?: 0
            val until = if (seconds == 0) nowMs else nowMs + seconds * 1000L
            entries[base] = Entry(generation, until)
        }
    }

    /**
     * The model for a library card. Stable while the recorded lifetime still covers [nowMs].
     * Once it has passed, one new fragment is added and further calls keep it until the next response.
     */
    fun displayUrl(url: String, nowMs: Long = System.currentTimeMillis()): String {
        val base = canonicalUrl(url)
        synchronized(entries) {
            val entry = entries[base] ?: return base
            if (nowMs < entry.freshUntilMs) {
                return if (entry.generation == 0) base else "$base#${entry.generation}"
            }
            val next = entry.generation + 1
            entries[base] = Entry(next, Long.MAX_VALUE)
            return "$base#$next"
        }
    }

    /** The URL without a card generation fragment. */
    fun canonicalUrl(url: String): String {
        val hash = url.indexOf('#')
        return if (hash < 0) url else url.substring(0, hash)
    }

    /** Seconds from `max-age`, 0 for `no-cache` or `no-store`, or null when the header says nothing. */
    fun maxAgeSeconds(cacheControl: String?): Int? {
        if (cacheControl.isNullOrBlank()) return null
        if (cacheControl.contains("no-store", ignoreCase = true) || cacheControl.contains("no-cache", ignoreCase = true)) {
            return 0
        }
        return maxAge.find(cacheControl)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    internal fun reset() {
        entries.clear()
    }
}

/** A stream URL has to stay on the session host, the same rule as a library image. */
fun serverLibraryStreamUrl(baseUrl: String, raw: String?): String? = serverLibraryImageUrl(baseUrl, raw)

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

/**
 * `image` and `image_url` are the same same-host path for the library card. `image` wins when both
 * are set. A missing or off-host value leaves [ServerLibrary.imageUrl] null so the card can fall
 * back to the first item's picture.
 */
fun parseLibraries(text: String, baseUrl: String): List<ServerLibrary> {
    val array = parseJson(text) as? JsonArray ?: throw ServerLibraryException(SERVER_LIBRARY_ERROR)
    return array.mapNotNull { element ->
        val o = element as? JsonObject ?: return@mapNotNull null
        val id = o.text("id") ?: return@mapNotNull null
        val name = o.text("name") ?: return@mapNotNull null
        ServerLibrary(
            id = id,
            name = name,
            searchable = o.bool("searchable") == true,
            imageUrl = serverLibraryImageUrl(baseUrl, o.text("image") ?: o.text("image_url")),
            style = parseLibraryStyle(o.text("style")),
            audioOnly = if (o.present("audio_only")) o.bool("audio_only") == true else null,
            searchPlaceholder = o.text("search_placeholder"),
        )
    }
}

fun parseLibraryPage(text: String, baseUrl: String): ServerLibraryPage = parseLibraryListing(text, baseUrl)

/**
 * A library page object, or a bare array of the same items (the live-channels route may use either).
 * `image` is the newer same-host path; `image_url` is still accepted.
 */
fun parseLibraryListing(text: String, baseUrl: String): ServerLibraryPage {
    return when (val root = parseJson(text)) {
        is JsonArray -> ServerLibraryPage(root.mapNotNull { (it as? JsonObject)?.let { item -> parseLibraryItem(item, baseUrl) } }, null)
        is JsonObject -> {
            val items = (root["items"] as? JsonArray).orEmpty().mapNotNull { element ->
                (element as? JsonObject)?.let { parseLibraryItem(it, baseUrl) }
            }
            ServerLibraryPage(items, root.text("next_cursor"), root.int("total")?.takeIf { it >= 0 })
        }
        else -> throw ServerLibraryException(SERVER_LIBRARY_ERROR)
    }
}

private fun parseLibraryItem(o: JsonObject, baseUrl: String): ServerLibraryItem? {
    val id = o.text("id") ?: return null
    val title = o.text("title") ?: return null
    val wireKind = o.text("kind")
    val kind = when (wireKind) {
        "folder" -> ServerLibraryKind.FOLDER
        "video", "audio" -> ServerLibraryKind.VIDEO
        else -> return null
    }
    return ServerLibraryItem(
        id = id,
        title = title,
        subtitle = o.text("subtitle"),
        imageUrl = serverLibraryImageUrl(baseUrl, o.text("image") ?: o.text("image_url")),
        kind = kind,
        durationSeconds = o.number("duration_seconds")?.takeIf { it >= 0 },
        malStatus = MalListStatus.parse(o.text("mal_status")),
        malEpisodesWatched = o.int("mal_episodes_watched")?.takeIf { it >= 0 },
        malScore = o.int("mal_score")?.takeIf { it in 0..10 },
        episodeCount = o.int("episode_count")?.takeIf { it >= 0 },
        overview = o.text("overview"),
        year = o.int("year")?.takeIf { it in 1..9999 },
        episodeNumber = o.int("episode_number")?.takeIf { it >= 0 },
        played = o.bool("played") == true,
        live = o.bool("live") == true,
        liveTitle = o.text("live_title"),
        liveGame = o.text("live_game"),
        liveImageUrl = serverLibraryImageUrl(baseUrl, o.text("live_image")),
        category = o.text("category"),
        audioOnly = o.bool("audio_only") == true || wireKind == "audio",
        liveDeclared = o.present("live"),
    )
}

fun parseTicket(text: String): String {
    val root = parseJson(text) as? JsonObject ?: throw ServerLibraryException(SERVER_LIBRARY_ERROR)
    return root.text("ticket") ?: throw ServerLibraryException(messageOf(text) ?: SERVER_LIBRARY_ERROR)
}

/**
 * A ticket-only body (`{"ticket":"..."}`) has no status. A body that already names a status or a file is the
 * status payload, so a cache hit can start playback without a second round trip.
 */
fun parseAccepted(text: String, baseUrl: String): ServerLibraryAccepted {
    val root = parseJson(text) as? JsonObject ?: throw ServerLibraryException(SERVER_LIBRARY_ERROR)
    val ticket = root.text("ticket")
    val describesStatus = root.text("status") != null || root["file"] is JsonObject ||
        root.text("url") != null || root.text("stream_url") != null
    val status = if (describesStatus) parseStatus(text, baseUrl) else null
    if (ticket == null && status == null) throw ServerLibraryException(messageOf(text) ?: SERVER_LIBRARY_ERROR)
    return ServerLibraryAccepted(ticket, status)
}

fun parseStatus(text: String, baseUrl: String? = null): ServerLibraryStatus {
    val root = parseJson(text) as? JsonObject ?: throw ServerLibraryException(SERVER_LIBRARY_ERROR)
    val raw = root.text("status")?.lowercase()
    val phase = root.text("phase")?.lowercase()
    val fraction = root.fraction("progress", "fraction", "percent")
    val message = root.text("message")
    val file = fileOf(root["file"] as? JsonObject) ?: streamFile(baseUrl, root.text("url") ?: root.text("stream_url"))
    val state = when (raw) {
        "ready", "complete", "completed" -> ServerLibraryState.READY
        "failed", "error" -> ServerLibraryState.FAILED
        "pending", "preparing", "working", "buffering" -> ServerLibraryState.PENDING
        null -> if (file != null) ServerLibraryState.READY else throw ServerLibraryException(messageOf(text) ?: SERVER_LIBRARY_ERROR)
        // A status this client does not know yet is still in progress. Failing it would break a newer server.
        else -> ServerLibraryState.PENDING
    }
    val working = when (raw) {
        "preparing", "working", "buffering" -> true
        // Server 1.8.5 keeps `status` as `pending` and says `phase` is `preparing`.
        "pending" -> fraction != null || message != null || phase.isWorkPhase()
        null -> false
        "ready", "complete", "completed", "failed", "error" -> false
        else -> true
    }
    return ServerLibraryStatus(state, file, message, fraction, working)
}

/** A non-terminal `phase` means the server is still preparing the file. */
private fun String?.isWorkPhase(): Boolean = when (this) {
    null -> false
    "ready", "complete", "completed", "failed", "error", "done", "idle" -> false
    else -> true
}

private fun fileOf(f: JsonObject?): ServerLibraryFile? {
    if (f == null) return null
    val name = f.text("name") ?: return null
    val id = f.text("relay_id") ?: return null
    val size = f.long("size_bytes") ?: f.long("size") ?: f.long("bytes")
    return ServerLibraryFile(name, id, size?.takeIf { it > 0 })
}

/** A same-host `/yarmiplay/files/{id}` URL is the relay file the player already knows how to open. */
internal fun streamFile(baseUrl: String?, raw: String?): ServerLibraryFile? {
    if (baseUrl.isNullOrBlank() || raw.isNullOrBlank()) return null
    val url = serverLibraryStreamUrl(baseUrl, raw) ?: return null
    val http = url.toHttpUrlOrNull() ?: return null
    val parts = http.pathSegments
    val index = parts.indexOf("files")
    if (index < 0 || index + 1 >= parts.size) return null
    val id = parts[index + 1]
    if (!RELAY_FILE_ID.matches(id)) return null
    val name = http.queryParameter("name")?.takeIf { it.isNotBlank() } ?: "video"
    return ServerLibraryFile(name, id, null)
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

/** The search box hint: the server's `search_placeholder`, or [fallback] when that field was omitted. */
fun librarySearchHint(placeholder: String?, fallback: String): String =
    placeholder?.trim()?.takeIf { it.isNotEmpty() } ?: fallback

/**
 * One page of a library.
 * A typed search uses [ServerLibraryApi.search], including the next page ([cursor]). Inside a folder the search
 * keeps [parentId] so it stays in that folder, unless [searchInFolder] is false, which searches the whole library.
 * A server that ignores `parent` on search still returns a result. A blank query is the server's own list, not an
 * empty search. A library that is not searchable ignores [query] and keeps listing [parentId].
 * [limit] is optional. A server that does not know it uses its own page size.
 */
suspend fun ServerLibraryApi.libraryPage(
    libraryId: String,
    parentId: String?,
    query: String,
    searchable: Boolean,
    cursor: String?,
    limit: Int? = null,
    searchInFolder: Boolean = parentId != null,
): ServerLibraryPage {
    val typed = query.trim().takeIf { searchable && it.isNotEmpty() }
    val parent = if (typed == null || searchInFolder) parentId else null
    return if (typed != null) {
        search(libraryId, typed, parent, cursor, limit)
    } else {
        items(libraryId, parent, null, cursor, limit)
    }
}

/** Phone pages stay a bit shorter. Desktop, tablet and TV ask for a larger page; the server may still send less. */
const val LIBRARY_PAGE_LIMIT_PHONE = 60
const val LIBRARY_PAGE_LIMIT_LARGE = 100

/** How close to the last loaded row the next page is requested. A short page that already fits still requests more. */
const val LIBRARY_PREFETCH_PHONE = 18
const val LIBRARY_PREFETCH_LARGE = 24

fun libraryPageLimit(kind: DeviceKind): Int =
    if (kind == DeviceKind.PHONE) LIBRARY_PAGE_LIMIT_PHONE else LIBRARY_PAGE_LIMIT_LARGE

fun libraryPrefetchDistance(kind: DeviceKind): Int =
    if (kind == DeviceKind.PHONE) LIBRARY_PREFETCH_PHONE else LIBRARY_PREFETCH_LARGE

/**
 * True when another page should be requested: the last visible row is within [distance] of the end, or every
 * loaded row already fits, so a short first page on a large screen still continues.
 */
fun shouldPrefetchNextPage(lastVisibleIndex: Int, itemCount: Int, canScrollForward: Boolean, distance: Int): Boolean {
    if (itemCount <= 0 || lastVisibleIndex < 0) return false
    if (lastVisibleIndex >= itemCount - distance.coerceAtLeast(1)) return true
    return !canScrollForward
}

/** A quiet count for a folder header. Null when the server did not send a total. */
fun libraryCountLabel(total: Int?, shown: Int): String? {
    val count = total?.takeIf { it > 0 } ?: return null
    return if (shown in 1 until count) "$shown of $count" else "$count items"
}

private fun limitValue(limit: Int?): String? = limit?.takeIf { it > 0 }?.toString()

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

private fun JsonObject.present(key: String): Boolean = this[key]?.let { it !is JsonNull } == true

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.number(key: String): Double? {
    val p = this[key] as? JsonPrimitive ?: return null
    return p.doubleOrNull ?: p.longOrNull?.toDouble() ?: p.intOrNull?.toDouble()
}

private fun JsonObject.long(key: String): Long? {
    val p = this[key] as? JsonPrimitive ?: return null
    p.longOrNull?.let { return it }
    p.intOrNull?.let { return it.toLong() }
    val value = p.doubleOrNull ?: return null
    val whole = value.toLong()
    return if (kotlin.math.abs(value - whole) < 0.001) whole else null
}

private fun JsonObject.fraction(vararg keys: String): Float? {
    for (key in keys) {
        val n = number(key) ?: continue
        if (n.isNaN() || n < 0) continue
        val scaled = if (n > 1.0) n / 100.0 else n
        return scaled.toFloat().coerceIn(0f, 1f)
    }
    return null
}

private fun JsonObject.int(key: String): Int? {
    val p = this[key] as? JsonPrimitive ?: return null
    p.intOrNull?.let { return it }
    p.longOrNull?.let { if (it in Int.MIN_VALUE..Int.MAX_VALUE.toLong()) return it.toInt() }
    val value = p.doubleOrNull ?: return null
    val whole = value.toInt()
    return if (kotlin.math.abs(value - whole) < 0.001) whole else null
}
