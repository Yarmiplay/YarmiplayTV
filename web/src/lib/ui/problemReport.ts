const ISSUES_URL = "https://github.com/Yarmiplay/YarmiplayTV/issues";

/** What can name a server, a file or a person: quoted text, addresses, IPs, paths (to the end, for their spaces), and names with a dot. */
const PRIVATE_IN_ERRORS =
  /"[^"]+"|(?<!\w)'[^']+'(?!\w)|[a-z][a-z0-9+.-]*:\/\/\S+|([\w.-]+\/)?\b\d{1,3}(\.\d{1,3}){3}(:\d+)?|\b[a-z]:\\.*|(?<!\S)\/\S+\/.*|\b([\w-]+\.)+[a-z][a-z0-9]+\b/gi;

/**
 * A new issue on GitHub that already says which version and browser it's about, and why a file last failed to open,
 * without anything in it that names a server or a file (AboutLinks.kt's problemReportUrl). The person sees all of it
 * in the form before anything is posted.
 */
export function problemReportUrl(version: string, browser: string, lastError: string | null): string {
  const error = lastError?.replace(PRIVATE_IN_ERRORS, "(removed)").replace(/\s+/g, " ").trim().slice(0, 200);
  const body = [
    "**What happened, and what did you expect?**\n\n",
    `**Version:** YarmiplayTV ${version} in the browser`,
    `**Browser:** ${browser}`,
    ...(error ? [`**Last playback error:** ${error}`] : []),
  ].join("\n");
  return `${ISSUES_URL}/new?body=${encodeURIComponent(body)}`;
}
