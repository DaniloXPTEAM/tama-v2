#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Recover only the pinned, already-encrypted POCO artifact. Never build or decrypt in CI."""

import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import secrets
import sys
import tempfile
import time
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener
from zipfile import ZipFile

REPO = "DaniloXPTEAM/tama-v2"
BRANCH = "arena/a4704b56-tama-v2"
RUN = 45900318853
ARTIFACT = 15156368628
SOURCE = "b0ed4a8d40dd42b4bf0c6eb4e0eb0d0b36923c53"
ZIP_SIZE = 79_302_526
ZIP_SHA = "c92e052529235200daa0f255339a0107f304ae0407ed3f5230a40b402a33de75"
CMS_SHA = "22b907c40b56e717c97e4eb78c83bbfcd362a73c8d5780f56788901a77f8c9c6"
APK_SIZE = 79_301_335
APK_SHA = "28c7b850dbc1de8dd0e61e96bf4e92727e32cb55e5b109de46751d7eb800067b"


class Stop(Exception):
    pass


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *_args, **_kwargs):
        return None


def need(condition, reason):
    if not condition:
        raise Stop(reason)


def stage_host(message):
    rows = re.findall(r"(?m)^Tama-Recovery-Stage: ([a-z0-9][a-z0-9-]{7,61})$", message)
    need(len(rows) == 1, "one recovery stage is required")
    return f"43857-{rows[0]}.e2b.app"


def digest(file):
    return hashlib.file_digest(file, "sha256").hexdigest()


def api_headers(credential):
    return {"Authorization": f"Bearer {credential}", "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28"}


def register_claim(opener, credential, head, run, digest_value):
    need(bool(re.fullmatch(r"[0-9a-f]{40}", head)), "invalid recovery commit")
    # Check annotations become readable only after the job ends. A live commit
    # status carries a non-secret one-way commitment, never the bearer or bytes.
    context = f"tama/poco-recovery-proof/{run}"
    data = json.dumps({"state": "success", "context": context, "description": f"sha256={digest_value}"}).encode()
    url = f"https://api.github.com/repos/{REPO}/statuses/{head}"
    headers = {**api_headers(credential), "Content-Type": "application/json"}
    with opener.open(Request(url, data=data, headers=headers, method="POST"), timeout=30) as response:
        need(response.status == 201, "GitHub did not register the live recovery proof")
        value = json.loads(response.read(65536))
        need(value["context"] == context and value["state"] == "success" and
             value["description"] == f"sha256={digest_value}", "GitHub recovery proof receipt mismatch")


def validate_archive(path):
    need(path.stat().st_size == ZIP_SIZE, "ZIP size mismatch")
    with path.open("rb") as f:
        need(digest(f) == ZIP_SHA, "ZIP digest mismatch")
    with ZipFile(path) as archive:
        members = {member.filename: member for member in archive.infolist()}
        need(len(archive.infolist()) == 2 and members.keys() == {"candidate.cms", "receipt.txt"},
             "unexpected ZIP members")
        need(0 < members["receipt.txt"].file_size <= 4096 and
             APK_SIZE < members["candidate.cms"].file_size <= APK_SIZE + 16384,
             "unexpected envelope member size")
        with archive.open("candidate.cms") as cms:
            need(digest(cms) == CMS_SHA, "CMS digest mismatch")
        rows = archive.read("receipt.txt").decode("utf-8").splitlines()
        need(rows[:5] == ["status=awaiting-private-Drive-readback", f"source={SOURCE}", f"size={APK_SIZE}",
                          f"sha256={APK_SHA}", f"cms_sha256={CMS_SHA}"], "receipt does not identify the candidate")


def fetch_archive(opener, credential, path):
    api = f"https://api.github.com/repos/{REPO}/actions/artifacts/{ARTIFACT}"
    headers = api_headers(credential)
    with opener.open(Request(api, headers=headers), timeout=30) as response:
        metadata = json.loads(response.read(65536))
    workflow = metadata["workflow_run"]
    need(metadata["id"] == ARTIFACT and metadata["expired"] is False and
         metadata["name"] == f"tama-poco-pending-{RUN}" and metadata["size_in_bytes"] == ZIP_SIZE and
         metadata["digest"] == f"sha256:{ZIP_SHA}" and workflow["id"] == RUN and
         workflow["head_sha"] == SOURCE and workflow["head_branch"] == BRANCH and
         workflow["repository_id"] == workflow["head_repository_id"] == 1462230759,
         "retained artifact metadata does not match")
    try:
        with opener.open(Request(api + "/zip", headers=headers), timeout=30):
            raise Stop("ZIP endpoint did not return a private storage redirect")
    except HTTPError as error:
        with error:
            need(error.code == 302, "GitHub did not authorize the storage redirect")
            storage = error.headers["Location"]
    parts = urlsplit(storage)
    need(parts.scheme == "https" and parts.port in (None, 443) and not parts.username and not parts.password and
         re.fullmatch(r"productionresultssa[0-9]+\.blob\.core\.windows\.net", parts.hostname or "") and
         bool(parts.path and parts.query) and not parts.fragment, "unexpected private storage location")
    # Independent request: the GitHub bearer never follows the redirect.
    with opener.open(Request(storage), timeout=90) as response, path.open("xb") as out:
        need(response.status == 200 and response.headers["Content-Length"] == str(ZIP_SIZE),
             "private storage returned unexpected ZIP length")
        remaining = ZIP_SIZE
        while remaining:
            data = response.read(min(1024 * 1024, remaining))
            need(bool(data), "private storage ended before the full ZIP")
            out.write(data)
            remaining -= len(data)
        need(not response.read(1), "private storage returned unexpected extra bytes")


