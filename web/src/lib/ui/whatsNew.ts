/** Every name a paragraph's label can use (WhatsNew.kt has the same ones). */
const LABELS = new Set(["android", "android tv", "phones", "tablets", "computers", "windows", "macos", "linux", "web"]);

/**
 * The paragraphs of a version's patch notes that are about the browser version. One that starts with a label
 * ("Linux: …", "Windows and Linux: …") is only about those devices, and loses the label; any other is about them all.
 */
export function notesForWeb(text: string): string[] {
  return text.split("\n").flatMap((paragraph) => {
    const at = paragraph.indexOf(": ");
    const names = at < 0 ? [] : paragraph.slice(0, at).toLowerCase().split(/, | and /);
    if (names.length === 0 || !names.every((n) => LABELS.has(n))) return paragraph ? [paragraph] : [];
    if (!names.includes("web")) return [];
    const rest = paragraph.slice(at + 2);
    return [rest.charAt(0).toUpperCase() + rest.slice(1)];
  });
}
