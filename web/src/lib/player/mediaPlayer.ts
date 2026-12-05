import type { PlayerAdapter } from "../syncplay/models";
import { AudioOutput, openAudioDecoding, openSoftwareAudio, type AudioDecoding, type PcmChunk } from "./audio";
import { readEmbeddedTags } from "./embeddedTags";
import { isGrowing, type ByteSource } from "./bytes";
import { Demuxer, type Chapter, type StreamInfo, type TimedPacket } from "./demuxer";
import { createLibAV, type LibAV } from "./libav";
import { Renderer } from "./renderer";
import { isMotionVideo } from "./spectrum";
import { applyAssOverride, externalScript, externalSubtitlesFirst, PGS, PgsLayer, ScriptSubtitles, SubtitleLayer, TEXT_SUBTITLES } from "./subtitles";
import { currentAssOverride } from "../data/settings";
import { sidecarLanguage } from "../media/seekThumbs";
import { openSoftwareVideo, openVideoDecoding, type VideoDecoding } from "./video";

export interface Track {
  /** The stream's index in the file. */
  id: number;
  kind: "audio" | "subtitle";
  label: string;
  language: string | null;
  codec: string;
  isDefault: boolean;
  /** Whether the player can use it (PGS subtitles aren't drawn yet). */
  playable: boolean;
}

export interface PlayerState {
  loaded: boolean;
  name: string;
  duration: number;
  position: number;
  paused: boolean;
  buffering: boolean;
  ended: boolean;
  speed: number;
  volume: number;
  muted: boolean;
  error: string | null;
  video: { codec: string; decoder: "hardware" | "software"; width: number; height: number } | null;
  audioDecoder: "hardware" | "software" | null;
  audioTracks: Track[];
  subtitleTracks: Track[];
  audioTrack: number | null;
  subtitleTrack: number | null;
  chapters: Chapter[];
  /** From the file's tags, when it has them. Only set for audio with no video. */
  mediaTitle: string | null;
  mediaArtist: string | null;
  /** Object URL of embedded cover art, revoked when the file changes. */
  coverUrl: string | null;
}

export interface LoadOptions {
  /** File time to start at. */
  start?: number;
  /** Audio and subtitle languages to pick first, as Settings > Playback lists them ("jpn,ja", "eng,en"). */
  audioLanguages?: string[];
  subtitleLanguages?: string[];
}

const initialState = (): PlayerState => ({
  loaded: false,
  name: "",
  duration: 0,
  position: 0,
  paused: true,
  buffering: false,
  ended: false,
  speed: 1,
  volume: 1,
  muted: false,
  error: null,
  video: null,
  audioDecoder: null,
  audioTracks: [],
  subtitleTracks: [],
  audioTrack: null,
  subtitleTrack: null,
  chapters: [],
  mediaTitle: null,
  mediaArtist: null,
  coverUrl: null,
});

/** Video frames decoded ahead of the clock, at most. */
const MAX_FRAMES = 8;
/** Seconds of sound decoded ahead, at least and at most. */
const AUDIO_LOW = 1.0;
const AUDIO_HIGH = 3.0;
/** Packets waiting in a decoder, at most, before the demuxer stops reading. */
const MAX_QUEUED = 40;

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

const languageMatches = (language: string | null, wanted: string[]) =>
  language !== null && wanted.some((w) => w.trim().toLowerCase() === language.toLowerCase());

function trackLabel(s: StreamInfo): string {
  const parts = [s.title, s.language?.toUpperCase(), s.codec.toUpperCase()].filter(Boolean);
  return parts.join(" · ") || `Track ${s.index}`;
}

/**
 * The browser player: plays a file from a [ByteSource] onto a canvas, with its sound through the audio worklet, its
 * subtitles through libass, and the controls the sync engine needs ([PlayerAdapter]). Reads reflect commands at once,
 * even while a seek or a play is still being carried out.
 */
export class MediaPlayer implements PlayerAdapter {
  private readonly renderer: Renderer;
  private libav: LibAV | null = null;
  private demuxer: Demuxer | null = null;
  private videoStream: StreamInfo | null = null;
  private video: VideoDecoding | null = null;
  private audioStream: StreamInfo | null = null;
  private coverUrl: string | null = null;
  private audio: AudioDecoding | null = null;
  private output: AudioOutput | null = null;
  private subtitles: SubtitleLayer | PgsLayer | ScriptSubtitles | null = null;
  private readonly scripts = new Map<number, string>();
  /** External files that are ASS or SSA, so the override setting applies. SRT stays as converted. */
  private readonly assScripts = new Set<number>();
  private nextExternalId = -1;

