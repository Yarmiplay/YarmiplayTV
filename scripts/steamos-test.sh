#!/usr/bin/env bash
# Runs the AppImage on the Steam Deck's system: a container made of Valve's own SteamOS packages, in the version
# current Decks run, with only packages a Deck has installed. Plays a clip, then opens the app the way Gaming Mode
# does and takes a picture of it. The screen is the host's Xvfb at the Deck's size, so nothing extra is installed in the
# container. It has no Deck GPU, controller or Gamescope: those need a real Deck.
#
#   scripts/steamos-test.sh VERSION APPIMAGE SCREENSHOT.png
#
# Needs docker, xvfb and imagemagick. The clip and everything written live under the current folder or /tmp.
set -euo pipefail

version=$1
appimage=$(realpath "$2")
shot=$(realpath -m "$3")
images=https://steamdeck-images.steamos.cloud/steamdeck
packages=https://steamdeck-packages.steamos.cloud/archlinux-mirror
work=$(mktemp -d)
chmod 755 "$work"

fetch() { curl -fsSL --retry 4 --connect-timeout 20 --max-time 120 "$@"; }

# The newest image on the stable branch, and the list of packages in it.
steamos=
for build in $(fetch "$images/" | grep -oE 'href="[0-9]{8}\.[0-9]+/"' | cut -d'"' -f2 | sort -rV | head -40); do
  name=$(fetch "$images/$build" | grep -oE 'steamdeck-[0-9.]+-[0-9.]+\.manifest\.json' | head -1) || continue
  [ -n "$name" ] || continue
  fetch "$images/$build$name" -o "$work/image.json"
  if [ "$(jq -r .branch "$work/image.json")" = stable ]; then
    steamos=$(jq -r .version "$work/image.json")
    fetch "$images/$build${name%.json}.pacman" -o "$work/manifest"
    break
  fi
done
[ -n "$steamos" ] || { echo "::error::No stable SteamOS image found"; exit 1; }
series=$(cut -d. -f1,2 <<< "$steamos")
echo "SteamOS $steamos, packages from the $series repositories"

# What a desktop app can use: libraries, drivers, sound and fonts. Names the Deck doesn't have are left out.
wanted="filesystem bash coreutils grep sed gawk which gzip glibc libgcc libstdc++ gcc-libs mesa libglvnd libdrm libva
  libvdpau vulkan-radeon libpulse pipewire pipewire-pulse pipewire-jack alsa-lib alsa-plugins libx11 libxcb libxext libxi
  libxtst libxrender libxfixes libxv libxss libxxf86vm libxcomposite wayland libbsd libmd bzip2 xz zlib zstd libffi expat
  util-linux-libs libelf systemd-libs dbus fuse2 xdg-utils gtk3 fontconfig freetype2 noto-fonts ttf-dejavu"
install=$(for p in $wanted; do grep -q "^$p " "$work/manifest" && echo "$p"; done | tr '\n' ' ')
{
  echo "[options]"
  echo "Architecture = x86_64"
  # A throwaway container, filled over HTTPS from Valve's server.
  echo "SigLevel = Never"
  echo "ParallelDownloads = 8"
  for repo in jupiter holo core extra; do printf '[%s-%s]\nServer = %s/$repo/os/$arch\n' "$repo" "$series" "$packages"; done
} > "$work/pacman.conf"
docker run --rm -v "$work:/work" archlinux:latest bash -euc "
  mkdir -p /steamos/var/lib/pacman /steamos/var/cache/pacman/pkg
  pacman --root /steamos --config /work/pacman.conf --noconfirm --noscriptlet --noprogressbar -Sy $install > /work/install.log 2>&1 ||
    { tail -40 /work/install.log; exit 1; }
  pacman --root /steamos -Q > /work/installed
  rm -rf /steamos/var/cache/pacman/pkg
  echo 'deck:x:$(id -u):$(id -g):deck:/home/deck:/bin/bash' >> /steamos/etc/passwd
  mkdir -p /steamos/home/deck && chown $(id -u):$(id -g) /steamos/home/deck
  printf 'NAME=SteamOS\nID=steamos\nVERSION_ID=$steamos\n' > /steamos/etc/os-release
  tar -C /steamos -c ." | docker import - steamos-test > /dev/null

# A dependency the Deck doesn't have would hide a library missing there.
extra=$(cut -d' ' -f1 "$work/installed" | sort | comm -23 - <(cut -d' ' -f1 "$work/manifest" | sort))
echo "$(wc -l < "$work/installed") packages; not on a Deck: ${extra:-none}"
grep -E '^(glibc|libstdc\+\+|mesa|libva|libpulse) ' "$work/installed"

run=(docker run --rm --init --network host --user "$(id -u):$(id -g)" -v /tmp:/tmp -v "$PWD:$PWD:ro" -w "$PWD"
  -v "$appimage:/home/deck/YarmiplayTV.AppImage:ro" -e HOME=/home/deck -e LANG=C.UTF-8 -e DISPLAY -e XAUTHORITY
  -e SteamDeck=1)
app=(/home/deck/YarmiplayTV.AppImage --appimage-extract-and-run)

SCREEN=1280x800x24 bash scripts/linux-play-test.sh "$version" "${run[@]}" steamos-test "${app[@]}"

# The app itself, as a non-Steam game: full screen on the Deck's panel, playing a file.
export run_line app_line shot
run_line=$(printf '%q ' "${run[@]}" --name steamos-app steamos-test)
app_line=$(printf '%q ' "${app[@]}" "$PWD/app/src/androidTest/assets/yarmiplaytv-sync-clip.mp4")
xvfb-run -a -s "-screen 0 1280x800x24" bash -euc '
  eval "$run_line $app_line" > /tmp/steamos-app.log 2>&1 &
  sleep 25
  import -window root "$shot"
  running=$(docker inspect -f "{{.State.Running}}" steamos-app 2>/dev/null || echo false)
  docker stop -t 5 steamos-app > /dev/null 2>&1 || true
  tail -40 /tmp/steamos-app.log
  [ "$running" = true ] || { echo "::error::The app closed by itself on SteamOS"; exit 1; }
'
colors=$(identify -format '%k' "$shot")
echo "Screenshot: $colors colors"
[ "$colors" -gt 50 ] || { echo "::error::The app drew nothing on SteamOS"; exit 1; }
