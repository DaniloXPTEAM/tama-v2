# SPDX-License-Identifier: GPL-3.0-or-later
"""The physical precheck never invokes a device, even when its inputs match."""

from __future__ import annotations

import hashlib
import runpy
import subprocess
from dataclasses import dataclass, field
from pathlib import Path

import pytest

from tests.test_android_parallel_apk import fixture as parallel_fixture

ROOT = Path(__file__).resolve().parents[1]
AUDIT = runpy.run_path(str(ROOT / "scripts/android/verify-poco-upgrade-pair.py"))
DIAGNOSTIC = (
    b"app_version=1.0.9-tama.1-teste.8-poco\r\n"
    b"app_version_code=531\r\n"
    b"application_id=ai.tama.assistant.tamav2test\r\n"
)


@dataclass
class Pair:
    tools: Path
    baseline: Path
    candidate: Path
    diagnostic: Path
    seal: str
    outputs: dict[tuple[str, str], str]
    calls: list[tuple[str, str]] = field(default_factory=list)

    def run(self) -> int:
        return AUDIT["main"](
            [
                "--diagnostic",
                str(self.diagnostic),
                "--candidate-sha256",
                self.seal,
                "--build-tools",
                str(self.tools),
                str(self.baseline),
                str(self.candidate),
            ]
        )


