# SPDX-License-Identifier: GPL-3.0-or-later
"""Host checks for the personal APK gate. ZIP samples here are not Android APKs."""

import gzip
import runpy
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from zipfile import ZipFile

import pytest

ROOT = Path(__file__).resolve().parents[1]
AUDIT = runpy.run_path(str(ROOT / "scripts/android/verify-poco-evaluation.py"))
SRC = ROOT / "android/src/android/app/src"


def test_exact_pip_bytes_only(tmp_path):
    pack = AUDIT["approved"]()
    assets = {name: b"synthetic native file" for name in AUDIT["ASSETS"]}
    rootfs = b"synthetic Alpine contents"
    source = tmp_path / "alpine-minirootfs.tar.gz"
    source.write_bytes(gzip.compress(rootfs, mtime=0))
    assets["assets/alpine-minirootfs.tar"] = rootfs
    for name in pack:
        assets[AUDIT["PREFIX"] + name] = (
            SRC / "tamaHabitatCarePreview/assets/pet/pip-care" / name
        ).read_bytes()

    def verify(entries):
        path = tmp_path / "fixture.zip"
        with ZipFile(path, "w") as archive:
            for name, value in entries.items():
                archive.writestr(name, value)
        return AUDIT["verify_payload"](path, pack, source)

    assert verify(assets) == "assets/alpine-minirootfs.tar"
    assert verify(
        {
            **{n: v for n, v in assets.items() if n not in AUDIT["ROOTFS_NAMES"]},
            "assets/alpine-minirootfs.tar.gz": source.read_bytes(),
        }
    ).endswith(".gz")
    with pytest.raises(ValueError, match="Alpine rootfs differs"):
        verify({**assets, "assets/alpine-minirootfs.tar": b"wrong contents"})
    with pytest.raises(ValueError, match="Required native files missing:.*libgojni"):
        verify({name: value for name, value in assets.items() if not name.endswith("/libgojni.so")})
    with pytest.raises(ValueError, match="Pip pack does not match"):
        verify({**assets, AUDIT["PREFIX"] + "sleep.webp": b"unapproved"})
    with pytest.raises(ValueError, match="Pip bytes differ"):
        verify({**assets, AUDIT["PREFIX"] + "idle.webp": b"modified"})
    with pytest.raises(ValueError, match="Unexpected test fixture"):
        verify({**assets, "assets/pip-approved/egg.webp": b"test only"})
    with pytest.raises(ValueError, match="Unexpected native ABI"):
        verify({**assets, "lib/x86_64/libtest.so": b"wrong ABI"})


def test_permissions_allow_project_baseline_and_reject_unreviewed():
    android = AUDIT["ANDROID"]
    permissions = {
        item.attrib[f"{android}name"].replace("${applicationId}", AUDIT["TEST_ID"]): item.get(
            f"{android}maxSdkVersion"
        )
        for item in ET.parse(SRC / "main/AndroidManifest.xml").getroot()
        if item.tag == "uses-permission"
    }

    def permission(name, limit=None):
        offset = (
            f"      A: android:maxSdkVersion(0x02)=(type 0x10){int(limit):#x}\n" if limit else ""
        )
        return f'    E: uses-permission\n      A: android:name(0x01)="{name}"\n{offset}'

    prefix = "  E: manifest\n" + "".join(permission(*kv) for kv in permissions.items())
    allowed = permission("android.permission.VIBRATE")
    suffix = "    E: application\n"
    result = AUDIT["verify_permissions"](prefix + allowed + suffix)
    assert result["android.permission.READ_EXTERNAL_STORAGE"] == 32
    assert result["android.permission.VIBRATE"] is None
    with pytest.raises(ValueError, match="Unexpected merged permissions"):
        AUDIT["verify_permissions"](prefix + permission("android.permission.READ_SMS") + suffix)
    with pytest.raises(ValueError, match="SDK limits"):
        AUDIT["verify_permissions"](prefix.replace("(type 0x10)0x20", "(type 0x10)0x21") + suffix)
    with pytest.raises(ValueError, match="Instrumentation was merged"):
        AUDIT["verify_permissions"](prefix + suffix + "    E: instrumentation\n")