  private readonly frames: VideoFrame[] = [];
  /** Video packets held back while the video decoder is already full, so reading can still feed the sound. */
  private heldVideo: TimedPacket[] = [];
  /** Sound was handed to the browser's decoder and it produced nothing; the software decoder takes over once. */
  private audioFedAt = 0;
  private pcmSeen = false;
  /** The browser's audio decoder produced samples and the clock moved, so it is left in place. */
  private audioHealthy = false;
  private audioFallback = false;
  private pcmToken = 0;
  /** When playback was last started, so a clock that stays at 0 can be given to the software decoder. */
  private playSince = 0;
  private videoFallback = false;
  private switchingVideo = false;
  private _source: ByteSource | null = null;
  /** Stops following a growing file's length. */
  private stopFollowing: (() => void) | null = null;
  private generation = 0;
  private eof = false;
  /** Whether the video decoder was told the file ended (once every held packet went in). */
  private videoFlushed = false;
  /** File time of the file's start; positions shown count from here (MPEG-TS files start a second or so in). */
  private origin = 0;
  /** Where a seek is going, in file time; null when none is. */
  private seekTarget: number | null = null;
  private seekPending = false;
  /** Frames and sound before this file time are dropped (the moment a seek went to). */
  private dropBefore = 0;

  // The clock when there's no sound: file time [wallBase] at performance time [wallStart].
  private wallBase = 0;
  private wallStart = performance.now();

  private state: PlayerState = initialState();
  private readonly listeners = new Set<(state: PlayerState) => void>();
  private lastEmit = 0;
  private frameRequest = 0;
  private closed = false;

  private subtitleCanvasUsed = false;
  private readonly subtitleAnchor: Comment | null;
  private readonly subtitleClass: string;
  private readonly subtitleAriaHidden: string | null;

  constructor(
    canvas: HTMLCanvasElement,
    private subtitleCanvas: HTMLCanvasElement,
    /** For PGS (picture) subtitles; the text subtitles' canvas belongs to libass's worker. */
    private readonly pictureSubtitleCanvas: HTMLCanvasElement | null = null,
  ) {
    this.subtitleClass = subtitleCanvas.className;
    this.subtitleAriaHidden = subtitleCanvas.getAttribute("aria-hidden");
    if (subtitleCanvas.parentNode) {
      this.subtitleAnchor = document.createComment("subtitle-canvas");
      subtitleCanvas.parentNode.insertBefore(this.subtitleAnchor, subtitleCanvas.nextSibling);
    } else {
      this.subtitleAnchor = null;
    }
    this.renderer = new Renderer(canvas);
    this.frameRequest = requestAnimationFrame(this.tick);
  }

  /**
   * Returns a clean `<canvas>` for JASSUB. JASSUB permanently transfers control of its canvas via
   * `transferControlToOffscreen()` and removes it from the DOM on `destroy()`, so every subsequent
   * subtitle track / external script / subtitled file needs a fresh element mounted in the same slot.
   */
  private acquireSubtitleCanvas(): HTMLCanvasElement {
    if (!this.subtitleCanvasUsed && this.subtitleCanvas.isConnected) {
      this.subtitleCanvasUsed = true;
      return this.subtitleCanvas;
    }
    const fresh = document.createElement("canvas");
    fresh.className = this.subtitleClass;
    if (this.subtitleAriaHidden !== null) fresh.setAttribute("aria-hidden", this.subtitleAriaHidden);
    const parent = this.subtitleAnchor?.parentNode ?? this.subtitleCanvas.parentNode;
    if (parent) {
      if (this.subtitleAnchor && this.subtitleAnchor.parentNode === parent) {
        parent.insertBefore(fresh, this.subtitleAnchor);
      } else {
        parent.insertBefore(fresh, this.subtitleCanvas);
      }
    }
    if (this.subtitleCanvas !== fresh) this.subtitleCanvas.remove();
    this.subtitleCanvas = fresh;
    this.subtitleCanvasUsed = true;
    return fresh;
  }

