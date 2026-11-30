#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Read registered .8 bytes and deliver/read back one audited .9 on the private runner."""

from __future__ import annotations

import hashlib
import json
import os
import re
import runpy
import sys
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import build_opener
from uuid import uuid4

GENERIC = runpy.run_path(str(Path(__file__).with_name("deliver-private-drive.py")))
API, APK, FOLDER, ID = (GENERIC[key] for key in ("DRIVE", "APK", "FOLDER", "ID"))
# Reuse the owner-only folder authorized for the POCO evaluation, without
# replacing its registered .8 or granting any additional permission.
DESTINATION_ID = "1Tsl_3QFwkQARnoKQIdeDKQ3kApLJaBUx"
BASELINE_ID = "1FEpNHNkrlmWzwed7bYCIzqmGovILrS9u"
BASELINE_SIZE = 79_274_259
BASELINE_SHA = "fcb8b8dc580b629e994bfd46becefe46cbde227787982a7afa204477fead23ca"
# Bind the transport to the already-verified Drive owner, without storing an account ID/name.
OWNER_SHA = "fd15bfe974b647dd9bb488c9ae9ee5c17b08480bec95221cef4d80feba45df84"
CERT = "e59cba96efa4eb219ed5a1903fd68f87aabb6cd27507cd6f88d104e25e0f934f"
WARNING = (
    "ATUALIZAÇÃO SOBRE `.8` ORIGINAL NÃO VALIDADA — NÃO INSTALAR POR CIMA SEM NOVA AUTORIZAÇÃO"
)
NAME = "Tama-V2-Test-teste.9-poco.apk"
FIELDS = "id,name,parents,ownedByMe,shared,trashed,mimeType,size,sha256Checksum,capabilities(canDownload)"


class Stop(Exception):
    """Only fixed, safe-to-report reasons. Never log raw HTTP errors or URLs."""


def require(condition, reason):
    if not condition:
        raise Stop(reason)


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


