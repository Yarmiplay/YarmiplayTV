# Development

Architecture, build, test, CI, download-site, and release documentation for YarmiplayTV. For end-user documentation, see the [README](../README.md) and the [user manual](manual.md).

## Project layout

| Module | What it is |
| --- | --- |
| `syncplay-protocol` | Pure Kotlin Syncplay protocol client (JSON over TCP, optional TLS) |
| `media-source` | `MediaSource` interface with the Jellyfin and Plex implementations, and a combined view for browsing several servers (pure Kotlin, OkHttp) |
| `player-api` | Shared `Player` interface, TLS log checks, visualizer and debug log helpers |
| `player-mpv` | Android libmpv wrapper exposing the `Player` interface, plus prebuilt Android `libmpv`/`FFmpeg` libraries |
| `shared` | Kotlin Multiplatform (Android and desktop): phone/tablet/desktop UI, `SyncController`, `PlaylistController`, settings, local library |
| `app` | The Android app: TV UI (Compose for TV) and the Android side of `shared` |
| `player-mpv-desktop` | libmpv on the desktop through JNA, rendered with OpenGL (or software) into Compose, plus the bundled slim Windows `libmpv-2.dll` |
| `desktop` | The desktop app (Compose for Desktop): window, shortcuts, drag and drop, installers |
| `voice-media` | Voice chat transport and audio processing |
| `web` | The browser version at `tv.yarmiplay.com/watch` (Svelte and TypeScript): FFmpeg in WebAssembly for demuxing/codecs, WebCodecs for hardware decoding, libass for subtitles, and Syncplay over WebSocket to YarmiplayServerTV (`npm install`, `npm run dev`, `npm test`; `npm run libav` builds its FFmpeg and needs `emsdk`) |

## Build-time API keys

Optional third-party credentials can be set in `~/.gradle/gradle.properties` or as CI repository secrets (never committed to the repository); leaving them unset leaves those features off or user-supplied:

- `MAL_CLIENT_ID` — MyAnimeList OAuth Client ID, registered with redirect URL `http://localhost:47821/mal-callback`.
- `ANILIST_CLIENT_ID` — AniList OAuth Client ID (Implicit Grant against `graphql.anilist.co`).
- `OPENSUBTITLES_API_KEY`, `SUBDL_API_KEY` — Online subtitle search providers.

## Desktop app from source

Windows uses the committed slim `libmpv-2.dll` (built with [scripts/build-windows-libmpv.sh](../scripts/build-windows-libmpv.sh)). On macOS run `brew install mpv`; on Debian/Ubuntu run `sudo apt install libmpv2`.

```powershell
./gradlew :desktop:run --args="--host localhost:8999 --room tvtest D:/Videos/episode.mkv"
./gradlew :desktop:packageDistributionForCurrentOS     # installers in desktop/build/compose/binaries
./gradlew :desktop:packagePortableZip                  # portable Windows zip (stores settings in ./data)
./gradlew :player-mpv-desktop:test :desktop:test       # libmpv playback, the side panel (needs SYNCPLAY_TEST_SERVER)
./scripts/e2e-desktop.ps1                              # phone leads; TV and desktop follow; official client watches
```

Command-line flags follow the official Syncplay client:

```text
YarmiplayTV [--host host[:port]] [--name name] [--room room] [--password pw] [file]
```

## Development on Windows (Android & TV emulators)