  // --- PlayerAdapter ------------------------------------------------------------

  get isFileLoaded() {
    return this.state.loaded;
  }

  get duration() {
    return this.state.duration;
  }

  get position() {
    return (this.seekTarget ?? this.clock()) - this.origin;
  }

  get isPaused() {
    return this.state.paused;
  }

  setPaused(paused: boolean) {
    if (paused === this.state.paused) return;
    this.playSince = paused ? 0 : performance.now();
    this.wallBase = this.clock();
    this.wallStart = performance.now();
    this.update({ paused, ended: paused ? this.state.ended : false });
    if (this.output) void (paused ? this.output.pause() : this.output.play());
  }

  seek(position: number) {
    if (!this.state.loaded) return;
    const shown = Math.max(0, Math.min(position, this.state.duration || position));
    this.seekTarget = this.origin + shown;
    this.seekPending = true;
    this.update({ position: shown, ended: false });
  }

  setSpeed(speed: number) {
    this.wallBase = this.clock();
    this.wallStart = performance.now();
    this.output?.setRate(speed);
    this.update({ speed });
  }

  // --- The rest of the player's controls ------------------------------------------

  subscribe(listener: (state: PlayerState) => void): () => void {
    this.listeners.add(listener);
    listener(this.state);
    return () => this.listeners.delete(listener);
  }

  get snapshot(): PlayerState {
    return this.state;
  }

  /** Where the file playing now is read from (a file on this device gets seek-bar pictures). */
  get source(): ByteSource | null {
    return this._source;
  }

  setVolume(volume: number, muted = this.state.muted) {
    this.output?.setVolume(muted ? 0 : volume);
    this.update({ volume, muted });
  }

  async load(source: ByteSource, opts: LoadOptions = {}): Promise<void> {
    const generation = ++this.generation;
    await this.teardown();
    this.state = { ...initialState(), name: source.name, volume: this.state.volume, muted: this.state.muted, speed: this.state.speed };
    this.emit();
    try {
      if (!this.libav) {
        const created = await createLibAV();
        if (this.closed) {
          created.terminate();
          return;
        }
        this.libav = created;
      }
      if (generation !== this.generation || this.closed) return;
      const libav = this.libav;
      const demuxer = await Demuxer.open(libav, source);
      if (generation !== this.generation || this.closed) return void demuxer.close();
      this.demuxer = demuxer;
      this._source = source;

      const videos = demuxer.streams.filter((s) => isMotionVideo(s.kind, s.codec));
      const audios = demuxer.streams.filter((s) => s.kind === "audio");
      const subtitles = demuxer.streams.filter((s) => s.kind === "subtitle");
      this.videoStream = videos[0] ?? null;
      this.audioStream =
        audios.find((s) => languageMatches(s.language, opts.audioLanguages ?? [])) ?? audios.find((s) => s.isDefault) ?? audios[0] ?? null;
      const textSubs = subtitles.filter((s) => this.canDraw(s));
      const subtitle =
        textSubs.find((s) => s.isForced) ??
        textSubs.find((s) => languageMatches(s.language, opts.subtitleLanguages ?? [])) ??
        textSubs.find((s) => s.isDefault) ??
        textSubs[0] ??
        null;

      this.videoFallback = false;
      this.playSince = 0;
      if (this.videoStream) {
        const video = await openVideoDecoding(libav, this.videoStream, this.onFrame, (e) => void this.videoFailed(e));
        if (generation !== this.generation || this.closed) {
          await video.close().catch(() => {});
          return;
        }
        this.video = video;
      }
      if (this.audioStream) {
        await this.openAudio(this.audioStream, generation);
        if (generation !== this.generation || this.closed) return;
      }
      if (subtitle) {
        await this.openSubtitles(subtitle, generation);
        if (generation !== this.generation || this.closed) return;
      }

      const toTrack = (s: StreamInfo, kind: Track["kind"]): Track => ({
        id: s.index,
        kind,
        label: trackLabel(s),
        language: s.language,
        codec: s.codec,
        isDefault: s.isDefault,
        playable: kind === "audio" || this.canDraw(s),
      });
      const width = this.videoStream ? await libav.AVCodecParameters_width(this.videoStream.raw.codecpar) : 0;
      const height = this.videoStream ? await libav.AVCodecParameters_height(this.videoStream.raw.codecpar) : 0;
      if (generation !== this.generation || this.closed) return;

      this.eof = false;
      this.videoFlushed = false;
      this.origin = demuxer.startTime;
      this.wallBase = this.origin;
      this.wallStart = performance.now();
      this.update({
        loaded: true,
        duration: demuxer.duration,
        position: 0,
        paused: true,
        video: this.video ? { codec: this.video.codec, decoder: this.video.kind, width, height } : null,
        audioDecoder: this.audioKind(),
        audioTracks: audios.map((s) => toTrack(s, "audio")),
        subtitleTracks: externalSubtitlesFirst(subtitles.map((s) => toTrack(s, "subtitle"))),
        audioTrack: this.audioStream?.index ?? null,
        subtitleTrack: subtitle?.index ?? null,
        chapters: demuxer.chapters.map((c) => ({ ...c, start: c.start - this.origin, end: c.end - this.origin })),
      });
      if (isGrowing(source)) {
        // Its length grows as the server writes it (or becomes known once it's done).
        this.stopFollowing = source.onChange(() => {
          if (generation !== this.generation) return;
          const duration = source.playableDuration();
          if (duration !== this.state.duration) this.update({ duration });
        });
      }
      if (opts.start && opts.start > 0) this.seek(opts.start);
      if (!this.videoStream && this.audioStream) void this.readTags(source, generation);
      void this.pump(generation);
    } catch (e) {
      if (generation === this.generation) this.fail(e as Error);
      throw e;
    }
  }

