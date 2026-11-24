#!/usr/bin/env python3
"""Test-only GIF and AVC of the same approved-derived egg frames. No private originals."""

import argparse
import hashlib
import json
import subprocess
import tempfile
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / "android/src/android/app/src"
SOURCE = APP / "androidTest/assets/pip-approved/egg-decoder-probe.webp"
HATCH = SOURCE.with_name("hatch.webp")
EGG_META = SOURCE.with_name("egg-clips.json")
TARGET = APP / "androidTestTamaTest/assets/pet/clips"
SHA = "b1ce54b995d7ab8e3f7a9ae0971ed813050bb12f2bb86ea6a0e4f151e9e437f8"
MATTE = (79, 19, 70)


def gif(out: Path, frames: list[Image.Image], duration: list[int], loop: bool = True) -> None:
    frames[0].save(
        out,
        save_all=True,
        append_images=frames[1:],
        duration=duration,
        disposal=2,
        optimize=False,
        **({"loop": 0} if loop else {}),
    )


def binary_alpha(rgba: Image.Image) -> Image.Image:
    # GIF only has binary transparency. Reserve index 255, with no per-route recrop.
    indexed = rgba.convert("RGB").quantize(colors=255)
    keyed = rgba.getchannel("A").point(lambda p: 255 if p < 128 else 0)
    indexed.paste(255, mask=keyed)
    indexed.info["transparency"] = 255
    return indexed


def hatch_gif(out: Path) -> dict:
    meta = json.loads(EGG_META.read_text(encoding="utf-8"))["clips"]["hatch"]
    assert hashlib.sha256(HATCH.read_bytes()).hexdigest() == meta["atlas_sha256"]
    w, h = meta["size"]
    with Image.open(HATCH) as atlas:
        frames = []
        for i in range(meta["frames"]):
            x, y = 1 + (i % 3) * (w + 2), 1 + (i // 3) * (h + 2)
            rgba = (
                atlas.crop((x, y, x + w, y + h))
                .convert("RGBA")
                .resize((192, 192), Image.Resampling.LANCZOS)
            )
            frames.append(binary_alpha(rgba))
        gif(out, frames, meta["durations_ms"], loop=False)
    return dict(
        source_sha256=meta["atlas_sha256"],
        canvas=[192, 192],
        anchor=[round(192 * meta["anchor"][0] / w), round(192 * meta["anchor"][1] / h)],
        frame_durations_ms=meta["durations_ms"],
        playback_loop=False,
    )


def build(out: Path, ffmpeg: str) -> None:
    if hashlib.sha256(SOURCE.read_bytes()).hexdigest() != SHA:
        raise ValueError("Expected byte-exact fixture from the previous F1 comparison")
    out.mkdir(parents=True, exist_ok=True)
    delays, frames = [], []
    with Image.open(SOURCE) as src:
        for i in range(src.n_frames):
            src.seek(i)
            rgba = src.convert("RGBA")
            assert rgba.size == (256, 256)
            frames.append(binary_alpha(rgba))
            delays.append(src.info["duration"])
    assert delays == [700] * 9
    gif(out / "egg-probe.gif", frames, delays)
    with tempfile.TemporaryDirectory(prefix="pip-clip-probe-") as td:
        temp = Path(td)
        with Image.open(out / "egg-probe.gif") as image:
            for i in range(image.n_frames):
                image.seek(i)
                background = Image.new("RGBA", image.size, (*MATTE, 255))
                background.alpha_composite(image.convert("RGBA"))
                frame = background.convert("RGB")
                # 10 samples/s so each 700 ms hold keeps its original duration, with no interpolation.
                for j in range(delays[i] // 100):
                    frame.save(temp / f"{i * 7 + j:03d}.png")
        subprocess.run(
            [
                ffmpeg,
                "-hide_banner",
                "-loglevel",
                "error",
                "-y",
                "-framerate",
                "10",
                "-i",
                str(temp / "%03d.png"),
                "-an",
                "-c:v",
                "libx264",
                "-threads",
                "1",
                "-pix_fmt",
                "yuv420p",
                "-movflags",
                "+faststart",
                str(out / "egg-probe.mp4"),
            ],
            check=True,
        )
    # QA markers for accepted/refused receipts in the real Habitat. These are not pet artwork.
    qa_frames = []
    for i, color in enumerate(((68, 161, 204), (72, 192, 145), (243, 155, 69))):
        image = Image.new("RGBA", (80, 80), (0, 0, 0, 0))
        draw = ImageDraw.Draw(image)
        draw.rectangle((8, 14, 72, 69), fill=(25, 33, 45))
        draw.rectangle((13, 25, 25 + 17 * i, 53), fill=color)
        draw.text((15, 57), "QA", fill="white")
        qa_frames.append(image)
    gif(out / "qa-receipt.gif", qa_frames, [1000] * 3)
    hatch = hatch_gif(out / "egg-hatch.gif")
    manifest = dict(
        status="instrumentation_only_not_release_art",
        source_sha256=SHA,
        canvas=[256, 256],
        frame_durations_ms=delays,
        anchor="same 256 canvas, source nest remains in the fixture",
        gif_alpha="binary at 128",
        mp4_alpha="none",
        mp4_matte=MATTE,
        mp4_encoded_fps=10,
        qa_marker_duration_ms=3000,
        hatch=hatch,
        rights="Instrumentation only: derived from the existing approved-source egg/hatch fixture. No profile media.",
        files={
            file: dict(
                bytes=(out / file).stat().st_size,
                sha256=hashlib.sha256((out / file).read_bytes()).hexdigest(),
            )
            for file in ("egg-probe.gif", "egg-probe.mp4", "egg-hatch.gif", "qa-receipt.gif")
        },
    )
    (out / "probe.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=TARGET)
    parser.add_argument("--ffmpeg", default="ffmpeg")
    args = parser.parse_args()
    build(args.output, args.ffmpeg)
