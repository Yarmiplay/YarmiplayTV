#!/usr/bin/env python3
"""Content snaps for the snap build.

GitHub-hosted Ubuntu cannot open api.snapcraft.io. The download URL from that API is only a
redirect: the bytes are on *.cdn.snapcraftcontent.com, which this network can reach, and each URL
carries a token that expires on a clock boundary. A runner that can open the API records those CDN
URLs. The Ubuntu packer downloads the files itself, with a stall timeout, instead of taking a
1.2 GB GitHub artifact through one HTTP stream that never times out.
"""
from __future__ import annotations

import hashlib
import json
import os
import subprocess
import sys
import time
import urllib.parse
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

NAMES = ["bare", "core24", "gtk-common-themes", "gnome-46-2404", "mesa-2404"]
INFO = "https://api.snapcraft.io/v2/snaps/info/{name}"
API_HEADERS = [
    "-H", "Snap-Device-Series: 16",
    "-H", "Snap-Device-Architecture: amd64",
    "-H", "Accept: application/json",
    "-A", "yarmiplaytv-snap-fetch",
]


def families() -> list[str]:
    forced = os.environ.get("STORE_CURL_FLAGS", "")
    if forced in ("-4", "-6"):
        return [forced]
    return ["-4", "-6"]


def min_ttl() -> int:
    return int(os.environ.get("SNAP_URL_MIN_TTL", "1200"))


def token_expiry(url: str) -> int | None:
    """Unix time embedded in a Snap CDN token, or None when the URL has none."""
    query = urllib.parse.parse_qs(urllib.parse.urlparse(url).query)
    raw = (query.get("token") or [""])[0]
    head = raw.split("_", 1)[0]
    if head.isdigit():
        return int(head)
    return None


def seconds_until_fresh(expiry: int | None, now: float, ttl: int) -> int:
    """How long to wait so the next URL outlives the pack job. Zero means this one is fine."""
    if expiry is None:
        return 0
    remaining = int(expiry - now)
    if remaining >= ttl:
        return 0
    return max(1, remaining + 15)


def _curl(args: list[str], url: str, fam: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["curl", fam, *args, url],
        check=False,
        capture_output=True,
        text=True,
    )


def fetch_json(name: str) -> dict:
    url = INFO.format(name=name)
    last = "no attempt"
    for fam in families():
        for attempt in range(1, 4):
            result = _curl(
                ["-fsS", "--connect-timeout", "15", "--max-time", "40", *API_HEADERS],
                url,
                fam,
            )
            if result.returncode == 0 and result.stdout:
                return json.loads(result.stdout)
            last = (result.stderr or result.stdout or f"exit {result.returncode}").strip()
            print(f"  info {name} {fam} attempt {attempt} failed: {last}", flush=True)
            time.sleep(2 * attempt)
    raise SystemExit(f"could not read snap info for {name}: {last}")


def pick(info: dict, name: str) -> dict:
    entries = info.get("channel-map") or []
    usable = []
    for entry in entries:
        channel = entry.get("channel") or {}
        arch = channel.get("architecture") or entry.get("architecture")
        if arch not in ("amd64", "all"):
            continue
        if not (entry.get("download") or {}).get("url"):
            continue
        usable.append(entry)

    def rank(entry: dict) -> tuple:
        channel = entry.get("channel") or {}
        arch = channel.get("architecture") or entry.get("architecture")
        risk = channel.get("risk") or ""
        track = channel.get("track") or ""
        stable_latest = risk == "stable" and track in ("latest", "")
        return (0 if arch == "amd64" else 1, 0 if stable_latest else 1 if risk == "stable" else 2)

    if not usable:
        raise SystemExit(f"no amd64 download for {name}")
    usable.sort(key=rank)
    return usable[0]


def resolve_cdn(api_url: str) -> str:
    """Follow the API redirect and return the CDN URL, without downloading the snap."""
    last = "no attempt"
    for fam in families():
        result = _curl(
            [
                "-fsS", "-L", "-I", "-o", "/dev/null",
                "--connect-timeout", "20", "--max-time", "60",
                "-w", "%{url_effective}",
                "-A", "yarmiplaytv-snap-fetch",
            ],
            api_url,
            fam,
        )
        url = (result.stdout or "").strip()
        if result.returncode == 0 and url.startswith("https://") and "api.snapcraft.io" not in urllib.parse.urlparse(url).netloc:
            return url
        last = (result.stderr or url or f"exit {result.returncode}").strip()
        print(f"  redirect {fam} failed: {last}", flush=True)
    raise SystemExit(f"could not resolve a CDN url for {api_url}: {last}")


def describe(entry: dict) -> dict:
    download = entry["download"]
    api_url = download["url"]
    cdn = resolve_cdn(api_url)
    expiry = token_expiry(cdn)
    host = urllib.parse.urlparse(cdn).netloc
    left = "" if expiry is None else f", token {max(0, int(expiry - time.time()))}s left"
    print(f"  rev {entry.get('revision')} {download.get('size')} bytes from {host}{left}", flush=True)
    return {
        "name": entry.get("_name"),
        "revision": entry.get("revision"),
        "size": download.get("size"),
        "sha3_384": download.get("sha3-384"),
        "expires_at": expiry,
        "url": cdn,
    }


