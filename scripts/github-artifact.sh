#!/usr/bin/env bash
# Download one artifact from this workflow run into a directory.
# actions/download-artifact keeps a single socket open with no idle timeout. A stall then lasts
# until the job timeout. This asks the API for the file and downloads it in ranged chunks.
set -euo pipefail

name=${1:?artifact name}
dest=${2:?destination directory}
repo=${GITHUB_REPOSITORY:?}
run_id=${GITHUB_RUN_ID:?}
token=${GH_TOKEN:-${GITHUB_TOKEN:?}}
here=$(dirname "$0")

mkdir -p "$dest"
json=$(curl -fsS --connect-timeout 20 --max-time 60 \
  -H "Authorization: Bearer $token" \
  -H "Accept: application/vnd.github+json" \
  "https://api.github.com/repos/${repo}/actions/runs/${run_id}/artifacts?per_page=100")

id=$(printf '%s' "$json" | python3 -c '
import json, sys
name = sys.argv[1]
arts = json.load(sys.stdin).get("artifacts") or []
matches = [a for a in arts if a.get("name") == name and not a.get("expired")]
matches.sort(key=lambda a: a.get("id") or 0)
print(matches[-1]["id"] if matches else "")
' "$name")

if [[ -z "$id" ]]; then
  echo "no artifact named ${name} in this run" >&2
  exit 2
fi

signed=$(curl -sI --connect-timeout 20 --max-time 60 \
  -H "Authorization: Bearer $token" \
  -H "Accept: application/vnd.github+json" \
  -o /dev/null -w '%{redirect_url}' \
  "https://api.github.com/repos/${repo}/actions/artifacts/${id}/zip")
signed=$(printf '%s' "$signed" | tr -d '\r')
if [[ -z "$signed" || "$signed" != https://* ]]; then
  echo "artifact ${name} did not redirect to a download" >&2
  exit 1
fi

zip=$(mktemp)
trap 'rm -f "$zip"' EXIT
bash "$here/curl-chunked.sh" "$signed" "$zip"
unzip -q -o "$zip" -d "$dest"
echo "unpacked artifact ${name} into ${dest}"