  async selectAudio(id: number | null) {
    const generation = this.generation;
    const stream = this.demuxer?.streams.find((s) => s.index === id && s.kind === "audio") ?? null;
    await this.audio?.close().catch(() => {});
    if (generation !== this.generation || this.closed) return;
    this.audio = null;
    this.output?.close();
    this.output = null;
    this.audioStream = stream;
    if (stream) {
      await this.openAudio(stream, generation);
      if (generation !== this.generation || this.closed) return;
    }
    this.update({ audioTrack: stream?.index ?? null, audioDecoder: this.audioKind() });
    this.seek(this.position);
  }

  /**
   * A subtitle file the user opened or that sat beside the video. [select] turns it on. Negative track ids are these
   * files, so they never collide with a stream inside the video.
   */
  async addExternalSubtitle(fileName: string, text: string, language: string | null, select: boolean) {
    const id = this.nextExternalId--;
    const ext = fileName.slice(fileName.lastIndexOf(".") + 1).toLowerCase();
    this.scripts.set(id, externalScript(text));
    if (ext === "ass" || ext === "ssa") this.assScripts.add(id);
    const track: Track = {
      id,
      kind: "subtitle",
      label: fileName.replace(/\.[^.]+$/, ""),
      language: language ?? sidecarLanguage(fileName),
      codec: ext,
      isDefault: false,
      playable: true,
    };
    this.update({ subtitleTracks: externalSubtitlesFirst([...this.state.subtitleTracks, track]) });
    if (select) await this.showScript(id);
  }

  async selectSubtitle(id: number | null) {
    const generation = this.generation;
    if (id !== null && this.scripts.has(id)) {
      await this.showScript(id);
      return;
    }
    await this.subtitles?.destroy();
    if (generation !== this.generation || this.closed) return;
    this.subtitles = null;
    const stream = this.demuxer?.streams.find((s) => s.index === id && s.kind === "subtitle") ?? null;
    if (stream && this.canDraw(stream)) {
      await this.openSubtitles(stream, generation);
      if (generation !== this.generation || this.closed) return;
    }
    this.update({ subtitleTrack: this.subtitles ? stream!.index : null });
    // Back a little, so a line that started before now is read again.
    if (this.subtitles) this.seek(this.position);
  }

  private async showScript(id: number) {
    const generation = this.generation;
    const script = this.scripts.get(id);
    if (!script) return;
    await this.subtitles?.destroy();
    if (generation !== this.generation || this.closed) return;
    const shown = this.assScripts.has(id) ? applyAssOverride(script, currentAssOverride()) : script;
    const sub = new ScriptSubtitles(this.acquireSubtitleCanvas(), shown);
    await sub.ready().catch(() => {});
    if (generation !== this.generation || this.closed) {
      await sub.destroy();
      return;
    }
    this.subtitles = sub;
    this.update({ subtitleTrack: id });
  }

