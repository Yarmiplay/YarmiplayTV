import { listInputDevices, listOutputDevices } from "./devices";
import workletUrl from "./voice-worklet.ts?worker&url";
import { decodeKeyBase64, open, parseTokenHex, seal, YV1 } from "./yv1";

/**
 * Opus bitrate for this seat. A Discord-lobby seat at the server's unconfigured 32 kbps default
 * gets Discord's own 64 kbps voice default; an explicit server cap is honoured.
 */
export function webVoiceBitrate(seat: Pick<VoiceJoinedSeat, "provider" | "maxBitrate">): number {
  const cap = seat.maxBitrate ?? 32_000;
  const lobby = (seat.provider ?? "discord-lobby").toLowerCase() === "discord-lobby";
  const wanted = lobby && cap === 32_000 ? 64_000 : cap;
  return Math.min(128_000, Math.max(6_000, wanted));
}

export type VoiceJoinedSeat = {
  host: string;
  port: number;
  provider?: string;
  appId?: string;
  lobbyId?: string;
  lobbySecret?: string;
  /** Use wss when the Syncplay session is already on TLS. */
  secure: boolean;
  token: string;
  key: string;
  wsPath: string;
  maxBitrate?: number;
  /**
   * When set, media rides the Syncplay `/yarmiplay/ws` socket (binary yv1) instead of
   * opening `/yarmiplay/voice` (VOICE_PROTOCOL §6.0.2).
   */
  mux?: {
    send: (packet: Uint8Array) => void;
    setOnPacket: (handler: ((packet: ArrayBuffer) => void) | null) => void;
  } | null;
};

export type VoiceAudioDevice = {
  id: string;
  label: string;
  isDefault?: boolean;
};

/**
 * Browser voice media: preferred Syncplay-mux binary frames on `/yarmiplay/ws`, with
 * legacy fallback to `/yarmiplay/voice?t=<token>`. AES-GCM `yv1` + Opus via WebCodecs.
 * Mic list via `enumerateDevices`; speaker via `setSinkId` where the browser supports it.
 *
 * Capture and playout run in AudioWorklets (`voice-worklet.ts`): the mic is cut into exact 20 ms
 * frames, and decoded talkers are queued per sender and pulled out by the sound card's clock,
 * so bursty arrivals play back evenly instead of each packet starting "now".
 */
export class WebVoiceEngine {
  private ws: WebSocket | null = null;
  private mux: VoiceJoinedSeat["mux"] = null;
  private key: Uint8Array | null = null;
  private token: bigint | null = null;
  private seq = (Math.random() * 0xffffffff) >>> 0;
  private timestamp = 0;
  private keepaliveTimer: ReturnType<typeof setInterval> | null = null;
  private transmitting = false;
  private selfMuted = false;
  private closed = true;
  private captureCtx: AudioContext | null = null;
  private captureNode: AudioWorkletNode | ScriptProcessorNode | null = null;
  private captureStream: MediaStream | null = null;
  private captureGeneration = 0;
  private encoder: AudioEncoder | null = null;
  private readonly decoders = new Map<string, AudioDecoder>();
  private playCtx: AudioContext | null = null;
  private playNode: AudioWorkletNode | null = null;
  private playReady: Promise<AudioWorkletNode | null> | null = null;
  /** Packets are decrypted asynchronously; this chain keeps them in arrival order. */
  private rx: Promise<void> = Promise.resolve();
  private readonly decodeTs = new Map<string, number>();
  private captureFrames = 0;
  private peerGain = new Map<string, { muted: boolean; volume: number }>();
  private outputGain = 1;
  private inputGain = 1;
  private inputDeviceId: string | null = null;
  private outputDeviceId: string | null = null;
  private noiseSuppression = true;
  private maxBitrate = 32_000;
  private deviceChangeHandler: (() => void) | null = null;
  onDeviceLost: ((input: boolean) => void) | null = null;
  private onSpeaking: ((speaking: boolean) => void) | null = null;
  /** Last capture RMS (0…1-ish); used for speech activity, not mic-open. */
  private captureRms = 0;
  private lastSpoke = false;
  /** Participant ids with real decoded energy this moment — no linger. */
  private audible = new Set<string>();
  private audibleExpiry = new Map<string, number>();

