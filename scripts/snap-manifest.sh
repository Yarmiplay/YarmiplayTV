#!/usr/bin/env bash
# Asks the Snap Store for the content snaps and writes their CDN URLs (not the snaps themselves).
# Run this where api.snapcraft.io answers. The URLs expire, so CI runs it just before the pack job.
# The file contains the download tokens; it is a short-lived artifact, not a log line.
set -euo pipefail

out=${1:-snap-seed/manifest.json}
here=$(dirname "$0")
if command -v python3 >/dev/null 2>&1; then
  py=python3
else
  py=python
fi
echo "Resolving content snap CDN urls on $(uname -srm)"
"$py" "$here/snap_cdn.py" manifest "$out"