class FinalDrive(GENERIC["Drive"]):
    def object(self, url, **kwargs):
        with self.call(url, **kwargs) as response:
            return GENERIC["_object"](response)

    def require_expected_owner(self):
        user = self.object(API + "/about?fields=user(permissionId)").get("user", {})
        pid = user.get("permissionId", "")
        require(
            isinstance(pid, str) and hashlib.sha256(pid.encode()).hexdigest() == OWNER_SHA,
            "unexpected Drive owner",
        )

    def require_destination(self):
        fields = "id,ownedByMe,shared,trashed,mimeType,capabilities(canAddChildren)"
        data = self.object(f"{API}/files/{DESTINATION_ID}?" + urlencode({"fields": fields}))
        require(
            data.get("id") == DESTINATION_ID
            and data.get("ownedByMe") is True
            and data.get("shared") is False
            and data.get("trashed") is False
            and data.get("mimeType") == FOLDER
            and data.get("capabilities", {}).get("canAddChildren") is True,
            "registered POCO folder is not an owner-only writable destination",
        )
        self.require_owner_only(DESTINATION_ID)

    def require_unused_name(self):
        files = self.object(
            API
            + "/files?"
            + urlencode(
                {
                    "q": f"'{DESTINATION_ID}' in parents and name = '{NAME}' and trashed = false",
                    "fields": "nextPageToken,incompleteSearch,files(id)",
                    "pageSize": 2,
                    "spaces": "drive",
                }
            )
        )
        # After a failed/ambiguous PUT, never overwrite or silently upload a duplicate.
        require(
            files.get("files") == []
            and not files.get("incompleteSearch")
            and not files.get("nextPageToken"),
            "the .9 filename is already in use or could not be checked in the registered folder",
        )

    def metadata(self, file_id, size, sha, *, folder=None, name=None):
        require(isinstance(file_id, str) and ID.fullmatch(file_id), "unexpected Drive ID")
        data = self.object(f"{API}/files/{file_id}?" + urlencode({"fields": FIELDS}))
        require(
            data.get("id") == file_id
            and data.get("ownedByMe") is True
            and data.get("shared") is False
            and data.get("trashed") is False
            and data.get("mimeType") == APK
            and data.get("capabilities", {}).get("canDownload") is True,
            "unexpected Drive file scope",
        )
        require(
            data.get("size") == str(size) and data.get("sha256Checksum") == sha,
            "Drive metadata does not match the seal",
        )
        require(folder is None or data.get("parents") == [folder], "unexpected Drive parent")
        require(name is None or data.get("name") == name, "unexpected Drive filename")
        self.require_owner_only(file_id)
        return data

    def download_exact(self, file_id, size, sha, dest):
        require(
            isinstance(file_id, str)
            and ID.fullmatch(file_id)
            and 0 < size < 104_857_600
            and re.fullmatch(r"[0-9a-f]{64}", sha),
            "unexpected download request",
        )
        require(not dest.exists(), "download target already exists")
        check = hashlib.sha256()
        total = 0
        try:
            with self.call(
                f"{API}/files/{file_id}?alt=media", headers={"Accept-Encoding": "identity"}
            ) as response:
                require(response.status == 200, "Drive did not return the complete body")
                with dest.open("xb") as out:
                    while chunk := response.read(1024 * 1024):
                        total += len(chunk)
                        require(total <= size, "Drive returned too many bytes")
                        out.write(chunk)
                        check.update(chunk)
            require(
                total == size and check.hexdigest() == sha,
                "bytes read from Drive do not match the seal",
            )
        except BaseException:
            dest.unlink(missing_ok=True)
            raise

    def put_new_file(self, metadata, size, content, fields="id"):
        require(metadata.get("parents") == [DESTINATION_ID], "unexpected upload destination")
        mime = metadata["mimeType"]
        upload_url = (
            GENERIC["UPLOAD"] + "?" + urlencode({"uploadType": "resumable", "fields": fields})
        )
        with self.call(
            upload_url,
            method="POST",
            body=metadata,
            headers={
                "X-Upload-Content-Type": mime,
                "X-Upload-Content-Length": str(size),
            },
        ) as response:
            session = GENERIC["validate_upload_url"](response.headers.get("Location", ""))
        self.require_destination()
        return self.object(
            session,
            method="PUT",
            body=content,
            headers={"Content-Type": mime, "Content-Length": str(size)},
        )

    def probe_round_trip(self):
        self.require_destination()
        self.require_unused_name()
        nonce = uuid4().hex
        content = f"TAMA POCO transport probe {nonce}\n".encode("ascii")
        metadata = {
            "name": f"tama-poco-transport-probe-{nonce}.txt",
            "parents": [DESTINATION_ID],
            "mimeType": "text/plain",
            "appProperties": {"tamaPocoProbe": nonce},
        }
        result = self.put_new_file(
            metadata, len(content), content, fields=FIELDS + ",appProperties"
        )
        file_id = result.get("id")
        require(
            isinstance(file_id, str)
            and ID.fullmatch(file_id)
            and file_id not in (BASELINE_ID, DESTINATION_ID)
            and all(result.get(key) == value for key, value in metadata.items())
            and result.get("ownedByMe") is True
            and result.get("trashed") is False,
            "temporary file identity not verified; no cleanup of an unknown file",
        )
        url = f"{API}/files/{file_id}"
        try:
            require(
                result.get("shared") is False
                and result.get("capabilities", {}).get("canDownload") is True,
                "temporary file is not private and downloadable",
            )
            self.require_owner_only(file_id)
            with self.call(url + "?alt=media", headers={"Accept-Encoding": "identity"}) as response:
                require(
                    response.status == 200 and response.read(len(content) + 1) == content,
                    "temporary file byte readback did not match",
                )
            self.require_owner_only(file_id)
            self.require_destination()
        finally:
            # Only the new synthetic file whose unique marker, name, parent and
            # owner were verified above. Never delete or work on existing files.
            cleanup = self.object(
                url + "?fields=id,trashed", method="PATCH", body={"trashed": True}
            )
            require(
                cleanup.get("id") == file_id and cleanup.get("trashed") is True,
                "temporary file cleanup not confirmed",
            )

    def push_one(self, folder, apk, size, sha, description):
        with apk.open("rb") as src:
            result = self.put_new_file(
                {"name": NAME, "parents": [folder], "mimeType": APK, "description": description},
                size,
                src,
            )
        file_id = result.get("id", "")
        self.metadata(file_id, size, sha, folder=folder, name=NAME)
        self.require_owner_only(folder)
        return file_id


def connect():
    raw = os.environ.get("TAMA_TEST_DRIVE_OAUTH_JSON")
    require(raw, "Drive OAuth setting absent in the hosted runner")
    opener = build_opener(GENERIC["NoRedirect"]())
    try:
        token = GENERIC["login"](opener, json.loads(raw))
    except (KeyError, TypeError, ValueError):
        raise Stop("Drive OAuth configuration rejected") from None
    drive = FinalDrive(opener, token)
    drive.require_expected_owner()
    return drive


def clean_seal(stage):
    sha = os.environ["TAMA_EVAL_SHA256"]
    require(re.fullmatch(r"[0-9a-f]{64}", sha), "unexpected candidate SHA")
    apk = stage / "candidate.apk"
    size = apk.stat().st_size
    require(0 < size < 104_857_600 and digest(apk) == sha, "candidate does not match audited bytes")
    require(
        (stage / "smoke-receipt.txt").read_text("ascii").splitlines()
        == [
            f"sha256={sha} bytes={size} primaryCpuAbi=arm64-v8a matches_seal=true",
            "launch=pass; junit=1/1; checkpoints=11/11; screen_samples=pass; app_crash_anr_markers=0; "
            f"guest_egress=loopback-only; sha256={sha}",
        ],
        "missing or mismatched clean smoke receipt",
    )
    return apk, size, sha


def candidate_seal(stage):
    apk, size, sha = clean_seal(stage)
    receipt = stage / "functional-receipt.txt"
    require(
        receipt.is_file()
        and receipt.read_text("ascii") == f"browser=5/5; editor=2/2; habitat=3/3; sha256={sha}\n",
        "missing or mismatched focused receipts",
    )
    return apk, size, sha