  async connect(seat: VoiceJoinedSeat, onSpeaking?: (speaking: boolean) => void): Promise<boolean> {
    this.disconnect();
    this.onSpeaking = onSpeaking ?? null;
    const token = parseTokenHex(seat.token);
    const key = decodeKeyBase64(seat.key);
    if (token === null || !key) return false;
    this.token = token;
    this.key = key;
    this.closed = false;
    this.maxBitrate = webVoiceBitrate(seat);
    try {
      if (seat.mux) {
        this.mux = seat.mux;
        this.mux.setOnPacket((packet) => this.onPacket(new Uint8Array(packet)));
        // Keepalives optional on mux; still useful against idle proxies.
        this.keepaliveTimer = setInterval(() => void this.sendKeepalive(), 5000);
        this.listenDeviceChanges();
        return true;
      }
      const path = seat.wsPath.startsWith("/") ? seat.wsPath : `/${seat.wsPath}`;
      const url = `${seat.secure ? "wss" : "ws"}://${seat.host}:${seat.port}${path}?t=${seat.token}`;
      await this.openSocket(url);
      await this.sendKeepalive();
      this.keepaliveTimer = setInterval(() => void this.sendKeepalive(), 5000);
      // Capture starts only while transmitting so mute releases getUserMedia.
      this.listenDeviceChanges();
      return true;
    } catch {
      this.disconnect();
      return false;
    }
  }

  disconnect() {
    this.closed = true;
    this.unlistenDeviceChanges();
    if (this.keepaliveTimer) clearInterval(this.keepaliveTimer);
    this.keepaliveTimer = null;
    const prevMux = this.mux;
    const prevWs = this.ws;
    const prevKey = this.key;
    const prevToken = this.token;
    const byeSeq = this.seq++ >>> 0;
    const byeTs = this.timestamp >>> 0;
    this.mux?.setOnPacket(null);
    this.mux = null;
    this.ws = null;
    if (prevKey && prevToken !== null && (prevMux || (prevWs && prevWs.readyState === WebSocket.OPEN))) {
      void seal(prevKey, YV1.TYPE_BYE, prevToken, 0n, byeSeq, byeTs, new Uint8Array(0))
        .then((packet) => {
          if (packet.length < YV1.MIN_PACKET || packet.length > YV1.MAX_PACKET) return;
          if (prevMux) prevMux.send(packet);
          else if (prevWs && prevWs.readyState === WebSocket.OPEN) prevWs.send(packet);
        })
        .catch(() => undefined)
        .finally(() => {
          try {
            prevWs?.close();
          } catch {
            /* ignore */
          }
        });
    } else {
      try {
        prevWs?.close();
      } catch {
        /* ignore */
      }
    }
    this.stopCapture();
    for (const d of this.decoders.values()) {
      try {
        d.close();
      } catch {
        /* ignore */
      }
    }
    this.decoders.clear();
    this.decodeTs.clear();
    this.peerGain.clear();
    this.rx = Promise.resolve();
    try {
      this.playNode?.disconnect();
    } catch {
      /* ignore */
    }
    this.playNode = null;
    this.playReady = null;
    try {
      void this.playCtx?.close();
    } catch {
      /* ignore */
    }
    this.playCtx = null;
    this.key = null;
    this.token = null;
    this.transmitting = false;
    this.captureRms = 0;
    this.lastSpoke = false;
    this.audible.clear();
    this.audibleExpiry.clear();
    this.onSpeaking?.(false);
  }

  setTransmitting(on: boolean) {
    this.transmitting = on && !this.selfMuted;
    void this.syncCapture();
    if (!this.transmitting) {
      this.captureRms = 0;
      this.reportSpeaking(false);
    }
  }