  /** The frame on screen as a PNG; with [withSubtitles], the subtitles drawn over it. */
  async screenshot(withSubtitles: boolean): Promise<Blob | null> {
    const plain = await this.renderer.screenshot();
    if (!plain || !withSubtitles || !this.subtitles) return plain;
    const image = await createImageBitmap(plain);
    const canvas = new OffscreenCanvas(image.width, image.height);
    const ctx = canvas.getContext("2d")!;
    ctx.drawImage(image, 0, 0);
    const [x, y, w, h] = this.renderer.fit(image.width, image.height);
    const scaleX = image.width / w;
    const scaleY = image.height / h;
    const overlay = this.subtitles instanceof PgsLayer ? this.pictureSubtitleCanvas! : this.subtitleCanvas;
    ctx.drawImage(overlay, x, y, w, h, 0, 0, w * scaleX, h * scaleY);
    return canvas.convertToBlob({ type: "image/png" });
  }

  async close() {
    this.closed = true;
    this.generation++;
    cancelAnimationFrame(this.frameRequest);
    await this.teardown();
    this.libav?.terminate();
    this.libav = null;
    this.listeners.clear();
  }

  // --- Inside ---------------------------------------------------------------------

  private audioKind(): "hardware" | "software" | null {
    const audio = this.audio as AudioDecoding | null;
    return audio ? (audio.hardware ? "hardware" : "software") : null;
  }

  private async openAudio(stream: StreamInfo, generation = this.generation) {
    const libav = this.libav!;
    const sampleRate = (await libav.AVCodecParameters_sample_rate(stream.raw.codecpar)) || 48000;
    if (generation !== this.generation || this.closed) return;
    const output = await AudioOutput.create(sampleRate);
    if (generation !== this.generation || this.closed) {
      output.close();
      return;
    }
    output.setRate(this.state.speed);
    output.setVolume(this.state.muted ? 0 : this.state.volume);
    if (this.videoStream) output.disableSpectrum();
    else output.enableSpectrum();
    this.audioFedAt = 0;
    this.pcmSeen = false;
    this.audioHealthy = false;
    this.audioFallback = false;
    const audio = await openAudioDecoding(libav, stream, this.bindPcm(), (e) => void this.audioFailed(e));
    if (generation !== this.generation || this.closed) {
      output.close();
      await audio.close().catch(() => {});
      return;
    }
    this.output = output;
    this.audio = audio;
    if (!this.state.paused) await output.play();
  }

  /** Whether [stream]'s subtitles can be drawn: text ones always, pictures when there's a canvas for them. */
  private canDraw(stream: StreamInfo): boolean {
    return TEXT_SUBTITLES.has(stream.codec) || (stream.codec === PGS && this.pictureSubtitleCanvas !== null);
  }

  private async openSubtitles(stream: StreamInfo, generation = this.generation) {
    if (stream.codec === PGS) {
      this.subtitles = new PgsLayer(this.pictureSubtitleCanvas!, stream);
      return;
    }
    const demuxer = this.demuxer;
    if (!demuxer) return;
    const [header, fonts] = await Promise.all([demuxer.extradata(stream), demuxer.attachments()]);
    if (generation !== this.generation || this.closed) return;
    const sub = new SubtitleLayer(this.acquireSubtitleCanvas(), stream, header, fonts, currentAssOverride());
    await sub.ready().catch(() => {});
    if (generation !== this.generation || this.closed) {
      await sub.destroy();
      return;
    }
    this.subtitles = sub;
  }

  private async teardown() {
    this.stopFollowing?.();
    this.stopFollowing = null;
    this.frames.splice(0).forEach((f) => f.close());
    this.heldVideo = [];
    this.seekTarget = null;
    this.seekPending = false;
    const video = this.video;
    const audio = this.audio;
    const demuxer = this.demuxer;
    this.video = this.audio = null;
    this.demuxer = null;
    this.output?.close();
    this.output = null;
    this.dropCover();
    await this.subtitles?.destroy();
    this.subtitles = null;
    this.scripts.clear();
    this.assScripts.clear();
    this.nextExternalId = -1;
    await video?.close().catch(() => {});
    await audio?.close().catch(() => {});
    await demuxer?.close().catch(() => {});
    this.renderer.clear();
  }

