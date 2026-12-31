// The theme before the first paint, so the page never flashes the wrong colours (see src/lib/ui/theme.ts). A file
// of its own rather than inline, so the page's Content-Security-Policy allows scripts from the site only.
(function () {
  var prefix = "ytv:";
  var stored = null;
  try { stored = localStorage.getItem(prefix + "app_theme"); } catch (e) {}
  try {
    if (localStorage.getItem(prefix + "theme_default_migrated") !== "true") {
      var hadOther = false;
      for (var i = 0; i < localStorage.length; i++) {
        var k = localStorage.key(i);
        if (k && k.indexOf(prefix) === 0 && k !== prefix + "theme_default_migrated") { hadOther = true; break; }
      }
      if (stored === null && hadOther) {
        localStorage.setItem(prefix + "app_theme", "dark");
        stored = "dark";
      }
      localStorage.setItem(prefix + "theme_default_migrated", "true");
    }
  } catch (e) {}
  var key = stored || "lilac";
  if (key === "noire") key = "lilac";
  if (key === "system") key = matchMedia("(prefers-color-scheme: dark)").matches ? "lilac" : "light";
  var known = { lilac: 1, dark: 1, monochrome: 1, light: 1, ember: 1, snow: 1, grass: 1, sky: 1 };
  if (!known[key]) key = "lilac";
  document.documentElement.dataset.theme = key;
  var bar = {
    lilac: "#100C16", dark: "#0E1116", monochrome: "#000000", light: "#F3F5F8",
    ember: "#14110E", snow: "#75898A", grass: "#538532", sky: "#41B1E9",
  }[key];
  document.querySelector('meta[name="theme-color"]').setAttribute("content", bar);
})();
