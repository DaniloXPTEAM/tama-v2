#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Fail closed on the one-off personal Test APK before it can enter a guest or Drive."""

from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import re
import runpy
import xml.etree.ElementTree as ET
from pathlib import Path, PurePosixPath
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
PARALLEL = runpy.run_path(str(HERE / "verify-parallel-apk.py"))
TEST_ID = PARALLEL["TEST_ID"]
run = PARALLEL["run"]
EDITIONS = {8: (531, "1.0.9-tama.1-teste.8-poco"), 9: (532, "1.0.9-tama.1-teste.9-poco")}
CERT = "e59cba96efa4eb219ed5a1903fd68f87aabb6cd27507cd6f88d104e25e0f934f"
PACK_CATALOG_SHA = "c9d1eeed08d8aaddfdf7215a6a5c5974a70b805d41a2c571d1a3348c4bc7eb37"
PREFIX = "assets/pet/pip-care/"
ASSETS = {
    "assets/proot-aarch64",
    "lib/arm64-v8a/libproot.so",
    "lib/arm64-v8a/libproot-loader.so",
    "lib/arm64-v8a/libproot-loader32.so",
    "lib/arm64-v8a/libpty_bridge.so",
    "lib/arm64-v8a/libgojni.so",
}
ROOTFS_NAMES = {"assets/alpine-minirootfs.tar", "assets/alpine-minirootfs.tar.gz"}
RESOURCES = (
    "string/nm_tab_chat",
    "string/settings_title",
    "string/nm_profile_online",
    "string/nm_avatar_title",
    "string/nm_reference_edit_title",
    "string/nm_habitat_title",
    "drawable/tama_habitat_atelier",
    "raw/nm_motion_idle",
    "raw/nm_motion_working",
    "raw/nm_motion_waiting",
    "raw/nm_motion_happy",
)
ANDROID = "{http://schemas.android.com/apk/res/android}"
# Merged dependencies can request these in addition to the two project manifests.
LIBRARY_PERMISSIONS = {
    f"{TEST_ID}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.BLUETOOTH",
    "android.permission.BLUETOOTH_ADMIN",
    "android.permission.BLUETOOTH_CONNECT",
    "android.permission.VIBRATE",
}


def need(condition: bool, why: str) -> None:
    if not condition:
        raise ValueError(why)


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def approved() -> dict[str, str]:
    catalog = HERE.joinpath("pip-f1-catalog.json").read_bytes()
    need(digest(catalog) == PACK_CATALOG_SHA, "The reviewed Pip inventory changed")
    return json.loads(catalog)["care_pack_sha256"]


def verify_payload(path: Path, pack: dict[str, str], rootfs_gzip: Path | None = None) -> str:
    with ZipFile(path) as apk:
        names = [item.filename for item in apk.infolist() if not item.is_dir()]
        need(len(set(names)) == len(names), "Duplicate APK entries")
        need(apk.testzip() is None, "APK ZIP CRC failed")
        missing = {name for name in ASSETS if name not in names or not apk.getinfo(name).file_size}
        need(not missing, "Required native files missing: " + ", ".join(sorted(missing)))
        rootfs_names = ROOTFS_NAMES.intersection(names)
        need(len(rootfs_names) == 1, "Expected one Alpine rootfs (.tar.gz or the linked .tar)")
        rootfs_name = next(iter(rootfs_names))
        need(apk.getinfo(rootfs_name).file_size > 0, "Alpine rootfs asset is empty")
        if rootfs_gzip is not None:
            # RootfsManager supports both. AAPT may strip .gz and inflate the asset.
            opener = Path.open if rootfs_name.endswith(".gz") else gzip.open
            with opener(rootfs_gzip, "rb") as source, apk.open(rootfs_name) as packed:
                need(
                    hashlib.file_digest(source, "sha256").digest()
                    == hashlib.file_digest(packed, "sha256").digest(),
                    "Packaged Alpine rootfs differs from the build input",
                )
        need(
            {name for name in names if name.startswith(PREFIX)} == {PREFIX + name for name in pack},
            "Pip pack does not match the eight approved entries",
        )
        for name, sha in pack.items():
            need(
                digest(apk.read(PREFIX + name)) == sha,
                "Pip bytes differ from the approved inventory",
            )
        for name in names:
            p = PurePosixPath(name)
            if name.startswith("lib/"):
                need(
                    len(p.parts) == 3 and p.parts[1] == "arm64-v8a", "Unexpected native ABI in ZIP"
                )
            need(
                not name.startswith(
                    (
                        "assets/pip-approved/",
                        "assets/pip-cadence/",
                        "assets/pet/clips/",
                        "assets/debug-skill/",
                        "assets/pip-clips/",
                    )
                )
                and p.name
                not in {
                    "provider-customization.properties",
                    "keystore.properties",
                    "id_rsa",
                    "id_ed25519",
                }
                and not p.name.startswith(".env")
                and p.suffix.lower()
                not in {".jks", ".keystore", ".pfx", ".p12", ".log", ".perfetto-trace"},
                "Unexpected test fixture, development skill or private file in the application APK",
            )

        return rootfs_name