  setSelfMuted(muted: boolean) {
    this.selfMuted = muted;
    if (muted) this.transmitting = false;
    void this.syncCapture();
    if (muted || !this.transmitting) {
      this.captureRms = 0;
      this.reportSpeaking(false);
    }
  }

  /** Participant ids whose audio we are hearing right now (empty when silent). */
  audibleParticipantIds(): Set<string> {
    const now = performance.now();
    for (const [id, until] of this.audibleExpiry) {
      if (until <= now) {
        this.audible.delete(id);
        this.audibleExpiry.delete(id);
      }
    }
    return new Set(this.audible);
  }

  capturingSpeech(): boolean {
    return this.transmitting && !this.selfMuted && this.captureRms > 0.02;
  }

  /** 0…1 mic activity for the ring UI; 0 when muted / not transmitting. */
  captureLevel(): number {
    if (!this.transmitting || this.selfMuted) return 0;
    return Math.min(1, this.captureRms / 0.12);
  }

  private reportSpeaking(on: boolean) {
    if (on === this.lastSpoke) return;
    this.lastSpoke = on;
    this.onSpeaking?.(on);
  }

  private async syncCapture() {
    if (this.closed) {
      this.stopCapture();
      return;
    }
    if (this.transmitting) {
      if (!this.captureStream) {
        try {
          await this.startCapture(this.maxBitrate);
        } catch {
          /* ignore — permission / no mic */
        }
      }
    } else {
      this.stopCapture();
    }
  }

  setInputGain(gain: number) {
    this.inputGain = Math.min(2, Math.max(0, gain));
  }

  setOutputGain(gain: number) {
    this.outputGain = Math.min(2, Math.max(0, gain));
  }

  setNoiseSuppression(on: boolean) {
    if (this.noiseSuppression === on) return;
    this.noiseSuppression = on;
    // Re-open capture so getUserMedia picks up the new constraint.
    if (this.transmitting && this.captureStream) {
      this.stopCapture();
      void this.syncCapture();
    }
  }

  setPeerMuted(participantId: string, muted: boolean) {
    const cur = this.peerGain.get(participantId) ?? { muted: false, volume: 1 };
    this.peerGain.set(participantId, { ...cur, muted });
  }

  setPeerVolume(participantId: string, volume: number) {
    const cur = this.peerGain.get(participantId) ?? { muted: false, volume: 1 };
    this.peerGain.set(participantId, { ...cur, volume: Math.min(2, Math.max(0, volume)) });
  }

  listInputDevices(): Promise<VoiceAudioDevice[]> {
    return listInputDevices();
  }

  listOutputDevices(): Promise<VoiceAudioDevice[]> {
    return listOutputDevices();
  }

  setInputDeviceId(id: string | null) {
    const next = id && id.length ? id : null;
    if (this.inputDeviceId === next) return;
    this.inputDeviceId = next;
    if (!this.closed) void this.restartCapture();
  }

  setOutputDeviceId(id: string | null) {
    const next = id && id.length ? id : null;
    if (this.outputDeviceId === next) return;
    this.outputDeviceId = next;
    void this.applyOutputSink();
  }

  private listenDeviceChanges() {
    if (!navigator.mediaDevices?.addEventListener) return;
    this.unlistenDeviceChanges();
    this.deviceChangeHandler = () => void this.onDevicesChanged();
    navigator.mediaDevices.addEventListener("devicechange", this.deviceChangeHandler);
  }

  private unlistenDeviceChanges() {
    if (this.deviceChangeHandler && navigator.mediaDevices?.removeEventListener) {
      navigator.mediaDevices.removeEventListener("devicechange", this.deviceChangeHandler);
    }
    this.deviceChangeHandler = null;
  }

  private async onDevicesChanged() {
    if (this.inputDeviceId) {
      const inputs = await this.listInputDevices();
      if (!inputs.some((d) => d.id === this.inputDeviceId)) {
        this.inputDeviceId = null;
        this.onDeviceLost?.(true);
        if (!this.closed) await this.restartCapture();
      }
    }
    if (this.outputDeviceId) {
      const outputs = await this.listOutputDevices();
      if (!outputs.some((d) => d.id === this.outputDeviceId)) {
        this.outputDeviceId = null;
        this.onDeviceLost?.(false);
        await this.applyOutputSink();
      }
    }
  }

