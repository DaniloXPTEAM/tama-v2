# SPDX-License-Identifier: GPL-3.0-or-later
"""Local-runner orchestration in a temporary Git checkout with a fake handoff."""

import json
import os
import platform
import shutil
import subprocess
from pathlib import Path
from typing import NamedTuple

import pytest

pytestmark = pytest.mark.skipif(
    (platform.system(), platform.machine()) != ("Linux", "x86_64"),
    reason="the local native build lane requires Linux x86_64 and GNU coreutils",
)

ROOT = Path(__file__).resolve().parents[1]
SCRIPTS = ROOT / "scripts/android"
FAKE_HANDOFF = r"""#!/bin/bash
exec python3 - "$@" <<'PY'
import json
import os
import runpy
import sys
from pathlib import Path

fixture = runpy.run_path(os.environ['QA_RECEIPT_FIXTURE'])
args = sys.argv[1:]
mode = os.environ.get('QA_FAULT', '')
with Path(os.environ['QA_TRACE']).open('a') as trace:
    trace.write(json.dumps(args) + '\n')
if args == ['preflight', 'all']:
    sys.exit(3 if mode == 'preflight-blocked' else 0)
if args == ['build']:
    if mode == 'build-blocked':
        sys.exit(3)
    if mode == 'build-failed':
        sys.exit(1)
    candidate = fixture['make_candidate'](Path(os.environ['TMPDIR']), os.environ['QA_SOURCE'])
    print(f'private_build_dir={candidate}')
    sys.exit(0)
assert len(args) == 3 and args[0] == 'run', args
candidate, phase = Path(args[1]), args[2]
if phase == 'clean35' and mode == 'clean-blocked':
    sys.exit(3)
if phase == 'focus35' and mode == 'focus-blocked':
    sys.exit(3)
if phase == 'focus35' and mode == 'no-focus-dir':
    sys.exit(0)
run = fixture['make_phase'](candidate, phase, mode)
print(f'private_run_dir={run}')
if phase == 'focus35' and mode == 'double-focus-dir':
    print('private_run_dir=')
if phase == 'api26' and mode == 'api26-no-bridge':
    sys.exit(3)
PY
"""


class Workspace(NamedTuple):
    path: Path
    env: dict[str, str]
    sha: str
    trace: Path


def git(path: Path, *args: str) -> str:
    return subprocess.check_output(
        ["git", "-c", "user.name=QA fixture", "-c", "user.email=qa", "-C", str(path), *args],
        text=True,
        stderr=subprocess.STDOUT,
        timeout=10,
    ).strip()


@pytest.fixture
def work(tmp_path: Path) -> Workspace:
    repo, scratch, sdk = (tmp_path / name for name in ("repo", "scratch", "sdk"))
    for path in (repo, scratch, sdk):
        path.mkdir()
    scripts = repo / "scripts/android"
    scripts.mkdir(parents=True)
    for name in ("tama-local-qa.sh", "tama-handoff-context.sh", "tama-qa-evidence.sh"):
        shutil.copy2(SCRIPTS / name, scripts / name)
    (scripts / "tama-integration-handoff.sh").write_text(FAKE_HANDOFF)
    with (scripts / "tama-handoff-context.sh").open("a") as context:
        # Test only orchestration; never open sockets even on loopback.
        context.write("\ntama_handoff_empty_adb_ports() { return 0; }\n")
    git(repo, "init", "-q")
    git(repo, "add", "scripts")
    git(repo, "commit", "-qm", "orchestration fixture")
    sha = git(repo, "rev-parse", "HEAD")
    trace = tmp_path / "invocations.jsonl"
    env = {
        "PATH": os.defpath,
        "TMPDIR": str(scratch),
        "ANDROID_HOME": str(sdk),
        "QA_RECEIPT_FIXTURE": str(ROOT / "tests/tama_qa_receipts.py"),
        "QA_TRACE": str(trace),
        "QA_SOURCE": sha,
    }
    return Workspace(repo, env, sha, trace)


def run(work: Workspace, sha: str, *args: str, **env: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["bash", "scripts/android/tama-local-qa.sh", "run", sha, *args],
        cwd=work.path,
        env={**work.env, **env},
        capture_output=True,
        text=True,
        timeout=24,
        check=False,
    )


def output(result: subprocess.CompletedProcess[str], key: str) -> Path:
    (value,) = (
        line.split("=", 1)[1] for line in result.stdout.splitlines() if line.startswith(key + "=")
    )
    return Path(value)


def trace(work: Workspace) -> list[list[str]]:
    return [json.loads(line) for line in work.trace.read_text().splitlines()]


