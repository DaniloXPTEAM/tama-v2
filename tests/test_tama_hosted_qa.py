# SPDX-License-Identifier: GPL-3.0-or-later
"""Synthetic checks of the CI routing and experimental artifact gate, never an Android run."""

import os
import subprocess
from pathlib import Path

import pytest

from tests.tama_qa_receipts import make_candidate, make_phase

ROOT = Path(__file__).resolve().parents[1]
SHA = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()


def shell(source: str, *args: Path, env: dict[str, str] | None = None):
    return subprocess.run(
        ["bash", "-euo", "pipefail", "-c", source, "tama-hosted-qa", *map(str, args)],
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
    [
        None,
        "probe-drift",
        "app-drift",
        "phase-failure",
        "missing-reopen",
        "focus-7",
        "failed-step",
        "missing-room-step",
        "wrong-installed-probe",
        "wrong-scope",
        "only-provider",
        "same-run",
        "p21-missing-receipt",
        "p21-other-pair",
        "p21-local-instead-of-socket",
        "p21-no-process-stop",
        "p21-duplicate-step",
        "p21-no-daily-log",
    ],
)
def test_experimental_stage_requires_both_guest_runs_and_the_same_binary_pair(tmp_path, fault):
    candidate = make_candidate(tmp_path, SHA)
    clean = make_phase(candidate, "clean35", fault)
    focus = make_phase(candidate, "focus35", fault)
    if fault == "probe-drift":
        (candidate / "guest-androidTest.apk").write_bytes(b"after")
    elif fault == "app-drift":
        (candidate / "candidate.apk").write_bytes(b"after")
    elif fault == "same-run":
        focus = clean
    result = shell(
        f'. scripts/android/tama-qa-evidence.sh; stage_passed "$1" "$2" "$3" {SHA}',
        candidate,
        clean,
        focus,
    )
    assert (result.returncode == 0) == (fault is None), result.stderr


def test_logged_exit_is_the_child_exit_not_tee(tmp_path):
    log = tmp_path / "stage.log"
    result = shell(
        '. scripts/android/tama-qa-evidence.sh; run_logged "$1" bash -c "echo probe; exit 3"', log
    )
    assert result.returncode == 3
    assert log.read_text() == result.stdout == "probe\n"
