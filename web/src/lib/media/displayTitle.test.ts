import { describe, expect, it } from "vitest";
import { displayTitle, mediaItem, shownTitle } from "./mediaSource";

describe("episode titles", () => {
  it("separates the episode and the name with a dash", () => {
    const episode = mediaItem({
      id: "ep1",
      name: "The Goddess (Neptune) Of Planeptune",
      type: "EPISODE",
      isFolder: false,
      indexNumber: 1,
      parentIndexNumber: 1,
    });
    expect(displayTitle(episode)).toBe("S01E01 - The Goddess (Neptune) Of Planeptune");
    expect(shownTitle("Show · S01E01 · Name")).toBe("Show - S01E01 - Name");
  });
});
