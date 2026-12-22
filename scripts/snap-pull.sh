#!/usr/bin/env bash
# Downloads the content snaps listed in a manifest produced by snap-manifest.sh.
# Each file comes from the Snap CDN. curl gives up when the socket stalls, resumes, and retries,
# so one quiet connection cannot sit until the job timeout.
set -euo pipefail

manifest=${1:?manifest json}
out=${2:?output directory}
here=$(dirname "$0")
if command -v python3 >/dev/null 2>&1; then
  py=python3
else
  py=python
fi
"$py" "$here/snap_cdn.py" pull "$manifest" "$out"