def verify_permissions(tree: str) -> dict[str, int | None]:
    attrs = PARALLEL["direct_attributes"]
    string = PARALLEL["string_attribute"]
    number = PARALLEL["numeric_attribute"]
    blocks = PARALLEL["element_blocks"]

    # maxSdkVersion is an integer, not always printed as hexadecimal by AAPT.
    def max_sdk(lines: str) -> int | None:
        value = re.search(
            r"(?m)^\s*A: android:maxSdkVersion\([^)]*\)=\(type 0x1[012]\)(0x[0-9a-fA-F]+|[0-9]+)$",
            lines,
        )
        if value:
            return int(value[1], 0)
        need("android:maxSdkVersion" not in lines, "Could not audit a permission's maxSdkVersion")
        return None

    manifests = HERE.parents[1] / "android/src/android/app/src"
    baseline = {}
    for variant in ("main", "tamaTest"):
        for node in ET.parse(manifests / variant / "AndroidManifest.xml").getroot():
            if node.tag not in {"uses-permission", "uses-permission-sdk-23"}:
                continue
            name = node.attrib[f"{ANDROID}name"].replace("${applicationId}", TEST_ID)
            limit = node.get(f"{ANDROID}maxSdkVersion")
            baseline[name] = int(limit) if limit else None

    observed = {}
    for tag in ("uses-permission", "uses-permission-sdk-23"):
        for block in blocks(tree, tag):
            lines = attrs(block)
            name = string(lines, "name")
            need(bool(name and re.fullmatch(r"[a-zA-Z0-9_.]+", name)), "Unreadable permission")
            observed[name] = max_sdk(lines)
    extra = observed.keys() - baseline.keys()
    need(
        extra <= LIBRARY_PERMISSIONS,
        "Unexpected merged permissions: " + ", ".join(sorted(extra - LIBRARY_PERMISSIONS)),
    )
    need(
        all(observed.get(name, -1) == limit for name, limit in baseline.items()),
        "Project permissions or their SDK limits differ from the merged manifest",
    )
    apps = blocks(tree, "application")
    need(
        len(apps) == 1 and not number(attrs(apps[0]), "testOnly"), "Unexpected testOnly application"
    )
    need(not blocks(tree, "instrumentation"), "Instrumentation was merged into the delivery APK")
    return observed


def verify_signature(apksigner: str, path: Path, certificate: str = CERT) -> None:
    verified = run(apksigner, "verify", "--verbose", "--print-certs", str(path))
    fingerprints = re.findall(
        r"(?m)^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})$", verified
    )
    need(
        [fp.lower() for fp in fingerprints] == [certificate],
        "APK is not signed by the single expected Test signer",
    )
    need(
        "Verified using v2 scheme (APK Signature Scheme v2): true" in verified,
        "APK signature v2 missing",
    )


def verify_probe(badging: str, tree: str) -> None:
    # Legacy aapt badging does not promise to list instrumentation/targetPackage.
    # Check the actual binary manifest instead of depending on display output there.
    package = PARALLEL["package"](badging)
    need(package == TEST_ID + ".test", f"Unexpected smoke package ID: {package}")
    rows = PARALLEL["element_blocks"](tree, "instrumentation")
    need(len(rows) == 1, "Smoke APK must declare exactly one instrumentation runner")
    attributes = PARALLEL["direct_attributes"](rows[0])
    string = PARALLEL["string_attribute"]
    target = string(attributes, "targetPackage")
    need(target == TEST_ID, f"Unexpected instrumentation target: {target}")
    need(
        string(attributes, "name") == "androidx.test.runner.AndroidJUnitRunner",
        "Unexpected instrumentation runner",
    )