def validate_inbox(host, run, secret):
    connection = http.client.HTTPSConnection(host, timeout=12)
    try:
        connection.request("GET", "/", headers={"User-Agent": "TAMA-POCO-sealed-recovery/1"})
        response = connection.getresponse()
        recognized = response.getheader("X-Tama-Transport") == "sealed-v1"
        print(f"::notice title=POCO private receiver::HTTP {response.status}; expected_receiver={'yes' if recognized else 'no'}",
              flush=True)
        need(response.status == 200 and recognized, "workspace ingress refused the non-sensitive readiness check")
    finally:
        connection.close()
    headers = {"Authorization": f"Bearer {secret}", "X-Tama-Run": run, "User-Agent": "TAMA-POCO-sealed-recovery/1"}
    # Allow briefly for the private commit status and the running job metadata.
    for attempt in range(8):
        connection = http.client.HTTPSConnection(host, timeout=12)
        try:
            connection.request("HEAD", "/receive", headers=headers)
            response = connection.getresponse()
            if response.status == 204 and response.getheader("X-Tama-Receiver") == "authenticated-v1":
                break
            recognized = response.getheader("X-Tama-Transport") == "sealed-v1"
            need(response.status in (403, 409, 425) and recognized,
                 f"workspace ingress refused authorization handshake (HTTP {response.status})")
        finally:
            connection.close()
        if attempt != 7:
            time.sleep(2)
    else:
        raise Stop("workspace receiver could not authenticate this job")
    return headers


def handoff(host, headers, path):
    connection = http.client.HTTPSConnection(host, timeout=115)
    try:
        with path.open("rb") as source:
            connection.request("POST", "/receive", body=source, headers={
                **headers, "Content-Length": str(ZIP_SIZE), "Content-Type": "application/zip",
            })
            response = connection.getresponse()
            need(response.status == 201 and response.getheader("X-Tama-Receiver") == "authenticated-v1",
                 "workspace did not confirm receipt of the exact ZIP")
    finally:
        connection.close()


def main():
    os.umask(0o077)
    need(os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("RUNNER_ENVIRONMENT") == "github-hosted" and
         os.environ.get("GITHUB_REPOSITORY") == REPO and os.environ.get("GITHUB_RUN_ATTEMPT") == "1" and
         os.environ.get("GITHUB_REF") == f"refs/heads/{BRANCH}" and
         os.environ.get("GITHUB_EVENT_NAME") == "push", "unexpected recovery runner")
    run = os.environ["GITHUB_RUN_ID"]
    need(bool(re.fullmatch(r"[1-9][0-9]{5,15}", run)), "invalid run identifier")
    host = stage_host(os.environ["TAMA_POCO_RECOVERY_REQUEST"])
    proof = Path(os.environ["RUNNER_TEMP"]) / "tama-poco-recovery-proof"
    if sys.argv[1:] == ["prepare"]:
        secret = secrets.token_hex(32)
        with proof.open("x", encoding="ascii") as out:
            out.write(secret)
        claim = hashlib.sha256(f"tama-poco-inbox-v1\n{host}\n{run}\n{secret}".encode("ascii")).hexdigest()
        register_claim(build_opener(NoRedirect()), os.environ["GH_TOKEN"], os.environ["GITHUB_SHA"], run, claim)
        print("::notice title=POCO private recovery claim::Live one-use digest registered; no credential or bytes logged.")
        return
    need(not sys.argv[1:], "unknown recovery action")
    try:
        secret = proof.read_text("ascii")
        need(bool(re.fullmatch(r"[a-f0-9]{64}", secret)), "missing one-use recovery proof")
        handoff_headers = validate_inbox(host, run, secret)
        with tempfile.TemporaryDirectory(prefix="tama-poco-recovery-", dir=os.environ["RUNNER_TEMP"]) as temporary:
            archive = Path(temporary) / "archive.zip"
            fetch_archive(build_opener(NoRedirect()), os.environ["GH_TOKEN"], archive)
            validate_archive(archive)
            print(f"::notice title=POCO sealed ZIP validated::artifact={ARTIFACT}; bytes={ZIP_SIZE}; sha256={ZIP_SHA}; CMS unchanged", flush=True)
            handoff(host, handoff_headers, archive)
    finally:
        proof.unlink(missing_ok=True)
    print("::notice title=POCO envelope recovered::Authenticated workspace acknowledged the sealed ZIP. No build or Drive upload.")


if __name__ == "__main__":
    try:
        main()
    except Stop as err:
        print(f"::error title=POCO sealed recovery::{err}", file=sys.stderr)
        sys.exit(1)
    except Exception:
        # Raw exception strings could disclose the signed storage URL or headers.
        print("::error title=POCO sealed recovery::Authenticated transfer failed; no secret or payload was logged.", file=sys.stderr)
        sys.exit(1)
