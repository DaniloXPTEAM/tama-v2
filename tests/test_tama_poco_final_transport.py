# SPDX-License-Identifier: GPL-3.0-or-later
"""Test the exact-file gate without any genuine APK, Drive access or credentials."""

import hashlib
import json
import os
import runpy
import tempfile
import unittest
from contextlib import redirect_stdout
from io import BytesIO, StringIO
from pathlib import Path
from unittest.mock import patch
from urllib.parse import parse_qs, urlsplit

ROOT = Path(__file__).resolve().parents[1]
GATE = runpy.run_path(str(ROOT / "scripts/android/poco-final-drive.py"))
APP = b"synthetic APK stand-in"
SHA = hashlib.sha256(APP).hexdigest()
SOURCE = "e" * 40
FOLDER_ID = GATE["DESTINATION_ID"]


class Response(BytesIO):
    def __init__(self, data, status=200, headers=None):
        super().__init__(json.dumps(data).encode() if isinstance(data, dict) else data)
        self.status = status
        self.headers = headers or {}


class DriveHTTP:
    def __init__(self, media=None, acl=None, status=200, *, writable=True, name_in_use=False):
        self.media = media
        self.acl = acl or [{"type": "user", "role": "owner"}]
        self.status = status
        self.events = []
        self.description = None
        self.saved = None
        self.writable = writable
        self.name_in_use = name_in_use

    def open(self, request, timeout):
        url, verb = request.full_url, request.method
        assert request.get_header("Authorization") == "Bearer synthetic-test-token"
        self.events.append((verb, url))
        if verb == "GET" and url.startswith(GATE["API"] + f"/files/{FOLDER_ID}?fields="):
            return Response(
                {
                    "id": FOLDER_ID,
                    "ownedByMe": True,
                    "shared": False,
                    "trashed": False,
                    "mimeType": GATE["FOLDER"],
                    "capabilities": {"canAddChildren": self.writable},
                }
            )
        if verb == "GET" and url.startswith(GATE["API"] + "/files?"):
            q = parse_qs(urlsplit(url).query)["q"]
            assert q == [
                f"'{FOLDER_ID}' in parents and name = '{GATE['NAME']}' and trashed = false"
            ]
            return Response({"files": [{"id": "already-uploaded"}] if self.name_in_use else []})
        if verb == "GET" and "/permissions?" in url:
            return Response({"permissions": self.acl})
        if verb == "POST" and url.startswith(GATE["GENERIC"]["UPLOAD"] + "?"):
            body = json.loads(request.data)
            assert body["parents"] == [FOLDER_ID] and body["name"] == GATE["NAME"]
            self.description = body["description"]
            return Response(
                {}, headers={"Location": GATE["GENERIC"]["UPLOAD"] + "?upload_id=fixture"}
            )
        if verb == "PUT" and url.endswith("?upload_id=fixture"):
            self.saved = request.data.read()
            return Response({"id": "new-file"})
        if verb == "GET" and url.startswith(GATE["API"] + "/files/new-file?fields="):
            return Response(
                {
                    "id": "new-file",
                    "name": GATE["NAME"],
                    "parents": [FOLDER_ID],
                    "ownedByMe": True,
                    "shared": False,
                    "trashed": False,
                    "mimeType": GATE["APK"],
                    "size": str(len(APP)),
                    "sha256Checksum": SHA,
                    "capabilities": {"canDownload": True},
                }
            )
        if verb == "GET" and url == GATE["API"] + "/files/new-file?alt=media":
            assert self.saved == APP or self.media is not None
            return Response(self.saved if self.media is None else self.media, status=self.status)
        raise AssertionError("unexpected simulated operation")