def test_one_private_build_is_shared_and_reuse_does_not_recompile(work: Workspace) -> None:
    initial = run(work, work.sha)
    assert initial.returncode == 0, initial.stdout + initial.stderr
    candidate = output(initial, "private_build_dir")
    first = output(initial, "private_result_dir")
    assert candidate.parent == first
    assert first.stat().st_mode & 0o777 == 0o700
    again = run(work, work.sha, str(candidate))
    assert again.returncode == 0, again.stdout + again.stderr
    second = output(again, "private_result_dir")
    assert second != first
    assert output(again, "private_build_dir") == candidate
    phases = [["run", str(candidate), case] for case in ("clean35", "focus35")]
    assert trace(work) == [["preflight", "all"], ["build"], *phases, *phases]
    assert len(list(candidate.glob("run.*"))) == 4
    status = (second / "resultado.txt").read_text()
    assert f"source={work.sha}\ntree={git(work.path, 'rev-parse', 'HEAD^{tree}')}\n" in status
    assert "api35=PASS\napi26=NOT_RUN_NO_PREPARED_OFFICIAL_IMAGE\nexit=0\n" in status
    assert "apk_delivery=NOT_PERFORMED\n" in status
    receipts = (second / "recibos.md").read_text()
    assert "REOPENED_PRIOR_REPLY_CLEAN PASS" in receipts
    assert "P21_HUB_SOCKET_STOP_ISOLATED PASS" in receipts
    assert "P21_REOPENED_ROOM_HISTORY_WAKE PASS" in receipts
    assert "P21_UI_NO_DUPLICATE_AFTER_REPLAY PASS" in receipts
    assert "P21_UI_NOTIFICATION_DENIED PASS" in receipts
    assert "p21_mainactivity=3/3\n" in status
    assert "hub_turn_stop=2/2\n" in status
    assert "HUB_TURN_PREPARE_VETO PASS" in receipts
    assert "HUB_TURN_IN_FLIGHT_SCOPE PASS" in receipts
    assert "HUB_TURN_DEDUP_ZERO_POSTS PASS" in receipts
    assert {entry.name for entry in (second / "p21-ui").iterdir()} == {
        "p21-ui-agenda.png",
        "p21-ui-chat.png",
        "p21-ui-reopened.png",
        "p21-ui-denied.png",
    }
    assert not list(second.glob("*.apk"))


@pytest.mark.parametrize(
    "fault,code,api35,phases",
    [
        ("preflight-blocked", 3, "NOT_RUN", []),
        ("build-blocked", 3, "NOT_RUN", []),
        ("build-failed", 1, "NOT_RUN", []),
        ("clean-blocked", 3, "NOT_RUN", ["clean35"]),
        ("focus-blocked", 3, "INCOMPLETE", ["clean35", "focus35"]),
        ("wrong-installed-probe", 1, "INCOMPLETE", ["clean35", "focus35"]),
        ("only-provider", 1, "INCOMPLETE", ["clean35", "focus35"]),
        ("no-focus-dir", 1, "INCOMPLETE", ["clean35", "focus35"]),
        ("double-focus-dir", 1, "INCOMPLETE", ["clean35", "focus35"]),
        ("phase-failure", 1, "INCOMPLETE", ["clean35", "focus35"]),
        ("p21-missing-receipt", 1, "INCOMPLETE", ["clean35", "focus35"]),
        ("p21-other-pair", 1, "INCOMPLETE", ["clean35", "focus35"]),
        ("p21-local-instead-of-socket", 1, "INCOMPLETE", ["clean35", "focus35"]),
        ("p21-ui-missing-receipt", 1, "INCOMPLETE", ["clean35", "focus35"]),
        ("p21-ui-no-permission-denial", 1, "INCOMPLETE", ["clean35", "focus35"]),
        ("hub-turn-missing-receipt", 1, "INCOMPLETE", ["clean35", "focus35"]),
        ("hub-turn-other-probe", 1, "INCOMPLETE", ["clean35", "focus35"]),
    ],
)
def test_local_runner_keeps_failure_and_does_not_claim_pass(
    work: Workspace, fault: str, code: int, api35: str, phases: list[str]
) -> None:
    result = run(work, work.sha, QA_FAULT=fault)
    assert result.returncode == code, result.stdout + result.stderr
    status = (output(result, "private_result_dir") / "resultado.txt").read_text()
    assert f"api35={api35}\napi26=NOT_RUN\nexit={code}\n" in status
    assert "receipt_gate=PASS" not in status
    assert "hub_turn_stop=2/2" not in status
    calls = trace(work)
    assert [call[-1] for call in calls if call[0] == "run"] == phases
    if fault == "preflight-blocked":
        assert calls == [["preflight", "all"]]


@pytest.mark.parametrize(
    "fault,code,api26",
    [
        ("api26-ok", 0, "PASS"),
        ("api26-no-bridge", 0, "NOT_RUN_NO_ARM64_BRIDGE"),
        ("api26-missing-smoke", 1, "INCOMPLETE"),
    ],
)
def test_optional_api26_reports_a_separate_outcome(
    work: Workspace, fault: str, code: int, api26: str
) -> None:
    image = (
        Path(work.env["ANDROID_HOME"]) / "system-images/android-26/google_apis/x86_64/system.img"
    )
    image.parent.mkdir(parents=True)
    image.write_bytes(b"synthetic marker, not a system image")
    result = run(work, work.sha, QA_FAULT=fault)
    assert result.returncode == code, result.stdout + result.stderr
    status = (output(result, "private_result_dir") / "resultado.txt").read_text()
    assert f"api35=PASS\napi26={api26}\nexit={code}\n" in status
    assert trace(work)[-1] == ["run", str(output(result, "private_build_dir")), "api26"]


