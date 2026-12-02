import { describe, expect, it } from "vitest";
import { externalSubtitlesFirst } from "./subtitles";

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
