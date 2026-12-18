#!/usr/bin/env bash
# Downloads the libplacebo release archive from the Flatpak manifest into the directory
# flatpak-builder uses as its download cache:
#
#   <dest>/downloads/<sha256>/<archive name>
#
# The manifest lists that archive (a tag tarball, no git submodules). Seeding the cache
# on the host means the Flatpak container does not clone libplacebo, or its Nuklear
# submodule, from GitHub. A file already present with the right checksum is left as it is.
#
#   scripts/flatpak-prefetch.sh packaging/flatpak/com.yarmiplay.TV.yml .flatpak-builder
set -euo pipefail

manifest=${1:?manifest path}
dest=${2:?destination state directory}

block=$(awk '
  $0 ~ /^  - name: libplacebo$/ { found = 1 }
  found && /^  - name: / && $0 !~ /libplacebo/ { exit }
  found { print }
' "$manifest")

url=$(printf '%s\n' "$block" | sed -n 's/^[[:space:]]*url:[[:space:]]*//p' | head -n 1)
sha=$(printf '%s\n' "$block" | sed -n 's/^[[:space:]]*sha256:[[:space:]]*//p' | head -n 1)

if [ -z "$url" ] || [ -z "$sha" ]; then
  echo "flatpak-prefetch.sh: libplacebo archive url and sha256 not found in $manifest" >&2
  exit 1
fi
if ! printf '%s' "$sha" | grep -Eq '^[0-9a-f]{64}$'; then
  echo "flatpak-prefetch.sh: libplacebo sha256 is not 64 hex chars: $sha" >&2
  exit 1
fi

name=$(basename "$url")
out="$dest/downloads/$sha/$name"

if [ -f "$out" ] && echo "$sha  $out" | sha256sum -c --status; then
  echo "flatpak-prefetch.sh: $out already matches"
  exit 0
fi

# The Flatpak job checks the host-seeded file and must not clone or download from inside the container.
if [ "${FLATPAK_PREFETCH_OFFLINE:-}" = 1 ]; then
  echo "flatpak-prefetch.sh: $out is missing or does not match the manifest" >&2
  exit 1
fi

mkdir -p "$(dirname "$out")"
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT
curl -fsSL --retry 5 --retry-all-errors --retry-delay 2 -o "$tmp" "$url"
echo "$sha  $tmp" | sha256sum -c -
mv "$tmp" "$out"
trap - EXIT
echo "flatpak-prefetch.sh: wrote $out"