  private async restartCapture() {
    this.stopCapture();
    if (this.closed || !this.transmitting) return;
    try {
      await this.startCapture(this.maxBitrate);
    } catch {
      if (this.inputDeviceId) {
        this.inputDeviceId = null;
        this.onDeviceLost?.(true);
        try {
          await this.startCapture(this.maxBitrate);
        } catch {
          /* ignore */
        }
      }
    }
  }

  private async applyOutputSink() {
    const ctx = this.playCtx as (AudioContext & { setSinkId?: (id: string) => Promise<void> }) | null;
    if (!ctx?.setSinkId) return;
    try {
      await ctx.setSinkId(this.outputDeviceId ?? "");
    } catch {
      if (this.outputDeviceId) {
        this.outputDeviceId = null;
        this.onDeviceLost?.(false);
        try {
          await ctx.setSinkId("");
        } catch {
          /* ignore */
        }
      }
    }
  }

  private openSocket(url: string): Promise<void> {
    return new Promise((resolve, reject) => {
      const ws = new WebSocket(url);
      ws.binaryType = "arraybuffer";
      ws.onopen = () => {
        this.ws = ws;
        resolve();
      };
      ws.onerror = () => reject(new Error("voice websocket failed"));
      ws.onclose = () => {
        if (!this.closed) this.disconnect();
      };
      ws.onmessage = (ev) => {
        if (typeof ev.data === "string") return;
        this.onPacket(new Uint8Array(ev.data as ArrayBuffer));
      };
    });
  }

  private onPacket(raw: Uint8Array) {
    this.rx = this.rx.then(() => this.handlePacket(raw)).catch(() => undefined);
  }

  private async handlePacket(raw: Uint8Array) {
    if (!this.key) return;
    const opened = await open(this.key, raw);
    if (!opened || opened.type !== YV1.TYPE_AUDIO || opened.plain.length === 0) return;
    const senderKey = `c${opened.sender.toString()}`;
    const pref = this.peerGain.get(senderKey);
    if (pref?.muted) return;
    await this.playOpus(senderKey, opened.plain);
  }

  private async sendPacket(type: number, plain: Uint8Array) {
    const key = this.key;
    const token = this.token;
    if (!key || token === null) return;
    const mux = this.mux;
    const ws = this.ws;
    const canMux = !!mux;
    const canWs = !!ws && ws.readyState === WebSocket.OPEN;
    if (!canMux && !canWs) return;
    const seq = this.seq++ >>> 0;
    const packet = await seal(key, type, token, 0n, seq, this.timestamp >>> 0, plain);
    if (packet.length < YV1.MIN_PACKET || packet.length > YV1.MAX_PACKET) return;
    if (canMux) {
      if (this.mux === mux && !this.closed) mux.send(packet);
    } else if (ws && this.ws === ws && ws.readyState === WebSocket.OPEN && !this.closed) {
      ws.send(packet);
    }
  }

  private async sendKeepalive() {
    await this.sendPacket(YV1.TYPE_KEEPALIVE, new Uint8Array([0]));
  }

