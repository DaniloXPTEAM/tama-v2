"""Run the private delivery protocol with simulated responses, without network or secrets."""

import hashlib
import importlib.util
import json
import os
import tempfile
import unittest
from contextlib import redirect_stderr
from io import BytesIO, StringIO
from pathlib import Path
from unittest.mock import patch
from urllib.error import HTTPError

ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location(
    "delivery", ROOT / "scripts/android/deliver-private-drive.py"
)
DELIVERY = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(DELIVERY)


class Response(BytesIO):
    def __init__(self, body, headers=None):
        super().__init__(json.dumps(body).encode())
        self.headers = headers or {}


class FakeHTTP:
    def __init__(self, public=False, upload_url=None, metadata_mismatch=False):
        self.requests = []
        self.contents = b""
        self.public = public
        self.metadata_mismatch = metadata_mismatch
        self.upload_url = upload_url or DELIVERY.UPLOAD + "?upload_id=fixture"

    def open(self, request, timeout):
        url, verb = request.full_url, request.method
        self.requests.append((verb, url))
        if (verb, url) == ("POST", DELIVERY.OAUTH):
            assert b"grant_type=refresh_token" in request.data
            return Response({"scope": DELIVERY.SCOPE, "access_token": "fixture-token"})
        assert request.headers["Authorization"] == "Bearer fixture-token"
        if verb == "POST" and url.startswith(DELIVERY.DRIVE + "/files?"):
            body = json.loads(request.data)
            assert body["mimeType"] == DELIVERY.FOLDER and "parents" not in body
            return Response(
                {
                    "id": "new-folder",
                    "mimeType": DELIVERY.FOLDER,
                    "ownedByMe": True,
                    "trashed": False,
                }
            )
        if verb == "GET" and "/permissions?" in url:
            permissions = [{"role": "owner", "type": "user"}]
            if self.public:
                permissions.append({"role": "reader", "type": "anyone"})
            return Response({"permissions": permissions})
        if verb == "GET" and url.startswith(DELIVERY.DRIVE + "/files/new-file?"):
            return Response(
                {
                    "id": "new-file",
                    "parents": ["new-folder"],
                    "size": str(len(self.contents)),
                    "sha256Checksum": (
                        "0" * 64
                        if self.metadata_mismatch
                        else hashlib.sha256(self.contents).hexdigest()
                    ),
                    "mimeType": DELIVERY.APK,
                    "trashed": False,
                }
            )
        if verb == "POST" and url.startswith(DELIVERY.UPLOAD + "?"):
            body = json.loads(request.data)
            assert body["parents"] == ["new-folder"]
            return Response({}, {"Location": self.upload_url})
        if verb == "PUT" and url == self.upload_url:
            self.contents = request.data.read()
            return Response(
                {
                    "id": "new-file",
                    "parents": ["new-folder"],
                    "size": str(len(self.contents)),
                    "sha256Checksum": hashlib.sha256(self.contents).hexdigest(),
                }
            )
        raise AssertionError("Unexpected simulated operation")