```powershell
# One-time: JDK 17, Android SDK, emulator, Google TV and phone system images
./scripts/setup-toolchain.ps1

# One-time: create the emulators (GoogleTV_1080p, GoogleTV_4K, Phone_Pixel8, Tablet_Pixel)
./scripts/create-avds.ps1                 # or -Kind tv / -Kind phone,tablet

# Build, boot the emulator, install and launch (prints the serial, e.g. emulator-5556)
./scripts/run-tv.ps1                      # 1080p Google TV
./scripts/run-app.ps1 -Avd Phone_Pixel8   # phone; boots next to a running TV
./scripts/run-app.ps1 -Avd Tablet_Pixel -NoBuild
./scripts/run-app.ps1 -Avd Phone_Pixel8 -Ui tv   # debug: force the TV UI

# Send remote-control keys to the emulator
./scripts/remote.ps1 down down ok back
./scripts/remote.ps1 -Text "Neptunia"

# Touch input: tap/swipe by coordinates, rotate the screen
./scripts/remote.ps1 -Serial emulator-5554 tap 540 1200 swipe 540 1800 540 600 rotate landscape

# Tap by visible text, content description or Compose test tag (works in the system file picker too)
./scripts/ui.ps1 -Serial emulator-5554 -List
./scripts/ui.ps1 -Serial emulator-5554 -Id tab_Room
./scripts/ui.ps1 -Serial emulator-5554 "Use this folder" -Wait 10

# Screenshot an emulator (saved under %TEMP%\yarmiplaytv-shots, path is printed)
./scripts/screenshot.ps1 -Name home
./scripts/screenshot.ps1 -Serial emulator-5554 -Name phone-home
```

With several emulators running, pass `-Serial` to the scripts. The phone and tablet images include the Play Store's Gboard, whose stylus tutorial swallows scripted text; `run-app.ps1` turns it off.

Inside the emulator, the host PC is `10.0.2.2`, so a Jellyfin server on this PC is `http://10.0.2.2:8096` and a Syncplay server on this PC is `10.0.2.2:8999`. The player overlay auto-hides after 3 seconds (by default), so send key sequences in a single `remote.ps1` call.

### Sideloading a local build onto a TV, phone or tablet

```powershell
./scripts/serve-apk.ps1            # builds the debug APK and serves it on port 8080
```

This serves the same download page as GitHub Pages with your local build:

- **TV:** open `http://<pc-ip>:8080/` in a browser, or enter `http://<pc-ip>:8080/a` in the Downloader app (by AFTVnews).
- **Phone / tablet:** open `http://<pc-ip>:8080/` in the browser, or over USB debugging run `adb install -r app/build/outputs/apk/debug/app-debug.apk`.

Debug builds are signed with this PC's debug key, so an APK from CI (different key) can't update a locally built install without uninstalling first.

## Tests & CI

### Unit and integration tests

```powershell
./gradlew :syncplay-protocol:test :media-source:test

# Protocol test against a real syncplay-server (see below)
$env:SYNCPLAY_TEST_SERVER = "127.0.0.1:8999"; ./gradlew :syncplay-protocol:test

# Live Jellyfin test (optional)
# (API key from Jellyfin Dashboard > API Keys, user id from the user's profile URL; keep these out of the repo)
$env:JELLYFIN_URL = "http://localhost:8096"; $env:JELLYFIN_TOKEN = "..."; $env:JELLYFIN_USER_ID = "..."
$env:JELLYFIN_RESOLVE = "Some Show - S01E01 - Title.mkv"
./gradlew :media-source:test --tests "*LiveJellyfinTest*"

# YarmiplayServerTV extensions against real servers (each variable is optional; unset ones skip their tests).
# Needs a YarmiplayServerTV checkout next to this repo. The relay server is its example; the device-access
# servers are scripts/yarmiplay-device-server, which approves devices named "...approve...", denies
# "...deny..." and revokes users named "...revoke...".
# Each server in its own terminal:
cd ../YarmiplayServerTV/src-tauri; cargo run --example syncplay_server -- 18999       # file relay
cd scripts/yarmiplay-device-server; cargo run -- 18997 password secret                 # password or approval
cd scripts/yarmiplay-device-server; cargo run -- 18996 approved                        # approved devices only
cd scripts/yarmiplay-device-server; cargo run -- 18995 password secret --vanilla       # vanilla Syncplay mode
./scripts/local-syncplay-server.ps1 -Port 18998                                        # stock Syncplay
./scripts/local-syncplay-server.ps1 -Port 18994 -Password secret                       # stock, with a password
$env:YARMIPLAY_TEST_SERVER = "127.0.0.1:18999"
$env:YARMIPLAY_FAKE_PEER = "../YarmiplayServerTV/scripts/fake_peer.py"
$env:YARMIPLAY_PASSWORD_SERVER = "127.0.0.1:18997:secret"; $env:YARMIPLAY_APPROVED_SERVER = "127.0.0.1:18996"
$env:YARMIPLAY_VANILLA_SERVER = "127.0.0.1:18995:secret"
$env:SYNCPLAY_TEST_SERVER = "127.0.0.1:18998"; $env:SYNCPLAY_PASSWORD_SERVER = "127.0.0.1:18994:secret"
./gradlew :shared:desktopTest --tests "*YarmiplayServerTest*"
```

