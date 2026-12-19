#!/usr/bin/env bash
# Builds a portable x86_64 AppImage from :desktop:createDistributable, with libmpv and its codec
# libraries bundled so SteamOS / Steam Deck can run it without pacman, .deb, or a writable root.
#
#   scripts/package-appimage.sh VERSION APP_IMAGE_DIR ICON_PNG OUT_DIR
#
# Needs appimagetool (downloaded into the cache on first use) and libmpv on the build host to copy from.
set -euo pipefail

version=${1:?version}
image=${2:?app image dir}
icon=${3:?icon png}
out=${4:?output dir}

root=$(cd "$(dirname "$0")/.." && pwd)
cache=${APPIMAGE_CACHE:-"$root/desktop/build/appimage-cache"}
mkdir -p "$cache" "$out"

if [ ! -x "$image/bin/YarmiplayTV" ]; then
  echo "app image $image has no bin/YarmiplayTV" >&2
  exit 1
fi

appdir="$cache/YarmiplayTV.AppDir"
rm -rf "$appdir"
mkdir -p "$appdir/usr"
cp -a "$image/." "$appdir/usr/"
mkdir -p "$appdir/usr/lib" "$appdir/usr/share/applications" "$appdir/usr/share/icons/hicolor/256x256/apps"

# Host GPU, display, audio and libc stay on the machine; everything libmpv needs to decode is bundled.
host_lib='^(linux-vdso|ld-linux|libc\.so|libm\.so|libdl\.so|libpthread\.so|librt\.so|libresolv\.so|libnsl\.so|libutil\.so|libstdc\+\+\.so|libgcc_s\.so|libGL|libEGL|libGLdispatch|libGLX|libOpenGL|libdrm|libgbm|libX11|libXext|libXfixes|libXxf86vm|libxcb|libXau|libXdmcp|libwayland|libpulse|libasound|libdbus|libsystemd|libudev|libcap\.|libselinux|libmount|libblkid|libpcre|libffi\.so|libz\.so|libbz2\.so|liblzma\.so|libexpat\.so|libuuid\.so|libbsd\.so|libmd\.so|libelf\.so|libva\.so|libva-|libvdpau|libvulkan|libnvidia|libcuda)'

copy_lib() {
  local src=$1
  [ -f "$src" ] || return 0
  local base
  base=$(basename "$src")
  if [ ! -f "$appdir/usr/lib/$base" ]; then
    cp -L "$src" "$appdir/usr/lib/$base"
  fi
}

bundle_deps() {
  local lib=$1
  ldd "$lib" 2>/dev/null | awk '/=> \// { print $3 }' | while read -r dep; do
    local name
    name=$(basename "$dep")
    if echo "$name" | grep -Eq "$host_lib"; then
      continue
    fi
    copy_lib "$dep"
  done
}

mpv=""
for candidate in /lib/x86_64-linux-gnu/libmpv.so.2 /usr/lib/x86_64-linux-gnu/libmpv.so.2 /usr/lib/libmpv.so.2 /usr/lib64/libmpv.so.2; do
  if [ -e "$candidate" ]; then
    mpv=$candidate
    break
  fi
done
if [ -z "$mpv" ]; then
  echo "libmpv.so.2 is missing; install libmpv2 to bundle it into the AppImage" >&2
  exit 1
fi
copy_lib "$mpv"
bundle_deps "$mpv"
# Second pass: newly copied libs may pull more codec dependencies.
find "$appdir/usr/lib" -maxdepth 1 -type f -name '*.so*' | while read -r bundled; do
  bundle_deps "$bundled"
done

install -m 755 "$root/packaging/linux/AppRun" "$appdir/AppRun"
sed "s/^X-AppImage-Version=.*/X-AppImage-Version=$version/" \
  "$root/packaging/linux/yarmiplaytv-appimage.desktop" > "$appdir/yarmiplaytv.desktop"
cp "$appdir/yarmiplaytv.desktop" "$appdir/usr/share/applications/com.yarmiplay.TV.desktop"
cp "$icon" "$appdir/yarmiplaytv.png"
cp "$icon" "$appdir/usr/share/icons/hicolor/256x256/apps/com.yarmiplay.TV.png"
# Some desktops look for .DirIcon
cp "$icon" "$appdir/.DirIcon"

tool="$cache/appimagetool-x86_64.AppImage"
if [ ! -x "$tool" ]; then
  url=${APPIMAGETOOL_URL:-https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-x86_64.AppImage}
  curl -fsSL "$url" -o "$tool"
  chmod +x "$tool"
fi

outfile="$out/YarmiplayTV-${version}-x86_64.AppImage"
rm -f "$outfile"
# Nested AppImage builds and SteamOS Gaming Mode often lack FUSE.
export ARCH=x86_64
if [ -e /dev/fuse ]; then
  "$tool" "$appdir" "$outfile"
else
  "$tool" --appimage-extract-and-run "$appdir" "$outfile"
fi
chmod +x "$outfile"
(cd "$out" && sha256sum "$(basename "$outfile")" > "$(basename "$outfile").sha256")
echo "wrote $outfile"
