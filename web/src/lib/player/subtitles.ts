import JASSUB from "jassub";
import { PgsRenderer } from "libpgs";
import type { AssOverride } from "../data/settings";
import type { Attachment, StreamInfo, TimedPacket } from "./demuxer";

/** Text subtitle codecs drawn with libass; PGS (Blu-ray pictures) go to PgsLayer. */
export const TEXT_SUBTITLES = new Set(["ass", "ssa", "subrip", "srt", "webvtt", "text", "mov_text"]);

/** A plain script for subtitles that bring no styles of their own (SRT, WebVTT): white text with a black outline. */
export const PLAIN_HEADER = `[Script Info]
ScriptType: v4.00+
PlayResX: 1920
PlayResY: 1080
ScaledBorderAndShadow: yes

[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Default,Liberation Sans,64,&H00FFFFFF,&H000000FF,&H00000000,&H80000000,0,0,0,0,100,100,0,0,1,3,1,2,60,60,50,1

[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
`;

const utf8 = new TextDecoder();

/** Sidecar files use a negative id. They are listed before the tracks inside the video, as Kodi does. */
export function externalSubtitlesFirst<T extends { id: number }>(tracks: T[]): T[] {
  if (!tracks.some((track) => track.id < 0)) return tracks;
  return [...tracks.filter((track) => track.id < 0), ...tracks.filter((track) => track.id >= 0)];
}

/** SRT/WebVTT markup as ASS overrides: <i>, <b>, <u> and line breaks. */
export function plainToAss(text: string): string {
  return text
    .replace(/\r?\n/g, "\\N")
    .replace(/<(\/?)([ibu])>/gi, (_, close: string, tag: string) => `{\\${tag.toLowerCase()}${close ? 0 : 1}}`)
    .replace(/<[^>]+>/g, "");
}

/** `00:00:01,500` or `0:00:01.5` as ASS centiseconds (`0:00:01.50`). */
function assTime(raw: string): string {
  const m = raw.trim().match(/(?:(\d+):)?(\d+):(\d+)[.,](\d+)/);
  if (!m) return "0:00:00.00";
  const hours = Number(m[1] ?? 0);
  const frac = `${m[4]}00`.slice(0, 2);
  return `${hours}:${m[2].padStart(2, "0")}:${m[3].padStart(2, "0")}.${frac}`;
}

/** An SRT or WebVTT file as one ASS script. An ASS or SSA file is returned as it is. */
export function externalScript(text: string): string {
  const body = text.replace(/^\uFEFF/, "").replace(/\r\n/g, "\n");
  if (/^\s*\[Script Info\]/m.test(body)) return body;
  const cues = body.replace(/^WEBVTT[^\n]*\n/, "").split(/\n\s*\n/);
  const lines: string[] = [];
  for (const cue of cues) {
    const rows = cue.split("\n").filter((row) => row.trim() !== "" && !row.startsWith("NOTE") && !row.startsWith("STYLE") && !row.startsWith("REGION"));
    const timeRow = rows.findIndex((row) => row.includes("-->"));
    if (timeRow < 0) continue;
    const [startRaw, endRaw] = rows[timeRow].split("-->");
    const textLines = rows.slice(timeRow + 1).join("\n");
    const end = endRaw?.trim().split(/\s+/)[0];
    if (!startRaw?.trim() || !end || textLines.trim() === "") continue;
    lines.push(`Dialogue: 0,${assTime(startRaw)},${assTime(end)},Default,,0,0,0,,${plainToAss(textLines)}`);
  }
  return `${PLAIN_HEADER}${lines.join("\n")}\n`;
}

/**
 * ASS/SSA position and style, like Kodi's "Override ASS/SSA subtitle styles". Off leaves the script alone.
 * SRT converted into ASS is not passed here: those tags are the file's own italics and bold.
 */
export function applyAssOverride(script: string, mode: AssOverride): string {
  if (mode === "off") return script;
  const lines = script.split("\n").map((line) => (line.startsWith("Style:") ? rewriteAssStyle(line, mode) : line));
  return stripAssTags(lines.join("\n"), mode);
}

