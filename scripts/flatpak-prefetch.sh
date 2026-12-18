#!/usr/bin/env bash
# Downloads every archive source of the libplacebo module into the directory
# flatpak-builder uses as its download cache:
#
#   <dest>/downloads/<sha256>/<archive name>
#
# That is the tag tarball plus the 3rdparty archives the build needs (glad, jinja,
# markupsafe, fast_float, Vulkan-Headers). Seeding the cache on the host means the
# Flatpak container does not clone those repositories. A file already present with
# the right checksum is left as it is.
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

urls=()
shas=()
while IFS= read -r line; do
  case "$line" in
    *"url:"*) urls+=("$(printf '%s\n' "$line" | sed 's/^[[:space:]]*url:[[:space:]]*//')") ;;
    *"sha256:"*) shas+=("$(printf '%s\n' "$line" | sed 's/^[[:space:]]*sha256:[[:space:]]*//')") ;;
  esac
done <<< "$block"

if [ "${#urls[@]}" -eq 0 ] || [ "${#urls[@]}" -ne "${#shas[@]}" ]; then
  echo "flatpak-prefetch.sh: expected paired archive urls and sha256 values in $manifest" >&2
  exit 1
fi

missing=0
for i in "${!urls[@]}"; do
  url=${urls[$i]}
  sha=${shas[$i]}
  if ! printf '%s' "$sha" | grep -Eq '^[0-9a-f]{64}$'; then
    echo "flatpak-prefetch.sh: sha256 is not 64 hex chars: $sha" >&2
    exit 1
  fi
  name=$(basename "$url")
  out="$dest/downloads/$sha/$name"
  if [ -f "$out" ] && echo "$sha  $out" | sha256sum -c --status; then
    echo "flatpak-prefetch.sh: $out already matches"
    continue
  fi
  # The Flatpak job checks the host-seeded files and must not download from inside the container.
  if [ "${FLATPAK_PREFETCH_OFFLINE:-}" = 1 ]; then
    echo "flatpak-prefetch.sh: $out is missing or does not match the manifest" >&2
    missing=1
    continue
  fi
  mkdir -p "$(dirname "$out")"
  tmp=$(mktemp)
  curl -fsSL --retry 5 --retry-all-errors --retry-delay 2 -o "$tmp" "$url"
  echo "$sha  $tmp" | sha256sum -c -
  mv "$tmp" "$out"
  echo "flatpak-prefetch.sh: wrote $out"
done

exit "$missing"