### Instrumented tests (phone emulator)

Compose UI and playback tests in `app/src/androidTest` cover device detection, navigation, connect and settings forms, player gestures and sheets, HDMI passthrough fallback, and playing generated test clips through `content://` URIs.

Run them on a booted `Phone_Pixel8`:

```powershell
./gradlew :app:connectedDebugAndroidTest
```

If Gradle can't clean its result folders (OneDrive sometimes locks them), install both APKs and run the tests through `adb` instead:

```powershell
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -r com.yarmiplaytv.test/com.yarmiplaytv.YarmiplayTestRunner
```

### CI

[.github/workflows/build.yml](../.github/workflows/build.yml) runs on push and pull requests:

- unit tests and the protocol test against a real Syncplay server;
- instrumented tests on an API 34 phone emulator;
- desktop tests on Windows and Ubuntu, building installers and installing/playing a clip with the `.deb` on Ubuntu;
- uploads the sideload APK artifact, which `pages.yml` publishes on the download page.

macOS has its own workflow, [.github/workflows/mac.yml](../.github/workflows/mac.yml): the same desktop tests and the `.dmg` on `main` and pull requests, and the `.dmg` of a release tag. GitHub often has no free macOS runner, and cancels a job none has taken after 15 minutes; apart from `Build` and `Release`, that holds nothing else up. [.github/workflows/rerun-unstarted.yml](../.github/workflows/rerun-unstarted.yml) runs such a job again, for about a day for `macOS` and up to three attempts for the others. It leaves a run alone when any job really failed or was cancelled by someone, or when a newer run of the branch has replaced it. So a release can be out before its `.dmg`: the download page offers the previous one until `macOS` attaches it.

[.github/workflows/linux-packages.yml](../.github/workflows/linux-packages.yml) runs when the packaging changes, which includes every version bump. Besides the store packages it installs and plays the `.deb` and the AppImage on Ubuntu 26.04, and the AppImage on SteamOS ([scripts/steamos-test.sh](../scripts/steamos-test.sh)): a container of Valve's own packages for the stable Steam Deck version, at the Deck's screen size. It uploads a `steamos-screenshot`. The Deck's GPU, controls and Gaming Mode need a real Deck.

### Code graph

[`codegraph/`](../codegraph/GRAPH_REPORT.md) is a generated knowledge graph of this repository: `graph.json` for tools and `GRAPH_REPORT.md` for the summary. [`.github/workflows/code-graph.yml`](../.github/workflows/code-graph.yml) rebuilds it from the released commit after a successful `Release` run (and from a manual run) and commits it to `main`. That workflow is separate from `release.yml`, so a graph failure cannot fail or delay the release, the Play upload, or the download page. The bot commit message includes `[skip ci]`, and `build.yml` ignores `codegraph/**`, so the update does not start another app build.

The package is the official PyPI project `graphifyy`, pinned to an exact version with hashes in [scripts/graphify-requirements.txt](../scripts/graphify-requirements.txt). Extraction is local tree-sitter only (`--code-only`, `cluster-only --no-label`, `GRAPHIFY_BACKEND=none`). It needs no token and does not call a model. Community labels stay numbered. The HTML view is not committed.

