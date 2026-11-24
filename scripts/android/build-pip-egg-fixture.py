#!/usr/bin/env python3
"""Bake the owner-approved egg/hatch sheets for androidTest only. Never modifies source files."""

import argparse
import io
import json
from hashlib import sha256
from pathlib import Path
from zipfile import ZipFile

import cv2
import numpy as np
from PIL import Image

APP = Path(__file__).resolve().parents[2] / "android/src/android/app/src"
SOURCE_SHA = "5a84a624e5e95857b03b34ac7f0a582c9535f5e52517182e44eb3344766a6013"
SOURCE_ROOT = "TAMA_PIP_ANIMACOES_APROVADAS_2026-11-24"
TARGET = APP / "androidTest/assets/pip-approved"
EGG_CLIPS = {
    "01_ovo_movimento_idle": ("egg", 208, 366),
    "02_ovo_eclosao": ("hatch", 208, 369),
}


def matte(src: Image.Image) -> Image.Image:
    rgb = np.array(src.convert("RGB"), dtype=np.float32)
    border = np.concatenate([rgb[:, :12], rgb[:, -12:]], axis=1)
    backdrop = np.median(border, axis=1)[:, None, :]
    delta = rgb - backdrop
    chroma = delta[:, :, 0] - delta[:, :, 2]
    dist = np.linalg.norm(delta, axis=2)
    # Recover the translucent edge from the adjacent painted material. Reject the studio shadow
    # in a specific underside band, not a global color key that also removes egg scales or straw.
    floor = np.arange(src.height)[:, None] >= 326
    warm_floor = 21
    seed = (((chroma >= 11) & (dist >= 15)) | ((chroma >= 7) & (dist >= 48))) & (
        ~floor | (chroma > warm_floor)
    )
    count, labels, stats, _ = cv2.connectedComponentsWithStats(seed.astype(np.uint8))
    keep = stats[:, cv2.CC_STAT_AREA] >= 19
    assert count > 1
    keep[0] = False
    mask = cv2.morphologyEx(
        keep[labels].astype(np.uint8), cv2.MORPH_CLOSE, np.ones((3, 3), np.uint8)
    )
    contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    core = cv2.drawContours(np.zeros_like(mask), contours, -1, 1, -1)
    core[floor & (chroma <= warm_floor)] = 0
    near = cv2.dilate(core, np.ones((5, 5), np.uint8)) > 0
    inside = cv2.erode(core, np.ones((3, 3), np.uint8)) > 0
    _, nearest = cv2.distanceTransformWithLabels(
        (~inside).astype(np.uint8), cv2.DIST_L2, 5, labelType=cv2.DIST_LABEL_PIXEL
    )
    foreground = np.vstack([np.zeros((1, 3), np.float32), rgb[inside]])[nearest]
    edge = foreground - backdrop
    alpha = np.clip((delta * edge).sum(2) / np.maximum(14, (edge**2).sum(2)), 0, 1) * near
    edge_chroma = edge[:, :, 0] - edge[:, :, 2]
    floor_alpha = np.clip(
        (chroma - warm_floor + 5) / np.maximum(16, (edge_chroma - warm_floor) * 0.58), 0, 1
    )
    alpha = np.where(floor, np.minimum(alpha, floor_alpha), alpha)
    alpha[inside] = 1
    alpha[(chroma < 4) & (core == 0)] = 0
    alpha[alpha < 0.04] = 0
    clean = np.clip(
        (rgb - backdrop * (1 - alpha[:, :, None])) / np.maximum(0.0001, alpha[:, :, None]), 0, 255
    )
    clean[alpha == 0] = 0
    return Image.fromarray(np.rint(np.dstack([clean, alpha * 255])).astype(np.uint8))


def bake(path: Path, output: Path) -> None:
    if sha256(path.read_bytes()).hexdigest() != SOURCE_SHA:
        raise ValueError("Not the owner-approved Pip animation archive")
    with ZipFile(path) as archive:
        manifest = json.loads(archive.read(f"{SOURCE_ROOT}/manifesto.json"))
        result = {"source_sha256": SOURCE_SHA, "clips": {}}
        output.mkdir(exist_ok=True, parents=True)
        for clip in manifest["assets"]:
            if clip["id"] not in EGG_CLIPS:
                continue  # 03 and 04 are retargeted to the unmodified, native Pip paintings.
            key, x, y = EGG_CLIPS[clip["id"]]
            blob = archive.read(f"{SOURCE_ROOT}/gifs/{clip['arquivo']}")
            dimensions = tuple(clip["dimensoes"])
            with Image.open(io.BytesIO(blob)) as gif:
                assert (
                    len(blob) == clip["tamanho_bytes"]
                    and sha256(blob).hexdigest() == clip["sha256"]
                )
                assert gif.size == dimensions and gif.n_frames == clip["frames"] == 9
                width, height = dimensions
                # One static texture per clip. One pixeled gutter on each tile edge for filtering.
                stride_x, stride_y = width + 2, height + 2
                sheet = Image.new("RGBA", (3 * stride_x, 3 * stride_y))
                for i in range(gif.n_frames):
                    gif.seek(i)
                    assert gif.info["duration"] == clip["fps_intervalo_ms"][i]
                    data = archive.read(f"{SOURCE_ROOT}/quadros/{clip['id']}/frame_{i:02d}.png")
                    with Image.open(io.BytesIO(data)) as still:
                        frame = still.convert("RGBA")
                        assert (
                            frame.size == gif.size
                            and frame.tobytes() == gif.convert("RGBA").tobytes()
                        )
                        sheet.paste(matte(frame), (1 + i % 3 * stride_x, 1 + i // 3 * stride_y))
            dest = output / f"{key}.webp"
            sheet.save(dest, lossless=True, method=6)
            result["clips"][key] = dict(
                size=dimensions,
                anchor=[x, y],
                frames=clip["frames"],
                durations_ms=clip["fps_intervalo_ms"],
                loop=clip["uso"] == "loop",
                gif_sha256=clip["sha256"],
                atlas_sha256=sha256(dest.read_bytes()).hexdigest(),
            )
        assert set(result["clips"]) == {"egg", "hatch"}
        (output / "egg-clips.json").write_text(
            json.dumps(result, indent=2) + "\n", encoding="utf-8"
        )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path)
    parser.add_argument("--output", type=Path, default=TARGET)
    args = parser.parse_args()
    bake(args.archive, args.output)


if __name__ == "__main__":
    main()
