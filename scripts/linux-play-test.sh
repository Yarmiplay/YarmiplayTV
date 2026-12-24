#!/usr/bin/env bash
# Starts a packaged Linux build and plays a clip with it on a virtual display.
#
#   scripts/linux-play-test.sh VERSION APP [APP ARGUMENT...]
#
# The timing targets of --benchmark aren't met on a VM without a GPU, so it only has to draw frames. Every call is
# bounded: libmpv can hang headless. SCREEN sets the display's size (1920x1080x24).
set -euo pipefail

version=$1
shift
out=$(mktemp -d)
# Desktops run with a language locale, which libmpv refuses unless the app resets it.
locale -a | grep -qi '^en_US\.utf-\?8$' || sudo locale-gen en_US.UTF-8
export LC_ALL=en_US.UTF-8

if ! timeout 60 "$@" --version | tee "$out/version.txt"; then
  echo "::error::$1 --version failed or timed out"; exit 1
fi
grep -qE "YarmiplayTV $version, libmpv [0-9]" "$out/version.txt" || { echo "::error::$1 didn't load libmpv"; exit 1; }

timeout 90 xvfb-run -a -s "-screen 0 ${SCREEN:-1920x1080x24}" "$@" --benchmark app/src/androidTest/assets/yarmiplaytv-sync-clip.mp4 \
  --seconds 10 --out "$out/benchmark.txt" || true
cat "$out/benchmark.txt" || true
grep -Eq "rendered [1-9]" "$out/benchmark.txt" || { echo "::error::$1 played nothing"; exit 1; }
