package com.yarmiplaytv

import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.yarmiplaytv.data.AppSettings
import com.yarmiplaytv.data.KnownServer
import com.yarmiplaytv.data.SettingsStore
import com.yarmiplaytv.device.DeviceKeyStore
import com.yarmiplaytv.device.DeviceKeys
import com.yarmiplaytv.libraries.LibraryImageCacheInterceptor
import com.yarmiplaytv.libraries.LibraryImageCacheStrategy
import com.yarmiplaytv.libraries.ServerLibraryImageAuth
import com.yarmiplaytv.libraries.ServerLibraryImages
import com.yarmiplaytv.local.FrameGrabber
import com.yarmiplaytv.local.LocalLibrary
import com.yarmiplaytv.local.SeekFrames
import com.yarmiplaytv.local.SeekLocals
import com.yarmiplaytv.local.VideoThumbnails
import com.yarmiplaytv.media.CompositeMediaSource
import com.yarmiplaytv.media.LanHosts
import com.yarmiplaytv.media.MediaSource
import com.yarmiplaytv.media.MediaSourceException
import com.yarmiplaytv.media.Redact
import com.yarmiplaytv.media.ServerMismatchException
import com.yarmiplaytv.media.isConnectTimeout
import com.yarmiplaytv.media.isNetworkNotReady
import com.yarmiplaytv.media.retryWhileNetworkDown
import com.yarmiplaytv.media.SharedHttp
import com.yarmiplaytv.media.jellyfin.ClientInfo
import com.yarmiplaytv.media.jellyfin.JellyfinClient
import com.yarmiplaytv.media.jellyfin.JellyfinSession
import com.yarmiplaytv.media.jellyfin.JellyfinSource
import com.yarmiplaytv.media.aniskip.AniSkipClient
import com.yarmiplaytv.media.anilist.AniListClient
import com.yarmiplaytv.playback.PlaybackController
import com.yarmiplaytv.media.mal.MalClient
import com.yarmiplaytv.media.plex.PlexClient
import com.yarmiplaytv.media.plex.PlexSession
import com.yarmiplaytv.media.plex.PlexSource
import com.yarmiplaytv.media.subtitles.SubtitleSearchClient
import com.yarmiplaytv.player.Player
import com.yarmiplaytv.player.StreamRoutes
import com.yarmiplaytv.player.SubtitleScale
import com.yarmiplaytv.relay.PlaylistPreloader
import com.yarmiplaytv.relay.RelayManager
import com.yarmiplaytv.relay.SessionDns
import com.yarmiplaytv.screenshot.ScreenshotStore
import com.yarmiplaytv.screenshot.Screenshots
import com.yarmiplaytv.sync.HostJellyfinSharing
import com.yarmiplaytv.sync.MediaLocator
import com.yarmiplaytv.sync.OperatorPasswords
import com.yarmiplaytv.sync.PlaybackReporter
import com.yarmiplaytv.sync.PlaylistAutosave
import com.yarmiplaytv.sync.PlaylistController
import com.yarmiplaytv.sync.RoomAutoSkip
import com.yarmiplaytv.sync.RoomHistory
import com.yarmiplaytv.sync.SyncController
import com.yarmiplaytv.sync.discoverSyncplayServers
import com.yarmiplaytv.syncplay.ServerKind
import com.yarmiplaytv.syncplay.SyncplayEvent
import com.yarmiplaytv.syncplay.YarmiplayInfo
import com.yarmiplaytv.tracking.AniListService
import com.yarmiplaytv.tracking.AniListTracker
import com.yarmiplaytv.tracking.MalEpisodes
import com.yarmiplaytv.tracking.MalService
import com.yarmiplaytv.tracking.MalTracker
import com.yarmiplaytv.tracking.OnlineSubtitlesService
import com.yarmiplaytv.tracking.SkipService
import com.yarmiplaytv.tracking.detect.AudioDecoder
import com.yarmiplaytv.tracking.detect.EpisodeSiblings
import com.yarmiplaytv.tracking.detect.FingerprintCache
import com.yarmiplaytv.tracking.detect.SkipDetector
import com.yarmiplaytv.update.Updates
import com.yarmiplaytv.update.WhatsNew
import com.yarmiplaytv.voice.NullVoiceEngine
import com.yarmiplaytv.voice.MicPermissionBridge
import com.yarmiplaytv.voice.VoiceController
import com.yarmiplaytv.voice.VoiceEngine
import java.io.File
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Process-wide singletons (one mpv instance, one Syncplay connection, the media servers). */
class AppContainer(
    val settingsStore: SettingsStore,
    deviceName: String,
    val appVersion: String,
    createPlayer: (AppSettings) -> Player,
    createLocalLibrary: (SettingsStore, CoroutineScope, List<String>) -> LocalLibrary,
    /** Keys for YarmiplayServerTV device access; without them the client never opts in to its extensions. */
    private val deviceKeys: DeviceKeyStore? = null,
    /** Where relayed files are cached; without it this device doesn't use the file relay. */
    cacheDir: File? = null,
    /** Where screenshots of the video go; without it the player has no screenshot button. */
    screenshotStore: ScreenshotStore? = null,
    /** Makes the preview frames of the videos in the file lists (kept under [cacheDir]); without it they show an icon. */
    frameGrabber: FrameGrabber? = null,
    /** Frames from inside the playing video for the seek bar's preview (files on this device); without it, time only. */
    val seekFrames: SeekFrames? = null,
    /** This build's MyAnimeList Client ID (from the build, never the repository); empty leaves MyAnimeList off. */
    malClientId: String = "",
    /** This build's AniList Client ID (from the build, never the repository); empty leaves AniList off. */
    anilistClientId: String = "",
    /** Optional OpenSubtitles.com REST v1 API key (from the build). */
    openSubtitlesApiKey: String = "",
    /** Optional Subdl v1 API key (from the build). */
    subdlApiKey: String = "",
    /** Reads videos' sound, for finding openings and endings by listening (kept under [cacheDir]); without it, no listening. */
    audioDecoder: AudioDecoder? = null,
    /** Mic/speaker + Opus path for room voice; platforms pass a real engine, tests can omit it. */
    voiceEngine: VoiceEngine = NullVoiceEngine(),
) {
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, e -> Logger.e(TAG, "Background task failed", e) },
    )

    /** Set by the UI host; decides the default Syncplay name and which UI is shown. */
    var deviceKind: DeviceKind = DeviceKind.TV

    /** The operating system (and on Android the device's model), for a problem report. */
    var systemName: String = "${System.getProperty("os.name")} ${System.getProperty("os.version")}"

    private val initial: AppSettings = runBlocking {
        settingsStore.pinThemeForExistingInstall()
        settingsStore.current()
    }
    val settings: StateFlow<AppSettings> = settingsStore.settings.stateIn(scope, SharingStarted.Eagerly, initial)
    private val serverCheckTicks = MutableStateFlow(0)

    /** Bumps after each saved Jellyfin server finishes its startup check, so a library screen can load again. */
    val serverChecks: StateFlow<Int> = serverCheckTicks.asStateFlow()

    private val clientInfo = ClientInfo(
        deviceName = deviceName,
        deviceId = runBlocking { settingsStore.deviceId() },
        version = appVersion,
    )
    /** Questions before a connection that wouldn't be private; the root UIs show them. */
    val securityPrompts = SecurityPrompts()

    val jellyfinClient = JellyfinClient(clientInfo, dns = SessionDns, confirmPlainHttp = ::confirmJellyfinPlainHttp)
    val plexClient = PlexClient(clientInfo)

    val player: Player = createPlayer(initial).also { it.setSubtitleScale(initial.playback.subtitleScale) }

    /**
     * Saves the player's debug report (debug mode) and says where it went, or why it couldn't be saved. The header
     * names this build and device, so a report pasted into an issue says what it came from.
     */
    suspend fun saveDebugReport(): String = withContext(Dispatchers.IO) {
        runCatching {
            player.saveDebugReport(listOf("Comfyplay $appVersion debug report", "Device kind: $deviceKind"))
        }.fold(
            onSuccess = { where -> if (where == null) "Turn on debug mode and play something first" else "Saved to $where" },
            onFailure = { "Couldn't save the report: ${it.message ?: it::class.simpleName}" },
        )
    }

    private val _subtitleScale = MutableStateFlow(initial.playback.subtitleScale)
    /** mpv's subtitle scale (1 is normal). G and F, and the subtitle menu, change it. */
    val subtitleScale: StateFlow<Double> = _subtitleScale.asStateFlow()

    /** Steps [subtitleScale] by [delta] (mpv uses ±0.1), shows the new size, and remembers it. */
    fun changeSubtitleScale(delta: Double) = applySubtitleScale(SubtitleScale.adjust(_subtitleScale.value, delta), announce = true)

    /** Remembers [scale]. [announce] shows it on the player's on-screen display; a full reset stays quiet. */
    fun applySubtitleScale(scale: Double, announce: Boolean) {
        val next = scale.coerceIn(SubtitleScale.MIN, SubtitleScale.MAX)
        _subtitleScale.value = next
        player.setSubtitleScale(next)
        if (announce) player.showText(SubtitleScale.label(next))
        scope.launch { settingsStore.saveSubtitleScale(next) }
    }

    /** Server-list saves run in the order the changes were made, so an older list never overwrites a newer one. */
    private val saveLock = Mutex()
    private val _servers = MutableStateFlow<List<MediaSource>>(
        sorted(
            initial.jellyfinServers.map { jellyfinSource(JellyfinClient.migratePreferHttps(it)) } +
                initial.plexServers.map { PlexSource(plexClient, it) },
        ),
    )
    /** Every connected media server: the Jellyfin ones first, each kind in the order it was added. */
    val servers: StateFlow<List<MediaSource>> = _servers.asStateFlow()
    val jellyfinServers: StateFlow<List<JellyfinSource>> = servers.map { it.filterIsInstance<JellyfinSource>() }
        .stateIn(scope, SharingStarted.Eagerly, servers.value.filterIsInstance<JellyfinSource>())
    val plexServers: StateFlow<List<PlexSource>> = servers.map { it.filterIsInstance<PlexSource>() }
        .stateIn(scope, SharingStarted.Eagerly, servers.value.filterIsInstance<PlexSource>())

    /** What the UI browses: the one connected server, all of them side by side, or null. */
    val mediaSource: StateFlow<MediaSource?> = servers.map(::browsable).stateIn(scope, SharingStarted.Eagerly, browsable(servers.value))

    val local: LocalLibrary = createLocalLibrary(settingsStore, scope, initial.localFolders)
    private val shareCache = cacheDir ?: File(System.getProperty("java.io.tmpdir"), "yarmiplaytv-shares")
    val shares = com.yarmiplaytv.network.NetworkLibrary(
        settingsStore,
        scope,
        shareCache,
        com.yarmiplaytv.network.networkBackend(shareCache),
    )
    val thumbnails: VideoThumbnails? = frameGrabber?.let { grabber -> cacheDir?.let { VideoThumbnails(File(it, "thumbnails"), grabber) } }
    val sync = SyncController(scope, player).apply {
        showChat = initial.showRoomChat
        appVersion = this@AppContainer.appVersion
        deviceAuth = deviceKeys?.let { keys -> DeviceKeys(keys) { deviceDisplayName } }
        operatorPasswords = object : OperatorPasswords {
            // Read when joining a room, so kept in memory; changes are written through.
            private val saved = runBlocking { settingsStore.roomPasswords() }.toMutableMap()

            override fun get(key: String): String? = synchronized(saved) { saved[key] }

            override fun save(key: String, password: String?) {
                synchronized(saved) { if (password == null) saved.remove(key) else saved[key] = password }
                scope.launch { settingsStore.saveRoomPassword(key, password) }
            }
        }
        knownServer = { server -> settings.value.knownServers[server] }
        lanDiscovery = { port -> discoverSyncplayServers(setOf(port)) }
        confirmPlainText = ::confirmSyncplayPlainText
    }
    /** The YarmiplayServerTV file relay; idle on other servers. */
    val relay: RelayManager? = cacheDir?.let {
        RelayManager(
            scope, sync, player, local, it,
            sharing = settings.map { s -> s.shareFiles },
            cacheLimitBytes = { settings.value.preDownloadCacheGb.coerceIn(1, 32).toLong() shl 30 },
        )
    }
    private val locator = MediaLocator(local, servers) { name -> relay?.find(name) }.apply { preferredServer = initial.preferredServer }
    val playlist = PlaylistController(scope, sync, player, mediaSource, local, locator, relay, settingsStore, shares).apply {
        confirmUntrustedCertificate = { host ->
            securityPrompts.ask("certificate:${host.lowercase()}", SecurityQuestions.untrustedCertificate(host)) != SecurityAnswer.CANCEL
        }
    }
    /** Priority-aware background playlist pre-downloader (relay + Jellyfin/Plex); always yields to active playback. */
    val preloader: PlaylistPreloader? = cacheDir?.let { dir ->
        PlaylistPreloader(scope, sync, player, playlist.nowPlaying, playlist.status, locator, relay, settings, dir).also { pre ->
            playlist.preloadedFilePath = pre::completePath
        }
    }
    /** Online subtitle search (OpenSubtitles.com + Subdl); off by default until enabled in Settings > Playback. */
    val onlineSubtitles: OnlineSubtitlesService? = cacheDir?.let { dir ->
        OnlineSubtitlesService(
            SubtitleSearchClient(openSubtitlesApiKey = openSubtitlesApiKey, subdlApiKey = subdlApiKey),
            settingsStore,
            settings,
            local,
            relay,
            playlist,
            dir,
        )
    }
    val screenshots: Screenshots? = screenshotStore?.let { store ->
        Screenshots(
            scope, player, store,
            folder = { settings.value.screenshotDirectory },
            format = { settings.value.screenshotFormat },
        ) { playlist.nowPlaying.value?.title }
    }
    /** mpv's playback keys, and the same actions from the player panels. */
    val playback = PlaybackController(
        player = player,
        inRoom = { sync.isActive },
        skip = { forward -> playlist.skip(forward) },
        adjustSubtitleScale = ::changeSubtitleScale,
        setSubtitleScale = { applySubtitleScale(it, announce = false) },
        playlistText = {
            sync.room.value.playlist.joinToString("\n").ifBlank { "Playlist is empty" }
        },
        trackText = {
            player.tracks.value.joinToString("\n") { track ->
                "${track.type.mpvName} ${track.id}: ${track.label}${if (track.selected) " *" else ""}"
            }
        },
        screenshot = { subtitles -> screenshots?.take(subtitles) },
        subtitleOverride = { settings.value.playback.subtitleOverride },
    )
    private val reporter = PlaybackReporter(scope, player, playlist.nowPlaying, servers).apply { enabled = initial.reportPlayback }
    /** MyAnimeList: the account, the playing episode's entry, and list updates. */
    val mal = MalService(scope, settingsStore, settings, MalClient(malClientId))
    private val malTracker = MalTracker(scope, player, playlist.nowPlaying, mal)
    /** AniList: independent of MyAnimeList so either or both can be used. */
    val anilist = AniListService(scope, settingsStore, settings, AniListClient(anilistClientId))
    private val anilistTracker = AniListTracker(scope, player, playlist.nowPlaying, anilist)
    private val autosave = PlaylistAutosave(scope, sync, playlist.shared, settingsStore).apply { enabled = initial.autosavePlaylists }
    /** The rooms joined, for the Saved and Recent lists. */
    val roomHistory = RoomHistory(scope, sync, settingsStore).also { it.start() }
    /** The room's "skip openings and endings" setting. */
    val roomAutoSkip = RoomAutoSkip(scope, sync, roomHistory, settingsStore, settings)
    /** The server's poster libraries, loaded once the server offers them and kept for every home screen visit. */
    val ghostLibraries = com.yarmiplaytv.ui.shared.GhostLibraryStore(scope, sync.roomView, sync.session)
    /** Where ghost-library videos came from, so the playlist can queue the episodes after one. */
    val serverLibraryEpisodes = com.yarmiplaytv.libraries.ServerLibraryClient({ sync.session.value }).let { client ->
        com.yarmiplaytv.libraries.ServerLibraryEpisodes(client).also { episodes ->
            playlist.serverEpisodes = episodes
            playlist.serverLibraryActions = com.yarmiplaytv.libraries.ServerLibraryActions(client)
        }
    }
    /** The episodes of a MyAnimeList entry that the library has, for the MyAnimeList screen's Play buttons. */
    val malEpisodes = MalEpisodes(mal, mediaSource, local.files)
    private val skipDetector: SkipDetector? = audioDecoder?.let { decoder ->
        cacheDir?.let { SkipDetector(decoder, FingerprintCache(File(it, "skip-detect")), EpisodeSiblings(local, servers), settings) }
    }
    /** Skips openings and endings (from chapters, the servers' markers, AniSkip or listening), or offers a Skip button. */
    val skips = SkipService(
        scope, player, playlist.nowPlaying, mal, AniSkipClient(), servers, sync.room, roomAutoSkip.state, settings,
        notify = { sync.postLocal(it) },
        detector = skipDetector,
        anilist = anilist,
    )
    private val jellyfinSharing = HostJellyfinSharing(
        scope, sync, jellyfinClient,
        saved = { jellyfinServers.value.map { it.session } },
        enabled = { settings.value.addSharedServers },
        save = ::addJellyfin,
        replace = ::replaceJellyfin,
    )
    /** Starts checking only when the host calls [Updates.checkOnLaunch]. */
    val updates = Updates(scope, settingsStore, appVersion)

    /**
     * Android attaches [androidx.activity.result.contract.ActivityResultContracts.RequestPermission]
     * here from MainActivity; desktop keeps the always-granted default.
     */
    val micPermissions = MicPermissionBridge()

    /** Room voice chat on YarmiplayServerTV; idle when the server or client setting is off. */
    val voice = VoiceController(sync, settingsStore, scope, voiceEngine, micPermissions) { deviceKind }
        .also { it.bindPlayback(player.state) }

    /** Called when the person or platform requests shutting down the application. */
    var onExitApp: (() -> Unit)? = null

    /**
     * Starts a new copy of a packaged desktop install and returns true when that process was started.
     * Null when this process cannot relaunch itself (Android, a Gradle run). The caller then quits.
     */
    var relaunchApp: (() -> Boolean)? = null

    fun exitApp() {
        playlist.stop()
        sync.disconnect()
        onExitApp?.invoke()
    }

    init {
        scope.launch { WhatsNew.onLaunch(settingsStore, appVersion) }
        // 2.8.7+: rewrite preferred / MAL keys still stored as jellyfin:<ServerId> to jellyfin:<url>.
        // 2.9.2+: preferHttps on http:// entries 2.9.1 may have rewritten from https://.
        scope.launch { settingsStore.migrateJellyfinKeysIfNeeded() }
        scope.launch {
            settings.collect { s ->
                sync.syncSettings = s.sync
                sync.showChat = s.showRoomChat
                playlist.autoReady = s.autoReadyOnLoad
                playlist.trustedDomains = s.trustedDomains
                playlist.onlySwitchToTrustedDomains = s.onlySwitchToTrustedDomains
                playlist.subtitleLanguages = s.playback.subtitleLanguages
                autosave.enabled = s.autosavePlaylists
                locator.preferredServer = s.preferredServer
                reporter.enabled = s.reportPlayback
                player.setDebugMode(s.playback.debugMode)
            }
        }
        scope.launch {
            sync.room.map { it.yarmiplay }.distinctUntilChanged().collect { info -> rememberServer(info) }
        }
        scope.launch {
            sync.session.collect { session ->
                SessionDns.use(session)
                ServerLibraryImages.use(session)
            }
        }
        initial.jellyfinServers.forEach(::rememberLanAddress)
        // At home a server's name can lead to the router: the player and images reach it where Syncplay did.
        StreamRoutes.route = SessionDns::direct
        SeekLocals.completeRelay = { url -> relay?.completeFile(url) }
        SingletonImageLoader.setSafe { context -> libraryImageLoader(context) }
        scope.launch {
            sync.events.collect { event -> if (event is SyncplayEvent.ServerNamed) saveUnderName(event) }
        }
        jellyfinSharing.start()
        if (initial.autoConnect && initial.syncplay.isComplete) sync.connect(initial.syncplay.toConfig(), requestAccess = false)
        // Each saved server is checked on its own, so a slow or offline one doesn't hold up the others.
        servers.value.forEach { source ->
            when (source) {
                is JellyfinSource -> scope.launch { checkJellyfin(source) }
                is PlexSource -> scope.launch { checkPlex(source) }
            }
        }
        scope.launch {
            combine(player.tracks, settings.map { it.playback.subtitleOverride }.distinctUntilChanged()) { _, _ -> }
                .collect { playback.syncSubtitlePlacement() }
        }
    }

    /**
     * Pictures for every screen. A library image's `Cache-Control` decides how long its disk copy is
     * kept. Other pictures, which send no cache header, stay on the usual disk cache.
     */
    @OptIn(ExperimentalCoilApi::class)
    private fun libraryImageLoader(context: coil3.PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(LibraryImageCacheInterceptor())
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = {
                            SharedHttp.base.newBuilder().dns(SessionDns).addInterceptor(ServerLibraryImageAuth()).build()
                        },
                        cacheStrategy = { LibraryImageCacheStrategy() },
                    ),
                )
            }
            .build()

    /** Remembers whether the current Syncplay server is a YarmiplayServerTV, and its id and access mode. */
    private suspend fun rememberServer(info: YarmiplayInfo) {
        val server = sync.server ?: return
        val known = when (info.serverKind) {
            ServerKind.UNKNOWN -> return
            ServerKind.SYNCPLAY -> KnownServer(yarmiplay = false)
            ServerKind.YARMIPLAY -> {
                val before = settings.value.knownServers[server]
                KnownServer(
                    true,
                    info.serverId ?: before?.serverId.orEmpty(),
                    info.access ?: before?.access.orEmpty(),
                    tlsName = info.tls?.name,
                    lanAddresses = info.tls?.lan.orEmpty(),
                )
            }
        }
        if (settings.value.knownServers[server] != known) settingsStore.saveKnownServer(server, known)
    }

    /**
     * A server saved as an IP address turned out to have a certificate for a name: the saved connection uses the
     * name from now on, so it works away from home too (at home its LAN addresses are tried).
     */
    private suspend fun saveUnderName(event: SyncplayEvent.ServerNamed) {
        val profile = settings.value.syncplay
        if (!profile.host.trim().removePrefix("[").removeSuffix("]").equals(event.address, ignoreCase = true)) return
        settingsStore.saveSyncplay(profile.copy(host = event.name))
    }

    /** The name YarmiplayServerTV hosts see when this device asks for access. */
    val deviceDisplayName: String get() = settings.value.deviceName.ifBlank { DevicePlatform.deviceName }.trim().take(60)

    /** Whether this device can ask YarmiplayServerTV hosts for access (it has a key store). */
    val supportsDeviceAccess: Boolean get() = deviceKeys != null

    /** Whether this device holds a key for the Syncplay server [server] ("host:port") that it can forget. */
    fun hasDeviceKey(server: String?): Boolean =
        deviceKeys != null && server != null && settings.value.knownServers[server]?.serverId?.isNotEmpty() == true

    /** Deletes this device's key for [server]; its host has to approve the device again. */
    fun forgetDeviceKey(server: String) {
        val known = settings.value.knownServers[server]?.takeIf { it.serverId.isNotEmpty() } ?: return
        scope.launch {
            val deleted = withContext(Dispatchers.IO) {
                runCatching { deviceKeys?.forget(known.serverId) }.onFailure { Logger.w(TAG, "Couldn't delete the device key", it) }.isSuccess
            }
            if (!deleted) return@launch
            settingsStore.saveKnownServer(server, known.copy(serverId = ""))
            sync.postLocal("Forgot this device's key for $server; its host has to approve this device again")
        }
    }

    /**
     * A Jellyfin given as https:// answers only over plain HTTP: asked once per server for the run. A sign-in asks
     * again after an earlier Cancel; the background checks don't.
     */
    private suspend fun confirmJellyfinPlainHttp(server: String, signIn: Boolean): Boolean {
        val url = server.toHttpUrlOrNull()
        val key = "jellyfin:" + (url?.let { "${it.host.lowercase()}:${it.port}" } ?: server)
        val question = SecurityQuestions.jellyfinPlainHttp(url?.let(JellyfinClient::serverLabel) ?: server)
        return securityPrompts.ask(key, question, rememberCancel = true, reuseCancel = !signIn) != SecurityAnswer.CANCEL
    }

    /** A Syncplay server didn't set up TLS: plain text without asking when the setting says so, else asked per host:port. */
    private suspend fun confirmSyncplayPlainText(host: String, port: Int): Boolean {
        if (settings.value.syncplayPlainText) return true
        return when (securityPrompts.ask("syncplay:${host.lowercase()}:$port", SecurityQuestions.syncplayPlainText(host))) {
            SecurityAnswer.CONFIRM -> true
            SecurityAnswer.NEVER_ASK -> {
                settingsStore.saveSyncplayPlainText(true)
                true
            }
            SecurityAnswer.CANCEL -> false
        }
    }

    private suspend fun checkJellyfin(source: JellyfinSource) {
        try {
            checkJellyfinProbe(source)
        } finally {
            serverCheckTicks.value = serverCheckTicks.value + 1
        }
    }

    private suspend fun checkJellyfinProbe(source: JellyfinSource) {
        // The address probe is the part that used to race the library request. The filename index is a long
        // download and stays outside that lock, so the library screen is not stuck behind it.
        val refresh = source.withProbe {
            val session = source.session
            source.resetToPreferredProbe()
            val result = try {
                retryWhileNetworkDown {
                    runCatching { jellyfinClient.validate(session) }.also { caught ->
                        val err = caught.exceptionOrNull()
                        if (err != null && (isNetworkNotReady(err) || isConnectTimeout(err))) throw err
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            val valid = result.getOrNull()
            val failure = result.exceptionOrNull()
            when {
                failure != null && JellyfinClient.isPlainHttpSslFailure(failure) -> {
                    if (source.adoptPlainHttpFallback(failure)) {
                        Logger.i(TAG, "Jellyfin at ${session.serverUrl} speaks HTTP this session; saved URL stays HTTPS-preferred")
                        true
                    } else {
                        Logger.w(TAG, "Jellyfin HTTPS handshake looked like plain HTTP; not using HTTP (declined or failed): ${Redact.tokens(failure.message)}")
                        false
                    }
                }
                valid == false && session.isShared -> {
                    Logger.w(TAG, "${source.displayName} is no longer shared by its Syncplay host")
                    if (!session.noLongerShared) put(jellyfinSource(session.copy(noLongerShared = true)))
                    false
                }
                valid == false -> when (val again = signInAgain(session)) {
                    is SignedInAgain -> {
                        Logger.i(TAG, "Signed in to ${source.displayName} again from the saved password")
                        put(jellyfinSource(again.session))
                        true
                    }
                    SignInRejected -> {
                        Logger.w(TAG, "Stored Jellyfin session for ${source.displayName} was revoked")
                        removeServer(source.key)
                        false
                    }
                    SignInLater -> {
                        Logger.w(TAG, "Jellyfin ${source.displayName} rejected the saved token; it will be tried again")
                        false
                    }
                }
                valid == true && session.noLongerShared -> {
                    put(jellyfinSource(session.copy(noLongerShared = false)))
                    false
                }
                valid == null && session.isShared -> {
                    movedJellyfin(session)?.let { put(jellyfinSource(it)) }
                    false
                }
                // Another device has its address on this network: kept like an unreachable server, and no token goes there.
                failure is ServerMismatchException -> {
                    Logger.w(TAG, "Jellyfin ${source.displayName} unreachable: ${Redact.tokens(failure.message)}")
                    false
                }
                else -> true
            }
        }
        if (refresh) runCatching { source.refreshIndex() }
    }

    /**
     * A saved password signs in again when the token was rejected. No password (Quick Connect, or a session
     * saved before passwords were kept) is treated as revoked. A network error keeps the server for the next try.
     */
    private suspend fun signInAgain(session: JellyfinSession): SignInAgain {
        if (session.password.isEmpty() || session.isShared) return SignInRejected
        return try {
            val fresh = jellyfinClient.login(session.serverUrl, session.userName, session.password)
            SignedInAgain(
                fresh.copy(
                    password = session.password,
                    preferHttps = session.preferHttps,
                    lanAddress = session.lanAddress.ifEmpty { fresh.lanAddress },
                    sharedBy = session.sharedBy,
                    candidateUrls = session.candidateUrls.ifEmpty { fresh.candidateUrls },
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: MediaSourceException) {
            if (e.httpCode == 401 || e.httpCode == 403) SignInRejected else SignInLater
        } catch (_: Exception) {
            SignInLater
        }
    }

    /** A shared Jellyfin whose address stopped answering, at another address its host gave that works. */
    private suspend fun movedJellyfin(session: JellyfinSession): JellyfinSession? {
        for (url in session.candidateUrls) {
            if (url.trimEnd('/') == session.serverUrl) continue
            val base = runCatching { jellyfinClient.resolveServerUrl(url) }.getOrNull() ?: continue
            if (runCatching { jellyfinClient.publicInfo(base) }.getOrNull()?.id != session.serverId) continue
            val moved = session.copy(serverUrl = base, lanAddress = LanHosts.hintFor(base).orEmpty())
            if (runCatching { jellyfinClient.validate(moved) }.getOrDefault(false)) return moved
        }
        return null
    }

    private suspend fun checkPlex(source: PlexSource) {
        val refreshed = try {
            plexClient.refresh(source.session)
        } catch (e: MediaSourceException) {
            Logger.w(TAG, "Plex server ${source.displayName} unreachable: ${Redact.tokens(e.message)}")
            // Another device has its address on this network: kept like an unreachable server, and no token goes there.
            if (e is ServerMismatchException) return
            source.session
        }
        when {
            refreshed == null -> {
                Logger.w(TAG, "Stored Plex session for ${source.displayName} was revoked")
                removeServer(source.key)
            }
            refreshed != source.session -> updatePlex(refreshed)
            else -> runCatching { source.refreshIndex() }
        }
    }

    /** Adds a Jellyfin server, or replaces the saved sign-in for the same address. */
    fun addJellyfin(session: JellyfinSession) = put(jellyfinSource(session))

    /**
     * Updates a saved Jellyfin entry when its address (and thus [MediaSource.key]) changed,
     * e.g. a host-shared server moved to another of the host's addresses.
     */
    fun replaceJellyfin(previous: JellyfinSession, session: JellyfinSession) {
        if (previous.serverUrl.trim().trimEnd('/') == session.serverUrl.trim().trimEnd('/')) {
            addJellyfin(session)
            return
        }
        rememberLanAddress(session)
        val oldKey = JellyfinSource.keyOf(previous)
        val newSource = jellyfinSource(session)
        val updated = _servers.updateAndGet { list ->
            sorted(list.filter { it.key != oldKey && it.key != newSource.key } + newSource)
        }
        save(updated)
        scope.launch { runCatching { newSource.refreshIndex() } }
    }

    private fun jellyfinSource(session: JellyfinSession): JellyfinSource =
        JellyfinSource(jellyfinClient, session, onSession = ::persistJellyfinSession)

    /** The live source already holds the new token; this writes that list back. */
    private fun persistJellyfinSession(@Suppress("UNUSED_PARAMETER") refreshed: JellyfinSession) {
        save(_servers.value)
    }

    /** Adds a Plex server, or replaces the saved sign-in for the same server. */
    fun addPlex(session: PlexSession) = put(PlexSource(plexClient, session))

    /** The same Plex server found at a new address (or with a new token). */
    fun updatePlex(session: PlexSession) = put(PlexSource(plexClient, session))

    fun removeServer(key: String) {
        val updated = _servers.updateAndGet { list -> list.filter { it.key != key } }
        save(updated)
    }

    fun serverFor(key: String): MediaSource? = servers.value.firstOrNull { it.key == key }

    private fun put(source: MediaSource) {
        if (source is JellyfinSource) rememberLanAddress(source.session)
        val updated = _servers.updateAndGet { list ->
            val i = list.indexOfFirst { it.key == source.key }
            sorted(if (i >= 0) list.toMutableList().apply { set(i, source) } else list + source)
        }
        save(updated)
        scope.launch {
            when (source) {
                is JellyfinSource -> runCatching { source.refreshIndex() }
                is PlexSource -> runCatching { source.refreshIndex() }
            }
        }
    }

    /** A Jellyfin found at a local address under its certificate's name goes there whenever that answers. */
    private fun rememberLanAddress(session: JellyfinSession) {
        if (session.lanAddress.isEmpty()) return
        val url = session.serverUrl.toHttpUrlOrNull() ?: return
        LanHosts.add(url.host, session.lanAddress, url.port)
    }

    private fun save(list: List<MediaSource>) {
        val jellyfin = list.filterIsInstance<JellyfinSource>().map { it.session }
        val plex = list.filterIsInstance<PlexSource>().map { it.session }
        scope.launch { saveLock.withLock { settingsStore.saveServers(jellyfin, plex) } }
    }

    private sealed interface SignInAgain
    private data class SignedInAgain(val session: JellyfinSession) : SignInAgain
    private data object SignInRejected : SignInAgain
    private data object SignInLater : SignInAgain

    private companion object {
        const val TAG = "AppContainer"

        fun browsable(servers: List<MediaSource>): MediaSource? = when (servers.size) {
            0 -> null
            1 -> servers.single()
            else -> CompositeMediaSource(servers)
        }

        /** Jellyfin servers before Plex ones; a stable sort keeps each kind in the order it was added. */
        fun sorted(list: List<MediaSource>): List<MediaSource> = list.sortedBy { if (it is JellyfinSource) 0 else 1 }
    }
}
