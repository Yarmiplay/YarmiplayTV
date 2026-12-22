#!/usr/bin/env python3
"""The CDN manifest logic, without the Snap Store."""
from __future__ import annotations

import hashlib
import http.server
import json
import os
import subprocess
import sys
import threading
import unittest
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import snap_cdn  # noqa: E402


class SnapCdnTest(unittest.TestCase):
    def test_pick_prefers_amd64_stable_latest(self):
        info = {
            "channel-map": [
                self.entry("all", "stable", "latest", "https://example/all"),
                self.entry("amd64", "edge", "latest", "https://example/edge"),
                self.entry("amd64", "stable", "latest", "https://example/stable"),
            ]
        }
        self.assertEqual(snap_cdn.pick(info, "core24")["download"]["url"], "https://example/stable")

    def test_token_expiry_and_freshness(self):
        url = "https://cdn.example/core24.snap?token=1797908400_abcd"
        self.assertEqual(snap_cdn.token_expiry(url), 1797908400)
        self.assertEqual(snap_cdn.token_expiry("https://cdn.example/core24.snap"), None)
        self.assertEqual(snap_cdn.seconds_until_fresh(2000, 1000, 1200), 1015)
        self.assertEqual(snap_cdn.seconds_until_fresh(5000, 1000, 1200), 0)
        self.assertEqual(snap_cdn.seconds_until_fresh(None, 1000, 1200), 0)

    def test_pull_checks_the_file_and_survives_a_stalled_socket(self):
        payload = b"snap-bytes" * 3000
        digest = hashlib.sha3_384(payload).hexdigest()
        state = {"stalls": 0}

        class Handler(http.server.BaseHTTPRequestHandler):
            def _body(self):
                return payload

            def do_HEAD(self):  # noqa: N802
                body = self._body()
                self.send_response(200)
                self.send_header("Content-Length", str(len(body)))
                self.send_header("Accept-Ranges", "bytes")
                self.end_headers()

            def do_GET(self):  # noqa: N802
                body = self._body()
                ranged = self.headers.get("Range")
                # The first un-ranged read of /stall goes quiet, so the client must give up and retry.
                if self.path.startswith("/stall") and state["stalls"] == 0 and not ranged:
                    state["stalls"] += 1
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(body)))
                    self.send_header("Accept-Ranges", "bytes")
                    self.end_headers()
                    self.wfile.write(body[:10])
                    time_sleep(3)
                    return
                if self.path.startswith("/stall"):
                    state["stalls"] += 1
                start = 0
                end = len(body) - 1
                status = 200
                if ranged and ranged.startswith("bytes="):
                    spec = ranged.split("=", 1)[1]
                    a, b = spec.split("-", 1)
                    start = int(a or 0)
                    end = int(b) if b else len(body) - 1
                    status = 206
                chunk = body[start:end + 1]
                self.send_response(status)
                self.send_header("Content-Length", str(len(chunk)))
                self.send_header("Accept-Ranges", "bytes")
                if status == 206:
                    self.send_header("Content-Range", f"bytes {start}-{end}/{len(body)}")
                self.end_headers()
                self.wfile.write(chunk)

            def log_message(self, fmt, *args):
                return

        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        port = server.server_address[1]
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(server.shutdown)
        out = Path(self.id().split(".")[-1])
        # unittest id is long; use a temp dir under the system temp via TemporaryDirectory
        import tempfile
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        dest = Path(tmp.name)
        manifest = dest / "manifest.json"
        manifest.write_text(json.dumps({
            "snaps": [
                {"name": "bare", "revision": 1, "size": len(payload), "sha3_384": digest, "expires_at": None,
                 "url": f"http://127.0.0.1:{port}/stall"},
                *[{"name": name, "revision": 1, "size": len(payload), "sha3_384": digest, "expires_at": None,
                   "url": f"http://127.0.0.1:{port}/{name}"} for name in snap_cdn.NAMES[1:]],
            ]
        }), encoding="utf-8")
        env = os.environ.copy()
        env["SNAP_CURL_SPEED_LIMIT"] = "100000"
        env["SNAP_CURL_SPEED_TIME"] = "1"
        env["STORE_CURL_FLAGS"] = "-4"
        subprocess.run(
            [sys.executable, str(Path(snap_cdn.__file__)), "pull", str(manifest), str(dest / "snaps")],
            check=True,
            env=env,
        )
        self.assertGreaterEqual(state["stalls"], 1)
        for name in snap_cdn.NAMES:
            self.assertEqual((dest / "snaps" / f"{name}.snap").read_bytes(), payload)

        chunked = dest / "chunked.bin"
        env["CURL_SPEED_LIMIT"] = "100000"
        env["CURL_SPEED_TIME"] = "1"
        env["CURL_CHUNK_BYTES"] = "8000"
        subprocess.run(
            ["bash", str(Path(snap_cdn.__file__).with_name("curl-chunked.sh")),
             f"http://127.0.0.1:{port}/file", str(chunked)],
            check=True,
            env=env,
        )
        self.assertEqual(chunked.read_bytes(), payload)

    @staticmethod
    def entry(arch, risk, track, url):
        return {
            "channel": {"architecture": arch, "risk": risk, "track": track},
            "revision": 1,
            "download": {"url": url, "size": 1, "sha3-384": "abc"},
        }


def time_sleep(seconds: float) -> None:
    import time
    time.sleep(seconds)


if __name__ == "__main__":
    unittest.main()
