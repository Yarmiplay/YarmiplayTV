#!/usr/bin/env python3
"""Upload the release bundle to Google Play, and don't turn a collision into a draft.

Play allows one open edit per app. edits.insert deletes whatever edit is already open, which is
what the Play tracks status workflow does for its read-only snapshot. If that lands in the middle
of an upload, the bundle step fails with "This Edit has been deleted." That is a collision, not
Play refusing a rolled-out release.

This retries the requested status (completed, unless PLAY_RELEASE_STATUS is set). It uploads
status draft only when Play says a draft app will not accept anything else. A version code that
is already on Play is left alone, so retagging a release stays green.

  PLAY_SERVICE_ACCOUNT_JSON=... PLAY_TRACK=alpha PLAY_UPLOAD_ACTION=.play-upload-action \\
    python3 scripts/play_upload.py

The upload itself is r0adkll/upload-google-play (the commit checked out at PLAY_UPLOAD_ACTION).
Invoking its node entry keeps mapping files, native symbols, and the track commit, while this
script can read the error text the action does not expose as an output. Standard library only.
"""
from __future__ import annotations

import os
import re
import subprocess
import sys
import time
from pathlib import Path

PACKAGE_NAME = "com.yarmiplaytv"
ALLOWED_STATUS = {"completed", "draft", "halted", "inProgress"}
DEFAULT_ATTEMPTS = 3
ATTEMPT_TIMEOUT_SECONDS = 10 * 60

# action.yml defaults are not applied when the node entry is executed directly.
_ACTION_DEFAULTS = {
    "INPUT_INAPPUPDATEPRIORITY": "0",
    "INPUT_CHANGESNOTSENTFORREVIEW": "false",
    "INPUT_SERVICEACCOUNTJSON": "",
    "INPUT_RELEASEFILE": "",
    "INPUT_RELEASENAME": "",
    "INPUT_TRACKS": "",
    "INPUT_USERFRACTION": "",
    "INPUT_WHATSNEWDIRECTORY": "",
    "INPUT_EXISTINGEDITID": "",
    "INPUT_VERSIONCODESTORETAIN": "",
}

_PRIVATE_KEY = re.compile(
    r"-----BEGIN [A-Z ]*PRIVATE KEY-----.*?-----END [A-Z ]*PRIVATE KEY-----",
    re.S,
)


def classify(log: str) -> str:
    """Classify a failed upload log.

    already_used: this version code is already committed on Play.
    draft_only: Play refused a rolled-out release because the app is still a draft app.
    fatal: configuration or permission; retrying will not help.
    retryable: a deleted edit, a transport error, or any other upload failure.
    """
    text = log.lower()
    if _already_used(text):
        return "already_used"
    if _draft_only(text):
        return "draft_only"
    if _fatal(text):
        return "fatal"
    return "retryable"


def decide(status: str, outcome: str, attempt: int, max_attempts: int) -> str:
    """What to do after one failed attempt. Returns success, retry, draft, or fail.

    success is the "version code already used" case (the Play release stays as it is).
    draft is only when Play refused a non-draft status. A deleted edit retries `status`
    and then fails; it never selects draft.
    """
    if outcome == "already_used":
        return "success"
    if outcome == "draft_only":
        return "fail" if status == "draft" else "draft"
    if outcome == "fatal" or attempt >= max_attempts:
        return "fail"
    return "retry"


def upload_with_retries(run, requested, *, max_attempts=DEFAULT_ATTEMPTS, sleep=time.sleep, secret=""):
    """Run `run(status) -> (exit_code, log)` until the release is uploaded or the policy says stop.

    Returns 0 when the requested status was committed, when a draft was committed because Play
    refused a rolled-out release, or when Play already has this version code. Returns 1 otherwise.
    """
    if max_attempts < 1:
        max_attempts = 1
    status = requested
    switched_to_draft = False
    while True:
        for attempt in range(1, max_attempts + 1):
            print(f"Play upload attempt {attempt} of {max_attempts} with status {status}", flush=True)
            code, output = run(status)
            shown = display_log(output, secret)
            if shown:
                print(shown, flush=True)
            if code == 0:
                if switched_to_draft:
                    _warn(
                        "Play refused a rolled-out release, so it was uploaded as a draft; "
                        "roll it out in the Play Console"
                    )
                return 0
            outcome = classify(output)
            step = decide(status, outcome, attempt, max_attempts)
            detail = _redact(failure_message(output), secret)
            if step == "success":
                _warn(
                    "Play rejected the upload (version code already used). "
                    "Keeping the existing Play release; signed AAB is still the play-bundle artifact."
                )
                return 0
            if step == "retry":
                wait = min(60, 20 * attempt)
                _warn(
                    f"Play upload with status {status} failed ({detail}). "
                    f"Retrying the same status in {wait}s."
                )
                sleep(wait)
                continue
            if step == "draft":
                if switched_to_draft or status == "draft":
                    _error(f"Play upload with status {status} failed: {detail}")
                    return 1
                print(
                    "Play refused a rolled-out release (it only accepts a draft right now). "
                    "Uploading as a draft.",
                    flush=True,
                )
                switched_to_draft = True
                status = "draft"
                break
            _error(f"Play upload with status {status} failed: {detail}")
            return 1
        else:
            _error(f"Play upload with status {status} failed")
            return 1


