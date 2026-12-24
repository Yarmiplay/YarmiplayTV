import { describe, expect, it } from "vitest";
import { notesForWeb } from "./whatsNew";

describe("patch notes for the browser version", () => {
  it("leaves out paragraphs about other devices", () => {
    expect(notesForWeb("Linux: the AppImage plays again.\nWindows and macOS: smoother.")).toEqual([]);
  });

  it("keeps its own, without the label, and the ones for every device", () => {
    expect(notesForWeb("Chat is faster.\nLinux and web: links open again.")).toEqual(["Chat is faster.", "Links open again."]);
  });

  it("takes an ordinary colon for text", () => {
    expect(notesForWeb("One thing: rooms load faster.")).toEqual(["One thing: rooms load faster."]);
  });
});
