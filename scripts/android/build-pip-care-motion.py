#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Derive the opt-in gait atlas and bath tail from already approved WebPs, never the GIFs."""

import argparse
import hashlib
import json
import struct
from pathlib import Path

from PIL import Image

BODY_FRAMES = 51  # Ends on the 400 ms tub hold, before the five authored departure poses.
SIZE = 320


def bath_body_end(data: bytes) -> tuple[int, int]:
    assert data.startswith(b"RIFF") and data[8:12] == b"WEBP"
    assert struct.unpack_from("<I", data, 4)[0] == len(data) - 8
    offset, frames, duration = 12, 0, 0
    while offset < len(data):
        kind, length = struct.unpack_from("<4sI", data, offset)
        if kind == b"ANMF":
            frames += 1
            duration += int.from_bytes(data[offset + 20 : offset + 23], "little")
        offset += 8 + length + (length & 1)
        if frames == BODY_FRAMES:
            return offset, duration
    raise ValueError("The approved bath hold frame is missing")


def make_exit(root: Path, out: Path) -> tuple[int, int]:
    path = root / "bath.webp"
    limit, ms = bath_body_end(path.read_bytes())
    with Image.open(path) as bath, Image.open(root / "neutral.webp") as neutral:
        assert bath.size == neutral.size == (SIZE, SIZE) and bath.n_frames == BODY_FRAMES + 6
        atlas = Image.new("RGBA", (3 * SIZE, 3 * SIZE))
        for i in range(7):
            bath.seek(BODY_FRAMES - 1 + i)
            frame = bath.convert("RGBA")
            if i == 6:
                assert frame.convert("RGBa").tobytes() == neutral.convert("RGBa").tobytes()
            atlas.paste(frame, ((i % 3) * SIZE, (i // 3) * SIZE))
    atlas.save(out / "bath-exit.webp", lossless=True, exact=True, method=6)
    return limit, ms


def make_gait(root: Path, out: Path) -> None:
    poster = root / "neutral.webp"
    with Image.open(poster) as image:
        neutral = image.convert("RGBA")
    assert neutral.size == (SIZE, SIZE)
    # Guides drawn against this poster's two soles. Upper overlap is hidden under the hips.
    # Drop the thin residual strip between the paws in the rig (not in the approved poster).
    for y in range(305, 314):
        for x in range(152, 167):
            neutral.putpixel((x, y), (0, 0, 0, 0))
    atlas = Image.new("RGBA", (SIZE, 402))
    atlas.paste(neutral.crop((0, 0, SIZE, 285)), (0, 0))
    legs = []
    for x0, x1, sole in [(104, 161, (133, 307)), (161, 224, (187, 312))]:
        y0, y1 = 251, 315
        texture = neutral.crop((x0, y0, x1, y1))
        # When it swings, do not expose rectangles of the belly near the hip edges.
        for y in range(y0, 284):
            half = 16 + (y - y0) * 0.65
            for x in range(x0, x1):
                if abs(x - sole[0]) > half:
                    texture.putpixel((x - x0, y - y0), (0, 0, 0, 0))
        atlas.paste(texture, (x0, SIZE))
        legs.append(
            {"rect": [x0, SIZE, x1 - x0, y1 - y0], "origin": [x0, y0], "sole": sole, "joint": 265}
        )
    atlas.save(out / "gait.webp", lossless=True, exact=True, method=6)
    spec = {
        "size": [SIZE, SIZE],
        "root": [160, 312],
        "neck": [155, 179],
        "eyes": [[111, 127, 8, 11], [161, 129, 11, 12]],
        "mouth": [133, 147, 18, 6],
        "tail": [223, 255, 241, 239],
        "wing": [202, 172, 258, 195],
        "legs": legs,
        "source_sha256": hashlib.sha256(poster.read_bytes()).hexdigest(),
    }
    (out / "gait.json").write_text(json.dumps(spec, separators=(",", ":")) + "\n")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("approved_pack", type=Path)
    parser.add_argument("out", type=Path)
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    limit, ms = make_exit(args.approved_pack, args.out)
    make_gait(args.approved_pack, args.out)
    print(f"bath_body_bytes={limit} bath_body_ms={ms} bath_exit_poses=7")


if __name__ == "__main__":
    main()