def display_log(log: str, secret: str = "") -> str:
    """Action stdout safe to print. Workflow commands are not re-issued, and the key is redacted."""
    if secret:
        log = log.replace(secret, "***")
    log = _PRIVATE_KEY.sub("***", log)
    lines = []
    for line in log.splitlines():
        stripped = line.strip()
        if stripped.startswith("::add-mask::") or stripped.startswith("##[add-mask]"):
            continue
        for prefix, label in (("::error::", "error: "), ("##[error]", "error: "),
                               ("::warning::", "warning: "), ("##[warning]", "warning: ")):
            if stripped.startswith(prefix):
                lines.append(label + stripped[len(prefix):].strip())
                break
        else:
            if stripped.startswith(("::debug::", "::group::", "::endgroup::", "##[group]", "##[endgroup]")):
                continue
            lines.append(line)
    return "\n".join(lines).strip()


def failure_message(log: str) -> str:
    for line in log.splitlines():
        stripped = line.strip()
        for prefix in ("::error::", "##[error]"):
            if stripped.startswith(prefix):
                message = stripped[len(prefix):].strip()
                if message:
                    return _one_line(message)
    for line in reversed(log.splitlines()):
        if line.strip():
            return _one_line(line.strip())
    return "Play upload failed"


def run_action(status: str) -> tuple[int, str]:
    """Run the pinned upload-google-play action once. Returns (exit code, combined output)."""
    action = Path(os.environ["PLAY_UPLOAD_ACTION"])
    entry = action / "lib" / "index.js"
    if not entry.is_file():
        return 1, f"Play upload action is missing {entry}\n"
    env = os.environ.copy()
    env.update(_ACTION_DEFAULTS)
    env["INPUT_SERVICEACCOUNTJSONPLAINTEXT"] = os.environ["PLAY_SERVICE_ACCOUNT_JSON"]
    env["INPUT_PACKAGENAME"] = PACKAGE_NAME
    env["INPUT_RELEASEFILES"] = os.environ.get("PLAY_RELEASE_FILES") or "bundle/*.aab"
    env["INPUT_TRACK"] = os.environ["PLAY_TRACK"]
    env["INPUT_STATUS"] = status
    env["INPUT_MAPPINGFILE"] = os.environ.get("PLAY_MAPPING_FILE") or "bundle/mapping.txt"
    env["INPUT_DEBUGSYMBOLS"] = os.environ.get("PLAY_DEBUG_SYMBOLS") or "bundle/native-debug-symbols.zip"
    # A parent step's debug flag would print credential paths; keep the upload quiet.
    env["ACTIONS_STEP_DEBUG"] = "false"
    node = os.environ.get("PLAY_UPLOAD_NODE") or "node"
    try:
        proc = subprocess.run(
            [node, str(entry)],
            cwd=os.getcwd(),
            env=env,
            capture_output=True,
            text=True,
            timeout=ATTEMPT_TIMEOUT_SECONDS,
        )
    except subprocess.TimeoutExpired as exc:
        return 1, _captured(exc.stdout) + _captured(exc.stderr) + "\nPlay upload timed out\n"
    except OSError as exc:
        return 1, f"Play upload could not be started: {exc}\n"
    return proc.returncode, proc.stdout + proc.stderr


def main() -> int:
    missing = [name for name in ("PLAY_SERVICE_ACCOUNT_JSON", "PLAY_TRACK", "PLAY_UPLOAD_ACTION")
               if not os.environ.get(name)]
    if missing:
        _error("Missing " + ", ".join(missing))
        return 1
    requested = (os.environ.get("PLAY_RELEASE_STATUS") or "completed").strip() or "completed"
    if requested not in ALLOWED_STATUS:
        _error(
            "PLAY_RELEASE_STATUS must be one of "
            + ", ".join(sorted(ALLOWED_STATUS))
            + f"; got {requested}"
        )
        return 1
    try:
        attempts = int(os.environ.get("PLAY_UPLOAD_ATTEMPTS") or DEFAULT_ATTEMPTS)
    except ValueError:
        _error("PLAY_UPLOAD_ATTEMPTS must be an integer")
        return 1
    return upload_with_retries(
        run_action,
        requested,
        max_attempts=attempts,
        secret=os.environ.get("PLAY_SERVICE_ACCOUNT_JSON") or "",
    )


def _already_used(text: str) -> bool:
    return (
        "already been used" in text
        or "version code already" in text
        or ("version code" in text and "already exists" in text)
    )


def _draft_only(text: str) -> bool:
    # The Publisher API's rolloutNotPermittedOnDraftApp error. The message is stable across
    # fastlane and upload-google-play: "Only releases with status draft may be created on draft app."
    return (
        "only releases with status draft" in text
        or "rolloutnotpermittedondraftapp" in text
        or "may be created on draft app" in text
        or "on draft app" in text
    )


def _fatal(text: str) -> bool:
    needles = (
        "does not have permission",
        "permission_denied",
        "insufficient permissions",
        "invalid status provided",
        "invalid status",
        "unable to find any release file",
        "you must provide one of",
        "cannot set both",
        "requires a 'userfraction'",
        "does not support 'userfraction'",
    )
    return any(needle in text for needle in needles)


def _captured(value) -> str:
    if value is None:
        return ""
    if isinstance(value, bytes):
        return value.decode("utf-8", "replace")
    return str(value)


def _one_line(message: str) -> str:
    # Workflow commands treat %0A as a newline and :: as command syntax. Encode first.
    message = message.replace("%", "%25").replace("\r", " ").replace("\n", " ").replace("::", " ")
    return message.strip()


def _redact(message: str, secret: str) -> str:
    if secret:
        message = message.replace(secret, "***")
    return _PRIVATE_KEY.sub("***", message)


def _warn(message: str) -> None:
    print(f"::warning::{_one_line(message)}", flush=True)


def _error(message: str) -> None:
    print(f"::error::{_one_line(message)}", flush=True)


if __name__ == "__main__":
    sys.exit(main())
