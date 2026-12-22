#!/usr/bin/env bash
# Downloads the amd64 content snaps the snap build and smoke test need.
# GitHub-hosted Ubuntu runners cannot open api.snapcraft.io; CI resolves CDN URLs on another
# runner (snap-manifest.sh) and downloads the bytes on Ubuntu (snap-pull.sh). This command is the
# direct download for a machine that can open the API.
# Writes <name>.snap files into the directory given as the first argument (default snap-seed).
set -euo pipefail

out=${1:-snap-seed}
mkdir -p "$out"
here=$(dirname "$0")
if command -v python3 >/dev/null 2>&1; then
  py=python3
else
  py=python
fi
echo "Snap Store fetch on $(uname -srm)"
"$py" "$here/snap_cdn.py" fetch "$out"
