#!/usr/bin/env python3
"""Policy tests for scripts/play_upload.py. No Play API and no network.

  python3 scripts/play_upload_test.py
"""
from __future__ import annotations

import contextlib
import io
import os
import stat
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import play_upload  # noqa: E402


ROOT = Path(__file__).resolve().parents[1]
GROUP = "google-play-com.yarmiplaytv"
DELETED = "::error::This Edit has been deleted."
DRAFT_APP = "Only releases with status draft may be created on draft app."
ALREADY = "Version code 30710 has already been used."


class ClassifyTest(unittest.TestCase):
    def test_deleted_edit_is_retryable(self):
        for log in (
            DELETED,
            "##[error]This Edit has been deleted.",
            "This Edit has been deleted.",
            "Error: The edit has been deleted.",
            "socket hang up",
            "Request failed with status code 503",
            "Play upload timed out",
            "",
        ):
            self.assertEqual(play_upload.classify(log), "retryable", log)

    def test_draft_app_refusal(self):
        for log in (
            DRAFT_APP,
            f"::error::{DRAFT_APP}",
            "rolloutNotPermittedOnDraftApp: Only releases with status draft may be created on draft app.",
        ):
            self.assertEqual(play_upload.classify(log), "draft_only", log)

    def test_version_already_used(self):
        for log in (
            ALREADY,
            "APK specifies a version code that has already been used.",
            "A bundle with the same version code already exists.",
        ):
            self.assertEqual(play_upload.classify(log), "already_used", log)

    def test_permission_and_config_are_fatal(self):
        for log in (
            "The caller does not have permission",
            "Invalid status provided! Must be one of 'completed', 'inProgress', 'halted', 'draft'.",
            "Unable to find any release file matching bundle/*.aab",
        ):
            self.assertEqual(play_upload.classify(log), "fatal", log)

    def test_deleted_edit_is_not_a_draft_refusal(self):
        self.assertNotEqual(play_upload.classify(DELETED), "draft_only")
        self.assertEqual(play_upload.decide("completed", "retryable", attempt=1, max_attempts=3), "retry")
        self.assertEqual(play_upload.decide("completed", "retryable", attempt=3, max_attempts=3), "fail")
        self.assertEqual(play_upload.decide("completed", "draft_only", attempt=1, max_attempts=3), "draft")
        self.assertEqual(play_upload.decide("draft", "draft_only", attempt=1, max_attempts=3), "fail")
        self.assertEqual(play_upload.decide("completed", "fatal", attempt=1, max_attempts=3), "fail")
        self.assertEqual(play_upload.decide("completed", "already_used", attempt=1, max_attempts=3), "success")


class UploadPolicyTest(unittest.TestCase):
    def test_deleted_edit_retries_completed_and_does_not_draft(self):
        calls = []

        def run(status):
            calls.append(status)
            if len(calls) == 1:
                return 1, DELETED
            return 0, "Successfully committed 1"

        code = play_upload.upload_with_retries(run, "completed", max_attempts=3, sleep=lambda _s: None)
        self.assertEqual(code, 0)
        self.assertEqual(calls, ["completed", "completed"])

    def test_repeated_deleted_edit_fails_without_a_draft(self):
        calls = []

        def run(status):
            calls.append(status)
            return 1, "##[error]This Edit has been deleted."

        code = play_upload.upload_with_retries(run, "completed", max_attempts=3, sleep=lambda _s: None)
        self.assertEqual(code, 1)
        self.assertEqual(calls, ["completed", "completed", "completed"])

    def test_draft_only_when_play_refuses_a_rolled_out_release(self):
        calls = []

        def run(status):
            calls.append(status)
            if status == "completed":
                return 1, DRAFT_APP
            return 0, "Successfully committed 1"

        code = play_upload.upload_with_retries(run, "completed", max_attempts=3, sleep=lambda _s: None)
        self.assertEqual(code, 0)
        self.assertEqual(calls, ["completed", "draft"])

    def test_forced_draft_status_is_not_rewritten(self):
        calls = []

        def run(status):
            calls.append(status)
            return 0, "ok"

        code = play_upload.upload_with_retries(run, "draft", max_attempts=3, sleep=lambda _s: None)
        self.assertEqual(code, 0)
        self.assertEqual(calls, ["draft"])

    def test_version_already_used_keeps_the_existing_release(self):
        calls = []

        def run(status):
            calls.append(status)
            return 1, ALREADY

        code = play_upload.upload_with_retries(run, "completed", max_attempts=3, sleep=lambda _s: None)
        self.assertEqual(code, 0)
        self.assertEqual(calls, ["completed"])

    def test_permission_error_does_not_retry_or_draft(self):
        calls = []

        def run(status):
            calls.append(status)
            return 1, "The caller does not have permission"

        code = play_upload.upload_with_retries(run, "completed", max_attempts=3, sleep=lambda _s: None)
        self.assertEqual(code, 1)
        self.assertEqual(calls, ["completed"])

    def test_draft_collision_retries_draft_and_does_not_loop(self):
        calls = []

        def run(status):
            calls.append(status)
            if status == "completed":
                return 1, DRAFT_APP
            return 1, DELETED

        code = play_upload.upload_with_retries(run, "completed", max_attempts=3, sleep=lambda _s: None)
        self.assertEqual(code, 1)
        self.assertEqual(calls, ["completed", "draft", "draft", "draft"])

    def test_failure_annotation_redacts_the_service_account(self):
        secret = "super-secret-key"

        def run(status):
            return 1, f"::error::upload failed {secret}"

        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            code = play_upload.upload_with_retries(
                run, "completed", max_attempts=1, sleep=lambda _s: None, secret=secret
            )
        self.assertEqual(code, 1)
        text = buf.getvalue()
        self.assertNotIn(secret, text)
        self.assertIn("***", text)

    def test_display_log_redacts_the_service_account_and_does_not_reemit_errors(self):
        secret = '{"private_key": "super-secret-key"}'
        shown = play_upload.display_log(
            f"body {secret}\n::error::This Edit has been deleted.\n"
            "-----BEGIN PRIVATE KEY-----\nline\n-----END PRIVATE KEY-----\n",
            secret,
        )
        self.assertNotIn("super-secret-key", shown)
        self.assertNotIn("::error::", shown)
        self.assertNotIn("BEGIN PRIVATE KEY", shown)
        self.assertIn("error: This Edit has been deleted.", shown)


