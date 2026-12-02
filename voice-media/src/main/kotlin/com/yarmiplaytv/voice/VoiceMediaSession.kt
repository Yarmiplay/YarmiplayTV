package com.yarmiplaytv.voice

import com.yarmiplaytv.syncplay.VoiceMediaParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Shared encode/decode + `yv1` transport. Platforms feed PCM via [offerCapturePcm].
 *
 * Playout is **device-clocked**: the platform's audio thread calls [renderPlayback] each time the
 * output device has room for another 20 ms, and blocks on the device write. The jitter buffers
 * therefore advance at exactly the speaker's rate — no second timer drifting against the sound
 * card, no single-slot hand-off that drops or repeats frames. When [onRemotePcm] is set (tests,
 * headless use) a 20 ms timer drives the same tick instead.
 *
 * Capture path: single [VoiceNoiseSuppressor] stage (unless platform WebRTC NS is active) + Opus.
 * Auto-gain is one stage: platform or WebRTC AGC when [setAgcStageActive] is true. Otherwise
 * Discord capture uses one fixed makeup ([VoicePcm.FIXED_CAPTURE_MAKEUP]), not a second AGC.
 * Microphones are mono, so Opus always encodes and decodes one channel (a stereo packet from an
 * older client is down-mixed by the decoder). "Stereo" only sets the output layout: the mono
 * mix is duplicated to both speakers.
 * Receive path: per-sender [VoiceJitterBuffer] + per-sender mono [OpusCodec] decoder, float
 * participant summing without 1/N division, and a single final look-ahead soft [VoiceLimiter]
 * (~-1 dBFS ceiling).
 */
