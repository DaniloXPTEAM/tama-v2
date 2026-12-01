# SPDX-License-Identifier: GPL-3.0-or-later
"""Cadence-specific CI transport checks, independent of Android and the network."""

from __future__ import annotations

import runpy
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "scripts/android/diagnose-pip-cadence-build.py"
CLASSIFY = runpy.run_path(str(SCRIPT))["classify"]


class CadenceBuildTests(unittest.TestCase):
    def test_specific_transport_errors_can_be_retried(self) -> None:
        cases = (
            ("java.net.UnknownHostException", "dns"),
            ("java.net.SocketTimeoutException: Read timed out", "timeout"),
            ("java.net.SocketException: Connection reset", "connection"),
            ("Received status code 503 from server: Service Unavailable", "http_503"),
        )
        for log, reason in cases:
            with self.subTest(reason=reason):
                self.assertEqual(CLASSIFY(log, 1), ("before_tasks", reason, "unidentified", True))

    def test_permanent_or_ambiguous_errors_are_not_retried(self) -> None:
        cases = (
            ("Received status code 403 from server: Forbidden", 1, "repository_access"),
            ("Could not GET ... PKIX path building failed", 1, "tls_handshake"),
            ("Could not resolve a dependency", 1, "unclassified_resolution"),
            ("Received status code 404 from server: Not Found", 1, "repository_not_found"),
            ("No space left on device\nConnection reset", 1, "runner_resource"),
            ("Connection reset", 137, "runner_resource"),
            ("e: file:///some/Test.kt:1:1 error\nRead timed out", 1, "source_or_resource"),
        )
        for log, status, reason in cases:
            with self.subTest(reason=reason):
                self.assertEqual(
                    CLASSIFY(log, status), ("before_tasks", reason, "unidentified", False)
                )

    def test_diagnostic_only_contains_allowlisted_values(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            log = Path(folder) / "gradle.log"
            log.write_text(
                " > More log output\n> Task :app:compileTamaTestKotlin FAILED\n"
                " Could not GET 'https://dl.google.com/dl/android/maven2/private/artifact?secret=sentinel'.\n"
                " Mirror 'https://jitpack.io.example/untrusted'\n Received status code 502 from server.\n",
                encoding="utf-8",
            )
            output = subprocess.run(
                [sys.executable, str(SCRIPT), str(log), "1"],
                text=True,
                capture_output=True,
                check=False,
            )
        self.assertEqual(output.returncode, 0)
        self.assertEqual(output.stderr, "")
        self.assertEqual(
            output.stdout,
            "stage=assembly reason=http_502 repositories=google_maven retryable=true\n",
        )


if __name__ == "__main__":
    unittest.main()
