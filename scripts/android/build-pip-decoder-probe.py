"""Encode the existing alpha egg rehearsal frames, for Android decoder comparison only."""

import json
from pathlib import Path

from PIL import Image

root = (
    Path(__file__).resolve().parents[2]
    / "android/src/android/app/src/androidTest/assets/pip-approved"
)
clip = json.loads((root / "egg-clips.json").read_text())["clips"]["egg"]
width, height = clip["size"]
with Image.open(root / "egg.webp") as atlas:
    frames = []
    for index in range(clip["frames"]):
        x, y = (index % 3) * width, (index // 3) * height
        frames.append(
            atlas.crop((x, y, x + width, y + height)).resize((256, 256), Image.Resampling.LANCZOS)
        )
first, *rest = frames
first.save(
    root / "egg-decoder-probe.webp",
    save_all=True,
    append_images=rest,
    lossless=True,
    duration=clip["durations_ms"],
    loop=0,
    method=6,
)