def test_edition_requires_the_matching_code_and_name():
    def badging(code, edition):
        return (
            f"package: name='{AUDIT['TEST_ID']}' versionCode='{code}' "
            f"versionName='1.0.9-tama.1-teste.{edition}-poco'\n"
        )

    assert AUDIT["verify_edition"](badging(531, 8), 8) == (531, "1.0.9-tama.1-teste.8-poco")
    assert AUDIT["verify_edition"](badging(532, 9), 9) == (532, "1.0.9-tama.1-teste.9-poco")
    qa = badging(532, 9).replace("-poco'", "-poco-qa'")
    assert AUDIT["verify_edition"](qa, 9, qa=True) == (532, "1.0.9-tama.1-teste.9-poco-qa")
    with pytest.raises(ValueError, match="Unexpected personal evaluation version"):
        AUDIT["verify_edition"](badging(532, 9), 9, qa=True)
    for wrong in (badging(531, 8), badging(531, 9), badging(532, 8), badging(530, 9), qa):
        with pytest.raises(ValueError, match="Unexpected personal evaluation version"):
            AUDIT["verify_edition"](wrong, 9)


def test_local_qa_cannot_use_signed_qa_or_delivery_versions():
    local = "package: name='ai.tama.assistant.tamav2test' versionCode='532' "
    local += "versionName='1.0.9-tama.1-teste.9-poco-qa-local'\n"
    assert AUDIT["verify_edition"](local, 9, local_qa=True) == (
        532,
        "1.0.9-tama.1-teste.9-poco-qa-local",
    )
    for mode in ({}, {"qa": True}):
        with pytest.raises(ValueError, match="Unexpected personal evaluation version"):
            AUDIT["verify_edition"](local, 9, **mode)
    with pytest.raises(ValueError, match="Unexpected personal evaluation version"):
        AUDIT["verify_edition"](local.replace("-qa-local", ""), 9, local_qa=True)


def test_local_qa_rejects_the_historical_signer_before_reading_an_apk(tmp_path):
    result = subprocess.run(
        [
            sys.executable,
            str(ROOT / "scripts/android/verify-poco-evaluation.py"),
            "--build-tools",
            str(tmp_path),
            "--source",
            "a" * 40,
            "--edition",
            "9",
            "--local-qa-cert",
            AUDIT["CERT"],
            str(tmp_path / "app.apk"),
            str(tmp_path / "probe.apk"),
        ],
        capture_output=True,
        text=True,
        check=False,
        timeout=10,
    )
    assert result.returncode != 0
    assert "Local QA must not use the historical Test signer" in result.stderr


def test_probe_uses_binary_manifest_not_badging():
    test_id = AUDIT["TEST_ID"]
    badging = f"package: name='{test_id}.test' versionCode='1'\n"
    tree = (
        "  E: manifest (line=2)\n"
        "    E: instrumentation (line=3)\n"
        '      A: android:name(0x01)="androidx.test.runner.AndroidJUnitRunner" (Raw: "androidx.test.runner.AndroidJUnitRunner")\n'
        f'      A: android:targetPackage(0x02)="{test_id}" (Raw: "{test_id}")\n'
    )
    AUDIT["verify_probe"](badging, tree)
    with pytest.raises(ValueError, match="Unexpected smoke package"):
        AUDIT["verify_probe"](badging.replace(".test'", "'"), tree)
    with pytest.raises(ValueError, match="Unexpected instrumentation target"):
        AUDIT["verify_probe"](badging, tree.replace(test_id, "ai.tama.assistant"))
    with pytest.raises(ValueError, match="one instrumentation runner"):
        AUDIT["verify_probe"](badging, "  E: manifest\n")
