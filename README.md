# YarmiplayTV

A [Syncplay](https://syncplay.pl/) client for Android TV / Google TV, phones, tablets, Windows, macOS, Linux, and the [web](https://tv.yarmiplay.com/watch), with [mpv](https://mpv.io/) built in. Watch together from [Jellyfin](https://jellyfin.org/), [Plex](https://www.plex.tv/), or local files.

New to YarmiplayTV? Read the [user manual](https://tv.yarmiplay.com/manual/) or check the [patch notes](https://tv.yarmiplay.com/changelog/).

![Desktop: room, shared playlist and chat](docs/screenshots/desktop-room.png)

## Features

- **Syncplay rooms:** Join any Syncplay server/room (including managed rooms with operator passwords), stay in sync with desktop Syncplay users, save/rejoin rooms, remember room playlists, get file-mismatch warnings, and click chat timestamps (`12:34`, `@1:02:15`) to seek the room.
- **Built-in mpv player:** Hardware decoding with software fallback, styled `libass` subtitles, track switching, HDMI audio passthrough on Android TV, screenshots, picture-in-picture, and optional online subtitle search (OpenSubtitles.com / Subdl).
- **Jellyfin, Plex & local files:** Sign in to multiple Jellyfin (Quick Connect or password) and Plex servers at once, or browse local media folders and "Open with". Direct play keeps filenames matching other Syncplay users, automatically resolves shared playlist entries across folders and servers, queues next episodes or whole seasons, pre-downloads upcoming playlist items, and reports watch progress back to your servers.
- **Skip openings & endings:** Detects intros and credits from chapters, Jellyfin/Plex markers, AniSkip, or audio fingerprinting, with a Skip button or room-wide auto-skip.
- **MyAnimeList & AniList:** Connect either or both to track episodes automatically at 90% watched, with season/sequel matching and in-player status/score editing.
- **Every screen & theme:** One Android APK adapts to TVs, phones, and tablets; the desktop app adds a Syncplay-style side panel, drag-and-drop, and keyboard shortcuts; nine themes (plus Match system) recolour the whole app.
- **YarmiplayServerTV extras:** On a [YarmiplayServerTV](https://servertv.yarmiplay.com/) server (1.6+), adds one-time device approval, file relay for viewers missing a file, LAN discovery, automatic home-network TLS fallback without NAT loopback, and host-shared Jellyfin servers.

## Download

Get the latest packages at **[tv.yarmiplay.com](https://tv.yarmiplay.com/)**:

- **Android (TV, phone & tablet):** One APK on the download page (on a TV, enter `https://tv.yarmiplay.com/a` in the Downloader app) or Google Play.
- **Windows:** [Microsoft Store](https://apps.microsoft.com/detail/9PDBVR6W069J), `winget install Yarmiplay.YarmiplayTV`, setup `.exe` / `.msi`, or the portable `.zip` (`libmpv` included).
- **macOS:** Intel `.dmg` (also runs on Apple Silicon under Rosetta; requires Homebrew mpv: `brew install mpv`).
- **Linux:** AppImage for Steam Deck / SteamOS and other 64-bit PCs (`chmod +x YarmiplayTV.AppImage`, then run it; libmpv is included), `.deb` for Debian/Ubuntu (`sudo apt install ./yarmiplaytv_*.deb`), Flatpak (`flathub com.yarmiplay.TV`), Snap (`yarmiplaytv`), or AUR (`yarmiplaytv-bin`).
- **Web:** Watch in a browser at [tv.yarmiplay.com/watch](https://tv.yarmiplay.com/watch).

Packages from the download page check for updates automatically (verifying SHA-256 before installing); store packages update through their store. To self-host Syncplay and Jellyfin on Windows, macOS, or Linux, see [YarmiplayServerTV](https://servertv.yarmiplay.com/) ([source](https://github.com/Yarmiplay/YarmiplayServerTV#readme)).

## Development

See **[docs/development.md](docs/development.md)** for the module layout, building and running from source, Android/TV emulators, running unit/integration/instrumented tests, CI, the download site, and publishing releases to Google Play, Microsoft Store, winget, and Linux stores.

A generated code graph of this repository lives in [`codegraph/`](codegraph/GRAPH_REPORT.md) (`graph.json` and `GRAPH_REPORT.md`). It is a tree-sitter map, regenerated and committed after every successful release. Rebuild it locally with `scripts/update-codegraph.sh` after `python -m pip install --require-hashes -r scripts/graphify-requirements.txt`. Treat the graph as a map and confirm any edge against the source before relying on it.

## Privacy

See the [privacy policy](docs/privacy.md). YarmiplayTV connects only to the Syncplay, Jellyfin, Plex, and optional tracker/subtitle services you configure, plus a version check on startup (which carries no user information and can be turned off in Settings; Play and Store builds use their store instead).

## License

The code in this repository is licensed under Apache 2.0 (same as Syncplay). The Android and Windows packages bundle GPL builds of `libmpv`/`FFmpeg` (`--enable-gpl --enable-version3`), so those combined packages are distributed under GPL 3.0, with this repository as their corresponding source. All bundled components are listed under **Settings > Open-source licenses** (`shared/.../ui/shared/Licenses.kt`).

MyAnimeList and AniList are trademarks of their respective owners. This application is not affiliated with or endorsed by either service.