  private async startCapture(bitrate: number) {
    if (typeof AudioEncoder === "undefined") return;
    const gen = ++this.captureGeneration;
    const audio: MediaTrackConstraints = {
      channelCount: 1,
      sampleRate: 48000,
      echoCancellation: true,
      noiseSuppression: this.noiseSuppression,
      autoGainControl: this.noiseSuppression,
    };
    if (this.inputDeviceId) audio.deviceId = { exact: this.inputDeviceId };
    let stream: MediaStream;
    try {
      stream = await navigator.mediaDevices.getUserMedia({ audio, video: false });
    } catch (err) {
      if (this.inputDeviceId) {
        this.inputDeviceId = null;
        this.onDeviceLost?.(true);
        stream = await navigator.mediaDevices.getUserMedia({
          audio: {
            channelCount: 1,
            sampleRate: 48000,
            echoCancellation: true,
            noiseSuppression: this.noiseSuppression,
            autoGainControl: this.noiseSuppression,
          },
          video: false,
        });
      } else {
        throw err;
      }
    }
    if (gen !== this.captureGeneration || this.closed || !this.transmitting || this.selfMuted) {
      stream.getTracks().forEach((t) => t.stop());
      return;
    }
    this.captureStream = stream;
    const ctx = new AudioContext({ sampleRate: 48000, latencyHint: "interactive" });
    this.captureCtx = ctx;
    const source = ctx.createMediaStreamSource(stream);
    this.captureFrames = 0;
    const encoder = new AudioEncoder({
      output: (chunk) => {
        if (!this.transmitting || this.selfMuted) return;
        const buf = new Uint8Array(chunk.byteLength);
        chunk.copyTo(buf);
        this.timestamp = (this.timestamp + 960) >>> 0;
        void this.sendPacket(YV1.TYPE_AUDIO, buf);
      },
      error: () => {
        /* ignore encode errors */
      },
    });
    const config: AudioEncoderConfig & { opus?: Record<string, unknown>; bitrateMode?: string } = {
      codec: "opus",
      sampleRate: 48000,
      numberOfChannels: 1,
      bitrate,
      bitrateMode: "variable",
      // 20 ms packets with in-band FEC, matching the native clients.
      opus: { format: "opus", frameDuration: 20_000, complexity: 10, useinbandfec: true, usedtx: false },
    };
    encoder.configure(config as AudioEncoderConfig);
    this.encoder = encoder;

    const onFrame = (input: Float32Array) => this.encodeFrame(input);
    let node: AudioWorkletNode | ScriptProcessorNode;
    try {
      await ctx.audioWorklet.addModule(workletUrl);
      if (gen !== this.captureGeneration || this.closed || !this.transmitting || this.selfMuted) {
        this.stopCapture();
        return;
      }
      const worklet = new AudioWorkletNode(ctx, "voice-capture", {
        numberOfInputs: 1,
        numberOfOutputs: 1,
        channelCount: 1,
        channelCountMode: "explicit",
      });
      worklet.port.onmessage = (ev: MessageEvent<Float32Array>) => onFrame(ev.data);
      node = worklet;
    } catch {
      if (gen !== this.captureGeneration || this.closed || !this.transmitting || this.selfMuted) {
        this.stopCapture();
        return;
      }
      // No AudioWorklet: ScriptProcessor needs a power-of-two size, so re-cut 1024 into 960.
      const proc = ctx.createScriptProcessor(1024, 1, 1);
      let pending = new Float32Array(0);
      proc.onaudioprocess = (ev) => {
        const input = ev.inputBuffer.getChannelData(0);
        const joined = new Float32Array(pending.length + input.length);
        joined.set(pending);
        joined.set(input, pending.length);
        let off = 0;
        while (joined.length - off >= 960) {
          onFrame(joined.slice(off, off + 960));
          off += 960;
        }
        pending = joined.slice(off);
      };
      node = proc;
    }
    // Some browsers only pull a node that reaches the destination; route it through a muted gain.
    const mute = ctx.createGain();
    mute.gain.value = 0;
    source.connect(node);
    node.connect(mute);
    mute.connect(ctx.destination);
    this.captureNode = node;
  }

