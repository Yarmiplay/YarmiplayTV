#!/usr/bin/env bash
# Download one URL in ranged chunks.
# A single stream with no idle timeout (what actions/download-artifact uses) stays open until the
# job is killed when the server stops sending. Each chunk fails if it falls under CURL_SPEED_LIMIT
# bytes/s for CURL_SPEED_TIME seconds, and only that chunk is retried.
set -euo pipefail

url=${1:?url}
dest=${2:?dest file}
speed_limit=${CURL_SPEED_LIMIT:-10000}
speed_time=${CURL_SPEED_TIME:-30}
chunk=${CURL_CHUNK_BYTES:-8388608}
connect_timeout=${CURL_CONNECT_TIMEOUT:-20}

tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT

headers=$(curl -sI -L --connect-timeout "$connect_timeout" --max-time 60 "$url" || true)
size=$(printf '%s\n' "$headers" | awk 'tolower($1)=="content-length:"{n=$2} END{print n+0}' | tr -d '\r')
ranges=$(printf '%s\n' "$headers" | awk 'tolower($1)=="accept-ranges:"{v=tolower($2)} END{print v}' | tr -d '\r')

download_stream() {
  curl -fL --retry 6 --retry-all-errors --retry-delay 3 \
    --connect-timeout "$connect_timeout" \
    --speed-limit "$speed_limit" --speed-time "$speed_time" \
    -o "$dest" "$url"
}

if [[ -z "$size" || "$size" -le 0 || "$ranges" != bytes* ]]; then
  echo "Server did not offer a ranged length; downloading in one stream with a stall timeout" >&2
  download_stream
  exit 0
fi

: > "$dest"
start=0
while (( start < size )); do
  end=$(( start + chunk - 1 ))
  if (( end >= size )); then
    end=$(( size - 1 ))
  fi
  ok=0
  for attempt in 1 2 3 4 5; do
    if curl -fsS --connect-timeout "$connect_timeout" --retry 3 --retry-all-errors --retry-delay 2 \
      --speed-limit "$speed_limit" --speed-time "$speed_time" \
      --range "$start-$end" -o "$tmp" "$url"; then
      cat "$tmp" >> "$dest"
      ok=1
      break
    fi
    echo "chunk ${start}-${end} attempt ${attempt} failed" >&2
    sleep $(( attempt * 2 ))
  done
  if (( ok != 1 )); then
    echo "giving up on ${start}-${end} of $url" >&2
    exit 1
  fi
  start=$(( end + 1 ))
done

got=$(wc -c < "$dest" | tr -d ' ')
if [[ "$got" != "$size" ]]; then
  echo "downloaded ${got} bytes, expected ${size}" >&2
  exit 1
fi
