package com.yarmiplaytv.media.jellyfin

import com.yarmiplaytv.media.EpisodeInfo
import com.yarmiplaytv.media.ExternalSubtitle
import com.yarmiplaytv.media.FileNames
import com.yarmiplaytv.media.StoredSeekFrames
import com.yarmiplaytv.media.TITLE_SEPARATOR
import com.yarmiplaytv.media.TrickplaySet
import com.yarmiplaytv.media.isTextSubtitleCodec
import com.yarmiplaytv.media.trickplayWidth
import com.yarmiplaytv.media.FilenameIndex
import com.yarmiplaytv.media.MatchKind
import com.yarmiplaytv.media.MediaItem
import com.yarmiplaytv.media.MediaItemType
import com.yarmiplaytv.media.MediaSource
import com.yarmiplaytv.media.MediaSourceException
import com.yarmiplaytv.media.PlayableMedia
import com.yarmiplaytv.media.retryWhileNetworkDown
import com.yarmiplaytv.media.PlaybackReport
import com.yarmiplaytv.media.ReportState
import com.yarmiplaytv.media.ResolveResult
import com.yarmiplaytv.media.SkipSegment
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap

class JellyfinSource(
    private val client: JellyfinClient,
    session: JellyfinSession,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Persists a token signed in again from the saved password. The saved URL is not rewritten. */
    private val onSession: (JellyfinSession) -> Unit = {},
) : MediaSource {

    @Volatile var session: JellyfinSession = session
        private set

    override val key: String get() = keyOf(session)
    override val kind: String get() = KIND
    override val displayName: String get() = session.serverName

    /**
     * Request base for this process/source instance. Starts at the preferred HTTPS probe; may switch to plain
     * HTTP after a TLS handshake error for the rest of this instance only — [session.serverUrl] is never rewritten.
     */
    @Volatile private var requestBase: String = JellyfinClient.preferredProbeUrl(session)

    private val base get() = requestBase
    private val token get() = session.accessToken

    /** Requests go over plain `http://` right now (the saved URL, or this run's fallback). */
    val onPlainHttp: Boolean get() = requestBase.startsWith("http://", ignoreCase = true)

    @Volatile private var cachedLibraries: Pair<Long, List<MediaItem>>? = null

    /**
     * Startup validation and the library screen both change [requestBase]. One runs at a time, so a reset cannot
     * undo a fallback in the middle of the other request.
     */
    private val probe = Mutex()

    suspend fun <T> withProbe(block: suspend () -> T): T = probe.withLock { block() }

    /** Prefer HTTPS again (e.g. on reconnect); next call will fall back to HTTP only if TLS still fails. */
    fun resetToPreferredProbe() {
        requestBase = JellyfinClient.preferredProbeUrl(session)
        cachedLibraries = null
    }

    /**
     * After a plain-HTTP SSL failure against the preferred probe, switch this instance to HTTP if it validates.
     * Does not persist. Returns false when HTTP also fails.
     */
    suspend fun adoptPlainHttpFallback(error: Throwable): Boolean {
        val http = client.reachablePlainHttp(session, error) ?: return false
        requestBase = http
        return true
    }

    private suspend fun items(query: HttpUrl.Builder.() -> Unit): List<BaseItemDto> =
        client.get<ItemsResult>(base, token, "Items") {
            addQueryParameter("userId", session.userId)
            addQueryParameter("enableTotalRecordCount", "false")
            query()
        }.items

    override suspend fun libraries(): List<MediaItem> = withProbe {
        val cached = cachedLibraries
        val now = clock()
        if (cached != null && now - cached.first < 60_000) {
            return@withProbe cached.second
        }
        val views = retryWhileNetworkDown { fetchViews() }
        val result = views.items
            .filter { it.collectionType == null || it.collectionType in VIDEO_COLLECTIONS }
            .map { it.toMediaItem(forceType = MediaItemType.LIBRARY) }
        cachedLibraries = now to result
        result
    }

    private suspend fun fetchViews(allowReauth: Boolean = true): ItemsResult {
        try {
            return try {
                client.get(base, token, "UserViews") { addQueryParameter("userId", session.userId) }
            } catch (e: MediaSourceException) {
                if (e.httpCode != 404) throw e
                client.get(base, token, "Users/${session.userId}/Views") { }
            }
        } catch (e: MediaSourceException) {
            if (allowReauth && (e.httpCode == 401 || e.httpCode == 403) && reauthenticate()) {
                return fetchViews(allowReauth = false)
            }
            val probe = JellyfinClient.preferredProbeUrl(session)
            if (!adoptPlainHttpFallback(e)) throw e
            return try {
                client.get(requestBase, token, "UserViews") { addQueryParameter("userId", session.userId) }
            } catch (httpErr: MediaSourceException) {
                if (httpErr.httpCode == 404) {
                    client.get(requestBase, token, "Users/${session.userId}/Views") { }
                } else if (allowReauth && (httpErr.httpCode == 401 || httpErr.httpCode == 403) && reauthenticate()) {
                    fetchViews(allowReauth = false)
                } else {
                    throw JellyfinClient.bothSchemesFailed(probe, e, requestBase, httpErr)
                }
            }
        }
    }

    /**
     * Signs in again with the password kept on the session. A shared server has no password here.
     * The new token stays on this instance; [onSession] writes it back. A wrong password leaves the session as it was.
     */
    private suspend fun reauthenticate(): Boolean {
        val saved = session
        if (saved.password.isEmpty() || saved.isShared) return false
        val fresh = try {
            client.login(saved.serverUrl, saved.userName, saved.password)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        session = fresh.copy(
            password = saved.password,
            preferHttps = saved.preferHttps,
            lanAddress = saved.lanAddress.ifEmpty { fresh.lanAddress },
            sharedBy = saved.sharedBy,
            candidateUrls = saved.candidateUrls.ifEmpty { fresh.candidateUrls },
            noLongerShared = false,
        )
        cachedLibraries = null
        onSession(session)
        return true
    }

    override suspend fun children(parent: MediaItem): List<MediaItem> {
        if (parent.type == MediaItemType.LIBRARY && parent.collectionType == "music") {
            return listOf(
                MediaItem(id = "${parent.id}:artists", name = "Artists", type = MediaItemType.FOLDER, isFolder = true, collectionType = "music_artists", sourceKey = key),
                MediaItem(id = "${parent.id}:albums", name = "Albums", type = MediaItemType.FOLDER, isFolder = true, collectionType = "music_albums", sourceKey = key),
                MediaItem(id = "${parent.id}:tracks", name = "All Tracks", type = MediaItemType.FOLDER, isFolder = true, collectionType = "music_tracks", sourceKey = key),
            )
        }
        val dtos = when {
            parent.collectionType == "music_artists" -> items {
                addQueryParameter("parentId", parent.id.removeSuffix(":artists"))
                addQueryParameter("recursive", "true")
                addQueryParameter("includeItemTypes", "MusicArtist")
                addQueryParameter("sortBy", "SortName")
                addQueryParameter("fields", LIST_FIELDS)
            }
            parent.collectionType == "music_albums" -> items {
                addQueryParameter("parentId", parent.id.removeSuffix(":albums"))
                addQueryParameter("recursive", "true")
                addQueryParameter("includeItemTypes", "MusicAlbum")
                addQueryParameter("sortBy", "SortName")
                addQueryParameter("fields", LIST_FIELDS)
            }
            parent.collectionType == "music_tracks" -> items {
                addQueryParameter("parentId", parent.id.removeSuffix(":tracks"))
                addQueryParameter("recursive", "true")
                addQueryParameter("includeItemTypes", "Audio")
                addQueryParameter("sortBy", "SortName")
                addQueryParameter("limit", "500")
                addQueryParameter("fields", LIST_FIELDS)
            }
            parent.type == MediaItemType.ARTIST -> items {
                addQueryParameter("artistIds", parent.id)
                addQueryParameter("recursive", "true")
                addQueryParameter("includeItemTypes", "MusicAlbum,Audio")
                addQueryParameter("sortBy", "IsFolder,ProductionYear,SortName")
                addQueryParameter("sortOrder", "Descending")
                addQueryParameter("fields", LIST_FIELDS)
            }
            parent.type == MediaItemType.ALBUM -> items {
                addQueryParameter("parentId", parent.id)
                addQueryParameter("includeItemTypes", "Audio")
                addQueryParameter("sortBy", "ParentIndexNumber,IndexNumber,SortName")
                addQueryParameter("fields", LIST_FIELDS)
            }
            parent.type == MediaItemType.SEASON && parent.seriesId != null ->
                client.get<ItemsResult>(base, token, "Shows/${parent.seriesId}/Episodes") {
                    addQueryParameter("userId", session.userId)
                    addQueryParameter("seasonId", parent.id)
                    addQueryParameter("fields", LIST_FIELDS)
                }.items
            parent.type == MediaItemType.LIBRARY && parent.collectionType == "tvshows" -> items {
                addQueryParameter("parentId", parent.id)
                addQueryParameter("recursive", "true")
                addQueryParameter("includeItemTypes", "Series")
                addQueryParameter("sortBy", "SortName")
                addQueryParameter("fields", LIST_FIELDS)
            }
            parent.type == MediaItemType.LIBRARY && parent.collectionType == "movies" -> items {
                addQueryParameter("parentId", parent.id)
                addQueryParameter("recursive", "true")
                addQueryParameter("includeItemTypes", "Movie")
                addQueryParameter("sortBy", "SortName")
                addQueryParameter("fields", LIST_FIELDS)
            }
            else -> items {
                addQueryParameter("parentId", parent.id)
                addQueryParameter("sortBy", if (parent.type == MediaItemType.SERIES) "SortName" else "IsFolder,SortName")
                addQueryParameter("fields", LIST_FIELDS)
            }
        }
        return dtos.map { it.toMediaItem() }
    }

    override suspend fun search(query: String, limit: Int): List<MediaItem> {
        if (query.isBlank()) return emptyList()
        return items {
            addQueryParameter("searchTerm", query.trim())
            addQueryParameter("recursive", "true")
            addQueryParameter("includeItemTypes", "Series,Movie,Episode,Video,MusicArtist,MusicAlbum,Audio")
            addQueryParameter("limit", limit.toString())
            addQueryParameter("fields", LIST_FIELDS)
            addQueryParameter("imageTypeLimit", "1")
        }.map { it.toMediaItem() }
    }

    override suspend fun recent(limit: Int): List<MediaItem> = withProbe {
        val resume = runCatching {
            client.get<ItemsResult>(base, token, "UserItems/Resume") {
                addQueryParameter("userId", session.userId)
                addQueryParameter("limit", limit.toString())
                addQueryParameter("mediaTypes", "Video")
                addQueryParameter("fields", LIST_FIELDS)
            }.items
        }.getOrElse {
            runCatching {
                client.get<ItemsResult>(base, token, "Users/${session.userId}/Items/Resume") {
                    addQueryParameter("limit", limit.toString())
                    addQueryParameter("fields", LIST_FIELDS)
                }.items
            }.getOrDefault(emptyList())
        }
        val latest = items {
            addQueryParameter("recursive", "true")
            addQueryParameter("includeItemTypes", "Episode,Movie")
            addQueryParameter("sortBy", "DateCreated")
            addQueryParameter("sortOrder", "Descending")
            addQueryParameter("limit", limit.toString())
            addQueryParameter("fields", LIST_FIELDS)
        }
        (resume + latest).distinctBy { it.id }.take(limit).map { it.toMediaItem() }
    }

    override suspend fun playable(item: MediaItem): PlayableMedia {
        val dto = items {
            addQueryParameter("ids", item.id)
            addQueryParameter("fields", "Path,MediaSources")
        }.firstOrNull() ?: throw MediaSourceException("Item ${item.name} no longer exists")
        return playableFrom(dto)
    }

    private fun playableFrom(dto: BaseItemDto): PlayableMedia {
        val source = dto.mediaSources?.firstOrNull { it.protocol == null || it.protocol == "File" }
            ?: dto.mediaSources?.firstOrNull()
        val path = source?.path ?: dto.path ?: throw MediaSourceException("${dto.name} has no file")
        val ticks = source?.runTimeTicks ?: dto.runTimeTicks ?: 0L
        source?.id?.let { mediaSourceIds[dto.id] = it }
        rememberStreams(dto.id, source)
        val isAudio = dto.type == "Audio"
        val item = dto.toMediaItem()
        val title = when {
            item.artistName != null && item.type == MediaItemType.TRACK -> "${item.artistName}$TITLE_SEPARATOR${item.name}"
            item.seriesName != null -> "${item.seriesName}$TITLE_SEPARATOR${item.displayTitle}"
            else -> item.displayTitle
        }
        return PlayableMedia(
            itemId = dto.id,
            url = streamUrl(dto.id, source?.id, isAudio = isAudio),
            fileName = FileNames.baseName(path),
            sizeBytes = source?.size ?: 0L,
            durationSeconds = ticks / TICKS_PER_SECOND,
            title = title,
            sourceKey = key,
            episode = dto.episodeInfo(),
        )
    }

    /** An episode's show, season and number as Jellyfin has them; a MyAnimeList id when an anime plugin set one. */
    private fun BaseItemDto.episodeInfo(): EpisodeInfo? {
        if (type != "Episode") return null
        val series = seriesName?.takeIf { it.isNotBlank() } ?: return null
        val mal = providerIds?.entries?.firstOrNull { it.key.equals("MyAnimeList", true) || it.key.equals("Mal", true) }?.value?.toIntOrNull()
        return EpisodeInfo(series, parentIndexNumber, indexNumber, productionYear, seriesKey = "$key/${seriesId ?: series}", malId = mal)
    }

    /** The media source (version) each item was last resolved to, so reports name the one being played. */
    private val mediaSourceIds = ConcurrentHashMap<String, String>()

    /** Subtitle files beside the item, from the last time its media source was read. */
    private val subsByItem = ConcurrentHashMap<String, List<ExternalSubtitle>>()

    private fun rememberStreams(itemId: String, source: MediaSourceInfo?) {
        subsByItem[itemId] = source?.mediaStreams.orEmpty().mapNotNull { stream ->
            if (stream.type != "Subtitle" || stream.isExternal != true || !isTextSubtitleCodec(stream.codec)) return@mapNotNull null
            val delivery = stream.deliveryUrl?.takeIf { it.isNotBlank() }
                ?: subtitleStreamPath(itemId, source?.id, stream)
                ?: return@mapNotNull null
            val title = stream.displayTitle?.takeIf { it.isNotBlank() } ?: "Subtitles"
            ExternalSubtitle(withToken(delivery), title, stream.language?.takeIf { it.isNotBlank() })
        }
    }

    /**
     * Jellyfin only fills DeliveryUrl in a PlaybackInfo answer; the item listings this reads leave it out, so a
     * sidecar there is fetched from the server's own subtitle endpoint, in the file's own format.
     */
    private fun subtitleStreamPath(itemId: String, mediaSourceId: String?, stream: MediaStreamDto): String? {
        val index = stream.index ?: return null
        val sourceId = mediaSourceId?.takeIf { it.isNotBlank() } ?: return null
        val extension = when (val codec = stream.codec?.lowercase()) {
            "subrip" -> "srt"
            "webvtt" -> "vtt"
            null -> return null
            else -> codec
        }
        return "Videos/$itemId/$sourceId/Subtitles/$index/Stream.$extension"
    }

    private fun withToken(delivery: String): String {
        val absolute = if (delivery.startsWith("http://") || delivery.startsWith("https://")) delivery
        else joinBase(delivery)
        if ("api_key=" in absolute) return absolute
        val key = java.net.URLEncoder.encode(token, "UTF-8")
        return absolute + (if ('?' in absolute) "&" else "?") + "api_key=$key"
    }

    /**
     * A reverse proxy serves Jellyfin under a prefix (`https://example.com/jellyfin`). PlaybackInfo's
     * DeliveryUrl is already an absolute path that includes that prefix (`/jellyfin/Videos/...`).
     * Prepending [base] again would request `/jellyfin/jellyfin/Videos/...` and the sidecar 404s.
     * A path that does not include the prefix (`/Videos/...`) is still resolved under [base].
     */
    private fun joinBase(delivery: String): String {
        val trimmedBase = base.trimEnd('/')
        val baseUrl = trimmedBase.toHttpUrlOrNull()
        val basePath = baseUrl?.encodedPath?.trimEnd('/').orEmpty()
        val pathOnly = delivery.substringBefore('?')
        if (baseUrl != null && pathOnly.startsWith("/") && basePath.isNotEmpty() &&
            (pathOnly == basePath || pathOnly.startsWith("$basePath/"))
        ) {
            val origin = baseUrl.newBuilder().encodedPath("/").query(null).fragment(null).build()
            return origin.resolve(delivery.trimStart('/'))?.toString()
                ?: (origin.toString().trimEnd('/') + delivery)
        }
        return trimmedBase + "/" + delivery.trimStart('/')
    }

    override suspend fun storedSeekFrames(itemId: String): StoredSeekFrames? {
        val dto = items {
            addQueryParameter("ids", itemId)
            addQueryParameter("fields", "Path,MediaSources")
        }.firstOrNull() ?: return null
        val source = dto.mediaSources?.firstOrNull { it.protocol == null || it.protocol == "File" }
            ?: dto.mediaSources?.firstOrNull()
        rememberStreams(itemId, source)
        val sets = source?.trickplay.orEmpty()
        val width = trickplayWidth(sets.keys.mapNotNull { it.toIntOrNull() }) ?: return null
        val info = sets[width.toString()] ?: return null
        if (info.interval <= 0 || info.thumbnailCount <= 0 || info.tileWidth <= 0 || info.tileHeight <= 0) return null
        return StoredSeekFrames.Jellyfin(
            base, itemId, width, token,
            TrickplaySet(info.interval, info.width, info.height, info.tileWidth, info.tileHeight, info.thumbnailCount),
        )
    }

    override suspend fun externalSubtitles(itemId: String): List<ExternalSubtitle> {
        if (!subsByItem.containsKey(itemId)) storedSeekFrames(itemId)
        return subsByItem[itemId].orEmpty()
    }

    override suspend fun reportPlayback(report: PlaybackReport) {
        val path = when (report.state) {
            ReportState.STARTED -> "Sessions/Playing"
            ReportState.PLAYING, ReportState.PAUSED -> "Sessions/Playing/Progress"
            ReportState.STOPPED -> "Sessions/Playing/Stopped"
        }
        val body = PlaybackProgressBody(
            itemId = report.itemId,
            mediaSourceId = mediaSourceIds[report.itemId],
            playSessionId = report.sessionId,
            positionTicks = (report.positionSeconds * TICKS_PER_SECOND).toLong(),
            isPaused = report.state == ReportState.PAUSED,
        )
        client.postRaw(base, token, path, client.json.encodeToString(PlaybackProgressBody.serializer(), body)) { }
        if (report.markWatched) markPlayed(report.itemId)
    }

    override suspend fun skipSegments(itemId: String): List<SkipSegment> {
        val result = try {
            client.get<MediaSegmentsResult>(base, token, "MediaSegments/$itemId") {
                addQueryParameter("includeSegmentTypes", "Intro")
                addQueryParameter("includeSegmentTypes", "Outro")
            }
        } catch (e: MediaSourceException) {
            // Before 10.10 there are no media segments.
            if (e.httpCode == 404) return emptyList()
            throw e
        }
        return result.items.mapNotNull { s ->
            val kind = when (s.type) {
                "Intro" -> SkipSegment.Kind.OPENING
                "Outro" -> SkipSegment.Kind.ENDING
                else -> return@mapNotNull null
            }
            SkipSegment(kind, s.startTicks.toDouble() / TICKS_PER_SECOND, s.endTicks.toDouble() / TICKS_PER_SECOND)
                .takeIf { it.end > it.start }
        }.sortedBy { it.start }
    }

    override suspend fun seasonEpisodes(itemId: String): List<PlayableMedia> {
        val episode = items { addQueryParameter("ids", itemId) }.firstOrNull() ?: return emptyList()
        val series = episode.seriesId ?: return emptyList()
        val season = episode.seasonId ?: return emptyList()
        return client.get<ItemsResult>(base, token, "Shows/$series/Episodes") {
            addQueryParameter("userId", session.userId)
            addQueryParameter("seasonId", season)
            addQueryParameter("fields", "Path,MediaSources")
        }.items.mapNotNull { runCatching { playableFrom(it) }.getOrNull() }
    }

    private suspend fun markPlayed(itemId: String) {
        try {
            client.postRaw(base, token, "UserPlayedItems/$itemId", null) { addQueryParameter("userId", session.userId) }
        } catch (e: MediaSourceException) {
            if (e.httpCode != 404) throw e
            client.postRaw(base, token, "Users/${session.userId}/PlayedItems/$itemId", null) { }
        }
    }

    fun streamUrl(itemId: String, mediaSourceId: String?, isAudio: Boolean = false): String {
        val endpoint = if (isAudio) "Audio/$itemId/stream" else "Videos/$itemId/stream"
        return client.url(base, endpoint) {
            addQueryParameter("static", "true")
            if (mediaSourceId != null) addQueryParameter("mediaSourceId", mediaSourceId)
            addQueryParameter("api_key", token)
        }.toString()
    }

    override fun imageUrl(item: MediaItem, maxWidth: Int): String? {
        val tag = item.imageTag ?: return null
        return client.url(base, "Items/${item.id}/Images/Primary") {
            addQueryParameter("maxWidth", maxWidth.toString())
            addQueryParameter("quality", "90")
            addQueryParameter("tag", tag)
        }.toString()
    }

    // --- Filename resolution (shared playlist auto-load) ------------------------------------

    private val index = FilenameIndex(clock, MIN_REFRESH_MS)

    /** Builds (or refreshes) the basename index of every video file across the user's libraries. */
    suspend fun refreshIndex(force: Boolean = false) = index.refresh(force) {
        val entries = ArrayList<FilenameIndex.Entry>()
        var start = 0
        while (true) {
            val page: ItemsResult = client.get(base, token, "Items") {
                addQueryParameter("userId", session.userId)
                addQueryParameter("recursive", "true")
                addQueryParameter("includeItemTypes", "Movie,Episode,Video,MusicVideo,Audio")
                addQueryParameter("fields", "Path")
                addQueryParameter("enableImages", "false")
                addQueryParameter("enableUserData", "false")
                addQueryParameter("startIndex", start.toString())
                addQueryParameter("limit", PAGE_SIZE.toString())
            }
            page.items.forEach { dto -> dto.path?.let { entries += FilenameIndex.Entry(dto.id, FileNames.baseName(it)) } }
            start += page.items.size
            if (page.items.isEmpty() || start >= page.totalRecordCount) break
        }
        entries
    }

    val indexedFileCount: Int get() = index.size

    override suspend fun findExact(fileName: String): ResolveResult.Found? {
        val name = FileNames.baseName(fileName.trim())
        if (name.isEmpty()) return null
        if (!index.isBuilt) runCatching { refreshIndex() }
        var candidates = index.exact(name)
        if (candidates.isEmpty()) {
            runCatching { refreshIndex() }
            candidates = index.exact(name)
        }
        return foundIn(candidates, MatchKind.EXACT_FILENAME)
    }

    override suspend fun resolveByFilename(fileName: String): ResolveResult {
        val name = FileNames.baseName(fileName.trim())
        if (name.isEmpty()) return ResolveResult.NotFound(fileName, "Empty file name")

        lookupIndex(name)?.let { return it }
        // A miss may just mean the index is stale (new file added since we built it).
        runCatching { refreshIndex() }
        lookupIndex(name)?.let { return it }

        return try {
            searchParsed(name) ?: ResolveResult.NotFound(name, "Not found in ${session.serverName}")
        } catch (e: MediaSourceException) {
            ResolveResult.NotFound(name, e.message ?: "Lookup failed")
        }
    }

    private suspend fun lookupIndex(name: String): ResolveResult? {
        if (!index.isBuilt) runCatching { refreshIndex() }
        val (candidates, kind) = index.lookup(name) ?: return null
        return foundIn(candidates, kind)
    }

    private suspend fun foundIn(candidates: List<FilenameIndex.Entry>, kind: MatchKind): ResolveResult.Found? {
        for (candidate in candidates) {
            val dto = runCatching {
                items {
                    addQueryParameter("ids", candidate.id)
                    addQueryParameter("fields", "Path,MediaSources,$LIST_FIELDS")
                }.firstOrNull()
            }.getOrNull() ?: continue
            val playable = runCatching { playableFrom(dto) }.getOrNull() ?: continue
            return ResolveResult.Found(dto.toMediaItem(), playable, kind)
        }
        return null
    }

    private suspend fun searchParsed(name: String): ResolveResult? {
        val parsed = FileNames.parse(name)
        if (parsed.title.isBlank()) return null
        val fields = "Path,MediaSources,$LIST_FIELDS"
        if (parsed.episode != null) {
            val series = items {
                addQueryParameter("searchTerm", parsed.title)
                addQueryParameter("recursive", "true")
                addQueryParameter("includeItemTypes", "Series")
                addQueryParameter("limit", "5")
            }
            for (s in series) {
                val episodes = items {
                    addQueryParameter("parentId", s.id)
                    addQueryParameter("recursive", "true")
                    addQueryParameter("includeItemTypes", "Episode")
                    addQueryParameter("fields", fields)
                }
                val match = episodes.firstOrNull {
                    it.indexNumber == parsed.episode && (parsed.season == null || it.parentIndexNumber == parsed.season)
                } ?: episodes.firstOrNull { it.indexNumber == parsed.episode && parsed.season == 1 && it.parentIndexNumber == null }
                if (match != null) return ResolveResult.Found(match.toMediaItem(), playableFrom(match), MatchKind.PARSED_SEARCH)
            }
            return null
        }
        val movies = items {
            addQueryParameter("searchTerm", parsed.title)
            addQueryParameter("recursive", "true")
            addQueryParameter("includeItemTypes", "Movie,Video")
            addQueryParameter("limit", "10")
            addQueryParameter("fields", fields)
        }
        val match = movies.firstOrNull { parsed.year != null && it.productionYear == parsed.year }
            ?: movies.singleOrNull()
            ?: return null
        return ResolveResult.Found(match.toMediaItem(), playableFrom(match), MatchKind.PARSED_SEARCH)
    }

    private fun BaseItemDto.toMediaItem(forceType: MediaItemType? = null): MediaItem {
        val t = forceType ?: when (type) {
            "CollectionFolder", "UserView" -> MediaItemType.LIBRARY
            "Series" -> MediaItemType.SERIES
            "Season" -> MediaItemType.SEASON
            "Episode" -> MediaItemType.EPISODE
            "Movie" -> MediaItemType.MOVIE
            "Video", "MusicVideo" -> MediaItemType.VIDEO
            "MusicArtist" -> MediaItemType.ARTIST
            "MusicAlbum" -> MediaItemType.ALBUM
            "Audio" -> MediaItemType.TRACK
            "Folder", "BoxSet" -> MediaItemType.FOLDER
            else -> if (isFolder == true) MediaItemType.FOLDER else MediaItemType.OTHER
        }
        val artist = artists?.firstOrNull() ?: albumArtist ?: seriesName
        return MediaItem(
            id = id,
            name = name ?: "",
            type = t,
            isFolder = isFolder ?: (t in setOf(MediaItemType.LIBRARY, MediaItemType.FOLDER, MediaItemType.SERIES, MediaItemType.SEASON, MediaItemType.ARTIST, MediaItemType.ALBUM)),
            collectionType = collectionType,
            overview = overview,
            year = productionYear,
            indexNumber = indexNumber,
            parentIndexNumber = parentIndexNumber,
            seriesName = seriesName,
            seriesId = seriesId ?: if (t == MediaItemType.SERIES) id else null,
            artistName = artist,
            albumName = album,
            albumId = albumId,
            durationSeconds = runTimeTicks?.let { it / TICKS_PER_SECOND },
            path = path ?: mediaSources?.firstOrNull()?.path,
            imageTag = imageTags?.get("Primary"),
            played = userData?.played ?: false,
            resumeSeconds = (userData?.playbackPositionTicks ?: 0L) / TICKS_PER_SECOND,
            sourceKey = key,
        )
    }

    companion object {
        const val KIND = "jellyfin"

        /**
         * Identity of a saved Jellyfin entry: its base URL (not ServerId).
         * The same Jellyfin instance at a LAN IP and a public URL are two entries so both stay saved.
         * Signing in again at the same address replaces that entry.
         */
        fun keyOf(session: JellyfinSession): String {
            val url = session.serverUrl.trim().trimEnd('/')
            return "$KIND:${url.ifEmpty { session.serverId }}"
        }

        /** Pre-2.8.7 key for a session (`jellyfin:<ServerId>`), or null when ServerId is empty. */
        fun legacyKeyOf(session: JellyfinSession): String? =
            session.serverId.trim().takeIf { it.isNotEmpty() }?.let { "$KIND:$it" }

        /**
         * Rewrites a preferred-server / MAL key that used `jellyfin:<ServerId>` to `jellyfin:<url>`
         * for [servers], and `jellyfin:http://…` to `jellyfin:https://…` when 2.9.2 restored HTTPS.
         * Leaves the key unchanged when it doesn't match.
         */
        fun migrateStoredKey(key: String, servers: List<JellyfinSession>): String {
            if (key.isEmpty() || !key.startsWith("$KIND:")) return key
            for (session in servers) {
                val legacy = legacyKeyOf(session) ?: continue
                val modern = keyOf(session)
                if (legacy == modern) continue
                if (key == legacy || key.startsWith("$legacy/") || key.startsWith("$legacy|")) {
                    return modern + key.removePrefix(legacy)
                }
            }
            for (session in servers) {
                val modern = keyOf(session)
                val http = JellyfinClient.plainHttpUrl(session.serverUrl) ?: continue
                val oldKey = "$KIND:$http"
                if (oldKey == modern) continue
                if (key == oldKey || key.startsWith("$oldKey/") || key.startsWith("$oldKey|")) {
                    return modern + key.removePrefix(oldKey)
                }
            }
            return key
        }

        private const val TICKS_PER_SECOND = 10_000_000.0
        private const val PAGE_SIZE = 2000
        private const val MIN_REFRESH_MS = 30_000L
        private const val LIST_FIELDS = "Overview,Path,ProductionYear,ProviderIds,Album,AlbumId,AlbumArtist,Artists"
        private val VIDEO_COLLECTIONS = setOf("movies", "tvshows", "homevideos", "musicvideos", "mixed", "folders", "boxsets", "music")
    }
}