  private encodeFrame(input: Float32Array) {
    if (!this.encoder || this.encoder.state !== "configured") return;
    if (!this.transmitting || this.selfMuted) {
      this.captureRms = 0;
      this.reportSpeaking(false);
      return;
    }
    const frame = new Float32Array(input.length);
    let sum = 0;
    for (let i = 0; i < input.length; i++) {
      const v = Math.max(-1, Math.min(1, input[i] * this.inputGain));
      frame[i] = v;
      sum += v * v;
    }
    const rms = Math.sqrt(sum / Math.max(1, input.length));
    this.captureRms = this.captureRms * 0.55 + rms * 0.45;
    // Instant clear when this frame is near silence — no hangover for voiceActivity.
    this.reportSpeaking(rms > 0.02);
    const audioData = new AudioData({
      format: "f32",
      sampleRate: 48000,
      numberOfFrames: frame.length,
      numberOfChannels: 1,
      timestamp: this.captureFrames++ * 20_000,
      data: frame,
    });
    try {
      this.encoder.encode(audioData);
    } catch {
      /* ignore */
    } finally {
      audioData.close();
    }
  }

  private stopCapture() {
    this.captureGeneration++;
    try {
      this.encoder?.close();
    } catch {
      /* ignore */
    }
    this.encoder = null;
    try {
      this.captureNode?.disconnect();
    } catch {
      /* ignore */
    }
    this.captureNode = null;
    this.captureStream?.getTracks().forEach((t) => t.stop());
    this.captureStream = null;
    try {
      void this.captureCtx?.close();
    } catch {
      /* ignore */
    }
    this.captureCtx = null;
  }

  /** The playout worklet, created on first use. Null if the browser has no AudioWorklet. */
  private ensurePlayout(): Promise<AudioWorkletNode | null> {
    if (this.playReady) return this.playReady;
    const ctx = new AudioContext({ sampleRate: 48000, latencyHint: "interactive" });
    this.playCtx = ctx;
    void this.applyOutputSink();
    this.playReady = ctx.audioWorklet
      .addModule(workletUrl)
      .then(() => {
        if (this.playCtx !== ctx) return null;
        const node = new AudioWorkletNode(ctx, "voice-playout", { numberOfInputs: 0, outputChannelCount: [2] });
        node.connect(ctx.destination);
        this.playNode = node;
        return node;
      })
      .catch(() => null);
    return this.playReady;
  }

  private async playOpus(senderKey: string, opus: Uint8Array) {
    if (typeof AudioDecoder === "undefined") return;
    const node = await this.ensurePlayout();
    if (!node) return;
    if (this.playCtx?.state === "suspended") void this.playCtx.resume();
    let decoder = this.decoders.get(senderKey);
    if (!decoder) {
      decoder = new AudioDecoder({
        output: (audio) => {
          const frames = audio.numberOfFrames;
          const data = new Float32Array(frames);
          try {
            try {
              audio.copyTo(data, { planeIndex: 0, format: "f32-planar" });
            } catch {
              audio.copyTo(data, { planeIndex: 0 });
            }
          } finally {
            audio.close();
          }
          const g = this.currentGain(senderKey);
          let sum = 0;
          for (let i = 0; i < frames; i++) {
            data[i] *= g;
            sum += data[i] * data[i];
          }
          const rms = Math.sqrt(sum / Math.max(1, frames));
          // Mark heard only while this packet has energy; expiry ≈ one frame so silence drops instantly.
          if (rms >= 0.01 && g > 0) {
            this.audible.add(senderKey);
            this.audibleExpiry.set(senderKey, performance.now() + 25);
          } else {
            this.audible.delete(senderKey);
            this.audibleExpiry.delete(senderKey);
          }
          this.playNode?.port.postMessage({ type: "pcm", id: senderKey, data }, [data.buffer]);
        },
        error: () => {
          this.decoders.delete(senderKey);
        },
      });
      decoder.configure({ codec: "opus", sampleRate: 48000, numberOfChannels: 1 });
      this.decoders.set(senderKey, decoder);
    }
    const ts = this.decodeTs.get(senderKey) ?? 0;
    this.decodeTs.set(senderKey, ts + 20_000);
    try {
      decoder.decode(new EncodedAudioChunk({ type: "key", timestamp: ts, data: opus }));
    } catch {
      /* ignore */
    }
  }

  private currentGain(senderKey: string): number {
    const pref = this.peerGain.get(senderKey);
    if (pref?.muted) return 0;
    return (pref?.volume ?? 1) * this.outputGain;
  }
}
