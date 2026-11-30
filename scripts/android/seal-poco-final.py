#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Retain a qualified candidate only as short-lived authenticated ciphertext."""

import os
import re
import runpy
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent


def main():
    os.umask(0o077)
    assert (
        os.environ.get("GITHUB_ACTIONS") == "true"
        and os.environ.get("RUNNER_ENVIRONMENT") == "github-hosted"
    )
    assert (
        os.environ.get("GITHUB_REPOSITORY") == "DaniloXPTEAM/tama-v2"
        and os.environ.get("GITHUB_RUN_ATTEMPT") == "1"
    )
    assert os.environ.get("GITHUB_REF") == "refs/heads/arena/a4704b56-tama-v2"
    assert (
        os.environ.get("GITHUB_WORKFLOW_REF")
        == os.environ["GITHUB_REPOSITORY"]
        + "/.github/workflows/tama-poco-final.yml@"
        + os.environ["GITHUB_REF"]
    )
    assert re.fullmatch(r"[0-9a-f]{40}", os.environ.get("GITHUB_SHA", ""))
    stage = Path(os.environ["RUNNER_TEMP"]) / "tama-poco-validation"
    attest = runpy.run_path(str(HERE / "poco-final-drive.py"))
    apk, size, sha = attest["candidate_seal"](stage)
    assert (stage / "baseline-status.txt").read_text("ascii") == "external-access-blocked\n"
    assert not (stage / "upgrade-receipt.txt").exists()
    cert = (
        HERE / "poco-transport-recipient.pem"
    )  # Public one-time certificate; private key stays off CI.
    sealed = Path(os.environ["RUNNER_TEMP"]) / "tama-poco-pending"
    sealed.mkdir(mode=0o700)
    envelope = sealed / "candidate.cms"
    for args in (
        ["x509", "-in", str(cert), "-checkend", "1800", "-noout"],
        [
            "cms",
            "-encrypt",
            "-binary",
            "-aes-256-gcm",
            "-outform",
            "DER",
            "-in",
            str(apk),
            "-out",
            str(envelope),
            str(cert),
        ],
    ):
        subprocess.run(
            ["openssl", *args], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL
        )
    assert size < envelope.stat().st_size <= size + 16384
    status = "awaiting-private-Drive-readback"
    receipt = (
        f"status={status}\nsource={os.environ['GITHUB_SHA']}\n"
        f"size={size}\nsha256={sha}\ncms_sha256={attest['digest'](envelope)}\n"
        f"{attest['WARNING']}\n"
    )
    (sealed / "receipt.txt").write_text(receipt, encoding="utf-8")
    print(
        f"::notice title=POCO sealed retention::status={status}; size={size}; sha256={sha}; ciphertext_sha256={attest['digest'](envelope)}; NOT DELIVERED"
    )


if __name__ == "__main__":
    try:
        main()
    except Exception:
        print(
            "::error title=POCO sealed retention::Cannot retain an unqualified candidate.",
            file=sys.stderr,
        )
        raise SystemExit(1) from None
