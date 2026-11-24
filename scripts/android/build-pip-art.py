#!/usr/bin/env python3
"""Bake the Test Habitat's reversible Pip textures. Requires Pillow, numpy and opencv-python-headless.

Reads the approved paintings and the old alpha as a coarse silhouette guide; never edits them.
The JSON is the hand-authored landmark/cut sheet (coordinates in the aligned painting crop).
"""

import argparse
import json
from hashlib import sha256
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / "android/src/android/app/src"
ART = APP / "main/res/drawable-nodpi"
TARGET = APP / "tamaTest/assets/pip"


def matte(texture: np.ndarray, guide: np.ndarray, art: dict) -> np.ndarray:
    """Recover a warm foreground against the original studio backdrop, including the dark gaps."""
    rgb = texture.astype(np.float32)
    warm = rgb[:, :, 0] - rgb[:, :, 2]
    bg = np.median(warm[guide < 8])
    height = rgb.shape[0]
    # The old alpha contains a strip of studio floor. Unlike the body it is nearly neutral,
    # even where darkened by the photographed shadow. Don't use it as a foreground seed here.
    at_floor = np.clip((np.arange(height)[:, None] / height - 0.83) / 0.095, 0, 1)
    base = bg + 2 + at_floor * (29 - bg)
    near = cv2.dilate((guide > 40).astype(np.uint8), np.ones((7, 7), np.uint8)) > 0
    core = cv2.erode((guide > 224).astype(np.uint8), np.ones((7, 7), np.uint8)).astype(bool)
    core &= (at_floor < 0.42) | (warm > base + 22)
    # Infer coverage relative to a neighboring opaque foreground color instead of making any
    # yellow pixel opaque. The latter leaves a studio-colored fringe around the wings/horns.
    inside = cv2.erode(((warm > base + 15) & near).astype(np.uint8), np.ones((5, 5), np.uint8)) > 0
    confident = core | inside
    for x, y, w, h in art.get("gaps", []):
        confident[y : y + h, x : x + w] &= warm[y : y + h, x : x + w] > bg + 25
    _, labels = cv2.distanceTransformWithLabels(
        (~confident).astype(np.uint8), cv2.DIST_L2, 5, labelType=cv2.DIST_LABEL_PIXEL
    )
    palette = np.vstack([np.zeros((1, 3), np.float32), rgb[confident]])
    edge = palette[labels]
    alpha = np.clip(
        (warm - base) / np.maximum(9, (edge[:, :, 0] - edge[:, :, 2] - base) * 0.91), 0, 1
    )
    alpha *= near
    alpha[confident] = 1
    _, labels, stats, _ = cv2.connectedComponentsWithStats((alpha > 0.42).astype(np.uint8))
    body = labels == 1 + stats[1:, cv2.CC_STAT_AREA].argmax()
    alpha *= cv2.dilate(body.astype(np.uint8), np.ones((3, 3), np.uint8))
    for curve in art.get("undercuts", []):
        xs, ys = np.array(curve).T
        floor = np.interp(np.arange(rgb.shape[1]), xs, ys, left=height + 1, right=height + 1)
        alpha *= np.clip(floor - np.arange(height)[:, None] + 0.7, 0, 1)
    for x, y, w, h in art.get("gaps", []):
        # The original backdrop also shows through the slit between the neck and the wing.
        alpha[y : y + h, x : x + w] *= np.clip((warm[y : y + h, x : x + w] - bg - 4) / 24, 0, 1)
    rgb[alpha < 0.97] = edge[alpha < 0.97]
    rgb[alpha == 0] = 0
    return np.dstack((rgb, alpha * 255)).round().clip(0, 255).astype(np.uint8)


def tail_join(torso: np.ndarray, spec: list[int]) -> tuple[Image.Image, int, int]:
    """Extend the visible tail root behind the moving thigh, not out into the silhouette."""
    seam, top, bottom, side, overlap = spec
    fill = np.zeros_like(torso)
    width = torso.shape[1]
    for y in range(top, bottom):
        # From the split, find the first uncut tail pixel. Extend its shade underneath the
        # legs; the rounded taper is visible only when a leg reveals that occluded area.
        targets = [seam + side * u for u in range(2, 21)]
        found = next((x for x in targets if 0 <= x < width and torso[y, x, 3] >= 224), None)
        if found is None:
            continue
        curve = np.sin(np.pi * (y + 0.5 - top) / (bottom - top)) ** 0.65
        extent = 1 + int(overlap * curve)
        color = torso[y, found, :3]
        for u in range(-extent, 8):
            x = found + side * u
            if 0 <= x < width:
                alpha = min(1, (u + extent + 0.5) / 2, (8 - u) / 3)
                fill[y, x] = [*color, round(255 * alpha)]
    indices = np.where(fill[:, :, 3] > 0)
    left, right = max(0, indices[1].min() - 1), min(width, indices[1].max() + 2)
    return Image.fromarray(fill[top:bottom, left:right]), int(left), top