```powershell
python -m pip install --require-hashes -r scripts/graphify-requirements.txt
./scripts/update-codegraph.sh
```

Python 3.12 matches CI. Agents should treat the graph as a map and confirm every edge against the source before relying on it. A call edge is not a proof of argument types or of runtime behavior, and the file can lag the working tree until the next rebuild.

### Testing sync locally

```powershell
./scripts/local-syncplay-server.ps1    # clones Syncplay, runs its server on port 8999
```

Connect the TV app to `10.0.2.2:8999` and join a room (e.g. `tvtest`). A phone emulator running next to it can join the same room. Push a video with `adb -s emulator-5554 push episode.mkv /sdcard/Movies/` and add the `Movies` folder in the app so it resolves locally while the TV uses Jellyfin. Then drive sync with either:

**A desktop Syncplay client with mpv** (no install needed besides mpv):

```powershell
winget install shinchiro.mpv
.tools\syncplay-venv\Scripts\python.exe .tools\syncplay-src\syncplayClient.py --no-gui --no-store `
    -a 127.0.0.1:8999 -n Desktop -r tvtest --player-path "C:\Program Files\mpv\mpv.exe" "D:\path\to\episode.mkv"

# Drive that desktop mpv from a script (play / pause / seek / get <property>)
python scripts/mpv_ipc.py seek 600
python scripts/mpv_ipc.py get time-pos
```

**Or the scripted peer** `scripts/fake_peer.py` (stdlib only), which speaks the protocol with a virtual clock and fails with exit code 1 when an expectation isn't met:

```powershell
python scripts/fake_peer.py --room tvtest --name Peer --script (
  "wait 2; playlist Some Show - S01E01 - Title.mkv; select 0; wait 10; expect-user TV ready=true; " +
  "ready; play; expect-room paused=false; seek 300; expect-room position~300; wait 3; drift -7; wait 4; status; quit")
