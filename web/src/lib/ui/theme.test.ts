import { describe, expect, it } from "vitest";
import { paletteOf, themeOf } from "./theme";

describe("themes", () => {
  it("keeps a stored theme, including Ember, Snow, Grass and Sky, and treats an unknown one as lilac", () => {
    for (const key of ["lilac", "dark", "monochrome", "light", "ember", "snow", "grass", "sky", "system"]) {
      expect(themeOf(key)).toBe(key);
    }
    expect(themeOf("noire")).toBe("lilac");
    expect(themeOf("grove")).toBe("lilac");
    expect(themeOf(null)).toBe("lilac");
  });

  it("maps Match the system onto Lilac or Light and leaves a named theme as itself", () => {
    expect(paletteOf("system", true)).toBe("lilac");
    expect(paletteOf("system", false)).toBe("light");
    expect(paletteOf("grass", false)).toBe("grass");
    expect(paletteOf("snow", true)).toBe("snow");
  });
});
