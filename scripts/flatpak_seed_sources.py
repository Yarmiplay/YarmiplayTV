#!/usr/bin/env python3
"""
Fill flatpak-builder's download cache from a manifest before it fetches sources itself.

flatpak-builder requests every file and archive at once and fails the whole module on HTTP 429.
Maven Central then keeps refusing the jar that was left, and retrying the builder asks again
immediately, which never waits out the limit. This writes each source to

  <state-dir>/downloads/<sha256>/<name>

and leaves a file that is already there. flatpak-builder does not download a source whose cache
file exists. The name is the URL's basename for a file source (dest-filename is only the name
inside the build dir) and dest-filename, when set, for an archive.

  python3 scripts/flatpak_seed_sources.py packaging/flatpak/com.yarmiplay.TV.yml .flatpak-builder

One request is in flight per host, with a gap between them. A 429 or 503 waits for Retry-After
and at least an increasing backoff. Standard library only.
"""
from __future__ import annotations

import email.utils
import hashlib
import json
import os
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from pathlib import Path

USER_AGENT = "YarmiplayTV-flatpak-seed"
HOST_GAP = 0.25
MAX_ATTEMPTS = 8
BACKOFF_START = 5
BACKOFF_CAP = 180
TIMEOUT = 300
WORKERS = 4
RETRYABLE = {429, 503}


def unquote(value):
    value = value.strip()
    if len(value) >= 2 and value[0] == value[-1] and value[0] in "'\"":
        return value[1:-1]
    return value


def parse_manifest(text):
    """Archive and file sources, plus JSON source lists named in the manifest (gradle-sources.json)."""
    sources = []
    includes = []
    current = None
    current_indent = None
    mirror_indent = None
    for raw in text.splitlines():
        if not raw.strip() or raw.lstrip().startswith("#"):
            continue
        indent = len(raw) - len(raw.lstrip(" "))
        line = raw.strip()
        if current is not None and indent <= current_indent:
            sources.append(current)
            current = None
            mirror_indent = None
        if line.startswith("- type:"):
            kind = unquote(line.split(":", 1)[1])
            if kind in ("archive", "file"):
                current = {"type": kind, "mirrors": []}
                current_indent = indent
            continue
        if current is None:
            if line.startswith("- ") and ":" not in line:
                item = unquote(line[2:].strip())
                if item.endswith(".json"):
                    includes.append(item)
            continue
        if mirror_indent is not None:
            if indent > mirror_indent and line.startswith("- "):
                current["mirrors"].append(unquote(line[2:]))
                continue
            mirror_indent = None
        if ":" not in line:
            continue
        key, value = line.split(":", 1)
        key = key.strip()
        value = value.strip()
        if key == "mirror-urls" and not value:
            mirror_indent = indent
        elif key in ("url", "sha256", "dest-filename") and value:
            current[key] = unquote(value)
    if current is not None:
        sources.append(current)
    return sources, includes


def load_json_sources(path):
    with open(path, encoding="utf-8") as handle:
        data = json.load(handle)
    if not isinstance(data, list):
        raise RuntimeError(f"{path} is not a list of sources")
    sources = []
    for item in data:
        if not isinstance(item, dict) or item.get("type") not in ("archive", "file"):
            continue
        url = item.get("url")
        sha = item.get("sha256")
        if not url or not sha:
            continue
        sources.append({
            "type": item["type"],
            "url": url,
            "sha256": sha,
            "dest-filename": item.get("dest-filename"),
            "mirrors": list(item.get("mirror-urls") or []),
        })
    return sources


def cache_name(source):
    """The filename flatpak-builder looks up under downloads/<sha256>/."""
    if source["type"] == "archive" and source.get("dest-filename"):
        return source["dest-filename"]
    name = urllib.parse.urlparse(source["url"]).path.rstrip("/").rsplit("/", 1)[-1]
    if not name:
        raise RuntimeError(f"no filename in {source['url']}")
    return name


def cache_path(state_dir, source):
    sha = source["sha256"]
    if len(sha) != 64 or any(c not in "0123456789abcdef" for c in sha):
        raise RuntimeError(f"sha256 is not 64 hex chars for {source['url']}")
    return Path(state_dir) / "downloads" / sha / cache_name(source)


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        while chunk := handle.read(1 << 20):
            digest.update(chunk)
    return digest.hexdigest()


def retry_after_seconds(headers, now=None):
    raw = headers.get("Retry-After") or headers.get("retry-after")
    if not raw:
        return None
    raw = raw.strip()
    if raw.isdigit():
        return int(raw)
    parsed = email.utils.parsedate_to_datetime(raw)
    if parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=timezone.utc)
    moment = now or datetime.now(timezone.utc)
    return max(0, int((parsed - moment).total_seconds()))


