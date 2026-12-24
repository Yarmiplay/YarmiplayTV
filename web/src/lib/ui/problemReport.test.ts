import { describe, expect, it } from "vitest";
import { problemReportUrl } from "./problemReport";

const body = (url: string) => new URL(url).searchParams.get("body")!;

describe("problem report", () => {
  it("fills in the version, the browser and the last error", () => {
    const text = body(problemReportUrl("3.7.24", "Firefox 140", "Decoder  stopped"));
    expect(text).toContain("**Version:** YarmiplayTV 3.7.24 in the browser");
    expect(text).toContain("**Browser:** Firefox 140");
    expect(text).toContain("**Last playback error:** Decoder stopped");
  });

  it("removes what names a server or a file", () => {
    const text = body(
      problemReportUrl("1", "x", "GET https://jf.example.org/v?api_key=abc failed at 192.168.1.4:8096 for Secret.Show.S01E01.mkv on home.duckdns.org"),
    );
    for (const secret of ["example", "abc", "192.168", "Secret", "duckdns"]) expect(text).not.toContain(secret);
  });

  it("removes whole paths and quoted names, and keeps apostrophes", () => {
    expect(body(problemReportUrl("1", "x", 'C:\\Users\\Sam Smith\\My Show.mkv is "My Show"'))).not.toMatch(/Smith|Show/);
    expect(body(problemReportUrl("1", "x", "Couldn't open it, it's gone"))).toContain("Couldn't open it, it's gone");
  });

  it("leaves the error out when nothing failed", () => {
    expect(body(problemReportUrl("1", "x", null))).not.toContain("playback error");
  });
});