class RunActionTest(unittest.TestCase):
    def test_status_is_passed_to_the_action_and_the_key_stays_off_the_command_line(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "lib").mkdir()
            (root / "lib" / "index.js").write_text("unused\n", encoding="utf-8")
            fake = root / "fake-node"
            fake.write_text(
                "#!/bin/sh\n"
                "printf 'status=%s\\n' \"$INPUT_STATUS\"\n"
                "printf 'track=%s\\n' \"$INPUT_TRACK\"\n"
                "printf 'priority=%s\\n' \"$INPUT_INAPPUPDATEPRIORITY\"\n"
                "printf 'review=%s\\n' \"$INPUT_CHANGESNOTSENTFORREVIEW\"\n"
                "printf 'package=%s\\n' \"$INPUT_PACKAGENAME\"\n"
                "printf 'files=%s\\n' \"$INPUT_RELEASEFILES\"\n"
                "case \" $* \" in *super-secret-key*) echo LEAKED_ARGV;; esac\n"
                "exit 1\n",
                encoding="utf-8",
            )
            fake.chmod(fake.stat().st_mode | stat.S_IEXEC)
            keys = (
                "PLAY_UPLOAD_ACTION",
                "PLAY_UPLOAD_NODE",
                "PLAY_SERVICE_ACCOUNT_JSON",
                "PLAY_TRACK",
                "PLAY_RELEASE_FILES",
            )
            saved = {key: os.environ.get(key) for key in keys}
            os.environ["PLAY_UPLOAD_ACTION"] = str(root)
            os.environ["PLAY_UPLOAD_NODE"] = str(fake)
            os.environ["PLAY_SERVICE_ACCOUNT_JSON"] = "super-secret-key"
            os.environ["PLAY_TRACK"] = "alpha"
            os.environ.pop("PLAY_RELEASE_FILES", None)
            try:
                code, log = play_upload.run_action("completed")
            finally:
                for key, value in saved.items():
                    if value is None:
                        os.environ.pop(key, None)
                    else:
                        os.environ[key] = value
        self.assertEqual(code, 1)
        self.assertIn("status=completed", log)
        self.assertIn("track=alpha", log)
        self.assertIn("priority=0", log)
        self.assertIn("review=false", log)
        self.assertIn("package=com.yarmiplaytv", log)
        self.assertIn("files=bundle/*.aab", log)
        self.assertNotIn("LEAKED_ARGV", log)
        self.assertNotIn("super-secret-key", log)


class WorkflowLockTest(unittest.TestCase):
    def test_play_jobs_share_one_concurrency_group(self):
        release = (ROOT / ".github/workflows/release.yml").read_text(encoding="utf-8")
        status = (ROOT / ".github/workflows/play-tracks-status.yml").read_text(encoding="utf-8")
        for name, text in (("release", release), ("play-tracks-status", status)):
            self.assertIn(f"group: {GROUP}", text, name)
            self.assertIn("cancel-in-progress: false", text, name)
            self.assertIn("queue: max", text, name)
        self.assertIn("scripts/play_upload.py", release)
        # The old step uploaded a draft on any failure of the first step.
        self.assertNotIn("status: draft", release)


if __name__ == "__main__":
    unittest.main()
