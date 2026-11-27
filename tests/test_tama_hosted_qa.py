# SPDX-License-Identifier: GPL-3.0-or-later
"""Synthetic checks of the CI routing and experimental artifact gate, never an Android run."""

import hashlib
import os
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
SHA = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
APP = "ai.tama.assistant.tamav2test"
CASES = (
    "poco-bootstrap provider-401 provider-402 provider-403 provider-404 provider-429-retry "
    "provider-429-stop provider-cost provider-cost-retry browser-loopback browser-anime "
    "browser-http-error browser-history browser-public browser-empty browser-redirect "
    "browser-timeout browser-stop browser-tab reference-gallery reference-refusals pip-pack "
    "pip-pause pip-reduced"
).split()


def shell(source: str, *args: Path, env: dict[str, str] | None = None):
    return subprocess.run(
        ["bash", "-c", source, "tama-hosted-qa", *map(str, args)],
        cwd=ROOT,
        env=env if env is not None else {"PATH": os.defpath},
        text=True,
        capture_output=True,
        timeout=12,
        check=False,
    )


@pytest.mark.parametrize(
    "changes,expected",
    [
        ({}, 0),
        ({"RUNNER_ENVIRONMENT": "self-hosted"}, 3),
        ({"GITHUB_EVENT_NAME": "pull_request"}, 3),
        ({"GITHUB_JOB": "another-job"}, 3),
        ({"GITHUB_WORKFLOW_REF": "ordinary-ci"}, 3),
        ({"GITHUB_SHA": "b" * 40, "GITHUB_WORKFLOW_SHA": "b" * 40}, 3),
        ({"GITHUB_WORKFLOW_SHA": "b" * 40}, 3),
        ({"TAMA_TEST_KEYSTORE_BASE64": "synthetic-not-a-key"}, 3),
        ({"TAMA_HOSTED_INTEGRATION_QA": ""}, 3),
    ],
)
def test_disposable_ci_lane_requires_exact_workflow_and_rejects_private_signing(changes, expected):
    ref = "refs/heads/arena/a4704b56-tama-v2"
    env = {
        "PATH": os.defpath,
        "TAMA_HOSTED_INTEGRATION_QA": "true",
        "CI": "true",
        "GITHUB_ACTIONS": "true",
        "GITHUB_EVENT_NAME": "push",
        "RUNNER_ENVIRONMENT": "github-hosted",
        "GITHUB_REPOSITORY": "DaniloXPTEAM/tama-v2",
        "GITHUB_JOB": "android-guest",
        "GITHUB_REF": ref,
        "GITHUB_WORKFLOW_REF": f"DaniloXPTEAM/tama-v2/.github/workflows/tama-android-real-qa.yml@{ref}",
        "GITHUB_SHA": SHA,
        "GITHUB_WORKFLOW_SHA": SHA,
    }
    result = shell(
        "set -eu; . scripts/android/tama-handoff-context.sh; tama_handoff_context",
        env={**env, **changes},
    )
    assert result.returncode == expected
    assert "synthetic-not-a-key" not in result.stdout + result.stderr


@pytest.mark.parametrize(
    "fault",
    [None, "probe-drift", "app-drift", "phase-failure", "missing-reopen", "focus-7", "failed-step"],
)
def test_experimental_stage_requires_both_guest_runs_and_the_same_binary_pair(tmp_path, fault):
    candidate = tmp_path / "candidate"
    clean, focus = tmp_path / "clean", tmp_path / "focus"
    candidate.mkdir()
    (candidate / "source.sha").write_text(SHA + "\n")
    (candidate / "cert.sha").write_text("c" * 64 + "\n")
    app_bytes, probe_bytes = b"synthetic candidate", b"synthetic probe"
    apk, probe = candidate / "candidate.apk", candidate / "guest-androidTest.apk"
    apk.write_bytes(app_bytes)
    probe.write_bytes(probe_bytes)
    app_sha, probe_sha = [hashlib.sha256(data).hexdigest() for data in (app_bytes, probe_bytes)]
    size = len(app_bytes)
    manifest = f"apk_sha256={app_sha}\nprobe_sha256={probe_sha}\nsize={size}\n"
    (candidate / "candidate.txt").write_text(manifest)
    smoke = clean / "tama-integration-evidence"
    detailed = focus / "tama-reference-evidence"
    detailed.mkdir(parents=True)
    for root, phase in ((clean, "clean35"), (focus, "focus35")):
        evidence = root / "tama-integration-evidence"
        evidence.mkdir(parents=True)
        (evidence / "candidate.txt").write_text(manifest)
        status = 1 if phase == "focus35" and fault == "phase-failure" else 0
        (evidence / "handoff-status.txt").write_text(
            f"source={SHA}\napp_sha256={app_sha}\nprobe_sha256={probe_sha}\n"
            f"phase={phase} exit={status}\nscope={phase} exit={status}\n"
        )
    (smoke / "smoke-api35.txt").write_text(
        f"sha256={app_sha} bytes={size} primaryCpuAbi=arm64-v8a matches_seal=true\n"
        "launch=pass; junit=1/1; checkpoints=12/12; screen_samples=pass; app_crash_anr_markers=0; "
        f"guest_egress=loopback-only; sha256={app_sha}\n"
    )
    (smoke / "clean-api35.txt").write_text(
        "LOOPBACK_STREAM_PARTIAL PASS\nLOOPBACK_403_PREVIOUS_REPLY_UNCHANGED PASS\n"
    )
    (smoke / "clean-probe-api35.txt").write_text(f"probe_sha256={probe_sha}; matches_seal=true\n")
    if fault != "missing-reopen":
        (smoke / "reopen-api35.txt").write_text(
            "api=35; process_stop=pass; room_stream_reopened=pass; habitat_care_reopened=pass; "
            f"http_403_history_reopened=pass; sha256={app_sha}\n"
        )
    (detailed / "device.log").write_text(
        f"source={SHA}\ninstalled={APP} sha256={app_sha}\ninstalled={APP}.test sha256={probe_sha}\n"
        "translated_launcher=pass; command_exit=0\negress_fence_after_tests=pass\n"
        "app_crash_anr_markers=0\n"
    )
    (detailed / "functional-receipt.txt").write_text(
        f"browser=10/10; editor=2/2; habitat=3/3; provider=8/8; sha256={app_sha}\n"
    )
    for name in CASES:
        if fault == "focus-7" and name == "provider-429-stop":
            continue
        (detailed / f"{name}.log").write_text(f"{name} PASS (AndroidJUnitRunner, 1 test)\n")
        suffix = (
            "FIXTURE_SECOND FAIL\n" if fault == "failed-step" and name == "provider-403" else ""
        )
        (detailed / f"{name}-steps.log").write_text("FIXTURE_CASE PASS\n" + suffix)
    if fault == "probe-drift":
        probe.write_bytes(b"after")
    elif fault == "app-drift":
        apk.write_bytes(b"after")
    result = shell(
        f'. scripts/android/tama-hosted-qa.sh; stage_passed "$1" "$2" "$3" {SHA}',
        candidate,
        clean,
        focus,
    )
    assert (result.returncode == 0) == (fault is None), result.stderr


def test_logged_exit_is_the_child_exit_not_tee(tmp_path):
    log = tmp_path / "stage.log"
    result = shell(
        '. scripts/android/tama-hosted-qa.sh; run_logged "$1" bash -c "echo probe; exit 3"', log
    )
    assert result.returncode == 3
    assert log.read_text() == result.stdout == "probe\n"