/** One Matroska ASS packet: margins and inline tags follow [mode]; the read order and style name stay. */
export function applyAssChunk(chunk: string, mode: AssOverride): string {
  if (mode === "off") return chunk;
  const parts = chunk.split(",");
  if (parts.length < 9) return stripAssTags(chunk, mode);
  if (mode === "position" || mode === "both") {
    parts[4] = "0";
    parts[5] = "0";
    parts[6] = "0";
  }
  const text = stripAssTags(parts.slice(8).join(","), mode);
  return [...parts.slice(0, 8), text].join(",");
}

function rewriteAssStyle(line: string, mode: AssOverride): string {
  const fields = line.slice("Style:".length).split(",");
  if (fields.length < 23) return line;
  if (mode === "style" || mode === "both") {
    fields[1] = "Liberation Sans";
    fields[2] = "64";
    fields[3] = "&H00FFFFFF";
    fields[4] = "&H000000FF";
    fields[5] = "&H00000000";
    fields[6] = "&H80000000";
    fields[7] = "0";
    fields[8] = "0";
    fields[9] = "0";
    fields[10] = "0";
    fields[15] = "1";
    fields[16] = "3";
    fields[17] = "1";
  }
  if (mode === "position" || mode === "both") {
    fields[18] = "2";
    fields[19] = "60";
    fields[20] = "60";
    fields[21] = "50";
  }
  return `Style:${fields.join(",")}`;
}

function stripAssTags(text: string, mode: AssOverride): string {
  return text.replace(/\{[^}]*\}/g, (block) => {
    let body = block.slice(1, -1);
    if (mode === "style" || mode === "both") {
      body = body.replace(/\\(?:fn|fs|fsp|fscx|fscy|fe|bord|xbord|ybord|shad|xshad|yshad|blur|be|alpha)[^\\}]*/gi, "");
      body = body.replace(/\\[1-4]?c(?:&H[0-9A-Fa-f]+)?&?/gi, "");
      body = body.replace(/\\[1-4]?a&H[0-9A-Fa-f]+&?/gi, "");
      body = body.replace(/\\(?:b|i|u|s)\d*/gi, "");
    }
    if (mode === "position" || mode === "both") {
      body = body.replace(/\\(?:pos|move|org|fr[xyz]|fad|fade)\([^)]*\)/gi, "");
      body = body.replace(/\\an?\d+/gi, "");
    }
    if (body.replace(/[\\\s]/g, "") === "") return "";
    return `{${body}}`;
  });
}

/** A whole subtitle file drawn with libass, with no demuxer stream of its own. */
export class ScriptSubtitles {
  private readonly jassub: JASSUB;

  constructor(canvas: HTMLCanvasElement, script: string, override: AssOverride = "off") {
    this.jassub = new JASSUB({ canvas, subContent: applyAssOverride(script, override), queryFonts: "local" });
  }

  ready(): Promise<void> {
    return this.jassub.ready;
  }

  render(time: number, width: number, height: number) {
    void this.jassub.manualRender({ mediaTime: time, expectedDisplayTime: performance.now(), width, height });
  }

  resize() {
    void this.jassub.resize(true);
  }

  async destroy() {
    await this.jassub.destroy().catch(() => {});
  }
}

/** Subtitles of one stream drawn on a canvas over the video, at the player's clock. */
export class SubtitleLayer {
  private readonly jassub: JASSUB;
  private readonly styled: boolean;
  private readonly override: AssOverride;
  /** Events already given to libass, by start and text, so a seek back doesn't add them twice. */
  private readonly seen = new Set<string>();
  private order = 0;

  constructor(
    canvas: HTMLCanvasElement,
    readonly stream: StreamInfo,
    header: Uint8Array | null,
    fonts: Attachment[],
    override: AssOverride = "off",
  ) {
    this.styled = stream.codec === "ass" || stream.codec === "ssa";
    this.override = this.styled ? override : "off";
    const raw = this.styled && header ? utf8.decode(header) : PLAIN_HEADER;
    const script = applyAssOverride(raw, this.override);
    const fontFiles = fonts.filter((f) => /\.(ttf|otf|ttc|woff2?)$/i.test(f.name) || /font/i.test(f.mimeType));
    this.jassub = new JASSUB({
      canvas,
      subContent: script,
      fonts: fontFiles.map((f) => f.data),
      queryFonts: "local",
    });
  }