def wait_seconds(headers, attempt, start=BACKOFF_START, cap=BACKOFF_CAP):
    """How long to wait after attempt (1-based). Never shorter than the growing backoff, and not
    shorter than Retry-After when the server sends one. Capped so one jar cannot stall the job."""
    backoff = min(cap, start * 2 ** (attempt - 1))
    hinted = retry_after_seconds(headers)
    if hinted is None:
        return backoff
    return min(cap, max(backoff, hinted))


class HostGate:
    """One download at a time for each host, and a gap before the next one starts."""

    def __init__(self, gap):
        self.gap = gap
        self._cv = threading.Condition()
        self._busy = set()
        self._next = {}

    def acquire(self, host):
        with self._cv:
            while host in self._busy:
                self._cv.wait()
            self._busy.add(host)
            delay = self._next.get(host, 0) - time.monotonic()
        if delay > 0:
            time.sleep(delay)

    def release(self, host):
        with self._cv:
            self._busy.discard(host)
            self._next[host] = time.monotonic() + self.gap
            self._cv.notify_all()


def try_get(url, dest, timeout):
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            with open(dest, "wb") as handle:
                while chunk := response.read(1 << 20):
                    handle.write(chunk)
            return response.status, dict(response.headers.items())
    except urllib.error.HTTPError as error:
        headers = dict(error.headers.items()) if error.headers else {}
        return error.code, headers
    except (urllib.error.URLError, TimeoutError, ConnectionError, OSError) as error:
        return None, {"error": str(error)}


def fetch(source, dest, gate, wait_for=wait_seconds, timeout=TIMEOUT):
    urls = [source["url"], *source["mirrors"]]
    host = urllib.parse.urlparse(urls[0]).hostname or ""
    gate.acquire(host)
    try:
        last = "no response"
        for attempt in range(1, MAX_ATTEMPTS + 1):
            rate_headers = None
            hard = []
            for url in urls:
                status, headers = try_get(url, dest, timeout)
                if status == 200:
                    return
                if status in RETRYABLE or status is None:
                    rate_headers = headers
                    last = f"HTTP {status}" if status else headers.get("error", "network error")
                    if status in RETRYABLE:
                        break
                    continue
                hard.append(f"HTTP {status} for {url}")
            if rate_headers is None:
                raise RuntimeError(f"{cache_name(source)}: {'; '.join(hard) or last}")
            if attempt == MAX_ATTEMPTS:
                raise RuntimeError(f"{cache_name(source)}: {last} from {host}")
            delay = wait_for(rate_headers, attempt)
            print(
                f"flatpak_seed_sources.py: {last} from {host}; waiting {delay}s "
                f"(attempt {attempt} of {MAX_ATTEMPTS})",
                flush=True,
            )
            time.sleep(delay)
            last = f"{last} from {host}"
    finally:
        gate.release(host)


def sources_of(manifest):
    manifest = Path(manifest)
    text = manifest.read_text(encoding="utf-8")
    sources, includes = parse_manifest(text)
    for name in includes:
        included = manifest.parent / name
        if not included.is_file():
            raise RuntimeError(f"missing source list {included}")
        sources.extend(load_json_sources(included))
    incomplete = [source["url"] for source in sources if "url" not in source or "sha256" not in source]
    if incomplete:
        raise RuntimeError("source missing url or sha256: " + ", ".join(incomplete))
    return sources


def seed(sources, state_dir, gate=None, workers=WORKERS, wait_for=wait_seconds, timeout=TIMEOUT):
    state = Path(state_dir)
    gate = gate or HostGate(HOST_GAP)
    counts = {"cached": 0, "fetched": 0}
    errors = []
    lock = threading.Lock()

    def one(source):
        path = cache_path(state, source)
        if path.is_file() and sha256_of(path) == source["sha256"]:
            with lock:
                counts["cached"] += 1
            return
        path.parent.mkdir(parents=True, exist_ok=True)
        temporary = None
        try:
            handle = tempfile.NamedTemporaryFile(delete=False, dir=path.parent, prefix=".part-")
            temporary = Path(handle.name)
            handle.close()
            fetch(source, temporary, gate, wait_for=wait_for, timeout=timeout)
            got = sha256_of(temporary)
            if got != source["sha256"]:
                raise RuntimeError(f"{cache_name(source)}: sha256 {got} != {source['sha256']}")
            os.replace(temporary, path)
            temporary = None
            print(f"flatpak_seed_sources.py: {path.relative_to(state)}", flush=True)
            with lock:
                counts["fetched"] += 1
        except Exception as error:
            with lock:
                errors.append(str(error))
        finally:
            if temporary is not None:
                temporary.unlink(missing_ok=True)

    with ThreadPoolExecutor(max_workers=workers) as pool:
        list(pool.map(one, sources))
    if errors:
        raise RuntimeError("failed to download sources:\n  " + "\n  ".join(errors))
    print(
        f"flatpak_seed_sources.py: {counts['fetched']} downloaded, "
        f"{counts['cached']} already in {state / 'downloads'}",
        flush=True,
    )
    return counts