class VoiceMediaSession(
    private val scope: CoroutineScope,
    private val onRemotePcm: ((sender: Long, pcm: ShortArray) -> Unit)? = null,
) {
    private val transmitting = AtomicBoolean(false)
    private val wantTransmit = AtomicBoolean(false)
    private val selfMuted = AtomicBoolean(false)
    private val deaf = AtomicBoolean(false)
    private val micTest = AtomicBoolean(false)
    private val standaloneLoopback = AtomicBoolean(false)
    /** Set from the mute thread; the capture thread drops any partial frame before the next encode. */
    private val dropTail = AtomicBoolean(false)
    /** Discord lobby capture: one soft noise stage, no hard silence drop, −60 dBFS speech. */
    private var discordCapture = false
    /**
     * True when platform or WebRTC AGC is already on this capture path.
     * Discord makeup stays at unity while this is set.
     */
    @Volatile private var agcStageActive = false
    private var preferredBitrate = MAX_VOICE_BITRATE
    private var preferredStereo = true
    /** Speaker layout for the mono mix: 2 duplicates it into interleaved stereo. */
    @Volatile private var outputChannels = DISCORD_STEREO_CHANNELS
    private var connectedSeat: VoiceMediaParams? = null
    private var speechThreshold = LEGACY_SPEECH_RMS
    private var inputGain = 1f
    private var outputGain = 1f
    private val peerMuted = ConcurrentHashMap<Long, Boolean>()
    private val peerVolume = ConcurrentHashMap<Long, Float>()
    private val peerDecoders = ConcurrentHashMap<Long, OpusCodec>()
    private var codec: OpusCodec? = null
    private var loopbackCodec: OpusCodec? = null
    private var transport: Yv1Transport? = null
    private var wsTransport: Yv1WsTransport? = null
    /** False after the WebSocket drops, so [running] is not stuck true on a dead socket. */
    private val wsLive = AtomicBoolean(false)
    private var muxTransport: Yv1MuxTransport? = null
    private var decodeJob: Job? = null
    private var playbackJob: Job? = null
    /** Bounded so a stalled ingest path cannot retain unbounded Opus copies. */
    private var inbound = boundedInbound()
    /** Mic-test loopback frames (capture clock) waiting for the playout thread (device clock). */
    private val loopbackQueue = ArrayDeque<ShortArray>()
    private var loopbackPrimed = false
    /** Serialises playout ticks (render thread or timer) so decoders are never shared. */
    private val renderLock = Any()
    private var renderMix = FloatArray(960)
    private val receivedFrames = AtomicBoolean(false)
    private val sentFramesCount = AtomicInteger(0)
    private val loopbackDecodedCount = AtomicInteger(0)
    private val lastRms = AtomicReference(0.0)
    private val captureRms = AtomicReference(0.0)
    private val loopbackRms = AtomicReference(0.0)
    /** Mic energy before the spectral gate, so the activity ring can show real pickup. */
    private val pickupRms = AtomicReference(0.0)
    private val lastSender = java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE)
    /** Senders with real (non-PLC) audible PCM this playback tick — no hangover. */
    private val audibleSenders = AtomicReference<Set<Long>>(emptySet())
    private val jitter = VoiceJitterBuffer()
    private val noise = VoiceNoiseSuppressor()
    private val limiter = VoiceLimiter()
    private val loopbackLimiter = VoiceLimiter()
    private val preOpus = VoicePcm.FrameAccumulator()

    val frameSamples: Int get() = codec?.frameSamples ?: 960
    val activeBitrate: Int get() = codec?.effectiveBitrate ?: preferredBitrate
    /** Output (speaker) channel count for [renderPlayback]; Opus itself is always mono. */
    val activeChannels: Int get() = outputChannels
    val running: Boolean
        get() = transport != null || (wsTransport != null && wsLive.get()) || muxTransport != null || standaloneLoopback.get()

    /**
     * Fires when a live `/yarmiplay/voice` WebSocket drops. Owners leave the CONNECTED state
     * instead of playing silence on a dead socket. Not invoked for a failed dial or a local [disconnect].
     */
    @Volatile var onTransportLost: (() -> Unit)? = null
    val usingTcp: Boolean get() = transport?.usingTcp == true
    /** True when media is on Syncplay mux or the Syncplay-port `/yarmiplay/voice` WebSocket. */
    val usingSyncplayWs: Boolean get() = wsTransport != null || muxTransport != null
    /** True when media rides the Syncplay connection (TCP `0x1E` / binary `/yarmiplay/ws`). */
    val usingSyncplayMux: Boolean get() = muxTransport != null
    val receivedInbound: Boolean
        get() = transport?.receivedInbound == true ||
            wsTransport?.receivedInbound == true ||
            muxTransport?.receivedInbound == true
    val decodedAudio: Boolean get() = receivedFrames.get()
    val sentPacketsCount: Int get() = sentFramesCount.get()
    val loopbackPacketsCount: Int get() = loopbackDecodedCount.get()
    val isMicTestActive: Boolean get() = micTest.get()
    val isStandaloneLoopback: Boolean get() = standaloneLoopback.get()
    val encoder: OpusCodec? get() = codec
    val jitterBuffer: VoiceJitterBuffer get() = jitter
    val lastRemoteRms: Double get() = lastRms.get()
    /** 0…1 remote mix level for RX diagnostics (from last decoded frame RMS). */
    val receiveLevel: Float
        get() = (lastRms.get() / 2500.0).coerceIn(0.0, 1.0).toFloat()
    /** Post-NS capture RMS (0…~32768) while transmitting; decays when muted / not capturing. */
    val lastCaptureRms: Double get() = captureRms.get()
    /** 0…1 mic level meter while [isMicTestActive] is running. */
    val micTestLevel: Float
        get() = if (!micTest.get()) 0f else (loopbackRms.get() / 2500.0).coerceIn(0.0, 1.0).toFloat()
    /**
     * 0…1 mic activity for UI rings: post noise-suppression level while unmuted/transmitting.
     * Near-silence after VAD stays near 0.
     */
    val captureLevel: Float
        get() {
            if (micTest.get()) return micTestLevel
            if (!transmitting.get() || selfMuted.get() || deaf.get()) return 0f
            // Discord: pre-gate mic energy (real pickup). Relayed path: post-gate energy, unchanged.
            val rms = if (discordCapture) pickupRms.get() else captureRms.get()
            return (rms / 2500.0).coerceIn(0.0, 1.0).toFloat()
        }
    val lastRemoteSender: Long? get() = lastSender.get().takeUnless { it == Long.MIN_VALUE }

    /**
     * Remote senders whose audio we are actually playing right now (decoded packet with energy).
     * Empties the same 20 ms tick silence / PLC / local mute stops heard audio — no linger.
     */
    fun audibleSenderIds(): Set<Long> = if (deaf.get()) emptySet() else audibleSenders.get()

    /**
     * True while we are transmitting unmuted speech energy, for [sendVoiceActivity].
     * Always false during [isMicTestActive] so mic testing never broadcasts speaking state to the lobby.
     */
    fun capturingSpeech(): Boolean {
        if (micTest.get()) return false
        if (!transmitting.get() || selfMuted.get() || deaf.get()) return false
        // Post-suppressor energy. Discord's automatic VAD default is −60 dBFS; the relayed path
        // keeps the historical 120 RMS gate so speaking reports do not move.
        return captureRms.get() > speechThreshold
    }

    /** True when capture hardware should run (either live room transmission or local mic test). */
    fun shouldCaptureAudio(): Boolean = isTransmitting() || micTest.get()

    fun isSelfDeaf(): Boolean = deaf.get()

    fun resetReceiveStats() {
        receivedFrames.set(false)
        lastRms.set(0.0)
    }

    fun setNoiseSuppression(on: Boolean) {
        noise.setEnabled(on)
        if (!on) noise.reset()
    }

    fun isNoiseSuppressionEnabled(): Boolean = noise.isEnabled()

    fun setPreferredBitrate(bitrateBps: Int) {
        preferredBitrate = bitrateBps.coerceIn(MIN_VOICE_BITRATE, MAX_VOICE_BITRATE)
        applyEncoderPreferences()
    }

    fun getPreferredBitrate(): Int = preferredBitrate

    fun setPreferredStereo(stereo: Boolean) {
        preferredStereo = stereo
        applyEncoderPreferences()
    }

    fun isPreferredStereo(): Boolean = preferredStereo

    /**
     * Applies the lobby bitrate immediately. Stereo only changes the speaker layout, so the
     * encoder is never rebuilt mid-call. The Syncplay relay stays inside its existing cap.
     */
    private fun applyEncoderPreferences() {
        val seat = connectedSeat
        if (seat == null) {
            if (standaloneLoopback.get()) {
                outputChannels = if (preferredStereo) DISCORD_STEREO_CHANNELS else DISCORD_CHANNELS
                codec?.setBitrate(preferredBitrate)
                loopbackCodec?.setBitrate(preferredBitrate)
            }
            return
        }
        val current = codec ?: return
        val bitrate = opusBitrate(seat, preferredBitrate)
        outputChannels = opusChannels(seat, preferredStereo, bitrate)
        current.setBitrate(bitrate)
        loopbackCodec?.setBitrate(bitrate)
    }

    /** Feed measured receiver packet-loss percentage (`0..100`) to the Opus encoder. */
    fun reportPacketLoss(lossPercent: Int) {
        codec?.updatePacketLoss(lossPercent)
    }

    /**
     * Start a standalone local loopback session (no network transport) for the settings Mic Test
     * when the user is not currently connected to a voice room.
     */
    fun startStandaloneMicTest(): Boolean {
        disconnect()
        discordCapture = true
        noise.setHardGate(false)
        speechThreshold = DISCORD_VAD_RMS
        outputChannels = if (preferredStereo) DISCORD_STEREO_CHANNELS else DISCORD_CHANNELS
        val opus = OpusCodec(preferredBitrate, fec = true, dtx = false, DISCORD_CLOCK, OPUS_CHANNELS)
        codec = opus
        loopbackCodec = OpusCodec(preferredBitrate, fec = true, dtx = false, DISCORD_CLOCK, OPUS_CHANNELS)
        clearLoopback()
        loopbackLimiter.reset()
        preOpus.clear()
        noise.reset()
        standaloneLoopback.set(true)
        micTest.set(true)
        return true
    }

    /**
     * Enable or disable local Mic Test loopback on an active session.
     * While enabled, [offerCapturePcm] runs the full send chain (input gain → noise suppression →
     * Opus encode → Opus decode → limiter → local playback) and suppresses all network sends.
     */
    fun setMicTest(active: Boolean) {
        val was = micTest.getAndSet(active)
        if (active && !was) {
            val opus = codec ?: OpusCodec(preferredBitrate, fec = true, dtx = false, DISCORD_CLOCK, OPUS_CHANNELS).also {
                codec = it
                outputChannels = if (preferredStereo) DISCORD_STEREO_CHANNELS else DISCORD_CHANNELS
            }
            loopbackCodec = OpusCodec(opus.baseBitrate, fec = true, dtx = false, opus.sampleRate, opus.channels)
            clearLoopback()
            loopbackLimiter.reset()
            loopbackRms.set(0.0)
            preOpus.clear()
            noise.flushPending()
            noise.setHardGate(false)
        } else if (!active && was) {
            loopbackRms.set(0.0)
            clearLoopback()
            preOpus.clear()
            noise.flushPending()
            noise.setHardGate(!discordCapture)
            if (standaloneLoopback.get()) {
                disconnect()
            }
        }
    }

    suspend fun connect(seat: VoiceMediaParams): Boolean {
        disconnect()
        receivedFrames.set(false)
        sentFramesCount.set(0)
        loopbackDecodedCount.set(0)
        lastRms.set(0.0)
        jitter.clear()
        peerDecoders.clear()
        limiter.reset()
        loopbackLimiter.reset()
        preOpus.clear()
        noise.reset()
        val token = Yv1Packet.parseTokenHex(seat.token) ?: return false
        val key = Yv1Packet.decodeKeyBase64(seat.key) ?: return false
        val discord = seat.isDiscordLobby
        discordCapture = discord
        noise.setHardGate(!discord)
        speechThreshold = if (discord) DISCORD_VAD_RMS else LEGACY_SPEECH_RMS
        val bitrate = opusBitrate(seat, preferredBitrate)
        val clock = opusClock(seat)
        outputChannels = opusChannels(seat, preferredStereo, bitrate)
        clearLoopback()
        // DTX stays off. Silence gating on the relayed path is the noise suppressor; Discord
        // capture sends continuous 20 ms frames so the far end is not asked to conceal holes.
        // One Opus channel: the microphone is mono, so a stereo stream would only spend half the
        // bitrate on an identical copy.
        val opus = OpusCodec(bitrate, fec = seat.fec, dtx = false, clock, OPUS_CHANNELS)
        codec = opus
        connectedSeat = seat
        loopbackCodec = OpusCodec(bitrate, fec = seat.fec, dtx = false, clock, OPUS_CHANNELS)
        inbound = boundedInbound()
        val frames = inbound
        val onAudio: (Long, ByteArray, Int, Int) -> Unit =
            { sender, frame, sequence, _ -> frames.trySend(Triple(sender, sequence, frame)) }

        // Preferred (server 2.1.0+): yv1 on the Syncplay connection (mux pipe from SyncplayClient).
        val muxPipe = seat.syncplayMux
        if (muxPipe != null) {
            val mux = Yv1MuxTransport(muxPipe, token, key, scope, onAudio)
            if (mux.start()) {
                muxTransport = mux
                decodeJob = scope.launch { ingestLoop(frames) }
                playbackJob = startTimerPlayout()
                return true
            }
            mux.close()
            if (seat.syncplayMediaOnly) {
                println("VoiceMediaSession Syncplay mux failed (no legacy fallback)")
                codec = null
                frames.close()
                return false
            }
            println("VoiceMediaSession Syncplay mux failed; trying legacy paths")
        }

        // Fallback: dedicated `/yarmiplay/voice` WebSocket on the Syncplay port (server 2.0 browsers / older clients).
        if (seat.syncplayPort > 0) {
            val ws = Yv1WsTransport(
                host = seat.host,
                syncplayPort = seat.syncplayPort,
                secure = seat.secure,
                wsPath = seat.wsPath,
                tokenHex = seat.token,
                token = token,
                key = key,
                scope = scope,
                onAudio = onAudio,
                onClosed = { onWsDropped() },
            )
            if (ws.start()) {
                wsTransport = ws
                wsLive.set(true)
                decodeJob = scope.launch { ingestLoop(frames) }
                playbackJob = startTimerPlayout()
                // A socket that died while start() returned still reports here, once the session is live.
                ws.armClosedCallback()
                return true
            }
            ws.close()
            if (seat.syncplayMediaOnly) {
                println(
                    "VoiceMediaSession Syncplay-port media failed host=${seat.host} " +
                        "port=${seat.syncplayPort} secure=${seat.secure} (no legacy 9000 fallback)",
                )
                codec = null
                frames.close()
                return false
            }
            println(
                "VoiceMediaSession Syncplay-port media failed; falling back to legacy UDP/TCP " +
                    "${seat.udpPort}/${seat.tcpPort}",
            )
        }

        val t = Yv1Transport(
            host = seat.host,
            udpPort = seat.udpPort,
            tcpPort = seat.tcpPort,
            token = token,
            key = key,
            fingerprintHex = seat.fingerprint,
            scope = scope,
            forceTcp = seat.forceTcp,
            onAudio = onAudio,
        )
        if (!t.start()) {
            t.close()
            codec = null
            frames.close()
            println(
                "VoiceMediaSession legacy media open failed host=${seat.host} " +
                    "udp=${seat.udpPort} tcp=${seat.tcpPort}",
            )
            return false
        }
        transport = t
        decodeJob = scope.launch { ingestLoop(frames) }
        playbackJob = startTimerPlayout()
        return true
    }

    private fun onWsDropped() {
        if (!wsLive.compareAndSet(true, false)) return
        onTransportLost?.invoke()
    }

    fun disconnect() {
        decodeJob?.cancel()
        decodeJob = null
        playbackJob?.cancel()
        playbackJob = null
        inbound.close()
        transport?.close()
        transport = null
        wsLive.set(false)
        wsTransport?.close()
        wsTransport = null
        muxTransport?.close()
        muxTransport = null
        codec = null
        loopbackCodec = null
        connectedSeat = null
        transmitting.set(false)
        wantTransmit.set(false)
        deaf.set(false)
        micTest.set(false)
        standaloneLoopback.set(false)
        dropTail.set(false)
        discordCapture = false
        agcStageActive = false
        noise.setHardGate(true)
        speechThreshold = LEGACY_SPEECH_RMS
        captureRms.set(0.0)
        loopbackRms.set(0.0)
        pickupRms.set(0.0)
        audibleSenders.set(emptySet())
        peerMuted.clear()
        peerVolume.clear()
        peerDecoders.clear()
        jitter.clear()
        limiter.reset()
        loopbackLimiter.reset()
        preOpus.clear()
        noise.reset()
        outputChannels = DISCORD_CHANNELS
        clearLoopback()
    }

    fun setTransmitting(on: Boolean) {
        // A transmit request made while muted does not stick; unmute waits for another request.
        wantTransmit.set(on && !selfMuted.get())
        applyTransmit()
        if (!transmitting.get() && !micTest.get()) requestCaptureFlush()
    }

    fun isTransmitting(): Boolean = transmitting.get()

    fun setSelfMuted(muted: Boolean) {
        selfMuted.set(muted)
        if (muted) {
            wantTransmit.set(false)
            applyTransmit()
            if (!micTest.get()) requestCaptureFlush()
        }
    }

    /**
     * Discord deafen. Stops playout and blocks transmit without clearing the transmit request,
     * so undeafen resumes an open mic. An explicit mute still stays muted.
     */
    fun setSelfDeaf(deafened: Boolean) {
        deaf.set(deafened)
        applyTransmit()
        if (deafened) {
            audibleSenders.set(emptySet())
            lastRms.set(0.0)
        }
        if (!transmitting.get() && !micTest.get()) requestCaptureFlush()
    }

    private fun applyTransmit() {
        val on = wantTransmit.get() && !selfMuted.get() && !deaf.get()
        transmitting.set(on)
        if (!on) {
            captureRms.set(0.0)
            pickupRms.set(0.0)
        }
    }

    private fun requestCaptureFlush() {
        dropTail.set(true)
        captureRms.set(0.0)
        pickupRms.set(0.0)
    }

    /** Runs on the capture thread so it does not race the accumulator. */
    private fun consumeCaptureFlush() {
        if (!dropTail.getAndSet(false)) return
        preOpus.clear()
        noise.flushPending()
        captureRms.set(0.0)
        pickupRms.set(0.0)
    }

    fun isSelfMuted(): Boolean = selfMuted.get()

    fun setInputGain(gain: Float) {
        inputGain = gain.coerceIn(0f, 2f)
    }

    /**
     * True when an AGC stage is already running on this capture path
     * (Android `AutomaticGainControl`, or desktop WebRTC AGC once that chain is on).
     *
     * Discord lobby capture then skips [VoicePcm.FIXED_CAPTURE_MAKEUP]. The makeup is a
     * fixed scale, not a second AGC. Leave this false only when no AGC stage exists.
     */
    fun setAgcStageActive(active: Boolean) {
        agcStageActive = active
    }

    fun isAgcStageActive(): Boolean = agcStageActive

    fun setOutputGain(gain: Float) {
        outputGain = gain.coerceIn(0f, 2f)
    }

    fun setPeerMuted(senderId: Long, muted: Boolean) {
        peerMuted[senderId] = muted
    }

    fun setPeerVolume(senderId: Long, volume: Float) {
        peerVolume[senderId] = volume.coerceIn(0f, 2f)
    }

    fun peerGainFor(senderId: Long): Float =
        peerVolume.getOrDefault(senderId, 1f) * outputGain

    /**
     * Sum multiple participant PCM frames in float (no 1/N division) and pass through the
     * single final look-ahead soft limiter (~-1 dBFS ceiling).
     */
    fun mixParticipantsAndLimit(tracks: List<Pair<ShortArray, Float>>): ShortArray =
        limiter.mixAndLimit(tracks, frameSamples)

    /**
     * Feed capture PCM (any length, ideally already 48 kHz mono). Applies noise suppression / VAD,
     * accumulates exact 20 ms Opus frames, encodes and either sends (when transmitting) or
     * loops back locally (when [isMicTestActive] is true, never sending to the lobby).
     */
    suspend fun offerCapturePcm(pcmIn: ShortArray, pcmChannels: Int = 1): Boolean {
        val pcm = if (pcmChannels >= 2) VoicePcm.stereoToMono(pcmIn) else pcmIn
        val opus = codec ?: return false
        val testing = micTest.get()
        if (!testing && transport == null && wsTransport == null && muxTransport == null) return false
        if (pcm.isEmpty()) return true
        consumeCaptureFlush()
        if (!testing && (!transmitting.get() || selfMuted.get() || deaf.get())) {
            captureRms.set(0.0)
            pickupRms.set(0.0)
            return true
        }
        val useDiscordChain = discordCapture || testing
        // Discord applies the SDK input volume before the single noise stage, and never above
        // unity (the platform passes the capped amplitude). The relayed path still gains after NS.
        val source = if (useDiscordChain) applyInputGain(pcm) else pcm
        if (useDiscordChain) {
            val pre = VoicePcm.rms(source)
            pickupRms.set(pickupRms.get() * 0.55 + pre * 0.45)
        }
        val cleaned = noise.process(source)
        val rms = VoicePcm.rms(cleaned)
        val prev = captureRms.get()
        captureRms.set(prev * 0.55 + rms * 0.45)
        if (!useDiscordChain) pickupRms.set(captureRms.get())
        if (testing) {
            val meterRms = maxOf(pickupRms.get(), captureRms.get())
            loopbackRms.set(loopbackRms.get() * 0.5 + meterRms * 0.5)
        }
        for (frame in preOpus.push(cleaned)) {
            if (!micTest.get() && (!transmitting.get() || selfMuted.get() || deaf.get() || dropTail.get())) {
                consumeCaptureFlush()
                return true
            }
            val nowTesting = micTest.get()
            // Relayed path drops gated silence. Discord capture and mic test never drop frames.
            if (shouldDropGatedSilence(useDiscordChain, noise.isEnabled(), noise.lastSpeech, frame)) continue
            // Discord already applied the mic slider before NS. Makeup is the one extra
            // scale, and only when no AGC stage is on. The relayed path gains here instead.
            val gained = when {
                discordCapture && !agcStageActive ->
                    VoicePcm.scale(frame, VoicePcm.discordMakeupGain(agcStageActive = false))
                useDiscordChain || inputGain == 1f -> frame.copyOf()
                else -> applyInputGain(frame)
            }
            val encoded = opus.encode(gained) ?: continue
            if (nowTesting) {
                // Mic test isolation: decode locally through the receive limiter; NEVER send to lobby.
                val dec = (loopbackCodec ?: opus).decode(encoded) ?: continue
                val floatMix = FloatArray(dec.size)
                loopbackLimiter.accumulateFloat(floatMix, dec, outputGain)
                val limited = loopbackLimiter.limitToPcm16(floatMix, dec.size)
                val outRms = VoicePcm.rms(limited)
                loopbackRms.set(loopbackRms.get() * 0.45 + outRms * 0.55)
                loopbackDecodedCount.incrementAndGet()
                val callback = onRemotePcm
                if (callback != null) {
                    callback(0L, upmix(limited, outputChannels))
                } else {
                    synchronized(loopbackQueue) {
                        loopbackQueue.addLast(limited)
                        // Capture and speaker clocks differ: keep at most ~80 ms queued.
                        while (loopbackQueue.size > LOOPBACK_MAX_FRAMES) loopbackQueue.removeFirst()
                    }
                }
                continue
            }
            muxTransport?.sendAudio(encoded, opus.frameSamples)
                ?: wsTransport?.sendAudio(encoded, opus.frameSamples)
                ?: transport?.sendAudio(encoded, opus.frameSamples)
            sentFramesCount.incrementAndGet()
        }
        return true
    }

    /**
     * Device-clocked playout: fill [out] with the next 20 ms the speaker should play and return
     * true when it holds remote (or mic-test) audio. Always fills [out] — silence when nobody is
     * talking — so the caller can keep the output device streaming at its own pace and simply
     * block on the device write. [out] is either `frameSamples` (mono) or `frameSamples * 2`
     * (interleaved stereo, the mono mix duplicated).
     *
     * Call from exactly one audio thread.
     */
    fun renderPlayback(out: ShortArray): Boolean {
        val channels = if (out.size >= frameSamples * 2) 2 else 1
        if (micTest.get()) {
            val frame = pollLoopback()
            // Keep remote jitter buffers moving so ending the test does not play a backlog.
            if (connectedSeat != null) mixTick()
            if (frame == null) {
                out.fill(0)
                return false
            }
            writeLayout(frame, out, channels)
            return true
        }
        val mono = mixTick()
        if (mono == null || deaf.get()) {
            out.fill(0)
            return false
        }
        writeLayout(mono, out, channels)
        return true
    }

    /**
     * Mic-test loopback only (tests / headless callers): copies the next queued loopback frame
     * into [out] and returns its length, or 0 when nothing is queued. Remote voice is played
     * with [renderPlayback].
     */
    fun pollMixedPcm(out: ShortArray): Int {
        if (!micTest.get()) return 0
        val frame = pollLoopback(prebuffer = false) ?: return 0
        val channels = if (out.size >= frameSamples * 2) 2 else 1
        writeLayout(frame, out, channels)
        return minOf(out.size, frame.size * channels)
    }

    private fun pollLoopback(prebuffer: Boolean = true): ShortArray? = synchronized(loopbackQueue) {
        if (prebuffer && !loopbackPrimed) {
            // Start a little behind the capture clock so its jitter does not starve the speaker.
            if (loopbackQueue.size < LOOPBACK_PREBUFFER_FRAMES) return null
            loopbackPrimed = true
        }
        val frame = loopbackQueue.removeFirstOrNull()
        if (frame == null) loopbackPrimed = false
        frame
    }

    private fun clearLoopback() {
        synchronized(loopbackQueue) {
            loopbackQueue.clear()
            loopbackPrimed = false
        }
    }

    private fun writeLayout(mono: ShortArray, out: ShortArray, channels: Int) {
        if (channels == 2) {
            val n = minOf(mono.size, out.size / 2)
            for (i in 0 until n) {
                val s = mono[i]
                out[i * 2] = s
                out[i * 2 + 1] = s
            }
            if (n * 2 < out.size) out.fill(0, n * 2, out.size)
        } else {
            val n = minOf(mono.size, out.size)
            System.arraycopy(mono, 0, out, 0, n)
            if (n < out.size) out.fill(0, n, out.size)
        }
    }

    private fun upmix(mono: ShortArray, channels: Int): ShortArray {
        if (channels < 2) return mono
        val out = ShortArray(mono.size * 2)
        writeLayout(mono, out, 2)
        return out
    }

    private fun applyInputGain(pcm: ShortArray): ShortArray {
        if (inputGain == 1f) return pcm
        return ShortArray(pcm.size) { i ->
            (pcm[i] * inputGain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private suspend fun ingestLoop(frames: Channel<Triple<Long, Int, ByteArray>>) {
        while (scope.isActive) {
            val (sender, sequence, frame) = frames.receiveCatching().getOrNull() ?: break
            jitter.push(sender, sequence, frame)
        }
    }

    private fun decoderFor(sender: Long, template: OpusCodec): OpusCodec =
        peerDecoders.getOrPut(sender) {
            OpusCodec(
                bitrate = template.baseBitrate,
                fec = true,
                dtx = false,
                sampleRate = template.sampleRate,
                channels = template.channels,
            )
        }

    /**
     * Headless / test playout: a 20 ms monotonic timer drives [mixTick] and hands each frame to
     * [onRemotePcm]. Real devices use [renderPlayback] from their audio thread instead.
     */
    private fun startTimerPlayout(): Job? {
        val callback = onRemotePcm ?: return null
        return scope.launch {
            var nextDeadlineNs = System.nanoTime()
            while (isActive) {
                val now = System.nanoTime()
                if (now > nextDeadlineNs + 40_000_000L) nextDeadlineNs = now
                nextDeadlineNs += 20_000_000L
                if (!micTest.get()) {
                    val mono = mixTick()
                    if (mono != null && !deaf.get()) {
                        callback(lastSender.get().takeUnless { it == Long.MIN_VALUE } ?: 0L, upmix(mono, outputChannels))
                    }
                }
                val sleepMs = ((nextDeadlineNs - System.nanoTime()) / 1_000_000L).coerceIn(1L, 20L)
                delay(sleepMs)
            }
        }
    }

    /**
     * One 20 ms playout tick: advance every primed sender's jitter buffer, decode, sum in float
     * and limit. Returns the mono mix, or null when nobody is primed (or while deafened, when the
     * buffers still advance so undeafen does not replay a backlog).
     */
    private fun mixTick(): ShortArray? = synchronized(renderLock) {
        val senders = jitter.primedSenders()
        if (senders.isEmpty()) {
            audibleSenders.set(emptySet())
            return null
        }
        val opus = codec ?: return null
        val mixSamples = opus.frameSamples
        if (renderMix.size != mixSamples) renderMix = FloatArray(mixSamples)
        val floatMix = renderMix

        if (++lossFeedbackTick >= 10) {
            lossFeedbackTick = 0
            opus.updatePacketLoss(jitter.lossPercent())
        }

        if (deaf.get()) {
            audibleSenders.set(emptySet())
            lastRms.set(0.0)
            for (sender in senders) {
                val frame = jitter.poll(sender, decode = { null }, plc = { null }, fec = { null })
                if (frame == null) forgetPeer(sender)
            }
            return null
        }

        val heard = LinkedHashSet<Long>()
        floatMix.fill(0f)
        var activeContributors = 0

        for (sender in senders) {
            val peerCodec = decoderFor(sender, opus)
            // A locally muted peer is still decoded (and discarded) so its decoder state stays
            // continuous: unmuting mid-sentence must not start from a stale Opus state.
            val frame = jitter.poll(
                sender,
                decode = { peerCodec.decode(it) },
                plc = { peerCodec.decodePlc() },
                fec = { peerCodec.decodeFec(it) },
            )
            if (frame == null) {
                forgetPeer(sender)
                continue
            }
            if (peerMuted[sender] == true) continue
            val pcm = frame.pcm
            lastSender.set(sender)
            val vol = peerVolume.getOrDefault(sender, 1f) * outputGain
            var sumSq = 0.0
            if (vol > 0f) {
                for (s in pcm) {
                    val v = s.toDouble() * vol
                    sumSq += v * v
                }
            }
            val senderRms = sqrt(sumSq / pcm.size.coerceAtLeast(1))
            // Speaking UI: only real packets with energy count — PLC/silence drops the name this tick.
            if (!frame.concealed && senderRms >= AUDIBLE_RMS) heard += sender
            // Sum participant in float without dividing by participant count.
            limiter.accumulateFloat(floatMix, pcm, vol)
            activeContributors++
        }

        audibleSenders.set(heard)
        if (activeContributors == 0) return null
        // Single final look-ahead soft limiter (~-1 dBFS ceiling) on the summed float mix.
        val mixed = limiter.limitToPcm16(floatMix, mixSamples)
        lastRms.set(VoicePcm.rms(mixed))
        receivedFrames.set(true)
        return mixed
    }

    private var lossFeedbackTick = 0

    private fun forgetPeer(sender: Long) {
        peerMuted.remove(sender)
        peerVolume.remove(sender)
        peerDecoders.remove(sender)
    }

    companion object {
        /** Decoded PCM below this is treated as silence for the speaking-name overlay. */
        private const val AUDIBLE_RMS = 80.0

        /** Relayed-path speaking threshold (historical). Not used for Discord lobby capture. */
        const val LEGACY_SPEECH_RMS = 120.0

        /** Discord [Call::SetVADThreshold] automatic default, −60 dBFS on PCM16. */
        val DISCORD_VAD_RMS: Double = 32768.0 * Math.pow(10.0, -60.0 / 20.0)

        const val DISCORD_BITRATE = 64_000
        const val DISCORD_CLOCK = 48_000
        const val DISCORD_CHANNELS = 1
        const val DISCORD_STEREO_CHANNELS = 2
        /** Opus is always mono: microphones are mono, the speaker layout is chosen at playout. */
        const val OPUS_CHANNELS = 1
        /** Mic-test loopback: start after 40 ms queued, never hold more than 80 ms. */
        private const val LOOPBACK_PREBUFFER_FRAMES = 2
        private const val LOOPBACK_MAX_FRAMES = 4
        const val MIN_VOICE_BITRATE = 24_000
        const val MAX_VOICE_BITRATE = 128_000
        const val LEGACY_MAX_BITRATE = 64_000
        const val SERVER_DEFAULT_MAX_BITRATE = 32_000
        const val STEREO_MIN_BITRATE = 32_000

        /** Bitrate the encoder will use. Discord lobby voice defaults to the maximum supported (128 kbps); the relay keeps the seat cap. */
        fun opusBitrate(seat: VoiceMediaParams): Int =
            opusBitrate(seat, MAX_VOICE_BITRATE)

        /**
         * Negotiate encoder bitrate against the server/relay seat parameters:
         * - On the legacy Syncplay relay, cap to `minOf(preferredBitrate, seat.maxBitrate)`
         *   clamped to 24–64 kbps so older relays are never exceeded.
         * - On the Discord lobby path, allow 24–128 kbps. A server cap other than the
         *   unconfigured 32 kbps default is honored.
         */
        fun opusBitrate(seat: VoiceMediaParams, preferredBitrate: Int): Int {
            val requested = preferredBitrate.coerceIn(MIN_VOICE_BITRATE, MAX_VOICE_BITRATE)
            return if (seat.isDiscordLobby) {
                val serverCap = if (seat.maxBitrate > 0 && seat.maxBitrate != SERVER_DEFAULT_MAX_BITRATE) {
                    seat.maxBitrate.coerceIn(MIN_VOICE_BITRATE, MAX_VOICE_BITRATE)
                } else {
                    MAX_VOICE_BITRATE
                }
                minOf(requested, serverCap).coerceIn(MIN_VOICE_BITRATE, MAX_VOICE_BITRATE)
            } else {
                val cap = if (seat.maxBitrate > 0) seat.maxBitrate else LEGACY_MAX_BITRATE
                minOf(requested, cap).coerceIn(MIN_VOICE_BITRATE, LEGACY_MAX_BITRATE)
            }
        }

        fun opusClock(seat: VoiceMediaParams): Int =
            if (seat.isDiscordLobby) DISCORD_CLOCK else seat.clockRate

        fun opusChannels(seat: VoiceMediaParams): Int =
            opusChannels(seat, preferredStereo = true)

        /**
         * Discord lobby uses stereo when requested and the negotiated bitrate is at least 32 kbps.
         * The Syncplay relay keeps the seat channel count.
         */
        fun opusChannels(
            seat: VoiceMediaParams,
            preferredStereo: Boolean,
            negotiatedBitrate: Int = opusBitrate(seat, MAX_VOICE_BITRATE),
        ): Int {
            if (!seat.isDiscordLobby) return seat.channels.coerceAtLeast(1)
            return if (preferredStereo && negotiatedBitrate >= STEREO_MIN_BITRATE) {
                DISCORD_STEREO_CHANNELS
            } else {
                DISCORD_CHANNELS
            }
        }

        /** Cap inbound Opus frames (~1.28 s at 20 ms) — drop oldest if ingest stalls. */
        private const val INBOUND_CAP = 64

        private fun boundedInbound() =
            Channel<Triple<Long, Int, ByteArray>>(INBOUND_CAP, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    }
}

/** Relayed path only: drop a noise-gated near-silent Opus frame. Discord capture never drops. */
internal fun shouldDropGatedSilence(
    discordCapture: Boolean,
    noiseSuppressionEnabled: Boolean,
    speech: Boolean,
    frame: ShortArray,
): Boolean {
    if (discordCapture || !noiseSuppressionEnabled || speech) return false
    return frameIsNearSilence(frame)
}

internal fun frameIsNearSilence(frame: ShortArray): Boolean {
    if (frame.isEmpty()) return true
    var sum = 0.0
    for (s in frame) sum += s.toDouble() * s.toDouble()
    return sqrt(sum / frame.size) < 80.0
}

/** Map Syncplay `c17` participant id → numeric sender (connection id) when possible. */
fun participantSenderId(participantId: String): Long? {
    if (!participantId.startsWith('c')) return null
    return participantId.drop(1).toLongOrNull()
}

/** Map numeric yv1 sender id → Syncplay participant id (`c17`). */
fun senderParticipantId(senderId: Long): String = "c$senderId"