@pytest.mark.parametrize(
    "fault", ["wrong-sha", "dirty", "ci", "private-signing", "reused-other-sha"]
)
def test_input_refusals_stop_before_the_handoff(work: Workspace, fault: str) -> None:
    sha, env, args = work.sha, {}, []
    if fault == "dirty":
        (work.path / "notes.txt").touch()
    elif fault == "wrong-sha":
        sha = "b" * 40
    elif fault == "ci":
        env["CI"] = "true"
    elif fault == "private-signing":
        env["TAMA_TEST_KEYSTORE_BASE64"] = "synthetic-do-not-print"
    elif fault == "reused-other-sha":
        build = Path(work.env["TMPDIR"]) / "other-revision"
        build.mkdir(mode=0o700)
        (build / "source.sha").write_text("b" * 40)
        args = [str(build)]
    result = run(work, sha, *args, **env)
    assert result.returncode == 3
    assert "blocked=" in result.stderr
    assert "synthetic-do-not-print" not in result.stderr + result.stdout
    assert not work.trace.exists()


def test_local_gitlink_intake_and_stale_native_inputs(work: Workspace, tmp_path: Path) -> None:
    subrepo = tmp_path / "authorized-proot-source"
    (subrepo / "src").mkdir(parents=True)
    (subrepo / "src/GNUmakefile").write_text("all:\n\ttrue\n")
    (subrepo / ".gitignore").write_text("*.o\n")
    git(subrepo, "init", "-q")
    git(subrepo, "add", ".")
    git(subrepo, "commit", "-qm", "local submodule fixture")
    pin = git(subrepo, "rev-parse", "HEAD")
    repo, proot = work.path, "android/deps/proot"
    (repo / ".gitignore").write_text("*.so\n*.o\n")
    (repo / ".gitmodules").write_text(f'[submodule "{proot}"]\n\tpath = {proot}\n\turl = unused\n')
    talloc = repo / "android/deps/talloc"
    talloc.mkdir(parents=True)
    for name in ("talloc.c", "talloc.h", "replace.h"):
        (talloc / name).write_text(f"/* pinned {name} */\n")
    git(repo, "add", ".gitmodules", ".gitignore", "android/deps/talloc")
    git(repo, "update-index", "--add", "--cacheinfo", f"160000,{pin},{proot}")
    git(repo, "commit", "-qm", "pin local submodule fixture")

    def check_inputs() -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [
                "bash",
                "-euc",
                ". scripts/android/tama-handoff-context.sh; tama_handoff_build_inputs",
            ],
            cwd=repo,
            env=work.env,
            capture_output=True,
            text=True,
            timeout=10,
            check=False,
        )

    missing = check_inputs()
    assert missing.returncode == 3 and "prepare_pinned_proot" in missing.stderr
    git(
        repo,
        "-c",
        "protocol.file.allow=always",
        "-c",
        f"submodule.{proot}.url={subrepo}",
        "submodule",
        "update",
        "--init",
        "--checkout",
        "--no-fetch",
        proot,
    )
    assert check_inputs().returncode == 0
    for extra in (talloc / "stale.o", talloc / ".extra.h"):
        extra.touch()
        rejected = check_inputs()
        assert rejected.returncode == 3 and "noncanonical_vendor_talloc_input" in rejected.stderr
        assert extra.is_file()
        extra.unlink()
    header = talloc / "replace.h"
    original = header.read_bytes()
    header.unlink()
    assert check_inputs().returncode == 3
    header.symlink_to("talloc.h")
    assert check_inputs().returncode == 3 and header.is_symlink()
    header.unlink()
    header.write_bytes(original)
    git(repo, "update-index", "--assume-unchanged", "android/deps/talloc/replace.h")
    header.write_bytes(b"changed despite clean status")
    assert check_inputs().returncode == 3
    header.write_bytes(original)
    assert check_inputs().returncode == 0
    stale_obj = repo / proot / "src/stale.o"
    stale_obj.touch()
    stale = check_inputs()
    assert stale.returncode == 3 and "proot_build_input_not_fresh" in stale.stderr
    assert stale_obj.is_file()
    stale_obj.unlink()
    payload = repo / "android/src/android/app/src/main/jniLibs/arm64-v8a/libproot.so"
    payload.parent.mkdir(parents=True)
    payload.write_bytes(b"synthetic old build")
    assert git(repo, "status", "--porcelain", "--ignore-submodules=none") == ""
    stale = check_inputs()
    assert stale.returncode == 3 and "preexisting_build_payload" in stale.stderr
    assert payload.read_bytes() == b"synthetic old build"
    payload.unlink()
    git(repo / proot, "commit", "--allow-empty", "-qm", "a different pin")
    other = check_inputs()
    assert other.returncode == 3 and "prepare_pinned_proot" in other.stderr