def verify_edition(
    badging: str, edition: int, *, qa: bool = False, local_qa: bool = False
) -> tuple[int, str]:
    version_code, version_name = EDITIONS[edition]
    if qa or local_qa:
        need(edition == 9 and not (qa and local_qa), "Invalid Test QA mode or edition")
        version_name += "-qa-local" if local_qa else "-qa"
    package_line = next((line for line in badging.splitlines() if line.startswith("package: ")), "")
    need(
        f"versionCode='{version_code}'" in package_line
        and f"versionName='{version_name}'" in package_line,
        "Unexpected personal evaluation version",
    )
    return version_code, version_name


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--source", required=True)
    parser.add_argument("--edition", type=int, choices=EDITIONS, default=8)
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument(
        "--qa", action="store_true", help="Require the distinct integration QA version name"
    )
    modes.add_argument(
        "--local-qa-cert", help="Require local QA version and the disposable certificate SHA-256"
    )
    parser.add_argument("apk", type=Path)
    parser.add_argument("probe", type=Path)
    args = parser.parse_args()
    aapt, apksigner = (str(args.build_tools / name) for name in ("aapt", "apksigner"))
    try:
        need(bool(re.fullmatch(r"[a-f0-9]{40}", args.source)), "Unexpected source SHA")
        local_qa = args.local_qa_cert is not None
        certificate = args.local_qa_cert if local_qa else CERT
        need(bool(re.fullmatch(r"[a-f0-9]{64}", certificate)), "Unexpected Test certificate digest")
        need(
            not local_qa or certificate != CERT, "Local QA must not use the historical Test signer"
        )
        size = args.apk.stat().st_size
        need(0 < size < 104_857_600, "APK is outside the size bound")
        badging = run(aapt, "dump", "badging", str(args.apk))
        tree = run(aapt, "dump", "xmltree", str(args.apk), "AndroidManifest.xml")
        PARALLEL["validate_test_identity"](badging, tree)
        need(
            all(
                PARALLEL["string_attribute"](PARALLEL["direct_attributes"](activity), "name")
                != "androidx.activity.ComponentActivity"
                for activity in PARALLEL["element_blocks"](tree, "activity")
            ),
            "The personal APK must not include the Compose test-only host Activity",
        )
        need(
            all(auth.startswith(TEST_ID + ".") for auth in PARALLEL["authorities"](tree)),
            "APK has a provider authority outside its own namespace",
        )
        version_code, version_name = verify_edition(
            badging, args.edition, qa=args.qa, local_qa=local_qa
        )
        need(
            "sdkVersion:'26'" in badging.splitlines()
            and "targetSdkVersion:'35'" in badging.splitlines(),
            "Unexpected Android SDK bounds",
        )
        permissions = verify_permissions(tree)
        resources = run(aapt, "dump", "resources", str(args.apk))
        for resource in RESOURCES:
            need(
                bool(re.search(rf":{re.escape(resource)}\b", resources)),
                f"Missing resource: {resource}",
            )
        pack = approved()
        rootfs = verify_payload(
            args.apk,
            pack,
            HERE.parents[1] / "android/src/android/app/src/main/assets/alpine-minirootfs.tar.gz",
        )
        verify_signature(apksigner, args.apk, certificate)
        verify_signature(apksigner, args.probe, certificate)
        verify_probe(
            run(aapt, "dump", "badging", str(args.probe)),
            run(aapt, "dump", "xmltree", str(args.probe), "AndroidManifest.xml"),
        )
        with args.apk.open("rb") as stream:
            sha = hashlib.file_digest(stream, "sha256").hexdigest()
        probe_sha = None
        if local_qa:
            with args.probe.open("rb") as stream:
                probe_sha = hashlib.file_digest(stream, "sha256").hexdigest()
    except (OSError, ValueError, KeyError, BadZipFile) as exc:
        raise SystemExit(f"::error title=POCO signed APK audit::{exc}. No upload.") from None
    receipt = (
        f"source={args.source}; package={TEST_ID}; versionCode={version_code}; versionName={version_name}; "
        f"size={size}; APK SHA-256={sha}; "
        + ("disposable-signature=pass; delivery=forbidden" if local_qa else "stable-signature=pass")
    )
    print(f"::notice title=Tama V2 Test verified::{receipt}")
    print(
        f"::notice title=POCO APK checks::ABI=arm64-v8a; minSdk=26; targetSdk=35; cert={certificate}; "
        f"debuggable=true; testOnly=false; approved_pip={len(pack)}/8; CRC=pass; fixtures=absent; rootfs={rootfs}"
    )
    print(
        "::notice title=POCO APK permissions::"
        + "; ".join(
            name + (f" (maxSdk={limit})" if limit is not None else "")
            for name, limit in sorted(permissions.items())
        )
    )
    print(f"apk_sha256={sha}\nsize={size}")
    if probe_sha is not None:
        print(f"probe_sha256={probe_sha}")


if __name__ == "__main__":
    main()