def main(stage, op):
    drive = connect()
    if op == "destination":
        drive.require_destination()
        drive.require_unused_name()
        print(
            "::notice title=POCO Drive destination::registered folder=owner-only; writable=yes; .9 slot=free; writes=0"
        )
        return
    if op == "probe":
        drive.probe_round_trip()
        print(
            "::notice title=POCO Drive round trip::owner-only; synthetic text; create=pass; byte_readback=pass; cleanup=trashed"
        )
        return
    if op in ("baseline", "preflight"):
        drive.metadata(BASELINE_ID, BASELINE_SIZE, BASELINE_SHA, folder=DESTINATION_ID)
        stage.mkdir(exist_ok=True, mode=0o700)
        path = stage / "upgrade-baseline.apk"
        drive.download_exact(BASELINE_ID, BASELINE_SIZE, BASELINE_SHA, path)
        drive.metadata(BASELINE_ID, BASELINE_SIZE, BASELINE_SHA, folder=DESTINATION_ID)
        print(
            f"::notice title=POCO Drive original::alt=media; size={BASELINE_SIZE}; sha256={BASELINE_SHA}; ACL=owner-only"
        )
        if op == "preflight":
            path.unlink()
        return
    require(op == "deliver", "unexpected operation")
    apk, size, sha = candidate_seal(stage)
    status = (stage / "baseline-status.txt").read_text("ascii").strip()
    upgrade = stage / "upgrade-receipt.txt"
    approved = status == "available"
    if approved:
        require(
            upgrade.read_text("ascii")
            == f"original_upgrade=true; baseline_sha256={BASELINE_SHA}; candidate_sha256={sha}\n",
            "missing original upgrade receipt",
        )
    else:
        require(
            status == "external-access-blocked" and not upgrade.exists(),
            "baseline absent without a verified external block",
        )
    source = os.environ["GITHUB_SHA"]
    require(re.fullmatch(r"[0-9a-f]{40}", source), "unexpected source SHA")
    require(re.fullmatch(r"[0-9]+", os.environ["GITHUB_RUN_ID"]), "unexpected run ID")
    drive.require_destination()
    drive.require_unused_name()
    description = f"Commit {source}. Run {os.environ['GITHUB_RUN_ID']}. SHA-256 {sha}. " + (
        "Upgrade sobre .8 original aprovado em guest." if approved else WARNING
    )
    file_id = drive.push_one(DESTINATION_ID, apk, size, sha, description)
    # Re-open through GET alt=media. The server's checksum and PUT response alone are not enough.
    dest = stage / "drive-readback.apk"
    drive.download_exact(file_id, size, sha, dest)
    drive.metadata(file_id, size, sha, folder=DESTINATION_ID, name=NAME)
    drive.require_destination()
    print(
        f"::notice title=POCO verified Drive readback::file_id={file_id}; size={size}; sha256={sha}; ACL=owner-only; original_upgrade={'pass' if approved else 'not-validated'}"
    )


def cli():
    os.umask(0o077)
    op = sys.argv[1] if len(sys.argv) == 2 else "invalid"
    try:
        require(
            os.environ.get("GITHUB_ACTIONS") == "true"
            and os.environ.get("RUNNER_ENVIRONMENT") == "github-hosted"
            and os.environ.get("GITHUB_REPOSITORY") == "DaniloXPTEAM/tama-v2"
            and os.environ.get("GITHUB_REF") == "refs/heads/arena/a4704b56-tama-v2"
            and os.environ.get("GITHUB_RUN_ATTEMPT") == "1"
            and os.environ.get("GITHUB_WORKFLOW_REF")
            == "DaniloXPTEAM/tama-v2/.github/workflows/tama-poco-final.yml@refs/heads/arena/a4704b56-tama-v2",
            "unexpected runner identity",
        )
        require(
            op in ("destination", "probe", "preflight", "baseline", "deliver"),
            "unexpected operation",
        )
        stage = Path(os.environ["RUNNER_TEMP"]) / (
            "tama-poco-original" if op != "deliver" else "tama-poco-validation"
        )
        main(stage, op)
    except HTTPError as error:
        print(
            f"::warning title=POCO Drive transport::{op} HTTP {error.code}; inspect safe receipts before a retry"
        )
        return 3 if error.code in (401, 403, 404) else 1
    except Stop as error:
        print(f"::warning title=POCO Drive transport::{op}: {error}")
        return (
            3
            if str(error)
            in (
                "Drive OAuth setting absent in the hosted runner",
                "unexpected Drive owner",
                "Drive OAuth configuration rejected",
            )
            else 1
        )
    except (URLError, TimeoutError):
        print(f"::error title=POCO Drive transport::{op}: network or TLS unavailable")
        return 1
    except Exception:
        # The original error might carry headers, a private path or the session URL.
        print(f"::error title=POCO Drive transport::{op}: verification stopped")
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(cli())
