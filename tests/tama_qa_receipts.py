# SPDX-License-Identifier: GPL-3.0-or-later
"""Synthetic receipts, not APKs or Android results, for testing the QA runners."""

import hashlib
import tempfile
from pathlib import Path

APP = "ai.tama.assistant.tamav2test"
CASE_STEPS = {
    "poco-bootstrap": (),
    **{
        f"provider-{code}": (
            f"HTTP_{code}_CARD",
            f"HTTP_{code}_DETAILS",
            f"HTTP_{code}_ROOM_AND_COUNT",
        )
        for code in (401, 402, 403, 404)
    },
    "provider-429-retry": ("RATE_LIMIT_ONE_BOUNDED_RETRY",),
    "provider-429-stop": ("RATE_LIMIT_STOP_BEFORE_REDISPATCH",),
    "provider-cost": ("COST_VETO_ZERO_POSTS",),
    "provider-cost-retry": ("COST_VETO_BEFORE_REDISPATCH",),
    **{
        name: ("FIXTURE_CASE",)
        for name in (
            "browser-loopback browser-anime browser-http-error browser-history browser-public "
            "browser-empty browser-redirect browser-timeout browser-stop browser-tab "
            "reference-gallery reference-refusals pip-pack pip-pause pip-reduced"
        ).split()
    },
}
CASE_STEPS["provider-403"] += ("REOPENED_PRIOR_REPLY_CLEAN",)


def make_candidate(directory: Path, source: str) -> Path:
    candidate = Path(tempfile.mkdtemp(prefix="tama-handoff-qa.", dir=directory))
    (candidate / "source.sha").write_text(source + "\n")
    (candidate / "cert.sha").write_text("c" * 64 + "\n")
    app, probe = b"synthetic candidate", b"synthetic probe"
    (candidate / "candidate.apk").write_bytes(app)
    (candidate / "guest-androidTest.apk").write_bytes(probe)
    (candidate / "candidate.txt").write_text(
        f"apk_sha256={hashlib.sha256(app).hexdigest()}\n"
        f"probe_sha256={hashlib.sha256(probe).hexdigest()}\nsize={len(app)}\n"
    )
    return candidate


def make_phase(candidate: Path, phase: str, fault: str | None = None) -> Path:
    root = Path(tempfile.mkdtemp(prefix="run.", dir=candidate))
    evidence = root / "tama-integration-evidence"
    evidence.mkdir()
    manifest = (candidate / "candidate.txt").read_text()
    source = (candidate / "source.sha").read_text().strip()
    seal = dict(line.split("=") for line in manifest.splitlines())
    app_sha, probe_sha, size = seal["apk_sha256"], seal["probe_sha256"], seal["size"]
    (evidence / "candidate.txt").write_text(manifest)
    status = 1 if fault == "phase-failure" else 0
    if phase == "api26" and fault == "api26-no-bridge":
        status = 3
    scope = "all" if fault == "wrong-scope" else phase
    (evidence / "handoff-status.txt").write_text(
        f"source={source}\napp_sha256={app_sha}\nprobe_sha256={probe_sha}\ndelivery=forbidden\n"
        f"phase={phase} exit={status}\nscope={scope} exit={status}\n"
        + ("provider_case=provider-403\n" if fault == "only-provider" else "")
    )
    if phase == "api26":
        outcome = (
            "blocked_no_arm64_translation_install_not_attempted" if status == 3 else "clean_pass"
        )
        (evidence / "api26.txt").write_text(
            f"android_api=26\ncandidate_sha256={app_sha}\nresult={outcome}\n"
        )
        if status == 3 or fault == "api26-missing-smoke":
            return root
    if phase in {"clean35", "api26"}:
        api = 26 if phase == "api26" else 35
        (evidence / f"smoke-api{api}.txt").write_text(
            f"sha256={app_sha} bytes={size} primaryCpuAbi=arm64-v8a matches_seal=true\n"
            "launch=pass; junit=1/1; checkpoints=12/12; screen_samples=pass; app_crash_anr_markers=0; "
            f"guest_egress=loopback-only; sha256={app_sha}\n"
        )
        (evidence / f"clean-api{api}.txt").write_text(
            "LOOPBACK_STREAM_PARTIAL PASS\nLOOPBACK_403_PREVIOUS_REPLY_UNCHANGED PASS\n"
        )
        (evidence / f"clean-probe-api{api}.txt").write_text(
            f"probe_sha256={probe_sha}; matches_seal=true\n"
        )
        extra = "; http_403_history_reopened=pass" if api == 35 else ""
        if fault != "missing-reopen":
            (evidence / f"reopen-api{api}.txt").write_text(
                f"api={api}; process_stop=pass; room_stream_reopened=pass; habitat_care_reopened=pass"
                f"{extra}; sha256={app_sha}\n"
            )
        return root
    detailed = root / "tama-reference-evidence"
    detailed.mkdir()
    if fault == "wrong-installed-probe":
        probe_sha = "d" * 64
    (detailed / "device.log").write_text(
        f"source={source}\ninstalled={APP} sha256={app_sha}\ninstalled={APP}.test sha256={probe_sha}\n"
        "translated_launcher=pass; command_exit=0\negress_fence_after_tests=pass\n"
        "app_crash_anr_markers=0\n"
    )
    (detailed / "functional-receipt.txt").write_text(
        f"browser=10/10; editor=2/2; habitat=3/3; provider=8/8; sha256={app_sha}\n"
    )
    for name, steps in CASE_STEPS.items():
        if fault == "focus-7" and name == "provider-429-stop":
            continue
        (detailed / f"{name}.log").write_text(f"{name} PASS (AndroidJUnitRunner, 1 test)\n")
        if name == "provider-403":
            if fault == "failed-step":
                steps = (*steps, "FIXTURE_SECOND")
            elif fault == "missing-room-step":
                steps = ("UNRELATED_FIXTURE",)
        suffix = "FIXTURE_SECOND FAIL\n" if "FIXTURE_SECOND" in steps else ""
        if steps:
            (detailed / f"{name}-steps.log").write_text(
                "".join(f"{step} START\n{step} PASS\n" for step in steps) + suffix
            )
    return root
