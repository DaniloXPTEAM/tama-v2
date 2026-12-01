# SPDX-License-Identifier: GPL-3.0-or-later
"""Synthetic checks of the CI routing and experimental artifact gate, never an Android run."""

import os
import re
import subprocess
from pathlib import Path

import pytest

from tests.tama_qa_receipts import (
    HUB_TURN_CASE_STEPS,
    P21_UI_CASE_STEPS,
    P21_UI_IMAGES,
    make_candidate,
    make_phase,
)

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
        "p21-ui-missing-receipt",
        "p21-ui-other-pair",
        "p21-ui-no-process-stop",
        "p21-ui-no-permission-denial",
        "p21-ui-missing-picture",
        "hub-turn-missing-receipt",
        "hub-turn-other-app",
        "hub-turn-other-probe",
        "hub-turn-no-reopen",
        "hub-turn-no-process-stop",
        "hub-turn-no-port-proof",
        "hub-turn-legacy-stop",
        "hub-turn-no-dedup",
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


def test_p21_mainactivity_probe_matches_receipt_and_picture_allowlist():
    # Check the real source-to-runner contract, not just the manufactured receipts.
    harness = (ROOT / "scripts/android/tama-reference-emulator.sh").read_text()
    probes = ROOT / "android/src/android/app/src/androidTest/java/io/github/nanomuse/isolated"
    source = (probes / "ScheduledRoutineInstrumentedTest.kt").read_text()
    evidence = (probes / "ReferenceEmulatorEvidence.kt").read_text()
    selected = re.findall(r"\bp21_test (p21-ui-[\w-]+) (\w+) \|\|", harness)
    assert [case for case, _ in selected] == list(P21_UI_CASE_STEPS)
    for case, method in selected:
        body = source.split(f"@Test fun {method}()", 1)[1].split("\n    }\n", 1)[0]
        assert re.findall(r'evidence\.step\("(P21_UI_\w+)"\)', body) == list(
            P21_UI_CASE_STEPS[case]
        )
    assert 'dir.resolve("$name.png")' in evidence
    stems = re.findall(r'evidence\.screen\(ui, "(p21-ui-[^"\n]+)"\)', source)
    assert [f"{stem}.png" for stem in stems] == list(P21_UI_IMAGES)
    brace_list = "p21-ui-{" + ",".join(stem.removeprefix("p21-ui-") for stem in stems) + "}.png"
    assert f'for image in {brace_list}; do copy_evidence "$target" "$image"; done' in harness


def test_persistent_hub_stop_probe_and_full_focus_route_match_the_receipt():
    harness = (ROOT / "scripts/android/tama-reference-emulator.sh").read_text()
    probes = ROOT / "android/src/android/app/src/androidTest/java/io/github/nanomuse/isolated"
    source = (probes / "PersistentHubTurnInstrumentedTest.kt").read_text()
    selected = re.findall(r"\bhub_turn_test (hub-turn-[\w-]+) (\w+) \|\|", harness)
    assert [case for case, _ in selected] == list(HUB_TURN_CASE_STEPS)
    for case, method in selected:
        body = source.split(f"@Test fun {method}()", 1)[1].split("\n    }\n", 1)[0]
        assert re.findall(r'evidence\.step\("(HUB_TURN_\w+)"\)', body) == list(
            HUB_TURN_CASE_STEPS[case]
        )
    assert "-e tama_hub_turn_stop true" in harness
    assert 'getString("tama_hub_turn_stop") == "true"' in source
    assert (
        harness.index("hub_turn_test hub-turn-write")
        < harness.index("focus_force_stop hub-turn")
        < harness.index("hub_turn_test hub-turn-reopen")
    )
    provider_only = harness.index("provider-only-receipt.txt")
    assert (
        harness.index('exit "$fail"', provider_only)
        < harness.index("if ! run_hub_turn_stop; then", provider_only)
        < harness.index("run_public_browser ui-only", provider_only)
    )


def test_logged_exit_is_the_child_exit_not_tee(tmp_path):
    log = tmp_path / "stage.log"
    result = shell(
        '. scripts/android/tama-qa-evidence.sh; run_logged "$1" bash -c "echo probe; exit 3"', log
    )
    assert result.returncode == 3
    assert log.read_text() == result.stdout == "probe\n"