def main(argv):
    if len(argv) != 3:
        sys.exit(__doc__)
    manifest, state_dir = argv[1:]
    try:
        seed(sources_of(manifest), state_dir)
    except RuntimeError as error:
        sys.exit(f"flatpak_seed_sources.py: {error}")


def self_test():
    """Local server: a 429, no overlapping requests to one host, and the cache names the builder uses."""
    from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

    body = b"seed-bytes"
    digest = hashlib.sha256(body).hexdigest()
    state = {"hits": 0, "inflight": 0, "max_inflight": 0, "lock": threading.Lock()}

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            with state["lock"]:
                state["inflight"] += 1
                state["max_inflight"] = max(state["max_inflight"], state["inflight"])
            try:
                if self.path == "/rate.jar":
                    state["hits"] += 1
                    if state["hits"] == 1:
                        self.send_response(429)
                        self.send_header("Retry-After", "1")
                        self.end_headers()
                        return
                if self.path in ("/rate.jar", "/other.bin", "/mirror.jar"):
                    payload = body
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)
                    return
                self.send_response(404)
                self.end_headers()
            finally:
                with state["lock"]:
                    state["inflight"] -= 1

        def log_message(self, format, *args):
            return

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    port = server.server_address[1]
    base = f"http://127.0.0.1:{port}"
    root = Path(tempfile.mkdtemp())
    try:
        manifest = root / "app.yml"
        manifest.write_text(
            "\n".join([
                "modules:",
                "  - name: demo",
                "    sources:",
                "      - type: file",
                "        url: " + base + "/rate.jar",
                "        sha256: " + digest,
                "        dest-filename: renamed.jar",
                "      - type: archive",
                "        url: " + base + "/missing.jar",
                "        mirror-urls:",
                "          - " + base + "/mirror.jar",
                "        sha256: " + digest,
                "        dest-filename: renamed.tar.gz",
                "      - sources.json",
            ]) + "\n",
            encoding="utf-8",
        )
        (root / "sources.json").write_text(json.dumps([
            {"type": "file", "url": base + "/other.bin", "sha256": digest, "dest-filename": "other.bin"},
        ]), encoding="utf-8")
        parsed, includes = parse_manifest(manifest.read_text(encoding="utf-8"))
        assert includes == ["sources.json"], includes
        assert cache_name(parsed[0]) == "rate.jar", cache_name(parsed[0])
        assert cache_name(parsed[1]) == "renamed.tar.gz", cache_name(parsed[1])
        assert parsed[1]["mirrors"] == [base + "/mirror.jar"], parsed[1]["mirrors"]

        when = datetime(2026, 1, 1, tzinfo=timezone.utc)
        assert retry_after_seconds({"Retry-After": "12"}, now=when) == 12
        assert retry_after_seconds({"Retry-After": "Thu, 01 Jan 2026 00:00:30 GMT"}, now=when) == 30
        assert wait_seconds({"Retry-After": "1"}, 1, start=5) == 5
        assert wait_seconds({"Retry-After": "90"}, 1, start=5) == 90
        assert wait_seconds({}, 3, start=5, cap=180) == 20

        fast = lambda headers, attempt, start=0, cap=2: wait_seconds(headers, attempt, start=start, cap=cap)
        counts = seed(sources_of(manifest), root / "state", gate=HostGate(0), workers=4, wait_for=fast, timeout=10)
        assert counts == {"cached": 0, "fetched": 3}, counts
        assert state["max_inflight"] == 1, state["max_inflight"]
        assert state["hits"] == 2
        cached = seed(sources_of(manifest), root / "state", gate=HostGate(0), workers=4, wait_for=fast, timeout=10)
        assert cached == {"cached": 3, "fetched": 0}, cached
        assert (root / "state" / "downloads" / digest / "rate.jar").is_file()
        assert (root / "state" / "downloads" / digest / "renamed.tar.gz").is_file()
        assert not (root / "state" / "downloads" / digest / "renamed.jar").exists()

        real = Path(__file__).resolve().parents[1] / "packaging" / "flatpak" / "com.yarmiplay.TV.yml"
        archives, listed = parse_manifest(real.read_text(encoding="utf-8"))
        urls = {source["url"] for source in archives}
        assert "https://ffmpeg.org/releases/ffmpeg-9.1.tar.xz" in urls
        assert "https://services.gradle.org/distributions/gradle-8.13-bin.zip" in urls
        assert "https://github.com/haasn/libplacebo/archive/refs/tags/v7.387.0.tar.gz" in urls
        assert len(archives) == 10, len(archives)
        assert listed == ["gradle-sources.json"], listed
    finally:
        server.shutdown()
        thread.join(timeout=5)
    print("flatpak_seed_sources.py: self-test passed")


if __name__ == "__main__":
    if len(sys.argv) == 2 and sys.argv[1] == "--self-test":
        self_test()
    else:
        main(sys.argv)
