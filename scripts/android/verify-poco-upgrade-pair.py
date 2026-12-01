#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Compare an original .8 readback and an audited .9 locally. Never install either APK."""

from __future__ import annotations

import argparse
import hashlib
import re
import runpy
import sys
from pathlib import Path

EVAL = runpy.run_path(str(Path(__file__).with_name("verify-poco-evaluation.py")))
PARALLEL = EVAL["PARALLEL"]
TEST_ID = EVAL["TEST_ID"]
CERT = EVAL["CERT"]
EDITIONS = EVAL["EDITIONS"]
# Pin the original delivery, not the .8 rebuilt for the upgrade smoke.
DELIVERED_8_SIZE = 79_274_259
DELIVERED_8_SHA = "fcb8b8dc580b629e994bfd46becefe46cbde227787982a7afa204477fead23ca"


class Blocked(ValueError):
    """A fixed reason suitable for a private receipt, without paths or tool output."""


def require(condition: bool, reason: str) -> None:
    if not condition:
        raise Blocked(reason)


def check_diagnostic(path: Path) -> None:
    code, name = EDITIONS[8]
    expected = {f"application_id={TEST_ID}", f"app_version={name}", f"app_version_code={code}"}
    try:
        require(path.is_file(), "diagnostic_unreadable")
        with path.open("rb") as stream:
            raw = stream.read(513)
        require(len(raw) <= 512, "diagnostic_does_not_confirm_8")
        lines = raw.decode("ascii").splitlines()
    except (OSError, UnicodeError):
        raise Blocked("diagnostic_unreadable") from None
    require(len(lines) == len(expected) and set(lines) == expected, "diagnostic_does_not_confirm_8")


def check_bytes(path: Path, sha: str, role: str, *, expected_size: int | None = None) -> None:
    try:
        require(path.is_file(), f"{role}_unreadable")
        size = path.stat().st_size
        require(0 < size < 104_857_600, f"{role}_bytes_differ")
        require(expected_size is None or size == expected_size, f"{role}_bytes_differ")
        with path.open("rb") as stream:
            require(
                hashlib.file_digest(stream, "sha256").hexdigest() == sha, f"{role}_bytes_differ"
            )
    except OSError:
        raise Blocked(f"{role}_unreadable") from None


def inspect_apk(path: Path, tools: Path, edition: int, role: str) -> None:
    try:
        EVAL["verify_signature"](str(tools / "apksigner"), path, CERT)
    except (OSError, ValueError):
        raise Blocked(f"{role}_signature_unverified") from None

    try:
        run = EVAL["run"]
        aapt = str(tools / "aapt")
        badging = run(aapt, "dump", "badging", str(path))
        tree = run(aapt, "dump", "xmltree", str(path), "AndroidManifest.xml")
        PARALLEL["validate_test_identity"](badging, tree)
        code, name = EDITIONS[edition]
        headers = [line for line in badging.splitlines() if line.startswith("package: ")]
        expected = f"package: name='{TEST_ID}' versionCode='{code}' versionName='{name}'"
        reason = f"{role}_manifest_unverified"
        require(
            len(headers) == 1 and (headers[0] == expected or headers[0].startswith(expected + " ")),
            reason,
        )
        require({"sdkVersion:'26'", "targetSdkVersion:'35'"} <= set(badging.splitlines()), reason)
        blocks, attrs = PARALLEL["element_blocks"], PARALLEL["direct_attributes"]
        manifests, apps = blocks(tree, "manifest"), blocks(tree, "application")
        require(len(manifests) == len(apps) == 1, reason)
        require(not blocks(tree, "instrumentation") and not blocks(tree, "uses-split"), reason)
        require(
            not re.search(
                r"(?m)^\s*A: (?:android:)?(?:split|versionCodeMajor|sharedUserId)\b",
                attrs(manifests[0]),
            ),
            reason,
        )
        app = attrs(apps[0])
        for flag in ("testOnly", "isSplitRequired"):
            if re.search(rf"(?m)^\s*A: android:{flag}\b", app):
                require(PARALLEL["numeric_attribute"](app, flag) == 0, reason)
    except (OSError, ValueError):
        raise Blocked(f"{role}_manifest_unverified") from None


def verify_pair(
    diagnosis: Path, baseline: Path, candidate: Path, candidate_sha: str, tools: Path
) -> None:
    check_diagnostic(diagnosis)
    require(bool(re.fullmatch(r"[a-f0-9]{64}", candidate_sha)), "candidate_sha256_invalid")
    baseline, candidate, tools = baseline.absolute(), candidate.absolute(), tools.absolute()
    check_bytes(baseline, DELIVERED_8_SHA, "baseline", expected_size=DELIVERED_8_SIZE)
    check_bytes(candidate, candidate_sha, "candidate")
    inspect_apk(baseline, tools, 8, "baseline")
    inspect_apk(candidate, tools, 9, "candidate")
    # Bind the receipt to the checked bytes. The executor must also rehash before use.
    check_bytes(baseline, DELIVERED_8_SHA, "baseline", expected_size=DELIVERED_8_SIZE)
    check_bytes(candidate, candidate_sha, "candidate")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--diagnostic", type=Path, required=True, help="Only the three identity lines"
    )
    parser.add_argument(
        "--build-tools", type=Path, required=True, help="Official Android build-tools"
    )
    parser.add_argument(
        "--candidate-sha256", required=True, help="Hash from the private build receipt"
    )
    parser.add_argument("baseline", type=Path, help="Private copy of the installed .8 base.apk")
    parser.add_argument(
        "candidate", type=Path, help="Audited .9 APK, not an instrumented or QA build"
    )
    args = parser.parse_args(argv)
    try:
        verify_pair(
            args.diagnostic, args.baseline, args.candidate, args.candidate_sha256, args.build_tools
        )
    except Blocked as exc:
        print(f"POCO_FILE_PAIR=BLOCKED\nreason={exc}", file=sys.stderr)
        return 2
    print(
        f"POCO_FILE_PAIR=CHECKED\npackage={TEST_ID}\nversion_codes=531->532\nabi=arm64-v8a\n"
        f"baseline_sha256={DELIVERED_8_SHA}\ncandidate_sha256={args.candidate_sha256}\n"
        f"cert_sha256={CERT}\nPOCO_INSTALL=NOT_RUN\nDATA_PRESERVATION=NOT_RUN"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