@pytest.fixture()
def pair(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> Pair:
    baseline = tmp_path / "base.apk"
    candidate = tmp_path / "candidate.apk"
    diagnosis = tmp_path / "identity.txt"
    baseline.write_bytes(b"synthetic original .8 bytes, not an APK")
    candidate.write_bytes(b"synthetic audited .9 bytes, not an APK")
    diagnosis.write_bytes(DIAGNOSTIC)
    globals_ = AUDIT["verify_pair"].__globals__
    monkeypatch.setitem(
        globals_, "DELIVERED_8_SHA", hashlib.sha256(baseline.read_bytes()).hexdigest()
    )
    monkeypatch.setitem(globals_, "DELIVERED_8_SIZE", baseline.stat().st_size)

    badging, _, tree, _ = parallel_fixture()
    signature = (
        "Verified using v2 scheme (APK Signature Scheme v2): true\n"
        f"Signer #1 certificate SHA-256 digest: {AUDIT['CERT']}\n"
    )
    outputs = {}
    for path, edition, code in [(baseline, 8, 531), (candidate, 9, 532)]:
        outputs[path.name, "verify"] = signature
        outputs[path.name, "badging"] = (
            badging.replace(
                "versionCode='530'",
                f"versionCode='{code}' versionName='1.0.9-tama.1-teste.{edition}-poco'",
            )
            + "\nsdkVersion:'26'\ntargetSdkVersion:'35'\n"
        )
        outputs[path.name, "xmltree"] = tree
    data = Pair(
        tmp_path / "build-tools",
        baseline,
        candidate,
        diagnosis,
        hashlib.sha256(candidate.read_bytes()).hexdigest(),
        outputs,
    )

    def run(argv, *, check, capture_output, text):
        assert check and capture_output and text
        signature_args = ("verify", "--verbose", "--print-certs")
        if argv[0] == str(data.tools / "apksigner") and argv[1:4] == signature_args:
            path, operation = argv[4], "verify"
            assert len(argv) == 5
        elif argv[0] == str(data.tools / "aapt") and argv[1] == "dump":
            path, operation = argv[3], argv[2]
            assert argv[4:] == (("AndroidManifest.xml",) if operation == "xmltree" else ())
        else:
            pytest.fail("only aapt dump and apksigner verify may run")
        assert path in (str(data.baseline), str(data.candidate))
        key = (Path(path).name, operation)
        data.calls.append(key)
        value = data.outputs[key]
        if value == "tool-failed":
            raise subprocess.CalledProcessError(1, argv, stderr="untrusted tool details")
        return subprocess.CompletedProcess(argv, 0, stdout=value)

    monkeypatch.setattr(subprocess, "run", run)
    return data


def assert_blocked(pair: Pair, capsys: pytest.CaptureFixture[str], reason: str) -> None:
    assert pair.run() == 2
    result = capsys.readouterr()
    assert result.out == ""
    assert result.err == f"POCO_FILE_PAIR=BLOCKED\nreason={reason}\n"


def test_checks_bytes_and_signatures_without_claiming_an_install(pair, capsys):
    sources = [pair.diagnostic, pair.baseline, pair.candidate]
    before = [path.read_bytes() for path in sources]
    assert pair.run() == 0
    result = capsys.readouterr()
    assert result.err == ""
    assert result.out.splitlines() == [
        "POCO_FILE_PAIR=CHECKED",
        f"package={AUDIT['TEST_ID']}",
        "version_codes=531->532",
        "abi=arm64-v8a",
        f"baseline_sha256={hashlib.sha256(before[1]).hexdigest()}",
        f"candidate_sha256={pair.seal}",
        f"cert_sha256={AUDIT['CERT']}",
        "POCO_INSTALL=NOT_RUN",
        "DATA_PRESERVATION=NOT_RUN",
    ]
    assert pair.calls == [
        (path.name, operation)
        for path in (pair.baseline, pair.candidate)
        for operation in ("verify", "badging", "xmltree")
    ]
    assert [path.read_bytes() for path in sources] == before


@pytest.mark.parametrize(
    "content",
    [
        b"",
        DIAGNOSTIC.replace(b".tamav2test", b""),
        DIAGNOSTIC.replace(b"531", b"UNAVAILABLE"),
        DIAGNOSTIC.replace(b"531", b"532"),
        DIAGNOSTIC.replace(b"teste.8", b"teste.7"),
        DIAGNOSTIC + b"app_version_code=531\r\n",
        DIAGNOSTIC + b"private fixture field=not for the receipt\r\n",
        DIAGNOSTIC + b"0" * 512,
    ],
)
def test_checks_only_the_three_exact_lines_before_sdk_calls(pair, capsys, content):
    pair.diagnostic.write_bytes(content)
    assert_blocked(pair, capsys, "diagnostic_does_not_confirm_8")
    assert not pair.calls


@pytest.mark.parametrize("role", ["baseline", "candidate"])
def test_same_size_is_not_the_same_bytes(pair, capsys, role):
    path = getattr(pair, role)
    path.write_bytes(path.read_bytes().replace(b"synthetic", b"different"))
    assert_blocked(pair, capsys, f"{role}_bytes_differ")
    assert not pair.calls


def test_original_is_required_even_if_candidate_exists(pair, capsys):
    pair.baseline.unlink()
    assert_blocked(pair, capsys, "baseline_unreadable")
    assert not pair.calls


def test_no_candidate_without_an_independent_seal(pair, capsys):
    pair.seal = "UNAVAILABLE"
    assert_blocked(pair, capsys, "candidate_sha256_invalid")
    assert not pair.calls


@pytest.mark.parametrize("role", ["baseline", "candidate"])
@pytest.mark.parametrize("fault", ["signer", "v2", "multiple", "exit"])
def test_signed_apks_must_match_the_expected_single_test_signer(pair, capsys, role, fault):
    name = getattr(pair, role).name
    signature = pair.outputs[name, "verify"]
    changes = {
        "signer": signature.replace(AUDIT["CERT"], "0" * 64),
        "v2": signature.replace("true", "false"),
        "multiple": signature + f"Signer #2 certificate SHA-256 digest: {'1' * 64}\n",
        "exit": "tool-failed",
    }
    pair.outputs[name, "verify"] = changes[fault]
    assert_blocked(pair, capsys, f"{role}_signature_unverified")
    assert (name, "badging") not in pair.calls


@pytest.mark.parametrize(
    ("operation", "old", "new"),
    [
        ("badging", ".9-poco'", ".9-poco-qa-local'"),
        ("badging", ".9-poco'", ".9-poco-qa'"),
        ("badging", "versionCode='532'", "versionCode='531'"),
        ("badging", "ai.tama.assistant.tamav2test'", "ai.tama.assistant'"),
        ("badging", "'arm64-v8a'", "'x86_64'"),
        ("badging", "targetSdkVersion:'35'", "targetSdkVersion:'36'"),
        (
            "xmltree",
            "E: application (line=3)\n",
            "E: instrumentation\n    E: application (line=3)\n",
        ),
        (
            "xmltree",
            "E: application (line=3)\n",
            "E: application (line=3)\n      A: android:testOnly(0x01)=(type 0x12)0xffffffff\n",
        ),
        (
            "xmltree",
            "E: application (line=3)\n",
            "E: application (line=3)\n      A: android:isSplitRequired(0x01)=(type 0x12)0xffffffff\n",
        ),
        (
            "xmltree",
            "E: manifest (line=1)\n",
            "E: manifest (line=1)\n    A: android:versionCodeMajor(0x01)=(type 0x10)0x1\n",
        ),
    ],
)
def test_qa_or_wrong_package_code_abi_and_manifest_are_refused(pair, capsys, operation, old, new):
    key = (pair.candidate.name, operation)
    assert old in pair.outputs[key]
    pair.outputs[key] = pair.outputs[key].replace(old, new)
    assert_blocked(pair, capsys, "candidate_manifest_unverified")


def test_rechecks_hashes_after_sdk_inspection(pair, capsys, monkeypatch):
    run = subprocess.run

    def mutate_after_inspection(args, **kwargs):
        result = run(args, **kwargs)
        if args[1:4] == ("dump", "xmltree", str(pair.candidate)):
            pair.candidate.write_bytes(b"not the inspected candidate")
        return result

    monkeypatch.setattr(subprocess, "run", mutate_after_inspection)
    assert_blocked(pair, capsys, "candidate_bytes_differ")