```

![Player following a desktop Syncplay client](screenshots/player-desktop-sync.png)

## Download site & update mechanism

The download page at `tv.yarmiplay.com` is built by `scripts/download_site.py` and published by [.github/workflows/pages.yml](../.github/workflows/pages.yml) after every green `Build` run on `main`, after every `Release` run, and when `macOS` has added a release's `.dmg` (or manually from the Actions tab). It includes every artifact from that run whose name starts with `yarmiplaytv-`, while the Windows `.exe`/`.msi`/portable zip, macOS `.dmg`, Linux `.deb`, and Linux AppImage come from the latest GitHub release. The page's wording and layout come from `scripts/download_site.py` on `main`; its version, patch notes, manual and pictures come from the release. Files are matched to platforms by extension (`.apk`, `.exe`/`.msi`/`.zip`, `.dmg`/`.pkg`, `.deb`/`.rpm`/`.AppImage`).

The page's `version.json` lists each platform's package, version, and SHA-256 for the in-app update check (signed with the release key). For search engines, the site includes structured data and `sitemap.xml`; Google Search Console uses the repository variable `GOOGLE_SITE_VERIFICATION`, and each deploy notifies [IndexNow](https://www.indexnow.org/) with the key in `pages.yml`. To preview locally:

```powershell
python scripts/download_site.py --dist app/build/outputs/apk/debug --out build/site
python -m http.server -d build/site 8000
```

### Android build separation & signing

Google Play requires Play installs to update only through Play, so the Android builds are separated at build time:

- `release` (Play): `UPDATE_CHECK = false`, Play In-App Updates (`releaseImplementation`), no APK installer, and CI fails if `REQUEST_INSTALL_PACKAGES` appears in the release manifest.
- `debug` / `sideload` (download page): includes the APK updater and `REQUEST_INSTALL_PACKAGES` in its own manifest, with no Play library.

The download page's APK is signed with a fixed key from `YARMIPLAYTV_APK_KEYSTORE_BASE64` and `YARMIPLAYTV_APK_KEYSTORE_PASSWORD` (alias `yarmiplaytv-apk`) so new versions install over old ones and keep settings; forks without the secrets fall back to a throwaway debug key.

After an update, the home screen shows "What's new" once from [packaging/linux/com.yarmiplay.TV.metainfo.xml](../packaging/linux/com.yarmiplay.TV.metainfo.xml), turned into `ReleaseNotes.kt` at build time (the same source as the website's patch notes).

### Update behaviour by install source

Every download-page update verifies the SHA-256 against `version.json` before installing and reports which step failed if anything goes wrong.

| Installed from | Updating |
|---|---|
| Windows setup `.exe` / `.msi` (or winget) | Downloads and installs per user (no admin prompt) after the app closes, then relaunches with the same arguments |
| Windows portable `.zip` | Downloads `windows-portable` and replaces `app` and `runtime` next to the executable, keeping `data` |
| macOS `.dmg` | Mounts the disk image after exit and replaces the app bundle (asks for admin password only if the folder isn't writable) |
| Linux `.deb` | Runs `pkexec apt-get install` on the downloaded `.deb`, or opens it in the software installer without `pkexec` |
| Android APK (download page) | Downloads the APK and hands it to Android's package installer |
| Google Play | Play's in-app update; never reads `version.json` |
| Microsoft Store, Flatpak, snap, AUR | Opens the store or shows the update command |

## Releasing

Bump the version with `scripts/bump-version.py`: it updates `appVersion` in `app/build.gradle.kts` (`versionCode` derives from it) and `desktop/build.gradle.kts`, and adds a `<release>` entry to [packaging/linux/com.yarmiplay.TV.metainfo.xml](../packaging/linux/com.yarmiplay.TV.metainfo.xml) (`--android-only` / `--desktop-only` bump only one). Give each change its own `--notes`; one that starts with the devices it's about (`Android`, `Android TV`, `Phones`, `Tablets`, `Computers`, `Windows`, `macOS`, `Linux`, `Web`, joined with commas or "and") only shows on their home screen after the update, and every note stays in the full list. Run `scripts/android-safety-net.ps1`, commit, and push a tag matching the Android version:

```powershell
python scripts/bump-version.py 3.4.0 --notes "What changed everywhere." --notes "Linux: what changed only there."
git tag -a v3.4.0 -m "3.4.0"
git push origin main v3.4.0
```

[.github/workflows/release.yml](../.github/workflows/release.yml) builds and publishes all targets for the tag, except the macOS `.dmg`, which [mac.yml](../.github/workflows/mac.yml) attaches when GitHub has a Mac free.

### Google Play

`release.yml` builds `yarmiplaytv-<version>.aab` signed with the upload key from `YARMIPLAYTV_KEYSTORE_BASE64`, `YARMIPLAYTV_KEYSTORE_PASSWORD`, `YARMIPLAYTV_KEY_ALIAS`, and `YARMIPLAYTV_KEY_PASSWORD`. With `PLAY_TRACK` and `PLAY_SERVICE_ACCOUNT_JSON` set, it uploads the bundle automatically (see [docs/play/README.md](play/README.md#automatic-uploads)).

Locally, `:app:bundleRelease` reads a gitignored `keystore.properties` at the repo root (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`). Store listing assets and policy notes live in [docs/play](play/README.md); the privacy policy is [docs/privacy.md](privacy.md).

### Windows installers & SignPath

The tag builds the Windows setup `.exe`, `.msi`, and portable `.zip`, attaches them to the GitHub release, and republishes the download page.