  ready(): Promise<void> {
    return this.jassub.ready;
  }

  /** One subtitle packet from the demuxer. */
  add(packet: TimedPacket) {
    if (packet.time === null) return;
    const text = utf8.decode(packet.packet.data);
    const startMs = Math.round(packet.time * 1000);
    const durationMs = Math.round((packet.duration ?? 5) * 1000);
    const key = `${startMs}|${text}`;
    if (this.seen.has(key)) return;
    this.seen.add(key);
    // Matroska ASS packets are "ReadOrder,Layer,Style,Name,MarginL,MarginR,MarginV,Effect,Text"; others are text.
    const chunk = this.styled ? applyAssChunk(text, this.override) : `${this.order++},0,Default,,0,0,0,,${plainToAss(text)}`;
    this.jassub.renderer.processChunk(chunk, startMs, durationMs);
  }

  /** Draws the subtitles for file time [time] over a video of [width]×[height]. */
  render(time: number, width: number, height: number) {
    void this.jassub.manualRender({ mediaTime: time, expectedDisplayTime: performance.now(), width, height });
  }

  resize() {
    void this.jassub.resize(true);
  }

  async destroy() {
    await this.jassub.destroy().catch(() => {});
  }
}

/** PGS (Blu-ray picture) subtitles, drawn with libpgs. */
export const PGS = "hdmv_pgs_subtitle";

/**
 * PGS subtitles of one stream. Matroska stores each display set without the `.sup` file's per-segment headers, so the
 * packets read so far are put back into a `.sup` (a "PG" marker and the time before every segment) and handed to
 * libpgs again, at most twice a second, as more arrive.
 */
export class PgsLayer {
  private readonly renderer: PgsRenderer;
  /** Segments in time order, as a .sup file has them (kept sorted as they come, rather than sorted at each reload). */
  private readonly parts: Uint8Array[] = [];
  /** Each of [parts]' time. */
  private readonly times: number[] = [];
  private readonly seen = new Set<number>();
  private timer: ReturnType<typeof setTimeout> | undefined;
  private size = 0;

  constructor(
    canvas: HTMLCanvasElement,
    readonly stream: StreamInfo,
  ) {
    // On the main thread: the package's worker needs its own URL, and PGS is light to draw.
    type Options = ConstructorParameters<typeof PgsRenderer>[0];
    this.renderer = new PgsRenderer({ canvas, mode: "mainThread" as Options["mode"], aspectRatio: "contain" });
  }

  add(packet: TimedPacket) {
    if (packet.time === null || this.seen.has(packet.time)) return;
    this.seen.add(packet.time);
    const pts = Math.round(packet.time * 90_000) >>> 0;
    const data = packet.packet.data;
    // After every segment at or before this time: packets come in order, so this is nearly always the end. Equal
    // times keep their order, as the stable sort this replaces did.
    let insert = this.times.length;
    while (insert > 0 && this.times[insert - 1] > pts) insert--;
    for (let at = 0; at + 3 <= data.length; ) {
      const length = (data[at + 1] << 8) | data[at + 2];
      const segment = new Uint8Array(10 + 3 + length);
      const view = new DataView(segment.buffer);
      segment[0] = 0x50; // P
      segment[1] = 0x47; // G
      view.setUint32(2, pts);
      view.setUint32(6, 0);
      segment.set(data.subarray(at, at + 3 + length), 10);
      this.parts.splice(insert, 0, segment);
      this.times.splice(insert, 0, pts);
      insert++;
      this.size += segment.length;
      at += 3 + length;
    }
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.reload(), 500);
  }

  private reload() {
    const all = new Uint8Array(this.size);
    let at = 0;
    for (const p of this.parts) {
      all.set(p, at);
      at += p.length;
    }
    void this.renderer.loadFromBuffer(all.buffer);
  }

  render(time: number) {
    this.renderer.renderAtTimestamp(time);
  }

  destroy() {
    clearTimeout(this.timer);
    this.renderer.dispose();
  }
}
