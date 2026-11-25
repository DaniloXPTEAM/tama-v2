#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Read-only audit of Pip's F1 media baseline; it does not certify the visual gate or install APKs."""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
from typing import Any, TypeAlias
from zipfile import BadZipFile, ZipFile

from PIL import Image, ImageChops, ImageSequence

ROOT = Path(__file__).resolve().parents[2]
APP_SRC = Path("android/src/android/app/src")
PACK = APP_SRC / "tamaHabitatCarePreview/assets/pet/pip-care"
EGG = APP_SRC / "androidTest/assets/pip-approved"
LEGACY = APP_SRC / "main/res/drawable-nodpi"
APK_PREFIX = "assets/pet/pip-care/"
CATALOG = Path(__file__).with_name("pip-f1-catalog.json")
Json: TypeAlias = dict[str, Any]


def require(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError(message)


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def catalog() -> Json:
    return json.loads(CATALOG.read_text())


def verify_scope(root: Path, index: Json) -> None:
    require(index["schema"] == 1 and index["species"] == "PIP_DRAGON", "Unknown Pip catalogue")
    require(
        set(index["ages"]) == {"HATCHLING", "JUVENILE", "ADULT"}, "Expected three biological ages"
    )
    require(
        set(index["actions"]) == {"idle", "walk", "eat", "bath", "sleep"},
        "Incomplete transition matrix",
    )
    pack = root / PACK
    expected = index["care_pack_sha256"]
    require({f.name for f in pack.iterdir()} == set(expected), "Care pack membership changed")
    for name, digest in expected.items():
        require(sha((pack / name).read_bytes()) == digest, f"Care pack digest changed: {name}")
    preview_uses = {
        "idle": "idle.webp",
        "walk": "gait.webp",
        "eat": "eat.webp",
        "bath": "bath.webp",
    }
    for age, entry in index["ages"].items():
        require(
            set(entry["preview"]) == set(index["actions"]),
            "An action must be listed even when missing",
        )
        for action, name in entry["preview"].items():
            require(
                name is None
                or (age == "HATCHLING" and name in expected and preview_uses.get(action) == name),
                f"Baseline media is not approved for {age}/{action}: {name}",
            )


def verify_apk_pack(apk_path: Path, approved: dict[str, str]) -> None:
    """Payload only. Package ID, ABI, signing and replacement eligibility need separate checks."""
    with ZipFile(apk_path) as apk:
        names = [
            i.filename
            for i in apk.infolist()
            if i.filename.startswith(APK_PREFIX) and not i.is_dir()
        ]
        expected = {APK_PREFIX + name: digest for name, digest in approved.items()}
        require(
            len(names) == len(expected) and set(names) == set(expected),
            "Wrong or duplicate Pip QA payload",
        )
        for name, digest in expected.items():
            require(sha(apk.read(name)) == digest, f"APK payload digest changed: {name}")


def changed_pixels(a: Image.Image, b: Image.Image) -> int:
    # Android composites premultiplied RGBA; invisible RGB must not turn a seam into a failure.
    difference = ImageChops.difference(
        a.convert("RGBA").convert("RGBa"), b.convert("RGBA").convert("RGBa")
    )
    r, g, blue, alpha = difference.split()
    channels = ImageChops.lighter(ImageChops.lighter(r, g), ImageChops.lighter(blue, alpha))
    return a.width * a.height - channels.histogram()[0]


def atlas_frames(
    path: Path, size: tuple[int, int], count: int, *, padding: int = 0
) -> list[Image.Image]:
    with Image.open(path) as atlas:
        w, h = size
        stride_x, stride_y = w + 2 * padding, h + 2 * padding
        require(
            atlas.size == (3 * stride_x, 3 * stride_y) and atlas.mode == "RGBA",
            f"Unexpected atlas: {path.name}",
        )
        poses = []
        for i in range(count):
            x, y = i % 3 * stride_x + padding, i // 3 * stride_y + padding
            poses.append(atlas.crop((x, y, x + w, y + h)))
        return poses


def audit_care(pack: Path) -> Json:
    manifest = json.loads((pack / "manifest.json").read_text())
    size = tuple(manifest["canvas"])
    require(size == (320, 320) and manifest["anchor_px"] == [160, 312], "Care registration changed")
    with Image.open(pack / "neutral.webp") as image:
        require(
            image.size == size and image.mode == "RGBA",
            "Neutral poster is not the registered RGBA canvas",
        )
        poster = image.copy()
    gait = json.loads((pack / "gait.json").read_text())
    require(
        gait["source_sha256"]
        == manifest["poster_sha256"]
        == sha((pack / "neutral.webp").read_bytes()),
        "The walk rig must use the approved neutral pose",
    )
    require(gait["root"] == manifest["anchor_px"], "Walk rig and clips do not use the same root")
    result: Json = {"anchor_px": manifest["anchor_px"], "motion": {}}
    for name, clip in manifest["clips"].items():
        path = pack / f"{name}.webp"
        require(clip["asset_sha256"] == sha(path.read_bytes()), f"Manifest hash mismatch: {name}")
        durations = []
        bounds = []
        min_semi = size[0] * size[1]
        with Image.open(path) as image:
            require(image.mode == "RGBA" and image.size == size, f"Unregistered canvas: {name}")
            require(image.n_frames == clip["frames"], f"Unexpected number of poses: {name}")
            require((image.info.get("loop") == 0) == clip["loop"], f"Unexpected loop flag: {name}")
            frames = []
            for frame in ImageSequence.Iterator(image):
                frame.load()
                durations.append(frame.info["duration"])
                alpha = frame.getchannel("A")
                hist = alpha.histogram()
                require(
                    hist[0] > 0 and hist[255] > 0, f"Unusable alpha in {name} frame {len(frames)}"
                )
                min_semi = min(min_semi, sum(hist[1:255]))
                bounds.append(alpha.getbbox())
                frames.append(frame.copy())
        require(
            durations == clip["durations_ms"] and sum(durations) == clip["duration_ms"],
            f"Timings changed: {name}",
        )
        entry = {
            "frames": len(frames),
            "duration_ms": sum(durations),
            "minimum_partial_alpha_pixels": min_semi,
            "minimum_alpha_bbox_bottom_px": min(box[3] for box in bounds),
            "maximum_alpha_bbox_bottom_px": max(box[3] for box in bounds),
            "first_vs_neutral_changed_pixels": changed_pixels(frames[0], poster),
            "last_vs_neutral_changed_pixels": changed_pixels(frames[-1], poster),
        }
        require(entry["first_vs_neutral_changed_pixels"] == 0, f"Entrance pose changed: {name}")
        if name in {"eat", "bath"}:
            require(entry["last_vs_neutral_changed_pixels"] == 0, f"Exit pose changed: {name}")
        if name == "bath":
            tail = frames[50:57]
            poses = atlas_frames(pack / "bath-exit.webp", size, 7)
            require(
                len(tail) == len(poses)
                and all(changed_pixels(a, b) == 0 for a, b in zip(tail, poses, strict=True)),
                "Bath exit atlas does not match the original poses",
            )
            result["bath_exit_poses_match"] = len(poses)
        result["motion"][name] = entry
    return result


def audit_egg(root: Path, index: Json) -> Json:
    # This is the composite rehearsal fixture. The band deliberately excludes the top of the egg.
    band = (120, 340, 300, 365)
    result: Json = {
        "independent_layers": index["egg"]["independent_layers"],
        "basket_band_xyxy_px": band,
        "fixture": {},
    }
    directory = root / EGG
    manifest = json.loads((directory / "egg-clips.json").read_text())
    for name in index["egg"]["fixture_atlases"]:
        asset = directory / name
        clip = manifest["clips"][asset.stem]
        require(sha(asset.read_bytes()) == clip["atlas_sha256"], f"Fixture bytes changed: {name}")
        tiles = atlas_frames(asset, tuple(clip["size"]), clip["frames"], padding=1)
        result["fixture"][name] = {
            "registered_anchor_px": clip["anchor"],
            "alpha_bboxes": [frame.getchannel("A").getbbox() for frame in tiles],
            "basket_band_changed_vs_first": [
                changed_pixels(tiles[0].crop(band), frame.crop(band)) for frame in tiles
            ],
        }
    return result


def audit(root: Path, index: Json) -> Json:
    verify_scope(root, index)
    ages = {}
    for age, entry in index["ages"].items():
        ages[age] = {
            "reference_only_sha256": {
                ref: sha((root / LEGACY / f"tama_habitat_pet_{ref}.webp").read_bytes())
                for ref in entry["reference_only"]
            },
            "missing": [
                action for action, candidate in entry["preview"].items() if candidate is None
            ],
        }
    return {
        "scope": "offline_media_audit_not_android_homologation",
        "baseline": index["asset_baseline"],
        "species": index["species"],
        "ages": ages,
        "care": audit_care(root / PACK),
        "egg": audit_egg(root, index),
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--apk", type=Path, help="also verify the Pip pack bytes in a local device-QA APK"
    )
    args = parser.parse_args()
    index = catalog()
    try:
        report = audit(ROOT, index)
        if args.apk is not None:
            verify_apk_pack(args.apk, index["care_pack_sha256"])
            report["apk_payload_only"] = "matches_baseline"
    except (OSError, ValueError, KeyError, BadZipFile) as exc:
        parser.exit(1, f"Pip F1 audit failed: {exc}\n")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