  /** Frequency bins of the audio being heard, for an audio-only file. Null while paused or during video. */
  spectrum(): Uint8Array | null {
    if (this.videoStream || !this.audioStream) return null;
    return this.output?.spectrum() ?? null;
  }

  private dropCover() {
    if (this.coverUrl) URL.revokeObjectURL(this.coverUrl);
    this.coverUrl = null;
  }

  /** Cover and tags from the start of the file, after playback has already opened it. */
  private async readTags(source: ByteSource, generation: number) {
    try {
      const length = Math.min(2_000_000, source.size);
      if (length < 16) return;
      const bytes = await source.read(0, length);
      if (generation !== this.generation || this.videoStream) return;
      const tags = readEmbeddedTags(bytes);
      let coverUrl: string | null = null;
      if (tags.picture && tags.pictureType) {
        const copy = new Uint8Array(tags.picture);
        coverUrl = URL.createObjectURL(new Blob([copy], { type: tags.pictureType }));
      }
      if (generation !== this.generation) {
        if (coverUrl) URL.revokeObjectURL(coverUrl);
        return;
      }
      this.dropCover();
      this.coverUrl = coverUrl;
      this.update({ mediaTitle: tags.title, mediaArtist: tags.artist, coverUrl });
    } catch {
      // No tags. The screen still has the file name.
    }
  }

  /** The file time playing now. */
  private clock(): number {
    if (this.output && this.audioStream) return this.output.time();
    if (this.state.paused || this.state.buffering) return this.wallBase;
    return this.wallBase + ((performance.now() - this.wallStart) / 1000) * this.state.speed;
  }

  private readonly onFrame = (frame: VideoFrame) => {
    const time = frame.timestamp / 1e6;
    if (time < this.dropBefore - 0.001 || this.closed) {
      frame.close();
      return;
    }
    // Decoders give frames in presentation order; keep the queue sorted anyway.
    let i = this.frames.length;
    while (i > 0 && this.frames[i - 1].timestamp > frame.timestamp) i--;
    this.frames.splice(i, 0, frame);
    if (this.seekTarget !== null && !this.seekPending) this.finishSeek();
  };

  /** Drops sound from a decoder that has since been replaced. */
  private bindPcm(): (chunk: PcmChunk) => void {
    const token = ++this.pcmToken;
    return (chunk) => {
      if (token !== this.pcmToken || !this.output || this.closed) return;
      this.pcmSeen = true;
      this.onPcm(chunk);
    };
  }

  /** Ignores a late error from the decoder that is already being replaced. */
  private switchingAudio = false;

  /** The browser's audio decoder produced nothing. FFmpeg decodes the same track, and playback starts again there. */
  private async audioFailed(error: Error) {
    if (this.switchingAudio) return;
    if (!this.audioFallback && this.audio?.hardware && this.audioStream && this.libav) {
      await this.useSoftwareAudio();
      return;
    }
    this.fail(error);
  }

  private async useSoftwareAudio() {
    if (this.switchingAudio || this.audioFallback || !this.audioStream || !this.libav) return;
    const generation = this.generation;
    this.switchingAudio = true;
    this.audioFallback = true;
    const stream = this.audioStream;
    try {
      await this.audio?.close().catch(() => {});
      if (generation !== this.generation || this.closed || !this.libav) return;
      const audio = await openSoftwareAudio(this.libav, stream, this.bindPcm());
      if (generation !== this.generation || this.closed) {
        await audio.close().catch(() => {});
        return;
      }
      this.audio = audio;
      this.audioFedAt = 0;
      this.update({ audioDecoder: "software", error: null });
      this.seek(Math.max(0, this.position));
    } finally {
      this.switchingAudio = false;
    }
  }

  /** The browser's video decoder reported an error. FFmpeg decodes the same stream, and playback starts again there. */
  private async videoFailed(error: Error) {
    if (this.switchingVideo) return;
    if (!this.videoFallback && this.video?.kind === "hardware" && this.videoStream && this.libav) {
      await this.useSoftwareVideo();
      return;
    }
    this.fail(error);
  }

