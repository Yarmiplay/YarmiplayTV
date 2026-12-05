import { describe, expect, it } from "vitest";
import { applyAssChunk, applyAssOverride, externalSubtitlesFirst } from "./subtitles";

describe("external subtitle order", () => {
  it("lists sidecar tracks before the ones inside the video", () => {
    const tracks = [
      { id: 1, label: "embedded" },
      { id: -1, label: "movie.srt" },
      { id: 2, label: "signs" },
      { id: -2, label: "movie.ass" },
    ];
    expect(externalSubtitlesFirst(tracks).map((track) => track.id)).toEqual([-1, -2, 1, 2]);
    expect(externalSubtitlesFirst([{ id: 3, label: "only" }])).toEqual([{ id: 3, label: "only" }]);
  });
});

const script = `[Script Info]
ScriptType: v4.00+
[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Default,Comic Sans,20,&H0000FFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,0,8,10,10,10,1
[Events]
Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,{\\pos(1,2)\\an8}Hello
`;

describe("ASS override", () => {
  it("leaves the script alone when override is off", () => {
    expect(applyAssOverride(script, "off")).toBe(script);
  });

  it("moves ASS text and drops its position tags", () => {
    const next = applyAssOverride(script, "position");
    expect(next).toContain("Comic Sans");
    expect(next).toContain(",2,60,60,50,1");
    expect(next).not.toContain("\\pos");
    expect(next).toContain("Hello");
  });

  it("replaces the style and keeps a position tag when only style is overridden", () => {
    const next = applyAssOverride(script, "style");
    expect(next).toContain("Liberation Sans,64,&H00FFFFFF");
    expect(next).not.toContain("Comic Sans");
    expect(next).toContain("\\pos(1,2)");
  });

  it("clears packet margins when position is overridden", () => {
    const next = applyAssChunk("1,0,Default,,10,10,10,,{\\pos(4,5)}Line", "position");
    expect(next.startsWith("1,0,Default,,0,0,0,,")).toBe(true);
    expect(next).not.toContain("\\pos");
    expect(next).toContain("Line");
  });
});