class ProbeHTTP(DriveHTTP):
    def __init__(self, *, id_override=None, readback=None, cleanup_ok=True, **kwargs):
        super().__init__(**kwargs)
        self.metadata = None
        self.id_override = id_override
        self.readback = readback
        self.cleanup_ok = cleanup_ok
        self.synthetic_id = "only-this-run-temp-file"

    def open(self, request, timeout):
        url, verb = request.full_url, request.method
        assert request.get_header("Authorization") == "Bearer synthetic-test-token"
        upload = GATE["GENERIC"]["UPLOAD"]
        file_url = GATE["API"] + f"/files/{self.synthetic_id}"
        if verb == "POST" and url.startswith(upload + "?"):
            self.events.append((verb, url))
            self.metadata = json.loads(request.data)
            assert self.metadata["mimeType"] == "text/plain"
            assert self.metadata["parents"] == [FOLDER_ID]
            nonce = self.metadata["appProperties"]["tamaPocoProbe"]
            assert self.metadata["name"] == f"tama-poco-transport-probe-{nonce}.txt"
            return Response({}, headers={"Location": upload + "?upload_id=probe-fixture"})
        if verb == "PUT" and url == upload + "?upload_id=probe-fixture":
            self.events.append((verb, url))
            self.saved = request.data
            nonce = self.metadata["appProperties"]["tamaPocoProbe"]
            assert self.saved == f"TAMA POCO transport probe {nonce}\n".encode("ascii")
            return Response(
                {
                    **self.metadata,
                    "id": self.id_override or self.synthetic_id,
                    "ownedByMe": True,
                    "shared": False,
                    "trashed": False,
                    "capabilities": {"canDownload": True},
                }
            )
        if verb == "GET" and url == file_url + "?alt=media":
            self.events.append((verb, url))
            return Response(
                self.saved if self.readback is None else self.readback, status=self.status
            )
        if verb == "PATCH" and url == file_url + "?fields=id,trashed":
            self.events.append((verb, url))
            assert json.loads(request.data) == {"trashed": True}
            return Response({"id": self.synthetic_id, "trashed": self.cleanup_ok})
        return super().open(request, timeout)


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
        (self.stage / "functional-receipt.txt").write_text(
            f"browser=5/5; editor=2/2; habitat=3/3; sha256={SHA}\n"
        )
        (self.stage / "baseline-status.txt").write_text("external-access-blocked\n")
        self.enterContext(
            patch.dict(
                os.environ, {"TAMA_EVAL_SHA256": SHA, "GITHUB_SHA": SOURCE, "GITHUB_RUN_ID": "123"}
            )
        )

    @staticmethod
    def drive(http):
        return GATE["FinalDrive"](http, "synthetic-test-token")

    def run_operation(self, http, op):
        main = GATE["main"]
        with patch.dict(main.__globals__, {"connect": lambda: self.drive(http)}):
            main(self.stage, op)

    def deliver(self, http):
        self.run_operation(http, "deliver")

    def test_destination_preflight_only_reads_owner_folder_and_slot(self):
        http = DriveHTTP()
        self.run_operation(http, "destination")
        self.assertEqual(3, len(http.events))
        self.assertTrue(all(verb == "GET" and "alt=media" not in url for verb, url in http.events))

    def test_preflight_and_delivery_stop_if_existing_filename_would_be_duplicated(self):
        for op in ("destination", "deliver"):
            with self.subTest(op=op):
                http = DriveHTTP(name_in_use=True)
                with self.assertRaisesRegex(GATE["Stop"], "filename is already in use"):
                    self.run_operation(http, op)
                self.assertTrue(all(verb == "GET" for verb, _ in http.events))

    def test_probe_writes_and_reads_only_synthetic_private_file_then_trashes_it(self):
        http = ProbeHTTP()
        with redirect_stdout(StringIO()) as output:
            self.run_operation(http, "probe")
        self.assertIn("byte_readback=pass; cleanup=trashed", output.getvalue())
        self.assertNotIn(http.synthetic_id, output.getvalue())
        self.assertNotIn("probe-fixture", output.getvalue())
        self.assertEqual(["POST", "PUT", "PATCH"], [m for m, _ in http.events if m != "GET"])
        self.assertEqual(1, sum(url.endswith("?alt=media") for _, url in http.events))
        self.assertFalse(any(GATE["BASELINE_ID"] in url for _, url in http.events))

    def test_probe_refuses_missing_or_partial_bytes_but_trashes_only_its_own_file(self):
        for opts in ({"readback": b"other bytes"}, {"status": 206}):
            with self.subTest(opts=opts):
                http = ProbeHTTP(**opts)
                with self.assertRaisesRegex(
                    GATE["Stop"], "temporary file byte readback did not match"
                ):
                    self.run_operation(http, "probe")
                self.assertEqual(
                    1,
                    sum(verb == "PATCH" and http.synthetic_id in url for verb, url in http.events),
                )

    def test_probe_will_not_patch_folder_or_original_if_create_returns_wrong_id(self):
        for existing_id in (FOLDER_ID, GATE["BASELINE_ID"]):
            with self.subTest(existing_id=existing_id):
                http = ProbeHTTP(id_override=existing_id)
                with self.assertRaisesRegex(GATE["Stop"], "temporary file identity not verified"):
                    self.run_operation(http, "probe")
                self.assertFalse(any(verb == "PATCH" for verb, _ in http.events))

    def test_probe_cannot_pass_if_cleanup_unconfirmed(self):
        with self.assertRaisesRegex(GATE["Stop"], "temporary file cleanup not confirmed"):
            self.run_operation(ProbeHTTP(cleanup_ok=False), "probe")

    def test_preflight_blocks_readonly_folder(self):
        with self.assertRaisesRegex(GATE["Stop"], "not an owner-only writable destination"):
            self.run_operation(DriveHTTP(writable=False), "destination")

    def test_absent_original_marks_clean_install_and_still_requires_bytes(self):
        http = DriveHTTP()
        with redirect_stdout(StringIO()) as output:
            self.deliver(http)
        self.assertIn(f"file_id=new-file; size={len(APP)}; sha256={SHA}", output.getvalue())
        self.assertEqual(APP, http.saved)
        self.assertEqual(APP, (self.stage / "drive-readback.apk").read_bytes())
        self.assertIn(GATE["WARNING"], http.description)
        self.assertEqual(1, sum(verb == "PUT" for verb, _ in http.events))
        self.assertEqual(1, sum(url.endswith("?alt=media") for _, url in http.events))
        self.assertFalse(any(GATE["BASELINE_ID"] in url for _, url in http.events))

    def test_metadata_pass_does_not_replace_media_hash_check(self):
        http = DriveHTTP(media=b"x" * len(APP))
        with redirect_stdout(StringIO()) as output:
            with self.assertRaisesRegex(GATE["Stop"], "bytes read from Drive"):
                self.deliver(http)
        self.assertNotIn("file_id=", output.getvalue())
        self.assertFalse((self.stage / "drive-readback.apk").exists())
        self.assertEqual(APP, http.saved)

    def test_partial_response_is_not_readback(self):
        desc = self.stage / "partial.apk"
        http = DriveHTTP(media=APP, status=206)
        with self.assertRaisesRegex(GATE["Stop"], "complete body"):
            self.drive(http).download_exact("new-file", len(APP), SHA, desc)
        self.assertFalse(desc.exists())

    def test_rejects_anyone_without_sending_bytes(self):
        http = DriveHTTP(
            acl=[{"type": "user", "role": "owner"}, {"type": "anyone", "role": "reader"}]
        )
        with self.assertRaisesRegex(ValueError, "Only the Drive owner"):
            self.deliver(http)
        self.assertFalse(any(verb == "PUT" for verb, _ in http.events))

    def test_missing_or_mismatched_receipts_stop_before_writes(self):
        (self.stage / "functional-receipt.txt").write_text("other digest\n")
        http = DriveHTTP()
        with self.assertRaisesRegex(GATE["Stop"], "focused receipts"):
            self.deliver(http)
        self.assertEqual([], http.events)

    def test_clean_only_candidate_is_not_qualified(self):
        (self.stage / "functional-receipt.txt").unlink()
        self.assertEqual(
            (self.stage / "candidate.apk", len(APP), SHA), GATE["clean_seal"](self.stage)
        )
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
