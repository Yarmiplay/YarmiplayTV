#!/usr/bin/env python3
"""Unit tests for the download page's Linux / AppImage / Steam Deck copy."""
from __future__ import annotations

import os
import tempfile
import unittest

import download_site


class DownloadSiteLinuxTest(unittest.TestCase):
    def test_appimage_is_a_linux_download_and_update_package(self):
        self.assertEqual((("linux",), "Steam Deck / Linux (AppImage)"), download_site.EXTENSIONS[".appimage"])
        self.assertIn(".appimage", download_site.UPDATE_PACKAGES["linux"])
        self.assertEqual((".appimage",), download_site.UPDATE_PACKAGES["linux-appimage"])

    def test_linux_steps_include_steam_deck_appimage_guidance(self):
        linux = next(p for p in download_site.platforms("https://tv.yarmiplay.com/a") if p.key == "linux")
        text = " ".join(linux.steps)
        self.assertIn("AppImage", text)
        self.assertIn("Steam Deck", text)
        self.assertIn("chmod +x", text)
        self.assertNotIn("Twitch", text)
        self.assertNotIn("YouTube", text)

    def test_site_copies_an_appimage_under_a_stable_name(self):
        with tempfile.TemporaryDirectory() as tmp:
            dist = os.path.join(tmp, "dist")
            out = os.path.join(tmp, "site")
            os.makedirs(dist)
            image = os.path.join(dist, "YarmiplayTV-3.7.15-x86_64.AppImage")
            with open(image, "wb") as f:
                f.write(b"appimage")
            download_site.build(dist, out, "3.7.15", None, "3.7.15")
            self.assertTrue(os.path.isfile(os.path.join(out, "YarmiplayTV.AppImage")))
            with open(os.path.join(out, "index.html"), encoding="utf-8") as f:
                page = f.read()
            self.assertIn("YarmiplayTV.AppImage", page)
            self.assertIn("Steam Deck", page)
            for src, text in download_site.SHOTS:
                self.assertTrue(os.path.isfile(os.path.join(out, *src.split("/"))), src)
                self.assertIn(f'src="{src}" alt="{text}"', page)
            with open(os.path.join(out, "version.json"), encoding="utf-8") as f:
                manifest = f.read()
            self.assertIn("linux-appimage", manifest)
            self.assertIn("YarmiplayTV.AppImage", manifest)

    def test_a_page_without_pictures_has_no_section_for_them(self):
        self.assertNotIn("See it in action", download_site.render_page({}, "3.7.15", "today"))


if __name__ == "__main__":
    unittest.main()