  private async useSoftwareVideo() {
    if (this.switchingVideo || this.videoFallback || !this.videoStream || !this.libav) return;
    const generation = this.generation;
    this.switchingVideo = true;
    this.videoFallback = true;
    const stream = this.videoStream;
    try {
      await this.video?.close().catch(() => {});
      if (generation !== this.generation || this.closed || !this.libav) return;
      const video = await openSoftwareVideo(this.libav, stream, this.onFrame);
      if (generation !== this.generation || this.closed) {
        await video.close().catch(() => {});
        return;
      }
      this.video = video;
      this.heldVideo = [];
      this.update({
        error: null,
        video: this.state.video ? { ...this.state.video, decoder: "software" } : null,
      });
      this.seek(Math.max(0, this.position));
    } finally {
      this.switchingVideo = false;
    }
  }

  private readonly onPcm = (chunk: PcmChunk) => {
    if (!this.output || this.closed) return;
    const end = chunk.time + chunk.left.length / chunk.sampleRate;
    if (end < this.dropBefore) return;
    this.output.push(chunk);
    if (this.seekTarget !== null && !this.seekPending && !this.videoStream) this.finishSeek();
  };

  private finishSeek() {
    this.wallBase = this.seekTarget ?? this.wallBase;
    this.wallStart = performance.now();
    this.seekTarget = null;
    this.update({ buffering: false });
  }

  /** Reads the file ahead of the clock and feeds the decoders, until the file or the generation changes. */
  private async pump(generation: number) {
    while (generation === this.generation && !this.closed) {
      try {
        if (this.seekPending) {
          await this.doSeek();
          continue;
        }
        if (this.output && this.audio?.hardware && this.output.time() - this.origin > 0.05) this.audioHealthy = true;
        // Checked before the end-of-file wait: a silent decoder still has to be replaced after the file is read.
        const audioSilent =
          !this.audioHealthy &&
          !this.audioFallback &&
          !!this.audio?.hardware &&
          this.audioFedAt > 0 &&
          ((!this.pcmSeen && performance.now() - this.audioFedAt > 400) ||
            (!!this.playSince && performance.now() - this.playSince > 250));
        if (audioSilent) {
          await this.useSoftwareAudio();
          continue;
        }
        // Held video goes in after the file is read too: a short file is read to its end long before it plays.
        // Only while the frame queue has room, as for reading: after the end of the file nothing else holds it back,
        // and the decoder would make a frame for every packet left, a short file's worth at once.
        if (!this.state.error && this.heldVideo.length && this.video && this.video.queued < MAX_QUEUED && this.frames.length < MAX_FRAMES) {
          const batch = this.heldVideo.splice(0, MAX_QUEUED - this.video.queued);
          await this.video.decode(batch);
        }
        if (this.eof && !this.videoFlushed && !this.heldVideo.length) {
          this.videoFlushed = true;
          // Not waited for: a hardware decoder holds its last frames until the shown ones are let go, which takes
          // playing, and the sound's checks above have to go on meanwhile.
          this.video?.flush().catch((e: Error) => generation === this.generation && this.fail(e));
        }
        if (this.eof || !this.demuxer || this.state.error) {
          await sleep(50);
          continue;
        }
        const audioAhead = this.output ? this.output.buffered : Infinity;
        const videoWants = !!this.video && this.frames.length < MAX_FRAMES && this.video.queued < MAX_QUEUED / 2;
        const audioWants = !!this.audio && audioAhead < AUDIO_HIGH && this.audio.queued < MAX_QUEUED;
        const audioStarved = !!this.audio && audioAhead < AUDIO_LOW;
        // A full video decoder waits. Packets past the cap sit in heldVideo, and a starved sound track is still read.
        const videoBlocked = !!this.video && this.video.queued >= MAX_QUEUED && !audioStarved;
        if (videoBlocked || !(videoWants || audioStarved || (audioWants && !this.video))) {
          await sleep(10);
          continue;
        }
        const { packets, eof } = await this.demuxer.read(512 * 1024);
        if (generation !== this.generation || this.seekPending) continue;
        await this.route(packets);
        if (eof) this.eof = true;
      } catch (e) {
        if (generation === this.generation) this.fail(e as Error);
        return;
      }
    }
  }

