# SPDX-License-Identifier: GPL-3.0-or-later
"""Host checks for Pip catalogue provenance and separation, not Android screen quality."""

from importlib.util import module_from_spec, spec_from_file_location
from pathlib import Path
from zipfile import ZipFile

import pytest
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
SPEC = spec_from_file_location("pip_f1_audit", ROOT / "scripts/android/audit-pip-f1.py")
assert SPEC and SPEC.loader
AUDIT = module_from_spec(SPEC)
SPEC.loader.exec_module(AUDIT)


def test_three_ages_neutral_seams_and_independent_nest_gap() -> None:
    report = AUDIT.audit(ROOT, AUDIT.catalog())
    assert report["ages"]["HATCHLING"]["missing"] == ["sleep"]
    for age in ("JUVENILE", "ADULT"):
        assert set(report["ages"][age]["missing"]) == set(AUDIT.catalog()["actions"])
    assert report["care"]["anchor_px"] == [160, 312]
    assert report["care"]["bath_exit_poses_match"] == 7
    for action, detail in report["care"]["motion"].items():
        assert detail["minimum_partial_alpha_pixels"] > 0
        assert detail["first_vs_neutral_changed_pixels"] == 0
        assert (detail["last_vs_neutral_changed_pixels"] != 0) == (action == "idle")
    assert report["egg"]["independent_layers"] is None
    assert min(report["egg"]["fixture"]["egg.webp"]["basket_band_changed_vs_first"][1:]) > 0


def test_catalog_does_not_fill_ages_with_the_same_young_pip() -> None:
    index = AUDIT.catalog()
    index["ages"]["JUVENILE"]["preview"]["idle"] = "idle.webp"
    with pytest.raises(ValueError, match="not approved for JUVENILE/idle"):
        AUDIT.verify_scope(ROOT, index)


def test_approved_pack_checksum_is_required() -> None:
    index = AUDIT.catalog()
    index["care_pack_sha256"]["neutral.webp"] = "0" * 64
    with pytest.raises(ValueError, match="digest changed: neutral.webp"):
        AUDIT.verify_scope(ROOT, index)


def test_hidden_rgb_not_counted_but_a_partial_alpha_change_is() -> None:
    red = Image.new("RGBA", (1, 1), (255, 0, 0, 0))
    black = Image.new("RGBA", (1, 1), (0, 0, 0, 0))
    edge = Image.new("RGBA", (1, 1), (0, 0, 0, 1))
    assert AUDIT.changed_pixels(red, black) == 0
    assert AUDIT.changed_pixels(red, edge) == 1


@pytest.mark.parametrize(
    ("entries", "expected_failure"),
    [
        ({"assets/pet/pip-care/idle.webp": b"sample"}, None),
        ({"assets/idle.webp": b"sample"}, "Wrong or duplicate"),
        ({"assets/pet/pip-care/idle.webp": b"reencoded"}, "payload digest changed"),
        (
            {"assets/pet/pip-care/idle.webp": b"sample", "assets/pet/pip-care/extra.webp": b"new"},
            "Wrong or duplicate",
        ),
    ],
)
def test_preflight_reads_archive_payload_only(
    tmp_path: Path, entries: dict[str, bytes], expected_failure: str | None
) -> None:
    # ZIP fixture, deliberately not an installable APK.
    source = tmp_path / "fixture.zip"
    with ZipFile(source, "w") as archive:
        for name, data in entries.items():
            archive.writestr(name, data)
    expected = {"idle.webp": AUDIT.sha(b"sample")}
    if expected_failure is None:
        AUDIT.verify_apk_pack(source, expected)
    else:
        with pytest.raises(ValueError, match=expected_failure):
            AUDIT.verify_apk_pack(source, expected)