class PrivateDrive(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.apk = Path(folder.name) / "app-tamaTest.apk"
        self.apk.write_bytes(b"synthetic apk bytes")

    def run_delivery(self, http):
        token = DELIVERY.login(
            http, dict(client_id="fixture", client_secret="fixture", refresh_token="fixture")
        )
        return DELIVERY.deliver(DELIVERY.Drive(http, token), self.apk, "c" * 40, "1-1")

    def test_failure_diagnostic_names_safe_stage_without_response_or_credentials(self):
        class FolderDeniedHTTP:
            def open(self, request, timeout):
                if request.full_url == DELIVERY.OAUTH:
                    return Response(
                        {"scope": DELIVERY.SCOPE, "access_token": "fixture-access-token"}
                    )
                raise HTTPError(
                    request.full_url,
                    403,
                    "Bearer fixture-access-token private-detail",
                    {},
                    BytesIO(b"private response body"),
                )

        env = {
            "TAMA_TEST_DRIVE_OAUTH_JSON": json.dumps(
                {
                    "client_id": "fixture-client-secret",
                    "client_secret": "fixture-client-secret-value",
                    "refresh_token": "fixture-refresh-secret",
                }
            ),
            "GITHUB_RUN_ID": "100",
            "GITHUB_RUN_ATTEMPT": "1",
            "GITHUB_SHA": "c" * 40,
        }
        output = StringIO()
        with (
            patch.object(DELIVERY, "build_opener", return_value=FolderDeniedHTTP()),
            patch.dict(os.environ, env),
            patch.object(DELIVERY.sys, "argv", ["deliver-private-drive.py", str(self.apk)]),
            redirect_stderr(output),
        ):
            self.assertEqual(1, DELIVERY.main())

        report = output.getvalue()
        self.assertIn("owner-only folder creation", report)
        self.assertIn("HTTP 403", report)
        for secret in (
            "fixture-access-token",
            "private-detail",
            "private response body",
            "fixture-client-secret-value",
            "fixture-refresh-secret",
        ):
            self.assertNotIn(secret, report)

    def test_only_creates_in_a_new_verified_owner_only_folder(self):
        http = FakeHTTP()
        result = self.run_delivery(http)
        self.assertEqual(self.apk.read_bytes(), http.contents)
        self.assertEqual(hashlib.sha256(http.contents).hexdigest(), result)
        self.assertEqual(
            ["POST", "POST", "GET", "POST", "GET", "PUT", "GET", "GET"],
            [r[0] for r in http.requests],
        )

    def test_rejects_public_folder_before_upload(self):
        http = FakeHTTP(public=True)
        with self.assertRaises(ValueError):
            self.run_delivery(http)
        self.assertEqual(b"", http.contents)
        self.assertFalse(any(url.startswith(DELIVERY.UPLOAD) for _, url in http.requests))

    def test_rejects_unexpected_upload_host_before_sending(self):
        http = FakeHTTP(
            upload_url="https://example.invalid/upload/drive/v3/files?upload_id=fixture"
        )
        with self.assertRaises(ValueError):
            self.run_delivery(http)
        self.assertEqual(b"", http.contents)
        self.assertFalse(any(verb == "PUT" for verb, _ in http.requests))

    def test_rejects_drive_readback_hash_mismatch(self):
        http = FakeHTTP(metadata_mismatch=True)
        with self.assertRaises(ValueError):
            self.run_delivery(http)
        self.assertEqual(self.apk.read_bytes(), http.contents)
        self.assertTrue(
            any(url.startswith(DELIVERY.DRIVE + "/files/new-file?") for _, url in http.requests)
        )

    def test_android_workflow_publishes_only_the_verified_test_apk_without_secrets(self):
        text = (ROOT / ".github/workflows/android.yml").read_text()
        self.assertIn("workflow_dispatch:", text)
        self.assertIn("3f6384c70eefd1a370f121d3492a5f21f7767df9", text)
        self.assertIn("4002f4bd3dfc38eb17ab6070d4154b2843eed452", text)
        self.assertIn("Assemble debug-signed Test APK", text)
        self.assertIn("Verify separate APK identities locally", text)
        self.assertIn("Run parallel routing, key probe and history tests", text)
        self.assertIn("Run normal debug isolation tests", text)
        self.assertIn("Compile parallel Compose instrumentation locally", text)
        self.assertIn("Remove temporary build logs", text)
        for forbidden in (
            "TAMA_TEST_DRIVE_OAUTH_JSON",
            "TAMA_TEST_KEYSTORE_BASE64",
            "TAMA_TEST_STORE_PASSWORD",
            "TAMA_TEST_KEY_ALIAS",
            "TAMA_TEST_KEY_PASSWORD",
            "deliver-private-drive.py",
            "deliver_to_drive",
            "tama-private-apk-delivery",
            "tama-public-apk-artifact",
            "secrets.",
        ):
            self.assertNotIn(forbidden, text)

        artifact = text.split(
            "- name: Upload verified Test APK as a GitHub Actions artifact", 1
        )[1].split("- name: Show Test APK download link", 1)[0]
        self.assertIn(
            "uses: actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9",
            artifact,
        )
        self.assertIn(
            "path: android/src/android/app/build/outputs/apk/tamaTest/app-tamaTest.apk",
            artifact,
        )
        self.assertIn("retention-days: 7", artifact)
        self.assertIn("if-no-files-found: error", artifact)
        self.assertIn("compression-level: 0", artifact)
        self.assertNotIn("app-debug.apk", artifact)
        self.assertIn("steps.test_apk_artifact.outputs.artifact-url", text)

        build = text.index("Assemble debug-signed Test APK")
        identity = text.index("Verify separate APK identities locally")
        wiring = text.index("Check Android wiring and local SQLite fixture")
        unit = text.index("Run parallel routing, key probe and history tests")
        debug = text.index("Run normal debug isolation tests")
        compose = text.index("Compile parallel Compose instrumentation locally")
        artifact_index = text.index("Upload verified Test APK as a GitHub Actions artifact")
        cleanup = text.index("Remove temporary build logs")
        self.assertLess(build, identity)
        self.assertLess(identity, wiring)
        self.assertLess(wiring, unit)
        self.assertLess(unit, debug)
        self.assertLess(debug, compose)
        self.assertLess(compose, artifact_index)
        self.assertLess(artifact_index, cleanup)
