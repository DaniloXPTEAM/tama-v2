# SPDX-License-Identifier: GPL-3.0-or-later
"""Test the exact-file gate without any genuine APK, Drive access or credentials."""
import hashlib
from io import BytesIO
import json
import os
from pathlib import Path
import runpy
import tempfile
import unittest
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[1]
GATE = runpy.run_path(str(ROOT / "scripts/android/poco-final-drive.py"))
APP = b"synthetic APK stand-in"
SHA = hashlib.sha256(APP).hexdigest()
SOURCE = "e" * 40


class Response(BytesIO):
    def __init__(self, data, status=200, headers=None):
        super().__init__(json.dumps(data).encode() if isinstance(data, dict) else data)
        self.status = status
        self.headers = headers or {}


class DriveHTTP:
    def __init__(self, media=None, acl=None, status=200):
        self.media = media
        self.acl = acl or [{"type": "user", "role": "owner"}]
        self.status = status
        self.events = []
        self.description = None
        self.saved = None

    def open(self, request, timeout):
        url, verb = request.full_url, request.method
        assert request.get_header("Authorization") == "Bearer synthetic-test-token"
        self.events.append((verb, url))
        if verb == "POST" and url.startswith(GATE["API"] + "/files?"):
            body = json.loads(request.data)
            assert "parents" not in body
            assert body["mimeType"] == GATE["FOLDER"]
            return Response({"id": "fresh", "ownedByMe": True, "mimeType": GATE["FOLDER"], "trashed": False})
        if verb == "GET" and "/permissions?" in url:
            return Response({"permissions": self.acl})
        if verb == "POST" and url.startswith(GATE["GENERIC"]["UPLOAD"] + "?"):
            body = json.loads(request.data)
            assert body["parents"] == ["fresh"] and body["name"] == GATE["NAME"]
            self.description = body["description"]
            return Response({}, headers={"Location": GATE["GENERIC"]["UPLOAD"] + "?upload_id=fixture"})
        if verb == "PUT" and url.endswith("?upload_id=fixture"):
            self.saved = request.data.read()
            return Response({"id": "new-file"})
        if verb == "GET" and url.startswith(GATE["API"] + "/files/new-file?fields="):
            return Response({"id": "new-file", "name": GATE["NAME"], "parents": ["fresh"], "ownedByMe": True,
                             "shared": False, "trashed": False, "mimeType": GATE["APK"], "size": str(len(APP)),
                             "sha256Checksum": SHA, "capabilities": {"canDownload": True}})
        if verb == "GET" and url == GATE["API"] + "/files/new-file?alt=media":
            assert self.saved == APP or self.media is not None
            return Response(self.saved if self.media is None else self.media, status=self.status)
        raise AssertionError("unexpected simulated operation")


class PocoFinalTransport(unittest.TestCase):
    def setUp(self):
        scratch = tempfile.TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        self.stage = Path(scratch.name)
        (self.stage / "candidate.apk").write_bytes(APP)
        (self.stage / "smoke-receipt.txt").write_text(
            f"sha256={SHA} bytes={len(APP)} primaryCpuAbi=arm64-v8a matches_seal=true\n"
            "launch=pass; junit=1/1; checkpoints=11/11; screen_samples=pass; app_crash_anr_markers=0; "
            f"guest_egress=loopback-only; sha256={SHA}\n"
        )
        (self.stage / "functional-receipt.txt").write_text(f"browser=5/5; editor=2/2; habitat=3/3; sha256={SHA}\n")
        (self.stage / "baseline-status.txt").write_text("external-access-blocked\n")
        self.enterContext(patch.dict(os.environ, {"TAMA_EVAL_SHA256": SHA, "GITHUB_SHA": SOURCE, "GITHUB_RUN_ID": "123"}))

    @staticmethod
    def drive(http):
        return GATE["FinalDrive"](http, "synthetic-test-token")

    def deliver(self, http):
        main = GATE["main"]
        with patch.dict(main.__globals__, {"connect": lambda: self.drive(http)}):
            main(self.stage, "deliver")

    def test_absent_original_marks_clean_install_and_still_requires_bytes(self):
        http = DriveHTTP()
        self.deliver(http)
        self.assertEqual(APP, http.saved)
        self.assertEqual(APP, (self.stage / "drive-readback.apk").read_bytes())
        self.assertIn(GATE["WARNING"], http.description)
        self.assertEqual(1, sum(verb == "PUT" for verb, _ in http.events))
        self.assertEqual(1, sum(url.endswith("?alt=media") for _, url in http.events))
        self.assertFalse(any(GATE["BASELINE_ID"] in url for _, url in http.events))

    def test_metadata_pass_does_not_replace_media_hash_check(self):
        http = DriveHTTP(media=b"x" * len(APP))
        with self.assertRaisesRegex(GATE["Stop"], "bytes read from Drive"):
            self.deliver(http)
        self.assertFalse((self.stage / "drive-readback.apk").exists())
        self.assertEqual(APP, http.saved)

    def test_partial_response_is_not_readback(self):
        desc = self.stage / "partial.apk"
        http = DriveHTTP(media=APP, status=206)
        with self.assertRaisesRegex(GATE["Stop"], "complete body"):
            self.drive(http).download_exact("new-file", len(APP), SHA, desc)
        self.assertFalse(desc.exists())

    def test_rejects_anyone_without_sending_bytes(self):
        http = DriveHTTP(acl=[{"type": "user", "role": "owner"}, {"type": "anyone", "role": "reader"}])
        with self.assertRaisesRegex(ValueError, "Only the Drive owner"):
            self.deliver(http)
        self.assertFalse(any(verb == "PUT" for verb, _ in http.events))

    def test_missing_or_mismatched_receipts_stop_before_creating_folder(self):
        (self.stage / "functional-receipt.txt").write_text("other digest\n")
        http = DriveHTTP()
        with self.assertRaisesRegex(GATE["Stop"], "focused receipts"):
            self.deliver(http)
        self.assertEqual([], http.events)

    def test_rebuild_receipt_cannot_authorize_original_upgrade(self):
        (self.stage / "baseline-status.txt").write_text("available\n")
        (self.stage / "upgrade-receipt.txt").write_text(
            f"original_upgrade=false; baseline_sha256={GATE['BASELINE_SHA']}; candidate_sha256={SHA}\n"
        )
        http = DriveHTTP()
        with self.assertRaisesRegex(GATE["Stop"], "original upgrade receipt"):
            self.deliver(http)
        self.assertEqual([], http.events)