def bake(stage: str, art: dict, output: Path, preview: Path | None) -> dict:
    x, y, w, h = art["crop"]
    source = ART / (
        "nm_avatar_idle.webp" if stage == "awakening" else f"tama_pet_stage_{stage}.webp"
    )
    old = ART / f"tama_habitat_pet_{stage}.webp"
    guide = np.array(Image.open(old).convert("RGBA"))
    original = np.array(
        Image.open(source).convert("RGB").resize((512, 512), Image.Resampling.LANCZOS)
    )
    rgb = original[y : y + h, x : x + w]
    sample = (
        cv2.erode((guide[: int(0.82 * h), :, 3] > 240).astype(np.uint8), np.ones((9, 9), np.uint8))
        != 0
    )
    error = np.mean(
        np.abs(rgb[: int(0.82 * h)][sample].astype(float) - guide[: int(0.82 * h)][sample, :3])
    )
    if error > 3:
        raise ValueError(f"{stage}: painting no longer matches the landmarks (RGB MAE {error:.2f})")
    clean = matte(rgb, guide[:, :, 3], art)
    torso = clean.copy()
    pieces = []
    for leg in art["legs"]:
        # Keep an overlap behind the body cut. The animated mesh has a pinned root in this band;
        # the opposite end (the sole) is free. The shin never pulls a piece of the studio floor.
        coverage = Image.new("L", (w * 3, h * 3))
        ImageDraw.Draw(coverage).polygon([(3 * a, 3 * b) for a, b in leg["polygon"]], fill=255)
        area = np.array(coverage.resize((w, h), Image.Resampling.BOX), dtype=np.float32) / 255
        cut = leg["cut"]
        rows = np.arange(h)[:, None]
        lip = 23
        region = area * np.clip((rows - (cut - lip)) / 7, 0, 1)
        part = clean.copy()
        part[:, :, 3] = (part[:, :, 3] * region).round().astype(np.uint8)
        ix = tuple(np.where(part[:, :, 3] > 0))
        left, right = max(0, ix[1].min() - 1), min(w, ix[1].max() + 2)
        top, bottom = max(0, ix[0].min() - 1), min(h, ix[0].max() + 2)
        # A narrow anti-aliased torso edge hides the union; do not crossfade the entire thigh.
        torso[:, :, 3] = (torso[:, :, 3] * (1 - area * np.clip((rows - cut) / 3, 0, 1))).round()
        paw = clean[bottom - 9 : bottom, left:right, 3]
        if not np.any(paw > 170):
            raise ValueError(f"{stage}: no opaque sole in the limb")
        pieces.append((Image.fromarray(part[top:bottom, left:right]), left, top, leg["sole"], cut))

    # A small contour opening below the hips removes sub-pixel slivers along split edges.
    lower = min(leg["cut"] for leg in art["legs"]) + 4
    torso[lower:, :, 3] = cv2.morphologyEx(
        torso[:, :, 3], cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (5, 5))
    )[lower:]
    torso[torso[:, :, 3] == 0, :3] = 0

    join = tail_join(torso, art["tail_join"]) if "tail_join" in art else None
    textures = [part for part, *_ in pieces] + ([join[0]] if join else [])
    atlas = Image.new(
        "RGBA",
        (
            max(w, sum(part.width + 2 for part in textures)),
            h + 2 + max(part.height for part in textures),
        ),
    )
    atlas.paste(Image.fromarray(torso), (0, 0))
    metadata = {k: art[k] for k in ("root", "neck", "eyes", "mouth", "tail", "wing")}
    metadata.update(
        size=[w, h],
        legs=[],
        source_sha256=sha256(source.read_bytes()).hexdigest(),
        guide_sha256=sha256(old.read_bytes()).hexdigest(),
    )
    cursor = 0

    def pack(part: Image.Image) -> list[int]:
        nonlocal cursor
        rect = [cursor, h + 2, part.width, part.height]
        atlas.paste(part, (cursor, h + 2))
        cursor += part.width + 2
        return rect

    for part, left, top, sole, cut in pieces:
        metadata["legs"].append(
            dict(rect=pack(part), origin=[int(left), int(top)], sole=sole, joint=cut)
        )
    if join:
        part, left, top = join
        metadata["tail_join"] = dict(rect=pack(part), origin=[left, top])
    atlas.save(output / f"{stage}.webp", lossless=True, method=6)
    if preview is not None:
        Image.fromarray(clean).save(preview / f"{stage}-matte.png")
        atlas.save(preview / f"{stage}-atlas.png")
    print(f"{stage}: {atlas.width}x{atlas.height}; {len(pieces)} limbs; source RGB MAE {error:.2f}")
    return metadata


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=TARGET)
    parser.add_argument(
        "--preview", type=Path, help="Optional diagnostic PNG directory, outside Git"
    )
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    if args.preview is not None:
        args.preview.mkdir(parents=True, exist_ok=True)
    specs = json.loads(Path(__file__).with_name("pip-art.json").read_text())
    stages = {stage: bake(stage, art, args.output, args.preview) for stage, art in specs.items()}
    (args.output / "rig.json").write_text(json.dumps(stages, separators=(",", ":")) + "\n")


if __name__ == "__main__":
    main()
