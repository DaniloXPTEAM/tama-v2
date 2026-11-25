#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Make the exact idle controls for a disposable instrumentation APK, not for the app."""

from __future__ import annotations

import argparse
import hashlib
import io
import json
from pathlib import Path

from PIL import Image, ImageChops, ImageSequence

PACK = (
    Path(__file__).resolve().parents[2]
    / "android/src/android/app/src/tamaHabitatCarePreview/assets/pet/pip-care"
)
SHA = "7c4e5d8e186bd6e9863349d88cb5a4b1772364168a44f77b82e9562867a10de1"
SIZE = (320, 320)


def number(data: bytes) -> int:
    return int.from_bytes(data, "little")


def rectangles(data: bytes) -> list[tuple[list[int], bytes]]:
    if not (data[:4] == b"RIFF" and number(data[4:8]) == len(data) - 8 and data[8:12] == b"WEBP"):
        raise ValueError("Not the expected WebP container")
    cursor = 12
    frames = []
    while cursor < len(data):
        kind = data[cursor : cursor + 4]
        size = number(data[cursor + 4 : cursor + 8])
        payload = data[cursor + 8 : cursor + 8 + size]
        cursor += 8 + size + size % 2
        if kind != b"ANMF":
            continue
        x, y, w, h, hold = (number(payload[i : i + 3]) for i in range(0, 15, 3))
        x, y, w, h = 2 * x, 2 * y, 1 + w, 1 + h
        flags = payload[15]
        block = payload[16:]
        if (
            flags not in (2, 3)  # This source replaces its rectangle, with optional clear on exit.
            or block[:4] != b"VP8L"
            or x + w > SIZE[0]
            or y + h > SIZE[1]
            or len(block) != 8 + number(block[4:8]) + number(block[4:8]) % 2
        ):
            raise ValueError("Unexpected compressed frame layout")
        riff = b"WEBP" + block
        frames.append(
            ([x, y, w, h, hold, flags & 1], b"RIFF" + len(riff).to_bytes(4, "little") + riff)
        )
    if cursor != len(data):
        raise ValueError("Truncated WebP")
    return frames


def build(out: Path) -> None:
    data = (PACK / "idle.webp").read_bytes()
    if hashlib.sha256(data).hexdigest() != SHA:
        raise ValueError("Required care preview idle SHA changed")
    rects = rectangles(data)
    out.mkdir(parents=True, exist_ok=False)
    canvas = Image.new("RGBA", SIZE)
    durations = []
    with Image.open(io.BytesIO(data)) as original:
        if original.n_frames != len(rects) or original.n_frames != 45 or original.info["loop"] != 0:
            raise ValueError("Unexpected idle timing")
        for i, frame in enumerate(ImageSequence.Iterator(original)):
            frame.load()
            timings, encoded = rects[i]
            x, y, w, h, hold, clear = timings
            durations.append(frame.info["duration"])
            if frame.size != SIZE or frame.mode != "RGBA" or frame.info["duration"] != hold:
                raise ValueError(f"Pose {i} was resized, retimed or lost alpha")
            with Image.open(io.BytesIO(encoded)) as rect:
                if rect.size != (w, h):
                    raise ValueError(f"Pose {i} rectangle geometry changed")
                canvas.paste(rect.convert("RGBA"), (x, y))
            # Ignore RGB values under zero alpha, not the visible alpha or color channels.
            if ImageChops.difference(canvas.convert("RGBa"), frame.convert("RGBa")).getbbox(
                alpha_only=False
            ):
                raise ValueError(f"Pose {i} does not reconstruct from its VP8L rectangle")
            frame.save(out / f"pose-{i}.png", format="PNG")
            (out / f"rect-{i}.webp").write_bytes(encoded)
            if clear:
                canvas.paste((0, 0, 0, 0), (x, y, x + w, y + h))
    manifest = json.loads((PACK / "manifest.json").read_text(encoding="utf-8"))
    if durations != manifest["clips"]["idle"]["durations_ms"] or sum(durations) != 6300:
        raise ValueError("Original holds changed")
    (out / "poses.json").write_text(
        json.dumps({"source_sha256": SHA, "rects_xywh_ms_clear": [r for r, _ in rects]}) + "\n",
        encoding="utf-8",
    )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "output", type=Path, help="new test-only directory; never a runtime source set"
    )
    args = parser.parse_args()
    # Prevent accidentally staging any material under main or a release source set.
    resolved = args.output.resolve()
    sources = PACK.parents[3]
    if (
        resolved.is_relative_to(sources)
        and resolved != sources / "androidTestTamaTest/assets/pip-cadence"
    ):
        parser.error(
            "The controls are allowed in androidTestTamaTest/assets/pip-cadence or outside app/src"
        )
    build(resolved)


if __name__ == "__main__":
    main()