`release.yml` is wired for code signing via [SignPath](https://signpath.io): create a SignPath project with slug `YarmiplayTV` linked to the GitHub.com trusted build system, with a `release-signing` policy and [.github/signpath/artifact-configuration.xml](../.github/signpath/artifact-configuration.xml), then set `SIGNPATH_ORGANIZATION_ID` and `SIGNPATH_API_TOKEN`. Each release then waits up to 6 hours for an approver and checks the signed binaries. Signing through the SignPath Foundation also requires a "Code signing policy" section in the README, linked from `scripts/download_site.py`.

### winget

Initial submission uses [wingetcreate](https://github.com/microsoft/winget-create) (`winget install Microsoft.WingetCreate`):

```powershell
wingetcreate new https://github.com/Yarmiplay/YarmiplayTV/releases/download/v1.4.0/YarmiplayTV-1.4.0.msi
```

Use identifier `Yarmiplay.YarmiplayTV`, scope `user`, and the `.msi` only. Once merged, set `WINGET_PACKAGE_ID` (`Yarmiplay.YarmiplayTV`) and `WINGET_TOKEN` (classic PAT with `public_repo` on an account with a fork of `microsoft/winget-pkgs`) so each release tag opens the update PR automatically.

### Microsoft Store

Store ID: `9PDBVR6W069J` ([listing](https://apps.microsoft.com/detail/9PDBVR6W069J)). The release workflow builds an unsigned `windows-store-msix-<version>` artifact (signed by the Store upon upload to Partner Center). [desktop/msix/AppxManifest.xml](../desktop/msix/AppxManifest.xml) holds the Partner Center product identity. With `MSSTORE_TENANT_ID`, `MSSTORE_SELLER_ID`, `MSSTORE_CLIENT_ID`, and `MSSTORE_CLIENT_SECRET` set, each release tag submits automatically (see [docs/store/README.md](store/README.md#automatic-submission)).

Build locally with `scripts/make-msix.ps1` (needs the Windows SDK), or `scripts/make-msix.ps1 -Register` to test unpacked (needs Developer Mode).

### Linux stores

The tag builds `yarmiplaytv_<desktop version>_amd64.deb` (on Ubuntu 22.04) and `YarmiplayTV-<desktop version>-x86_64.AppImage` (on Ubuntu 24.04, with libmpv bundled) and attaches both with their `.sha256` files to the GitHub release. The AppImage is the portable Steam Deck / SteamOS package: it needs no writable root and keeps host access to the network, PulseAudio/PipeWire, the GPU and `/dev/input`. AUR and Snap repackage the `.deb`; Flathub builds the tag from source. The Flatpak manifest grants Wayland, X11, DRI, PulseAudio (playback and microphone) and `--device=all` so SteamOS / Flatpak can open gamepads. Metadata lives in [packaging/linux](../packaging/linux), and [.github/workflows/linux-packages.yml](../.github/workflows/linux-packages.yml) builds, installs, and smoke-tests all packages on commits. Each store job stays off until its variable is set; manual `Release` runs accept `aur`, `snap`, and `flathub` inputs.

- **AUR** ([packaging/aur/PKGBUILD](../packaging/aur/PKGBUILD)): register on [aur.archlinux.org](https://aur.archlinux.org/register), add a passphrase-less SSH public key, and set `AUR_SSH_PRIVATE_KEY` and `AUR_PACKAGE` (`yarmiplaytv-bin`).
- **Snap Store** ([snap/snapcraft.yaml](../snap/snapcraft.yaml)): run `snapcraft register yarmiplaytv`, export credentials with `snapcraft export-login --snaps yarmiplaytv --acls package_access,package_push,package_update,package_release -`, and set `SNAPCRAFT_STORE_CREDENTIALS` and `SNAP_NAME` (`yarmiplaytv`; optional `SNAP_CHANNEL`).
- **Flathub** ([packaging/flatpak](../packaging/flatpak)): first submission goes via PR to `flathub/flathub` (`new-pr`) using the `flathub-<version>` artifact from a manual Release run, with `yarmiplay.com` verified at `https://yarmiplay.com/.well-known/org.flathub.VerifiedApps.txt`. Afterward set `FLATHUB_REPO` (`flathub/com.yarmiplay.TV`) and `FLATHUB_TOKEN` (classic PAT with `public_repo`) so each release opens the update PR automatically.
