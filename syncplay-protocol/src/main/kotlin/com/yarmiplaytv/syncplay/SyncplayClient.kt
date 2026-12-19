package com.yarmiplaytv.syncplay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.math.min
import kotlin.math.pow

/**
 * Syncplay client: connects to a server, joins a room and keeps [player] in sync with it.
 *
 * All protocol and sync state is confined to a single-threaded dispatcher; public methods
 * can be called from any thread.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncplayClient(
    config: SyncplayConfig,
    private val player: PlayerAdapter,
    settings: SyncSettings = SyncSettings(),
    parentScope: CoroutineScope,
    private val clock: Clock = Clock.System,
    private val transportFactory: TransportFactory = { h, p, name -> SocketTransport(h, p, tlsName = name) },
    /** What a server typed as an IP address says its certificate is ([ServerInfo]); tests replace it. */
    private val serverInfo: suspend (host: String, port: Int) -> ServerTls? = { h, p -> ServerInfo.tls(h, p) },
    dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    /** Addresses on this machine. A known LAN address that matches one is also tried at 127.0.0.1. */
    private val localAddresses: () -> Set<String> = { localInterfaceAddresses() },
    private val log: (String) -> Unit = {},
    /**
     * Asked when TLS is on but the server at [SyncplayConfig.host]:[SyncplayConfig.port] didn't set it up (no or a
     * "false" STARTTLS reply, or an attacker removing it): true goes on in plain text, false ends the connection without
     * reconnecting. The default goes on, as before.
     */
    private val confirmPlainText: suspend (host: String, port: Int) -> Boolean = { _, _ -> true },
) {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]) + dispatcher)
    private val json = Json { ignoreUnknownKeys = true }
    /** Player commands run here, never on [dispatcher], so a busy libmpv cannot stall the socket. */
    private val playback = LatestPlayerControl(player)
    /** Inbound voice packets are decrypted off [dispatcher]. */
    private val voiceIn = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "syncplay-voice").apply { isDaemon = true }
    }

    init {
        scope.coroutineContext[Job]?.invokeOnCompletion {
            playback.close()
            voiceIn.shutdownNow()
        }
    }

    var config: SyncplayConfig = config
        private set

    /**
     * Finds YarmiplayServerTVs on the local network ([SyncplayDiscovery]) when nothing else reached the server; null
     * (the default) never looks. The caller makes sure it only broadcasts on Wi-Fi or Ethernet.
     */
    @Volatile var lanDiscovery: (suspend (port: Int) -> List<LanServer>)? = null

    private val _state = MutableStateFlow(RoomState(username = config.username, room = config.room))
    val state: StateFlow<RoomState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<SyncplayEvent>(extraBufferCapacity = 256)
    val events: SharedFlow<SyncplayEvent> = _events.asSharedFlow()

    private val engine = SyncEngine(playback, clock, settings, EngineHost())
    private val ping = PingService(clock)

    private var connectionJob: Job? = null
    private var pollJob: Job? = null
    private var transport: Transport? = null
    private var outgoing: Channel<String>? = null
    private var voiceOutgoing: Channel<ByteArray>? = null
    private var stopped = true
    private var fatalError: String? = null
    /** Inbound Syncplay-mux yv1 packets (VOICE_PROTOCOL §6.0.1); set while a voice seat is open. */
    @Volatile private var voiceMuxListener: ((ByteArray) -> Unit)? = null

    private var logged = false
    private var clientIgnoringOnTheFly = 0
    private var serverIgnoringOnTheFly = 0
    private var hadFirstPlaylistIndex = false
    /**
     * The server sends the room's playlist after a Hello or room change, naming whoever last set the room's play state,
     * and before answering the List request that follows.
     */
    private var awaitingRoomPlaylist = false
    private var lastMessageTime = 0.0

    private var currentFile: FileInfo? = null
    private var queuedFilename: String? = null
    private var lastPlaylistIndexChange = 0.0
    private var myReady: Boolean? = null
    private val users = LinkedHashMap<String, RoomUser>()

    /** Logged in at least once: from then on reconnects check the device key silently. */
    private var hadLogin = false
    private var sessionToken: String? = null
    private var sessionProtocol = 0
    private val _session = MutableStateFlow<YarmiplaySession?>(null)

    /** The live extension session, for the relay's and the shared Jellyfin's HTTP requests; null on stock servers. */
    val session: StateFlow<YarmiplaySession?> = _session.asStateFlow()

    /** Managed rooms: the password of a [createManagedRoom] waiting for the server's `newControlledRoom`. */
    private var pendingCreatePassword: String? = null
    /** The managed room we've already sent a saved password for since joining it, so it's sent once. */
    private var identifiedRoom: String? = null
    /** The password we last sent for each room, to report with the server's answer. */
    private val sentPasswords = HashMap<String, String>()

    /**
     * A saved operator password for a managed room (the full `+name:HASH`), sent once after joining or rejoining
     * it. Set before [start].
     */
    var savedOperatorPassword: (room: String) -> String? = { null }

    /**
     * Stores an operator password before room state can say we're the operator. The banner and the password
     * row are one composition, so the password has to be saved first or that row never appears.
     */
    var rememberOperatorPassword: ((room: String, password: String) -> Unit)? = null

    /** What this device offers to the room's relay, and what the server currently holds (null: nothing). */
    private var offer: List<RelayOffer> = emptyList()
    private var offerSent: List<RelayOffer>? = null

    var settings: SyncSettings
        get() = engine.settings
        set(value) { scope.launch { engine.settings = value } }

    // --- Public API -------------------------------------------------------------

    fun start() {
        scope.launch {
            if (!stopped) return@launch
            stopped = false
            fatalError = null
            connectionJob = launch { connectionLoop() }
            pollJob = launch {
                while (isActive) {
                    delay(Constants.PLAYER_ASK_DELAY_MS)
                    tick()
                }
            }
        }
    }

    fun stop() {
        scope.launch {
            stopped = true
            transport?.close()
            connectionJob?.cancelAndJoin()
            pollJob?.cancelAndJoin()
            endSession()
            _state.update { it.copy(status = ConnectionStatus.DISCONNECTED) }
        }
    }

    /** Stops the client and releases its coroutines. */
    fun close() {
        stopped = true
        transport?.close()
        scope.coroutineContext[Job]?.cancel()
    }

    /**
     * Report the file that just finished loading in the player (or null when nothing is loaded).
     * [resetPosition] should come from [SyncplayEvent.SwitchToPlaylistItem]; for files opened
     * directly by the user pass false so playback jumps to the room position.
     */
    fun fileLoaded(file: FileInfo?, resetPosition: Boolean = false, initialPosition: Double = 0.0) {
        scope.launch {
            currentFile = file
            queuedFilename = null
            if (file == null) {
                users[state.value.username]?.let { users[it.name] = it.copy(file = null) }
                publishUsers()
                return@launch
            }
            engine.onFileLoaded(resetPosition, initialPosition)
            users[state.value.username]?.let { users[it.name] = it.copy(file = file) }
            publishUsers()
            sendFile()
            changeToPlaylistIndexFromFilename(file.name)
        }
    }

    /** Call when the player starts opening a file; follow up with [fileLoaded] once it's ready. */
    fun fileLoading() {
        scope.launch { engine.onFileLoading() }
    }

    /**
     * Unpauses as a local play once the current file is ready, even if the room is paused.
     * The next poll sends that play to the room, the same way pressing play does.
     */
    fun requestPlay() {
        scope.launch {
            engine.requestPlay()
            if (engine.hasGlobalState) engine.poll()
        }
    }

    fun setReady(ready: Boolean, manuallyInitiated: Boolean = true) {
        scope.launch { changeReadyState(ready, manuallyInitiated) }
    }

    fun toggleReady() {
        scope.launch { changeReadyState(!(myReady ?: false), manuallyInitiated = true) }
    }

    fun sendChat(message: String) {
        scope.launch { if (logged && message.isNotBlank()) send(obj { put("Chat", message) }) }
    }

    fun changeRoom(room: String) {
        scope.launch {
            applyRoomChange(room)
            identifyWithSavedPassword()
        }
    }

    // --- Managed rooms ---------------------------------------------------------------

    /**
     * Makes a managed room named [baseName] (1 to [ManagedRooms.MAX_BASE_NAME_LENGTH] characters) with a new
     * operator password, and joins it as its operator; [SyncplayEvent.ManagedRoomCreated] reports both. Returns
     * false, sending nothing, when the server has no managed rooms or the name doesn't fit.
     */
    fun createManagedRoom(baseName: String): Boolean {
        val name = baseName.trim()
        if (!state.value.managedRooms || !ManagedRooms.isValidBaseName(name)) return false
        val password = ManagedRooms.generatePassword()
        scope.launch {
            if (!logged || !state.value.managedRooms) return@launch
            pendingCreatePassword = password
            sendControllerAuth(name, password)
        }
        return true
    }

    /** Asks to become an operator of the managed room we're in; answered with [SyncplayEvent.ControllerAuth]. */
    fun identifyAsOperator(password: String) {
        scope.launch {
            val room = state.value.room
            if (!logged || !state.value.inManagedRoom) return@launch
            identifiedRoom = room
            sendControllerAuth(room, ManagedRooms.normalizePassword(password))
        }
    }

    /** As an operator, marks [username] ready or not ready; the server ignores it from anyone else. */
    fun setOthersReady(username: String, isReady: Boolean) {
        scope.launch {
            if (!logged || !state.value.managedRooms || username == state.value.username) return@launch
            sendSet { putJsonObject("ready") { put("username", username); put("isReady", isReady); put("manuallyInitiated", true) } }
        }
    }

    private fun sendControllerAuth(room: String, password: String) {
        sentPasswords[room] = password
        sendSet { putJsonObject("controllerAuth") { put("room", room); put("password", password) } }
    }

    /** After joining (or rejoining) a managed room, sends its saved password once, like the official client. */
    private fun identifyWithSavedPassword() {
        val s = state.value
        if (!logged || !s.inManagedRoom || identifiedRoom == s.room || s.isOperator) return
        val password = savedOperatorPassword(s.room)?.takeIf { it.isNotBlank() } ?: return
        identifiedRoom = s.room
        sendControllerAuth(s.room, ManagedRooms.normalizePassword(password))
    }

    private fun handleControllerAuth(auth: JsonObject) {
        val user = auth.str("user") ?: return
        val room = auth.str("room") ?: return
        val success = auth["success"]?.jsonPrimitive?.booleanOrNull ?: return
        val mine = user == state.value.username
        if (success && room == state.value.room) {
            if (mine) sentPasswords[room]?.let { rememberOperatorPassword?.invoke(room, it) }
            val known = users[user] ?: if (mine) RoomUser(user, room, currentFile, myReady) else null
            known?.let { users[user] = it.copy(isController = true) }
            publishUsers()
        }
        emit(SyncplayEvent.ControllerAuth(user, room, success, password = if (mine) sentPasswords[room] else null))
    }

    private fun handleNewControlledRoom(created: JsonObject) {
        val room = created.str("roomName") ?: return
        val password = created.str("password") ?: return
        // Only the answer to our own request; the server sends it to the creator alone.
        if (password != pendingCreatePassword) return
        pendingCreatePassword = null
        rememberOperatorPassword?.invoke(room, password)
        applyRoomChange(room)
        identifiedRoom = room
        sendControllerAuth(room, password)
        emit(SyncplayEvent.ManagedRoomCreated(room, password))
    }

    private fun applyRoomChange(room: String) {
        config = config.copy(room = room)
        _state.update {
            it.copy(
                room = room, playlist = emptyList(), playlistReceived = false, playlistIndex = null,
                yarmiplay = it.yarmiplay.copy(relayFiles = emptyList(), roomSettings = null),
            )
        }
        // The server forgets offers on a room change; the new room's playlist decides the next one.
        offer = emptyList()
        offerSent = null
        identifiedRoom = null
        if (!logged) return
        hadFirstPlaylistIndex = false
        awaitingRoomPlaylist = true
        users.clear()
        sendSet { putJsonObject("room") { put("name", room) } }
        sendList()
    }

    // --- YarmiplayServerTV extensions ----------------------------------------------

    /**
     * Offer [files] to the room's file relay, replacing the previous offer (empty withdraws it). Sent only while
     * the relay is on, and again whenever the server has forgotten it (room change, relay switched back on).
     */
    fun offerFiles(files: List<RelayOffer>) {
        scope.launch {
            offer = files.take(Yarmiplay.MAX_OFFERED_FILES)
            sendOfferIfNeeded()
        }
    }

    /** Tell the server this device can't serve upload [id], so it asks another seeder at once. */
    fun reportUploadFailed(id: String, error: String) {
        scope.launch {
            if (!sessionActive) return@launch
            sendYarmiplay { putJsonObject("uploadFailed") { put("id", id); put("error", error) } }
        }
    }

    /** Ask the server to approve Jellyfin Quick Connect [code] for its guest account; answered with [SyncplayEvent.JellyfinAuthorized]. */
    fun authorizeJellyfin(code: String) {
        scope.launch {
            if (!sessionActive || !state.value.yarmiplay.capabilities.jellyfin) {
                emit(SyncplayEvent.JellyfinAuthorized(code, ok = false, error = "The host isn't sharing Jellyfin"))
                return@launch
            }
            sendYarmiplay { putJsonObject("jellyfinAuthorize") { put("code", code) } }
        }
    }

    /**
     * Turn the room's automatic skipping of openings and endings on or off, for everyone in it; it changes when
     * the server sends the room's settings back (in a managed room, only for operators). False, and nothing sent,
     * when the server doesn't keep room settings.
     */
    fun setRoomAutoSkip(on: Boolean): Boolean {
        if (!sessionActive || !state.value.yarmiplay.capabilities.roomSettings) return false
        scope.launch { sendYarmiplay { putJsonObject("roomSettings") { put("autoSkip", on) } } }
        return true
    }

    /** Ask the room to switch to playlist entry [index]; the switch happens when the server echoes it. */
    fun selectPlaylistIndex(index: Int) {
        scope.launch { sendPlaylistIndex(index) }
    }

    fun setPlaylist(files: List<String>) {
        scope.launch { changePlaylist(files) }
    }

    /**
     * Sends [files] and selects [select] in one turn. [setPlaylist] first keeps the entry that was playing;
     * this switches straight to [select], which is how "add, then play that item" stays one edit.
     */
    fun replacePlaylist(files: List<String>, select: Int) {
        scope.launch {
            val old = state.value.playlist
            if (old != files) _state.update { it.copy(playlist = files) }
            if (!logged) return@launch
            if (old != files) {
                sendSet { putJsonObject("playlistChange") { putJsonArray("files") { files.forEach { add(JsonPrimitive(it)) } } } }
            }
            if (select in files.indices) sendPlaylistIndex(select)
        }
    }

    fun addToPlaylist(filename: String) {
        scope.launch { changePlaylist(state.value.playlist + filename) }
    }

    fun removeFromPlaylist(index: Int) {
        scope.launch {
            val files = state.value.playlist.toMutableList()
            if (index in files.indices) {
                files.removeAt(index)
                changePlaylist(files)
            }
        }
    }

    fun movePlaylistItem(from: Int, to: Int) {
        scope.launch {
            val files = state.value.playlist.toMutableList()
            if (from !in files.indices || to !in files.indices || from == to) return@launch
            files.add(to, files.removeAt(from))
            changePlaylist(files)
        }
    }

    /** Add [filename] to the playlist if needed and make the room switch to it. */
    fun playInRoom(filename: String) {
        scope.launch {
            val files = state.value.playlist
            val existing = files.indexOfFirst { Filenames.same(it, filename) }
            if (existing >= 0) {
                sendPlaylistIndex(existing)
            } else {
                val newFiles = files + filename
                _state.update { it.copy(playlist = newFiles) }
                sendSet { putJsonObject("playlistChange") { putJsonArray("files") { newFiles.forEach { add(JsonPrimitive(it)) } } } }
                sendPlaylistIndex(newFiles.size - 1)
            }
        }
    }

    // --- Connection lifecycle --------------------------------------------------

    private suspend fun connectionLoop() {
        var attempt = 0
        while (!stopped) {
            _state.update { it.copy(status = if (attempt == 0) ConnectionStatus.CONNECTING else ConnectionStatus.RECONNECTING) }
            val error = runCatching { runSession() }.exceptionOrNull()
            val wasLogged = logged
            endSession()
            if (stopped) break
            val fatal = fatalError
            val reason = fatal ?: error?.message ?: "Connection closed"
            log("Disconnected: $reason")
            if (fatal != null || !config.autoReconnect) {
                emit(SyncplayEvent.Disconnected(reason, willReconnect = false))
                emit(SyncplayEvent.Notification(reason, isError = true))
                stopped = true
                break
            }
            emit(SyncplayEvent.Disconnected(reason, willReconnect = true))
            if (wasLogged) attempt = 0
            attempt++
            val waitSeconds = min(30.0, 2.0.pow(attempt - 1))
            _state.update { it.copy(status = ConnectionStatus.RECONNECTING) }
            delay((waitSeconds * 1000).toLong())
        }
        _state.update { it.copy(status = ConnectionStatus.DISCONNECTED) }
    }

    private suspend fun runSession() = coroutineScope {
        _state.update { it.copy(yarmiplay = YarmiplayInfo(), route = null) }
        val t = openTransport()
        transport = t
        val out = Channel<String>(Channel.UNLIMITED)
        val voice = newVoiceQueue()
        outgoing = out
        voiceOutgoing = voice
        lastMessageTime = clock.now()

        val writer = launch {
            writePrioritized(t, out, voice) { line -> log(">> ${redact(line)}") }
        }
        sendHello()
        try {
            while (isActive) {
                when (val inbound = t.readInbound()) {
                    null -> throw IOException("Server closed the connection")
                    is SyncplayInbound.VoicePacket -> {
                        lastMessageTime = clock.now()
                        deliverVoice(inbound.bytes)
                    }
                    is SyncplayInbound.Line -> {
                        lastMessageTime = clock.now()
                        if (inbound.text.isBlank()) continue
                        log("<< ${redact(inbound.text)}")
                        handleLine(inbound.text)
                        if (fatalError != null) throw IOException(fatalError)
                    }
                }
            }
        } finally {
            voiceMuxListener = null
            writer.cancel()
            voiceOutgoing?.close()
            voiceOutgoing = null
            outgoing?.close()
            outgoing = null
            runCatching { t.close() }
        }
    }

    /** Voice decrypt and playback must not run on the protocol thread. */
    private fun deliverVoice(bytes: ByteArray) {
        val listener = voiceMuxListener ?: return
        val packet = bytes.copyOf()
        runCatching {
            voiceIn.execute {
                try {
                    listener(packet)
                } catch (t: Throwable) {
                    log("voice packet handler failed: ${t.message}")
                }
            }
        }
    }

    // --- Reaching the server -------------------------------------------------------------

    /** A way to the server: dial [dial]:[port] and verify its certificate as [verifyAs]. */
    private class Route(val dial: String, val port: Int, val verifyAs: String, val delayMs: Long, val atHome: Boolean) {
        @Volatile var error: Throwable? = null
        override fun toString() = "$dial:$port"
    }

    /** The certificate didn't verify as [name]; it won't on a retry either. */
    private class CertificateMismatch(val name: String, cause: Throwable) : IOException(cause.message, cause)

    /**
     * Connects (and with TLS on, negotiates it) the best way there is from here. Known LAN addresses, and
     * 127.0.0.1 when one of them is an address of this machine, start immediately. The typed public hostname
     * waits [LAN_HEAD_START_MS], so a connection at home does not hairpin through the router, and away from home
     * the public name is still tried as soon as that head start has passed. Home routes count only with a
     * certificate verified as the server's name, never in plain text. When nothing answers, servers on this
     * network are looked for.
     */
    private suspend fun openTransport(): Transport {
        if (config.useTls && config.tlsName == null && ServerTlsFormat.isIpLiteral(config.host)) learnName()
        val name = config.verifyAs
        val locals = localAddresses()
        val typedHost = config.host.trim()
        val plans = planConnection(typedHost, config.port, config.useTls, config.lanAddresses, locals)
        val routes = plans.map { Route(it.dial, it.port, name, it.delayMs, it.atHome) }
        val typed = routes.first()
        var won = firstOpen(routes)
        if (won == null && config.useTls && !ServerTlsFormat.isIpLiteral(typedHost)) {
            val found = lanDiscovery?.let { discover -> runCatching { discover(config.port) }.getOrNull() }.orEmpty()
            val addresses = SyncplayDiscovery.matching(found, name, config.knownServerId).flatMap { it.tls?.lan.orEmpty() }.distinct()
            if (addresses.isNotEmpty()) {
                log("Found ${addresses.joinToString()} on this network")
                val discovered = homeDials(addresses, locals, excludeHost = typedHost, excludePort = config.port)
                    .map { Route(it.dial, it.port, name, it.delayMs, it.atHome) }
                won = firstOpen(discovered)
                if (won != null) config = config.copy(lanAddresses = addresses)
            }
        }
        val (route, t) = won ?: run {
            val error = typed.error
            if (error is CertificateMismatch) {
                fatalError = "The server's TLS certificate isn't valid for ${error.name} (${error.message}). " +
                    "Turn TLS off, or connect using the name on the server's certificate."
                throw IOException(fatalError, error)
            }
            throw error as? IOException ?: IOException(error?.message ?: "Couldn't reach ${config.host}", error)
        }
        // Only the typed address can win without TLS (a route at home needs it verified).
        if (config.useTls && !t.isTls && !confirmPlainText(config.host.trim(), config.port)) {
            t.close()
            fatalError = "Didn't connect without encryption to ${config.host.trim()}"
            throw IOException(fatalError)
        }
        val dialed = t.remoteAddress ?: route.dial
        _state.update { it.copy(route = ConnectionRoute(dialed, name.takeIf { t.isTls }, route.atHome)) }
        log("Connected to $route" + (if (route.atHome) " at home" else "") + (if (t.isTls) ", TLS verified as $name" else ""))
        return t
    }

    /** Asks a server typed as an IP address for its certificate's name, so TLS can be verified there. */
    private suspend fun learnName() {
        val tls = serverInfo(config.host.trim(), config.port) ?: return
        log("${config.host} has a certificate for ${tls.name}")
        config = config.copy(tlsName = tls.name, lanAddresses = tls.lan)
        emit(SyncplayEvent.ServerNamed(config.host.trim(), tls.name))
    }

    /**
     * Opens [routes], each after its delay, and returns the first that's ready (TLS verified where it has to be);
     * the others are closed. The attempts run outside the caller, so a loser stuck in a socket connect can't hold
     * the winner up; each one's failure is kept on its route.
     */
    private suspend fun firstOpen(routes: List<Route>): Pair<Route, Transport>? {
        if (routes.isEmpty()) return null
        val result = CompletableDeferred<Pair<Route, Transport>?>()
        val opened = Collections.synchronizedList(mutableListOf<Transport>())
        val left = AtomicInteger(routes.size)
        val attempts = routes.map { route ->
            scope.launch {
                try {
                    delay(route.delayMs)
                    if (result.isCompleted) return@launch
                    val t = transportFactory(route.dial, route.port, route.verifyAs)
                    opened += t
                    try {
                        open(route, t)
                        if (!result.complete(route to t)) t.close()
                    } catch (e: CancellationException) {
                        t.close()
                        throw e
                    } catch (e: Exception) {
                        route.error = e
                        t.close()
                        if (route.atHome) log("Not reachable at $route: ${e.message}")
                    }
                } finally {
                    if (left.decrementAndGet() == 0) result.complete(null)
                }
            }
        }
        var won: Pair<Route, Transport>? = null
        try {
            won = result.await()
            return won
        } finally {
            attempts.forEach { it.cancel() }
            // Closing also ends a loser's blocking connect or handshake.
            synchronized(opened) { opened.filter { it !== won?.second }.forEach { it.close() } }
        }
    }

    /** Connects [t] and, with TLS on, upgrades it; a route at home is only good with TLS verified. */
    private suspend fun open(route: Route, t: Transport) {
        t.connect()
        if (!config.useTls) return
        val tls = negotiateTls(t, route.verifyAs)
        if (route.atHome && !tls) throw IOException("No TLS at $route")
    }

    /** Syncplay's STARTTLS; returns whether the connection is now TLS. */
    private suspend fun negotiateTls(t: Transport, name: String): Boolean {
        t.writeLine(obj { putJsonObject("TLS") { put("startTLS", "send") } }.toString())
        val reply = t.readLine(5_000) ?: run {
            log("No STARTTLS reply; continuing without TLS")
            return false
        }
        val message = runCatching { json.parseToJsonElement(reply).jsonObject }.getOrNull() ?: return false
        val answer = (message["TLS"] as? JsonObject)?.get("startTLS")?.jsonPrimitive?.content
        if (answer == null || "true" !in answer) {
            log("Server does not support TLS")
            return false
        }
        try {
            t.startTls()
        } catch (e: SSLException) {
            if (e !is SSLHandshakeException && e !is SSLPeerUnverifiedException) throw e
            throw CertificateMismatch(name, e)
        }
        log("TLS enabled")
        return true
    }

    private fun endSession() {
        logged = false
        _state.update { it.copy(route = null) }
        transport?.close()
        transport = null
        outgoing?.close()
        outgoing = null
        voiceOutgoing?.close()
        voiceOutgoing = null
        clientIgnoringOnTheFly = 0
        serverIgnoringOnTheFly = 0
        hadFirstPlaylistIndex = false
        identifiedRoom = null
        pendingCreatePassword = null
        sessionToken = null
        refreshSession()
        engine.onDisconnected()
    }

    private fun tick() {
        if (!logged) {
            if (state.value.yarmiplay.device is DeviceState.Pending && clock.now() - lastMessageTime > Constants.PENDING_TIMEOUT) {
                log("No word from the server while waiting for approval")
                transport?.close()
            }
            return
        }
        if (engine.hasGlobalState && clock.now() - lastMessageTime > Constants.PROTOCOL_TIMEOUT) {
            log("Server timed out")
            transport?.close()
            return
        }
        engine.poll()
    }

    // --- Incoming messages -----------------------------------------------------

    private fun handleLine(line: String) {
        val message = runCatching { json.parseToJsonElement(line).jsonObject }.getOrElse {
            log("Ignoring non-JSON line: ${redact(line)}")
            return
        }
        for ((command, value) in message) {
            when (command) {
                "Hello" -> handleHello(value.jsonObject)
                "Set" -> handleSet(value.jsonObject)
                "List" -> (value as? JsonObject)?.let { handleList(it) }
                "State" -> handleState(value.jsonObject)
                "Chat" -> handleChat(value)
                "Error" -> handleError(value)
                "TLS" -> Unit
                "Yarmiplay" -> (value as? JsonObject)?.let { handleYarmiplay(it) }
                else -> log("Unknown command $command")
            }
        }
    }

    private fun handleHello(hello: JsonObject) {
        val username = hello.str("username") ?: config.username
        val room = (hello["room"] as? JsonObject)?.str("name") ?: config.room
        val version = hello.str("realversion") ?: hello.str("version")
        val motd = hello.str("motd")?.takeIf { it.isNotBlank() }
        val featuresObj = hello["features"] as? JsonObject
        val features = featuresObj?.mapValues { (_, v) -> v.toPlain() } ?: emptyMap()
        val yarmiplayBlock = featuresObj?.get("yarmiplay") as? JsonObject
        val libraries = advertisedLibraries(yarmiplayBlock)
        val marker = yarmiplayBlock?.takeIf { it.str("server") == Yarmiplay.SERVER_NAME }
        logged = true
        hadLogin = true
        users.clear()
        users[username] = RoomUser(username, room, currentFile, myReady)
        _state.update {
            val ext = it.yarmiplay
            it.copy(
                status = ConnectionStatus.CONNECTED,
                username = username,
                room = room,
                serverVersion = version,
                motd = motd,
                tls = transport?.isTls == true,
                serverFeatures = features,
                yarmiplay = when {
                    marker != null -> {
                        val caps = parseCapabilities(marker["capabilities"]) ?: ext.capabilities
                        ext.copy(
                            serverKind = ServerKind.YARMIPLAY,
                            serverVersion = marker.str("version"),
                            access = marker.str("access"),
                            approvedDevice = marker.str("device") == "approved",
                            capabilities = caps,
                            voice = if (caps.voice) parseVoiceDescriptor(marker["voice"]) ?: ext.voice else null,
                            tls = ServerTlsFormat.parse(marker["tls"]),
                            libraries = libraries,
                        )
                    }
                    // A challenge already said who this is (it only comes from YarmiplayServerTV).
                    ext.serverKind == ServerKind.YARMIPLAY -> ext.copy(libraries = libraries)
                    else -> ext.copy(serverKind = ServerKind.SYNCPLAY, libraries = libraries)
                },
            )
        }
        publishUsers()
        rememberLanAddresses()
        emit(SyncplayEvent.Connected(username, room, motd, transport?.isTls == true))

        val ready = myReady ?: engine.settings.readyAtStart
        sendReady(ready, manuallyInitiated = false)
        sendFile()
        sendList()
        // Operator status ends with the connection; a saved password makes us one again.
        identifyWithSavedPassword()
    }

    private fun handleSet(set: JsonObject) {
        for ((command, value) in set) {
            when (command) {
                "room" -> (value as? JsonObject)?.str("name")?.let { room -> _state.update { it.copy(room = room) } }
                "user" -> (value as? JsonObject)?.let { handleSetUsers(it) }
                "ready" -> (value as? JsonObject)?.let { handleSetReady(it) }
                "playlistIndex" -> (value as? JsonObject)?.let { handlePlaylistIndex(it) }
                "playlistChange" -> (value as? JsonObject)?.let { handlePlaylistChange(it) }
                "controllerAuth" -> (value as? JsonObject)?.let { handleControllerAuth(it) }
                "newControlledRoom" -> (value as? JsonObject)?.let { handleNewControlledRoom(it) }
                else -> Unit
            }
        }
    }

    private fun handleSetUsers(usersObj: JsonObject) {
        val myRoom = state.value.room
        for ((name, element) in usersObj) {
            val settings = element as? JsonObject ?: continue
            val room = (settings["room"] as? JsonObject)?.str("name")
            val file = parseFile(settings["file"])
            val event = settings["event"] as? JsonObject
            when {
                event?.containsKey("joined") == true -> {
                    if (room == myRoom) {
                        val features = (event["features"] ?: settings["features"]) as? JsonObject
                        val existing = users[name]
                        users[name] = RoomUser(
                            name, room, file ?: existing?.file, existing?.isReady,
                            isController = existing?.isController ?: false,
                            yarmiplay = features?.get("yarmiplay") is JsonObject,
                        )
                        if (name != state.value.username) notify("$name joined the room")
                    }
                }
                event?.containsKey("left") == true -> {
                    if (users.remove(name) != null && name != state.value.username) notify("$name left")
                }
                else -> {
                    val existing = users[name]
                    if (room != null && room != myRoom) {
                        if (existing != null && name != state.value.username) notify("$name moved to room '$room'")
                        users.remove(name)
                    } else {
                        val updated = (existing ?: RoomUser(name, room ?: myRoom)).let { u -> if (file != null) u.copy(file = file) else u }
                        users[name] = updated
                        if (file != null && name != state.value.username && file != existing?.file) {
                            notify("$name is playing '${file.name}' (${formatTime(file.duration)})")
                        }
                    }
                }
            }
        }
        publishUsers()
    }

    private fun handleSetReady(ready: JsonObject) {
        val name = ready.str("username") ?: return
        val isReady = ready["isReady"]?.jsonPrimitive?.booleanOrNull
        // Set by an operator of a managed room; clients that declare setOthersReadiness get no chat line about it.
        ready.str("setBy")?.takeIf { it != name && isReady != null }?.let { emit(SyncplayEvent.ReadySetBy(name, it, isReady!!)) }
        if (name == state.value.username) {
            myReady = isReady
            _state.update { it.copy(isReady = isReady) }
        }
        users[name]?.let { users[name] = it.copy(isReady = isReady) }
        publishUsers()
    }

    private fun handleList(list: JsonObject) {
        // Servers that skip an empty room's playlist still answer the List sent after joining.
        if (awaitingRoomPlaylist) applyPlaylist(emptyList(), null)
        val myRoom = state.value.room
        val roomUsers = list[myRoom] as? JsonObject ?: return
        users.clear()
        for ((name, element) in roomUsers) {
            val u = element as? JsonObject ?: continue
            users[name] = RoomUser(
                name = name,
                room = myRoom,
                file = parseFile(u["file"]),
                isReady = u["isReady"]?.jsonPrimitive?.booleanOrNull,
                isController = u["controller"]?.jsonPrimitive?.booleanOrNull ?: false,
                yarmiplay = (u["features"] as? JsonObject)?.get("yarmiplay") is JsonObject,
            )
        }
        val me = state.value.username
        if (me !in users) users[me] = RoomUser(me, myRoom, currentFile, myReady)
        publishUsers()
    }

    private fun handleState(stateObj: JsonObject) {
        var position: Double? = null
        var paused: Boolean? = null
        var doSeek = false
        var setBy: String? = null
        var messageAge = 0.0
        var latencyCalculation: Double? = null

        (stateObj["ignoringOnTheFly"] as? JsonObject)?.let { ignore ->
            val server = ignore["server"]?.jsonPrimitive?.intOrNull
            val client = ignore["client"]?.jsonPrimitive?.intOrNull
            if (server != null) {
                serverIgnoringOnTheFly = server
                clientIgnoringOnTheFly = 0
            } else if (client != null && client == clientIgnoringOnTheFly) {
                clientIgnoringOnTheFly = 0
            }
        }
        (stateObj["playstate"] as? JsonObject)?.let { ps ->
            position = ps["position"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            paused = ps["paused"]?.jsonPrimitive?.booleanOrNull
            doSeek = ps["doSeek"]?.jsonPrimitive?.booleanOrNull ?: false
            setBy = ps["setBy"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
        }
        (stateObj["ping"] as? JsonObject)?.let { p ->
            latencyCalculation = p["latencyCalculation"]?.jsonPrimitive?.doubleOrNull
            if (p.containsKey("clientLatencyCalculation")) {
                val ts = p["clientLatencyCalculation"]?.jsonPrimitive?.doubleOrNull
                val serverRtt = p["serverRtt"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                ping.receiveMessage(ts, serverRtt)
            }
            messageAge = ping.getLastForwardDelay()
        }
        val pos = position
        val p = paused
        if (pos != null && p != null && clientIgnoringOnTheFly == 0) {
            engine.updateGlobalState(pos, p, doSeek, setBy, messageAge)
            _state.update { it.copy(globalPaused = p, globalPosition = pos, lastSetBy = setBy, rttMillis = ping.getRtt() * 1000) }
        }
        val local = engine.getLocalState()
        sendState(local?.position, local?.paused, local?.doSeek ?: false, latencyCalculation, local?.stateChange ?: false)
    }

    private fun handleChat(value: JsonElement) {
        val o = value as? JsonObject ?: return
        val user = o.str("username") ?: return
        val message = o.str("message") ?: return
        emit(SyncplayEvent.Chat(user, message))
    }

    private fun handleError(value: JsonElement) {
        val message = (value as? JsonObject)?.str("message") ?: value.toString()
        if ("startTLS" in message && !logged) return
        log("Server error: $message")
        fatalError = message
    }

    // --- YarmiplayServerTV extension messages ---------------------------------------

    /** Live session: a token, and the host hasn't switched every extension off. */
    private val sessionActive: Boolean get() = _session.value != null

    private fun handleYarmiplay(message: JsonObject) {
        // Only YarmiplayServerTV sends these, and only to clients that opted in.
        if (config.deviceAuth == null) return
        updateExt { it.copy(serverKind = ServerKind.YARMIPLAY) }
        (message["challenge"] as? JsonObject)?.let { answerChallenge(it) }
        (message["status"] as? JsonObject)?.let { handleDeviceStatus(it) }
        (message["session"] as? JsonObject)?.let { s ->
            if (logged) {
                sessionToken = s.str("token")?.takeIf { it.isNotEmpty() }
                sessionProtocol = minOf(Yarmiplay.PROTOCOL, (s["protocol"] as? JsonPrimitive)?.intOrNull ?: Yarmiplay.PROTOCOL)
            }
        }
        val wasRelayOn = state.value.yarmiplay.capabilities.fileRelay
        parseCapabilities(message["capabilities"])?.let { caps ->
            val voice = when {
                !caps.voice -> null
                "voice" in message -> parseVoiceDescriptor(message["voice"])
                else -> state.value.yarmiplay.voice
            }
            updateExt {
                it.copy(
                    capabilities = caps,
                    relayFiles = if (caps.fileRelay) it.relayFiles else emptyList(),
                    voice = voice,
                    // Vanilla mode revokes with capabilities alone; from then on the connection is plain Syncplay.
                    serverKind = if (caps.allOff && "jellyfin" !in message && "session" !in message) ServerKind.SYNCPLAY else it.serverKind,
                )
            }
            // The server forgets offers while the relay is off.
            if (!caps.fileRelay) offerSent = null
        }
        if ("voice" in message && "capabilities" !in message) {
            parseVoiceDescriptor(message["voice"])?.let { desc -> updateExt { it.copy(voice = desc) } }
        }
        // Hello advertised libraries. A later message may set or clear the same field, on the message or under capabilities.
        if ("libraries" in message || (message["capabilities"] as? JsonObject)?.containsKey("libraries") == true) {
            val version = advertisedLibraries(message)
            updateExt { it.copy(libraries = version) }
        }
        (message["jellyfin"] as? JsonObject)?.let { j -> updateExt { it.copy(jellyfin = parseSharedJellyfin(j)) } }
        // Present but null: the certificate went away.
        if ("tls" in message) updateExt { it.copy(tls = ServerTlsFormat.parse(message["tls"])) }
        rememberLanAddresses()
        (message["files"] as? JsonArray)?.let { files ->
            val caps = state.value.yarmiplay.capabilities
            if (caps.fileRelay) updateExt { it.copy(relayFiles = files.mapNotNull { f -> parseRelayFile(f, caps.growingFiles) }) }
        }
        refreshSession()
        if (!wasRelayOn && state.value.yarmiplay.capabilities.fileRelay) offerSent = null
        sendOfferIfNeeded()

        if (!sessionActive) return
        (message["upload"] as? JsonObject)?.let { u -> parseUpload(u)?.let { emit(SyncplayEvent.UploadRequested(it)) } }
        (message["uploadCancel"] as? JsonObject)?.str("id")?.let { emit(SyncplayEvent.UploadCancelled(it)) }
        (message["jellyfinAuthorize"] as? JsonObject)?.let { a ->
            val code = a.str("code") ?: return@let
            val ok = (a["ok"] as? JsonPrimitive)?.booleanOrNull ?: false
            emit(SyncplayEvent.JellyfinAuthorized(code, ok, a.str("error")))
        }
        (message["roomSettings"] as? JsonObject)?.let { r ->
            val settings = RoomSettings(autoSkip = r.bool("autoSkip"), setBy = r.str("setBy")?.takeIf { it.isNotEmpty() })
            val before = state.value.yarmiplay.roomSettings
            updateExt { it.copy(roomSettings = settings) }
            if (settings != before) emit(SyncplayEvent.RoomSettingsChanged(settings, first = before == null))
        }
        handleVoiceMessage(message)
    }

    private fun handleVoiceMessage(message: JsonObject) {
        (message["voiceJoined"] as? JsonObject)?.let { j ->
            val id = j.str("participantId")?.takeIf { it.isNotEmpty() } ?: return@let
            val token = j.str("token")?.takeIf { it.length == 16 } ?: return@let
            val key = j.str("key")?.takeIf { it.isNotEmpty() } ?: return@let
            val provider = j.str("provider") ?: state.value.yarmiplay.voice?.provider ?: "discord-lobby"
            val appId = j.str("appId") ?: state.value.yarmiplay.voice?.appId ?: "1210325027023753307"
            val lobbyId = j.str("lobbyId").orEmpty()
            val lobbySecret = j.str("lobbySecret").orEmpty()
            emit(
                SyncplayEvent.VoiceJoined(
                    participantId = id,
                    username = j.str("username").orEmpty(),
                    room = j.str("room").orEmpty(),
                    version = (j["version"] as? JsonPrimitive)?.intOrNull ?: 1,
                    provider = provider,
                    appId = appId,
                    lobbyId = lobbyId,
                    lobbySecret = lobbySecret,
                    token = token,
                    key = key,
                    udpPort = (j["udpPort"] as? JsonPrimitive)?.intOrNull ?: 9000,
                    tcpPort = (j["tcpPort"] as? JsonPrimitive)?.intOrNull ?: 9000,
                    wsPath = j.str("wsPath") ?: "/yarmiplay/voice",
                    fingerprint = j.str("fingerprint").orEmpty(),
                    clockRate = (j["clockRate"] as? JsonPrimitive)?.intOrNull ?: 48_000,
                    channels = (j["channels"] as? JsonPrimitive)?.intOrNull ?: 1,
                    ptimeMs = (j["ptime"] as? JsonPrimitive)?.intOrNull ?: 20,
                    maxBitrate = (j["maxBitrate"] as? JsonPrimitive)?.intOrNull
                        ?: state.value.yarmiplay.voice?.maxBitrate
                        ?: 32_000,
                    fec = if ("fec" in j) j.bool("fec") else state.value.yarmiplay.voice?.fec ?: true,
                    dtx = if ("dtx" in j) j.bool("dtx") else state.value.yarmiplay.voice?.dtx ?: true,
                    mux = j.str("mux") ?: state.value.yarmiplay.voice?.mux,
                    port = (j["port"] as? JsonPrimitive)?.intOrNull ?: state.value.yarmiplay.voice?.port,
                    transport = j.str("transport") ?: state.value.yarmiplay.voice?.transport ?: "yv1",
                ),
            )
        }
        (message["voiceClosed"] as? JsonObject)?.let { c ->
            emit(
                SyncplayEvent.VoiceClosed(
                    reason = VoiceClosedReason.parse(c.str("reason")),
                    message = c.str("message"),
                ),
            )
        }
        when (val peersEl = message["voicePeers"]) {
            is JsonObject -> emit(SyncplayEvent.VoicePeersChanged((peersEl["peers"] as? JsonArray)?.mapNotNull { parseVoicePeer(it) }.orEmpty()))
            is JsonArray -> emit(SyncplayEvent.VoicePeersChanged(peersEl.mapNotNull { parseVoicePeer(it) }))
            else -> Unit
        }
        (message["voiceActivity"] as? JsonObject)?.let { a ->
            val id = a.str("participantId")?.takeIf { it.isNotEmpty() } ?: return@let
            emit(SyncplayEvent.VoiceActivity(id, a.str("username"), a.bool("speaking")))
        }
    }

    /**
     * Ask the server for a seat in this Syncplay room's voice channel.
     * When the server advertises Syncplay mux (`voice.mux == "syncplay"`), opts in with `"mux": true`
     * so media rides this connection (VOICE_PROTOCOL §5.1 / §6.0).
     */
    fun joinVoice(
        version: Int = state.value.yarmiplay.voice?.version ?: 1,
        mux: Boolean = state.value.yarmiplay.voice?.usesSyncplayMux == true,
    ) {
        scope.launch {
            sendYarmiplay {
                putJsonObject("voiceJoin") {
                    put("version", version)
                    if (mux) put("mux", true)
                }
            }
        }
    }

    /** Leave voice without leaving the Syncplay room. */
    fun leaveVoice() {
        voiceMuxListener = null
        scope.launch { sendYarmiplay { putJsonObject("voiceLeave") { } } }
    }

    /**
     * Mux pipe for [VoiceMediaParams.syncplayMux]: sealed yv1 packets on this Syncplay connection.
     * Cleared when the session ends or [leaveVoice] runs.
     */
    fun voiceMux(): SyncplayVoiceMux = object : SyncplayVoiceMux {
        override fun send(packet: ByteArray) {
            // trySend drops the oldest frame when the queue is full. It never waits on the socket.
            voiceOutgoing?.trySend(packet.copyOf())
        }

        override fun setOnPacket(handler: ((ByteArray) -> Unit)?) {
            voiceMuxListener = handler
        }
    }

    /** Report local speaking for the room's speaking indicators. */
    fun sendVoiceActivity(speaking: Boolean) {
        scope.launch {
            sendYarmiplay { putJsonObject("voiceActivity") { put("speaking", speaking) } }
        }
    }

    private fun answerChallenge(challenge: JsonObject) {
        val auth = config.deviceAuth ?: return
        if (logged) return
        val serverId = challenge.str("serverId").orEmpty()
        val nonce = challenge.str("nonce")
        if (!Yarmiplay.isValidServerId(serverId) || nonce.isNullOrEmpty()) {
            fatalError = "The server sent an invalid device challenge"
            return
        }
        val signed = runCatching {
            val publicKey = auth.publicKey(serverId)
            publicKey to auth.sign(serverId, Yarmiplay.signedMessage(serverId, nonce))
        }.getOrElse {
            log("Device key failed: $it")
            fatalError = "This device's key for the server couldn't be used"
            return
        }
        val (publicKey, signature) = signed
        updateExt { it.copy(serverId = serverId, access = challenge.str("access") ?: it.access) }
        val askAccess = config.requestAccess && !hadLogin
        val b64 = java.util.Base64.getEncoder()
        sendYarmiplay {
            putJsonObject("auth") {
                put("publicKey", b64.encodeToString(publicKey))
                put("signature", b64.encodeToString(signature))
                put("deviceName", auth.deviceName.take(60))
                put("requestAccess", askAccess)
            }
        }
        lastFingerprint = Yarmiplay.fingerprint(publicKey)
    }

    private var lastFingerprint = ""

    private fun handleDeviceStatus(status: JsonObject) {
        val fingerprint = status.str("fingerprint") ?: lastFingerprint
        val device = when (status.str("state")) {
            "approved" -> DeviceState.Approved
            "pending" -> DeviceState.Pending(fingerprint)
            "denied" -> DeviceState.Denied
            "expired" -> DeviceState.Expired
            "required" -> DeviceState.Required
            "revoked" -> DeviceState.Revoked
            else -> return
        }
        if (device == state.value.yarmiplay.device) return
        updateExt { it.copy(device = device) }
        emit(SyncplayEvent.DeviceStateChanged(device))
    }

    /** Starts or ends the HTTP session when the token or the capabilities changed. */
    private fun refreshSession() {
        val ext = state.value.yarmiplay
        val token = sessionToken
        val active = logged && token != null && ext.serverKind == ServerKind.YARMIPLAY && !ext.capabilities.allOff
        val current = _session.value
        val baseUrl = if (active) httpBase(ext.capabilities.https) else null
        when {
            active && (current == null || current.baseUrl != baseUrl) -> {
                val session = YarmiplaySession(token!!, sessionProtocol, baseUrl!!, resolveTo = transport?.remoteAddress)
                _session.value = session
                if (current == null) offerSent = null
                updateExt { it.copy(session = true, protocol = sessionProtocol) }
                emit(SyncplayEvent.SessionStarted(session))
            }
            !active && current != null -> {
                _session.value = null
                offerSent = null
                updateExt { it.copy(session = false, protocol = 0, relayFiles = emptyList(), roomSettings = null) }
                emit(SyncplayEvent.SessionEnded)
            }
        }
    }

    /**
     * The extension's HTTP base: over TLS, on the name the certificate was verified as (a typed IP's certificate
     * names the server), which [YarmiplaySession.resolveTo] maps to the address this connection reached.
     */
    private fun httpBase(https: Boolean): String {
        val tls = https && transport?.isTls == true
        val host = ServerTlsFormat.urlHost(if (tls) config.verifyAs else config.host)
        return "${if (tls) "https" else "http"}://$host:${config.port}"
    }

    /** The server's LAN addresses, for the next connection's routes, when its certificate is the one we verify. */
    private fun rememberLanAddresses() {
        val tls = state.value.yarmiplay.tls ?: return
        if (tls.name.equals(config.verifyAs, ignoreCase = true) && tls.lan != config.lanAddresses) config = config.copy(lanAddresses = tls.lan)
    }

    private fun sendOfferIfNeeded() {
        if (!logged || !sessionActive || !state.value.yarmiplay.capabilities.fileRelay) return
        val files = offer
        if (files == offerSent || (files.isEmpty() && offerSent == null)) return
        sendYarmiplay {
            putJsonObject("offer") {
                putJsonArray("files") {
                    files.forEach { f ->
                        add(buildJsonObject {
                            put("name", f.name)
                            put("size", f.size)
                            put("duration", f.duration)
                            put("quickHash", f.quickHash)
                        })
                    }
                }
            }
        }
        offerSent = files
    }

    /** The one way out for `Yarmiplay` commands: never to a server that hasn't shown it's YarmiplayServerTV. */
    private inline fun sendYarmiplay(crossinline block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) {
        if (config.deviceAuth == null || state.value.yarmiplay.serverKind != ServerKind.YARMIPLAY) return
        send(obj { putJsonObject("Yarmiplay") { block() } })
    }

    private inline fun updateExt(crossinline change: (YarmiplayInfo) -> YarmiplayInfo) {
        _state.update { it.copy(yarmiplay = change(it.yarmiplay)) }
    }

    // --- Playlist ----------------------------------------------------------------

    private fun handlePlaylistChange(change: JsonObject) {
        val files = (change["files"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: return
        applyPlaylist(files, change.str("user"))
    }

    private fun applyPlaylist(files: List<String>, setBy: String?) {
        val joining = awaitingRoomPlaylist
        awaitingRoomPlaylist = false
        val user = if (joining) null else setBy
        val previous = state.value.playlist
        // The room's list is announced even when it's empty, so listeners know it has arrived.
        if (files == previous && !joining) return
        _state.update { it.copy(playlist = files, playlistReceived = it.playlistReceived || joining) }
        emit(SyncplayEvent.PlaylistChanged(files, user, previous))
        if (user != null && user != state.value.username) notify("$user changed the playlist")
    }

    private fun handlePlaylistIndex(indexObj: JsonObject) {
        val user = indexObj.str("user")
        val index = indexObj["index"]?.jsonPrimitive?.intOrNull ?: return
        val files = state.value.playlist
        if (files.isEmpty()) return
        val filename = files.getOrNull(index) ?: return
        val isSameFile = currentFile != null && Filenames.same(filename, currentFile?.name.orEmpty())
        val resetPosition = hadFirstPlaylistIndex && !isSameFile
        hadFirstPlaylistIndex = true
        lastPlaylistIndexChange = clock.now()
        _state.update { it.copy(playlistIndex = index) }
        if (!engine.settings.sharedPlaylists) return
        val current = currentFile
        val queued = queuedFilename
        if (current != null && playback.isFileLoaded && Filenames.same(filename, current.name) && (queued == null || Filenames.same(queued, filename))) {
            return
        }
        if (user != null && user != state.value.username) notify("$user selected '$filename'")
        queuedFilename = filename
        emit(SyncplayEvent.SwitchToPlaylistItem(index, filename, user, resetPosition))
    }

    private fun changePlaylist(files: List<String>) {
        val old = state.value.playlist
        if (old == files) return
        val newIndex = validIndexFromNewPlaylist(old, state.value.playlistIndex, files)
        _state.update { it.copy(playlist = files) }
        if (!logged) return
        sendSet { putJsonObject("playlistChange") { putJsonArray("files") { files.forEach { add(JsonPrimitive(it)) } } } }
        if (files.isNotEmpty()) sendPlaylistIndex(newIndex)
    }

    private fun sendPlaylistIndex(index: Int) {
        if (!logged) return
        sendSet { putJsonObject("playlistIndex") { put("index", index) } }
    }

    private fun changeToPlaylistIndexFromFilename(filename: String) {
        if (!engine.settings.sharedPlaylists) return
        val index = state.value.playlist.indexOf(filename)
        if (index >= 0 && index != state.value.playlistIndex) sendPlaylistIndex(index)
    }

    private fun advancePlaylistCheck() {
        val s = state.value
        val index = s.playlistIndex ?: return
        val current = currentFile ?: return
        if (clock.now() - lastPlaylistIndexChange <= Constants.PLAYLIST_LOAD_NEXT_FILE_TIME_FROM_END_THRESHOLD) return
        if (s.playlist.getOrNull(index)?.let { Filenames.same(it, current.name) } != true) return
        val settings = engine.settings
        if (!settings.sharedPlaylists) return
        val next = nextPlaylistIndex(s.playlist.size, index, settings.loopPlaylist, settings.loopSingleFile) ?: return
        lastPlaylistIndexChange = clock.now()
        if (next == index) {
            // Not marked as an advance: the engine then sends the rewind and unpause to the room as a seek and play.
            // Like Syncplay, unpause again shortly after, because the room's echo of the end-of-file pause can
            // re-pause the player.
            playback.seekAsUser(0.0)
            playback.setPaused(false)
            scope.launch {
                delay(500)
                playback.setPaused(false)
            }
            return
        }
        engine.markAdvanced()
        val filename = s.playlist[next]
        queuedFilename = filename
        emit(SyncplayEvent.AdvancePlaylist(next, filename))
    }

    // --- Outgoing messages -----------------------------------------------------

    private fun sendHello() {
        awaitingRoomPlaylist = true
        _state.update { it.copy(playlistReceived = false) }
        send(obj {
            putJsonObject("Hello") {
                put("username", config.username)
                config.password?.takeIf { it.isNotEmpty() }?.let { put("password", md5Hex(it)) }
                putJsonObject("room") { put("name", config.room) }
                put("version", Constants.CLIENT_VERSION)
                put("realversion", Constants.REAL_VERSION)
                putJsonObject("features") {
                    put("sharedPlaylists", true)
                    put("chat", true)
                    put("uiMode", "GUI")
                    put("featureList", true)
                    put("readiness", true)
                    put("managedRooms", true)
                    put("persistentRooms", true)
                    put("setOthersReadiness", true)
                    if (config.deviceAuth != null) {
                        putJsonObject("yarmiplay") {
                            put("protocol", Yarmiplay.PROTOCOL)
                            put("client", "YarmiplayTV")
                            if (config.appVersion.isNotEmpty()) put("version", config.appVersion)
                        }
                    }
                }
            }
        })
    }

    private fun sendFile() {
        val file = currentFile ?: return
        if (!logged) return
        sendSet {
            putJsonObject("file") {
                put("duration", file.duration)
                put("name", file.name)
                put("size", file.size)
            }
        }
        sendList()
    }

    private fun sendList() {
        if (logged) send(obj { put("List", JsonNull) })
    }

    private fun changeReadyState(ready: Boolean, manuallyInitiated: Boolean) {
        myReady = ready
        _state.update { it.copy(isReady = ready) }
        users[state.value.username]?.let { users[it.name] = it.copy(isReady = ready) }
        publishUsers()
        sendReady(ready, manuallyInitiated)
    }

    private fun sendReady(ready: Boolean, manuallyInitiated: Boolean) {
        if (!logged) return
        sendSet { putJsonObject("ready") { put("isReady", ready); put("manuallyInitiated", manuallyInitiated) } }
    }

    private fun sendState(position: Double?, paused: Boolean?, doSeek: Boolean, latencyCalculation: Double?, stateChange: Boolean) {
        if (!logged) return
        val clientIgnoreIsNotSet = clientIgnoringOnTheFly == 0 || serverIgnoringOnTheFly != 0
        if (stateChange) clientIgnoringOnTheFly += 1
        val message = obj {
            putJsonObject("State") {
                if (clientIgnoreIsNotSet && position != null && paused != null) {
                    putJsonObject("playstate") {
                        put("position", position)
                        put("paused", paused)
                        if (doSeek) put("doSeek", true)
                    }
                }
                putJsonObject("ping") {
                    if (latencyCalculation != null && latencyCalculation != 0.0) put("latencyCalculation", latencyCalculation)
                    put("clientLatencyCalculation", ping.newTimestamp())
                    put("clientRtt", ping.getRtt())
                }
                if (serverIgnoringOnTheFly != 0 || clientIgnoringOnTheFly != 0) {
                    putJsonObject("ignoringOnTheFly") {
                        if (serverIgnoringOnTheFly != 0) put("server", serverIgnoringOnTheFly)
                        if (clientIgnoringOnTheFly != 0) put("client", clientIgnoringOnTheFly)
                    }
                    serverIgnoringOnTheFly = 0
                }
            }
        }
        send(message)
    }

    private inline fun sendSet(crossinline block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) {
        send(obj { putJsonObject("Set") { block() } })
    }

    private fun send(message: JsonObject) {
        outgoing?.trySend(message.toString())
    }

    // --- Helpers -------------------------------------------------------------------

    private fun publishUsers() {
        val me = state.value.username
        val sorted = users.values.sortedWith(compareBy<RoomUser> { it.name != me }.thenBy { it.name.lowercase() })
        _state.update { it.copy(users = sorted) }
    }

    private fun notify(message: String) = emit(SyncplayEvent.Notification(message))

    private fun emit(event: SyncplayEvent) {
        _events.tryEmit(event)
    }

    private inner class EngineHost : SyncEngine.Host {
        override val username: String get() = state.value.username
        override val readinessSupported: Boolean get() = state.value.serverFeatures["readiness"] != false
        override val controlsPlayback: Boolean get() = !state.value.followsOperators
        override val isReady: Boolean? get() = myReady
        override val currentFileDuration: Double get() = currentFile?.duration ?: 0.0
        override fun areAllOtherUsersReady(): Boolean =
            users.values.filter { it.name != username && it.file != null }.all { it.isReady != false }
        override fun notJustChangedPlaylist(): Boolean =
            clock.now() - lastPlaylistIndexChange > Constants.PLAYLIST_LOAD_NEXT_FILE_TIME_FROM_END_THRESHOLD
        override fun sendState(position: Double?, paused: Boolean?, doSeek: Boolean, latencyCalculation: Double?, stateChange: Boolean) =
            this@SyncplayClient.sendState(position, paused, doSeek, latencyCalculation, stateChange)
        override fun changeReadyState(ready: Boolean, manuallyInitiated: Boolean) =
            this@SyncplayClient.changeReadyState(ready, manuallyInitiated)
        override fun notify(message: String) = this@SyncplayClient.notify(message)
        override fun advancePlaylistCheck() = this@SyncplayClient.advancePlaylistCheck()
    }

    companion object {
        /**
         * How long a typed public hostname waits so a known LAN address, or loopback on this machine, can connect
         * first. The public name is still dialed after this, which is the path used away from home.
         */
        const val LAN_HEAD_START_MS = 300L

        /**
         * Port of Syncplay's _thereIsNextPlaylistIndex/_nextPlaylistIndex: the entry to play after [index] ends,
         * [index] itself to replay a single-entry playlist, or null to stop.
         */
        fun nextPlaylistIndex(size: Int, index: Int, loopPlaylist: Boolean, loopSingleFile: Boolean): Int? = when {
            size == 1 -> if (loopSingleFile) index else null
            index + 1 < size -> index + 1
            loopPlaylist -> 0
            else -> null
        }

        /** Port of Syncplay's _getValidIndexFromNewPlaylist: keep pointing at the same file if it survived the edit. */
        fun validIndexFromNewPlaylist(old: List<String>, oldIndex: Int?, new: List<String>): Int {
            if (oldIndex == null || new.size <= 1) return 0
            var i = oldIndex
            while (i <= old.size) {
                old.getOrNull(i)?.let { name -> new.indexOf(name).takeIf { it >= 0 }?.let { return it } }
                i++
            }
            i = oldIndex
            while (i > 0) {
                old.getOrNull(i)?.let { name ->
                    new.indexOf(name).takeIf { it >= 0 }?.let { return if (it < new.size - 1) it + 1 else it }
                }
                i--
            }
            return 0
        }

        private fun obj(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject(block)

        private fun JsonObject.str(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

        internal fun parseFile(element: JsonElement?): FileInfo? {
            val o = element as? JsonObject ?: return null
            if (o.isEmpty()) return null
            val name = o.str("name") ?: return null
            val duration = (o["duration"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
            val sizeValue = o["size"] as? JsonPrimitive
            val sizeHash = sizeValue?.takeIf { it.isString }?.content?.takeIf(Filenames::isHash)
            val size = if (sizeHash != null) 0L else sizeValue?.let { it.longOrNull ?: it.doubleOrNull?.toLong() } ?: 0L
            return FileInfo(name, duration, size, sizeHash)
        }

        /**
         * JSON fields whose string values are secrets: session and voice tokens, the voice key, Discord lobby
         * secrets, and passwords (the server's, as its MD5, and managed rooms' operator passwords).
         */
        private val SECRET_FIELDS = listOf("token", "password", "key", "lobbySecret")
        private val QUOTED_SECRET_FIELDS = SECRET_FIELDS.map { "\"$it\"" }

        /** A secret field and its whole string value, escaped quotes and all. */
        private val secretPattern =
            Regex("(\"(?:${SECRET_FIELDS.joinToString("|")})\"\\s*:\\s*\")(?:[^\"\\\\]|\\\\.)*\"")

        /** [line] for the log, without its secrets (both ways: what we send and what the server sends). */
        internal fun redact(line: String): String =
            if (QUOTED_SECRET_FIELDS.any { it in line }) secretPattern.replace(line) { "${it.groupValues[1]}…\"" } else line

        private fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: false
        private fun JsonObject.long(key: String): Long =
            (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() } ?: 0L
        private fun JsonObject.double(key: String): Double = (this[key] as? JsonPrimitive)?.doubleOrNull ?: 0.0

        internal fun parseCapabilities(element: JsonElement?): YarmiplayCapabilities? {
            val o = element as? JsonObject ?: return null
            return YarmiplayCapabilities(
                fileRelay = o.bool("fileRelay"),
                jellyfin = o.bool("jellyfin"),
                https = o.bool("https"),
                prefetch = o.bool("prefetch"),
                roomSettings = o.bool("roomSettings"),
                voice = o.bool("voice"),
                voiceDisabled = o.bool("voiceDisabled"),
                growingFiles = o.bool("growingFiles"),
                subtitles = o.bool("subtitles"),
            )
        }

        private fun parseVoicePeer(element: JsonElement): VoicePeer? {
            val o = element as? JsonObject ?: return null
            val id = o.str("participantId")?.takeIf { it.isNotEmpty() } ?: return null
            return VoicePeer(id, o.str("username").orEmpty(), o.bool("speaking"))
        }

        internal fun parseVoiceDescriptor(element: JsonElement?): VoiceDescriptor? {
            val o = element as? JsonObject ?: return null
            val enabled = if ("enabled" in o) o.bool("enabled") else true
            val message = o.str("message")
            // Host turned voice off: `{ "enabled": false, "message": "voice disabled on this server" }`.
            if (!enabled) {
                return VoiceDescriptor(
                    version = (o["version"] as? JsonPrimitive)?.intOrNull ?: 1,
                    enabled = false,
                    message = message?.takeIf { it.isNotBlank() } ?: "voice disabled on this server",
                )
            }
            val version = (o["version"] as? JsonPrimitive)?.intOrNull ?: return null
            val provider = o.str("provider") ?: "discord-lobby"
            val appId = o.str("appId") ?: "1210325027023753307"
            return VoiceDescriptor(
                version = version,
                enabled = true,
                message = message,
                provider = provider,
                appId = appId,
                codec = o.str("codec") ?: "opus",
                clockRate = (o["clockRate"] as? JsonPrimitive)?.intOrNull ?: 48_000,
                channels = (o["channels"] as? JsonPrimitive)?.intOrNull ?: 1,
                ptimeMs = (o["ptime"] as? JsonPrimitive)?.intOrNull ?: 20,
                maxBitrate = (o["maxBitrate"] as? JsonPrimitive)?.intOrNull ?: 32_000,
                fec = if ("fec" in o) o.bool("fec") else true,
                dtx = if ("dtx" in o) o.bool("dtx") else true,
                transport = o.str("transport") ?: "yv1",
                mux = o.str("mux"),
                port = (o["port"] as? JsonPrimitive)?.intOrNull,
                udpPort = (o["udpPort"] as? JsonPrimitive)?.intOrNull ?: 9000,
                tcpPort = (o["tcpPort"] as? JsonPrimitive)?.intOrNull ?: 9000,
                wsPath = o.str("wsPath") ?: "/yarmiplay/voice",
                maxParticipants = (o["maxParticipants"] as? JsonPrimitive)?.intOrNull ?: 8,
                fingerprint = o.str("fingerprint").orEmpty(),
            )
        }

        internal fun parseSharedJellyfin(o: JsonObject): SharedJellyfin = SharedJellyfin(
            available = o.bool("available"),
            serverId = o.str("serverId").orEmpty(),
            serverName = o.str("serverName").orEmpty(),
            proxy = o.bool("proxy"),
            addresses = (o["addresses"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty(),
        )

        /** One entry of the relay's `files` list; [growingFiles] is the server's capability, without which `media` is ignored. */
        internal fun parseRelayFile(element: JsonElement, growingFiles: Boolean = false): RelayFile? {
            val o = element as? JsonObject ?: return null
            val id = o.str("id")?.takeIf { it.isNotEmpty() } ?: return null
            val name = o.str("name")?.takeIf { it.isNotEmpty() } ?: return null
            return RelayFile(
                id = id,
                name = name,
                size = o.long("size"),
                duration = o.double("duration"),
                quickHash = o.str("quickHash").orEmpty(),
                sources = o.long("sources").toInt(),
                cachedBytes = o.long("cachedBytes"),
                rate = o.long("rate"),
                media = if (growingFiles) parseGrowingMedia(o["media"]) else null,
            )
        }

        internal fun parseGrowingMedia(element: JsonElement?): GrowingMedia? {
            val o = element as? JsonObject ?: return null
            return GrowingMedia(
                growing = o.bool("growing"),
                live = o.bool("live"),
                contentType = o.str("contentType")?.takeIf { it.isNotBlank() } ?: "application/octet-stream",
                length = o.long("length").coerceAtLeast(0),
            )
        }

        internal fun parseUpload(o: JsonObject): UploadRequest? {
            val id = o.str("id")?.takeIf { it.isNotEmpty() } ?: return null
            val length = o.long("length").takeIf { it > 0 } ?: return null
            return UploadRequest(id, o.str("file").orEmpty(), o.long("size"), o.str("quickHash").orEmpty(), o.long("offset"), length)
        }

        private fun JsonElement.toPlain(): Any? = when (this) {
            is JsonNull -> null
            is JsonPrimitive -> booleanOrNull ?: longOrNull ?: doubleOrNull ?: content
            is JsonObject -> mapValues { it.value.toPlain() }
            is JsonArray -> map { it.toPlain() }
        }
    }
}