  /** Hands a batch of packets to their decoders: one call each, as FFmpeg's are round trips to its worker. */
  private async route(packets: TimedPacket[]) {
    const video: TimedPacket[] = [];
    const audio: TimedPacket[] = [];
    // Behind packets still held, so the decoder gets them in order: one skipped ahead of breaks the frames after it.
    const room = this.video && !this.heldVideo.length ? Math.max(0, MAX_QUEUED - this.video.queued) : 0;
    for (const packet of packets) {
      if (packet.stream === this.videoStream?.index) {
        if (video.length < room) video.push(packet);
        else this.heldVideo.push(packet);
      } else if (packet.stream === this.audioStream?.index) audio.push(packet);
      else if (this.subtitles && "add" in this.subtitles && packet.stream === this.subtitles.stream.index) this.subtitles.add(packet);
    }
    if (audio.length && this.audioFedAt === 0) this.audioFedAt = performance.now();
    await Promise.all([
      video.length ? this.video?.decode(video) : null,
      audio.length ? this.audio?.decode(audio) : null,
    ]);
  }

  private async doSeek() {
    this.seekPending = false;
    this.heldVideo = [];
    let target = this.seekTarget ?? 0;
    const source = this._source;
    if (isGrowing(source)) {
      // Past what is written yet: the newest segment instead, so playback goes on from there rather than waiting.
      const shown = source.clampSeconds(target - this.origin);
      if (shown < target - this.origin - 0.001) {
        target = this.origin + shown;
        this.seekTarget = target;
        this.update({ position: shown });
      }
    }
    this.update({ buffering: true });
    this.frames.splice(0).forEach((f) => f.close());
    await this.video?.reset();
    await this.audio?.reset();
    this.output?.flush(target);
    this.dropBefore = target;
    this.eof = false;
    this.videoFlushed = false;
    // Subtitle lines that began a little before the target are read again too.
    await this.demuxer?.seek(this.subtitles ? Math.max(0, target - 1) : target);
    if (!this.videoStream && !this.audioStream) this.finishSeek();
  }

  /** Each animation frame: shows the frame due now, the subtitles, and notices the end of the file. */
  private readonly tick = () => {
    if (this.closed) return;
    this.frameRequest = requestAnimationFrame(this.tick);
    if (!this.state.loaded) return;
    const now = this.clock();
    if (this.seekTarget === null) {
      let due: VideoFrame | null = null;
      while (this.frames.length && this.frames[0].timestamp / 1e6 <= now + 0.008) {
        due?.close();
        due = this.frames.shift()!;
      }
      if (due) this.renderer.draw(due);
      else if (this.renderer.resize()) this.renderer.paint();
    }
    const size = this.renderer.frameSize;
    if (this.subtitles instanceof PgsLayer) this.subtitles.render(now);
    else if (this.subtitles && size) this.subtitles.render(now, size[0], size[1]);

    // Without sound to wait for, the clock waits for the video.
    const starved = !this.state.paused && !this.eof && this.seekTarget === null && !!this.video && this.frames.length === 0 && (!this.audioStream || (this.output?.buffered ?? 0) === 0);
    if (starved !== this.state.buffering && this.seekTarget === null) {
      if (starved) this.wallBase = now;
      this.wallStart = performance.now();
      this.update({ buffering: starved });
    }

    const atEnd = this.eof && this.frames.length === 0 && (this.output?.buffered ?? 0) < 0.05;
    // A missing length is 0. `now >= 0 - 0.25` would then pause at the first tick, before the clock moves.
    const reachedEnd =
      (this.state.duration > 0 && now - this.origin >= this.state.duration - 0.25) ||
      // A file that grew ends where the server stopped writing it, whatever its segments' lengths add up to.
      (isGrowing(this._source) && this._source.ended);
    if (atEnd && !this.state.paused && !this.state.ended && reachedEnd) {
      this.wallBase = this.origin + this.state.duration;
      this.update({ ended: true });
      this.setPaused(true);
    }
    if (performance.now() - this.lastEmit > 200) this.update({ position: (this.seekTarget ?? now) - this.origin });
  };

  private fail(error: Error) {
    console.error("Player:", error);
    this.update({ error: error.message || String(error), buffering: false });
  }

  private update(change: Partial<PlayerState>) {
    this.state = { ...this.state, ...change };
    this.emit();
  }

  private emit() {
    this.lastEmit = performance.now();
    for (const listener of this.listeners) listener(this.state);
  }
}
