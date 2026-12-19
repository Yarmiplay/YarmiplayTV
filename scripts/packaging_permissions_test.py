#!/usr/bin/env python3
"""SteamOS / Flatpak / Snap must be allowed to play, talk, and read gamepads."""
from __future__ import annotations

import os
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def read(rel: str) -> str:
    with open(os.path.join(ROOT, rel), encoding="utf-8") as f:
        return f.read()


class PackagingPermissionsTest(unittest.TestCase):
    def test_flatpak_allows_playback_voice_gpu_display_and_gamepads(self):
        text = read("packaging/flatpak/com.yarmiplay.TV.yml")
        for arg in (
            "--share=network",
            "--share=ipc",
            "--socket=wayland",
            "--socket=x11",
            "--socket=fallback-x11",
            "--device=dri",
            "--device=all",
            "--socket=pulseaudio",
            "--filesystem=/run/media:ro",
        ):
            self.assertIn(arg, text, arg)

    def test_snap_allows_playback_voice_gpu_display_and_gamepads(self):
        text = read("snap/snapcraft.yaml")
        for plug in (
            "network",
            "opengl",
            "audio-playback",
            "audio-record",
            "joystick",
            "x11",
            "wayland",
        ):
            self.assertRegex(text, rf"(?m)^\s+- {plug}\s*$")

    def test_appimage_entry_does_not_probe_or_wait_on_devices(self):
        text = read("packaging/linux/AppRun")
        self.assertIn("never probes devices", text)
        self.assertNotRegex(text, r"(?m)^[^#]*\b(ls|cat|test|sleep)\b")
        self.assertIn("GAMESCOPE_WAYLAND_DISPLAY", text)
        self.assertIn('exec "$APPDIR/usr/bin/YarmiplayTV"', text)


if __name__ == "__main__":
    unittest.main()