def resolve_all() -> list[dict]:
    found = []
    for name in NAMES:
        print(f"resolve {name}", flush=True)
        info = fetch_json(name)
        entry = pick(info, name)
        entry = dict(entry)
        entry["_name"] = name
        found.append(describe(entry))
    return found


def write_manifest(path: Path) -> None:
    ttl = min_ttl()
    for round_ in range(1, 4):
        snaps = resolve_all()
        wait = max(seconds_until_fresh(item["expires_at"], time.time(), ttl) for item in snaps)
        if wait == 0:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(json.dumps({"snaps": snaps}, indent=2) + "\n", encoding="utf-8")
            print(f"wrote {path}", flush=True)
            return
        print(f"CDN token expires inside {ttl}s (round {round_}); waiting {wait}s for a fresh one", flush=True)
        time.sleep(wait)
    raise SystemExit("could not get CDN urls that stay valid long enough to download")


def speed_args() -> list[str]:
    return [
        "--speed-limit", os.environ.get("SNAP_CURL_SPEED_LIMIT", "20000"),
        "--speed-time", os.environ.get("SNAP_CURL_SPEED_TIME", "30"),
    ]


def download_url(url: str, dest: Path) -> None:
    """Download with resume. A stalled socket fails this attempt instead of waiting forever."""
    partial = dest.with_suffix(dest.suffix + ".partial")
    last = "no attempt"
    for fam in families():
        for attempt in range(1, 4):
            result = subprocess.run(
                [
                    "curl", "-fL", fam,
                    "--retry", "6", "--retry-all-errors", "--retry-delay", "3",
                    "--connect-timeout", "20",
                    *speed_args(),
                    "-C", "-",
                    "-o", str(partial),
                    "-A", "yarmiplaytv-snap-fetch",
                    "-w", "  %{size_download} bytes in %{time_total}s\n",
                    url,
                ],
                check=False,
            )
            if result.returncode == 0 and partial.is_file() and partial.stat().st_size > 0:
                partial.replace(dest)
                return
            last = f"{fam} exit {result.returncode}"
            print(f"  download {dest.name} {last} (attempt {attempt})", flush=True)
            time.sleep(2 * attempt)
        partial.unlink(missing_ok=True)
    raise SystemExit(f"could not download {dest.name}: {last}")


def sha3_384(path: Path) -> str:
    hasher = hashlib.sha3_384()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            hasher.update(chunk)
    return hasher.hexdigest()


def pull_one(item: dict, out: Path) -> None:
    name = item["name"]
    dest = out / f"{name}.snap"
    expiry = item.get("expires_at")
    if isinstance(expiry, int) and expiry <= int(time.time()):
        raise SystemExit(f"{name} CDN url expired before the download started")
    print(f"pull {name}", flush=True)
    download_url(item["url"], dest)
    got_size = dest.stat().st_size
    size = item.get("size")
    if isinstance(size, int) and got_size != size:
        dest.unlink(missing_ok=True)
        raise SystemExit(f"{name} size {got_size} != {size}")
    digest = item.get("sha3_384")
    if digest:
        got = sha3_384(dest)
        if got != digest:
            dest.unlink(missing_ok=True)
            raise SystemExit(f"checksum mismatch for {name}")
    print(f"  wrote {dest.name} ({dest.stat().st_size} bytes)", flush=True)


def pull(manifest: Path, out: Path) -> None:
    data = json.loads(manifest.read_text(encoding="utf-8"))
    snaps = data.get("snaps") or []
    if len(snaps) != len(NAMES) or [item.get("name") for item in snaps] != NAMES:
        raise SystemExit(f"{manifest} does not list {', '.join(NAMES)}")
    out.mkdir(parents=True, exist_ok=True)
    workers = min(3, len(snaps))
    with ThreadPoolExecutor(max_workers=workers) as pool:
        list(pool.map(lambda item: pull_one(item, out), snaps))


def fetch_files(out: Path) -> None:
    """Download the snaps on a machine that can open the API (local builds, or the image fallback)."""
    for item in resolve_all():
        pull_one(item, out)


def main(argv: list[str]) -> None:
    if len(argv) < 2:
        raise SystemExit("usage: snap_cdn.py manifest|pull|fetch ...")
    cmd = argv[1]
    if cmd == "manifest":
        if len(argv) != 3:
            raise SystemExit("usage: snap_cdn.py manifest OUT.json")
        write_manifest(Path(argv[2]))
    elif cmd == "pull":
        if len(argv) != 4:
            raise SystemExit("usage: snap_cdn.py pull MANIFEST.json OUT_DIR")
        pull(Path(argv[2]), Path(argv[3]))
    elif cmd == "fetch":
        if len(argv) != 3:
            raise SystemExit("usage: snap_cdn.py fetch OUT_DIR")
        fetch_files(Path(argv[2]))
    else:
        raise SystemExit(f"unknown command {cmd}")


if __name__ == "__main__":
    main(sys.argv)
