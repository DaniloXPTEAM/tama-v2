#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Derive the opt-in Pip care pack from the three exact owner-supplied GIFs, offline."""

import argparse
import json
from hashlib import sha256
from io import BytesIO
from pathlib import Path
from zipfile import ZipFile

import cv2
import numpy as np
from PIL import Image

SOURCE = {
    "idle": "9d9bcbecb4909cd5c15c6e4bd68a9f870c0ac89069b5ecddb26ddc252ce6c255",
    "eat": "6e68ce66f6666ddd1bb9839997ce21a3dd20e22ed38a644723b5a95a5413ba45",
    "bath": "bc49219d0aa5a42dc258faf5e236b336c17d0642ee9db3115bcd8bcd33a23707",
}
ARCHIVE_FRAME = "TAMA_PIP_ANIMACOES_APROVADAS_2026-11-24/gifs/03_pip_idle_sentando.gif"

K3 = np.ones((3, 3), np.uint8)


def labels_mask(mask: np.ndarray, min_area: int) -> np.ndarray:
    _, labels, stats, _ = cv2.connectedComponentsWithStats(mask.astype("uint8"))
    keep = stats[:, 4] >= min_area
    keep[0] = False
    return keep[labels]


def prematte(im: Image.Image, name: str, index: int) -> Image.Image:
    rgb = np.asarray(im.convert("RGB"), dtype=np.float32)
    h, w = rgb.shape[:2]
    ys, xs = np.mgrid[:h, :w]
    side = np.median(np.concatenate((rgb[:, :14], rgb[:, -14:]), axis=1), axis=1)
    # Median suppresses palette noise in the otherwise near-uniform studio plate.
    bg = np.median(
        side[np.maximum(0, np.minimum(h - 1, np.arange(h)[:, None] + np.arange(-4, 5)))], axis=1
    )[:, None]
    d = rgb - bg
    dist = np.linalg.norm(d, axis=2)
    warm = d[:, :, 0] - d[:, :, 2]
    cool = -warm
    floor = ys >= {"idle": 347, "eat": 295, "bath": 310}[name]
    dark = -np.mean(d, axis=2)
    gate = np.full((h, w), {"idle": 26, "eat": 33, "bath": 28}[name], np.float32)
    if name == "eat":
        gate[(xs < 126) & (ys < 332)] = 15
    if name == "bath":
        gate += np.clip((ys - 329) * 2.25, 0, 22)
    # Outside the contact zone keep blue water and white foam alongside the golden character.
    seed = ((dist >= {"idle": 19, "eat": 20, "bath": 13}[name]) & ~floor) | (floor & (warm > gate))
    low = {"idle": 391, "eat": 336, "bath": 341}[name]
    if name == "bath":
        # The rim highlights and foam are cool whites as bright as the studio plate. Fill only
        # where the actual paint deviates from the plate, with a manually constrained foam zone.
        foam_zone = (ys > 196) & (ys < 273) & (xs > 35) & (xs < 321)
        if index in (7, 8, 9):
            foam_zone |= (ys < 105) & (xs > 107) & (xs < 251)
        seed |= foam_zone & (dist >= 5) & ((cool > 3) | (dist >= 9))
        center = np.zeros((h, w), np.uint8)
        cv2.fillPoly(
            center,
            [
                np.array(
                    [
                        (58, 237),
                        (89, 225),
                        (264, 225),
                        (297, 237),
                        (287, 276),
                        (260, 307),
                        (95, 307),
                        (68, 276),
                    ]
                )
            ],
            1,
        )
        seed |= center > 0
    seed &= ys < low
    close = cv2.morphologyEx(seed.astype("uint8"), cv2.MORPH_CLOSE, K3)
    opened = cv2.morphologyEx(
        close, cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (3, 3))
    )
    if name == "bath":
        # Detached highlights are bubbles even if their disks are large. Keep the connected
        # body, tub and foam as the only potentially opaque component.
        _, labels, sizes, _ = cv2.connectedComponentsWithStats(opened)
        core = labels == (1 + int(np.argmax(sizes[1:, cv2.CC_STAT_AREA])))
    else:
        core = labels_mask(opened, 520)
    # Keep solid whites inside the silhouette (belly and foam). Do not create a seam by keying them.
    contours, _ = cv2.findContours(core.astype("uint8"), cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    full = cv2.drawContours(np.zeros((h, w), np.uint8), contours, -1, 1, cv2.FILLED) > 0
    # Large negative spaces (under the wing and between the soles) are not white material.
    gap_zone = (
        (ys < 214) if name == "bath" else ((ys > h * 0.81) | ((xs > w * 0.56) & (ys < h * 0.64)))
    )
    holes = labels_mask((~core) & full & (dist < 5) & gap_zone, 27)
    core = full & ~holes
    # An enclosed footprint hole is still the room, not cream material stretched between soles.
    if name != "bath":
        contacts = floor & ((xs >= 128) | (name != "eat"))
        core[contacts] = opened[contacts] & full[contacts]
    inside = cv2.erode(core.astype("uint8"), K3) > 0
    near = cv2.dilate(core.astype("uint8"), K3) > 0
    # Unmix the antialiased outline. The lower contacts contain a studio shadow, so around the
    # floor estimate coverage from warmth, not luma. No cream floor inside transparencies.
    _, ids = cv2.distanceTransformWithLabels(
        (~inside).astype("uint8"), cv2.DIST_L2, 5, labelType=cv2.DIST_LABEL_PIXEL
    )
    fg = np.vstack((np.zeros((1, 3), np.float32), rgb[inside]))[ids]
    axis = fg - bg
    axis_warm = axis[:, :, 0] - axis[:, :, 2]
    rgb_alpha = np.clip((d * axis).sum(2) / np.maximum(32, (axis**2).sum(2)), 0, 1)
    floor_alpha = np.clip((warm - gate * 0.66) / np.maximum(9, axis_warm - gate * 0.66), 0, 1)
    coverage = cv2.GaussianBlur(core.astype(np.float32), (3, 3), 0.64)
    chroma_alpha = np.maximum(floor_alpha, coverage * 0.70)
    alpha = np.where(floor, chroma_alpha, rgb_alpha)
    alpha = np.where(inside, 1, np.where(near, np.minimum(alpha, coverage * 1.35), 0))
    # At very light edges the matte is ill-conditioned. Skip background pixels, not light solids.
    alpha[(~inside) & (dist < 5)] = 0
    unmixed = np.clip(
        (rgb - bg * (1 - alpha[..., None])) / np.maximum(0.001, alpha[..., None]), 0, 255
    )
    # Shadow behind a contact does not tell us the real hue of the toe's antialiasing.
    # Extend the nearest local paint instead of bringing the polluted backdrop into the run.
    edge = (~inside) & (alpha > 0)
    unmixed[edge] = unmixed[edge] * 0.20 + fg[edge] * 0.80
    unmixed[edge & floor] = fg[edge & floor]
    if name == "bath":
        # Recover only source traces of floating bubbles. They are translucent, unlike solid foam.
        ring = (ys > 93) & (ys < 195) & (~near) & (dist > 5) & ((cool > 2) | (dark > 4))
        smooth = cv2.morphologyEx(ring.astype("uint8"), cv2.MORPH_CLOSE, K3)
        bubbles = labels_mask(smooth, 15) & ring
        ba = np.clip(np.maximum(cool - 2, dist - 4) / 68.0, 0.0, 0.46) * bubbles
        bv = np.clip((rgb - bg * (1 - ba[..., None])) / np.maximum(0.001, ba[..., None]), 0, 255)
        # Pale highlights remain faint. The solve prefers the original cool rim on a dark scene.
        bv = bv * 0.66 + np.array([215.0, 232.0, 245.0]) * 0.34
        unmixed[bubbles] = bv[bubbles]
        alpha[bubbles] = ba[bubbles]
    alpha[alpha < 0.035] = 0
    unmixed[alpha == 0] = 0
    return Image.fromarray(np.uint8(np.rint(np.dstack((unmixed, 255 * alpha)))))


cv2.setNumThreads(1)
N = 320
# All shots use the same render canvas. Registration uses the middle of the soles or the tub base.
ANCHOR = (160, 312)
REG = {"idle": (0.71, 208, 387), "eat": (0.85, 213, 331), "bath": (0.84, 175, 338)}
IDLE_CONTACT = (388, 387, 388, 386, 387, 384, 383, 384, 386)
XX, YY = np.meshgrid(np.arange(N, dtype=np.float32), np.arange(N, dtype=np.float32))
GRID = np.dstack((XX, YY))


def as_premult(im: Image.Image) -> np.ndarray:
    f = np.asarray(im, dtype=np.float32) / 255
    f[..., :3] *= f[..., 3:]
    return f


def as_image(f: np.ndarray) -> Image.Image:
    rgb = f[..., :3] / np.maximum(f[..., 3:], 1 / 255)
    return Image.fromarray(np.uint8(np.rint(np.clip(np.dstack((rgb, f[..., 3])), 0, 1) * 255)))


def register(im: Image.Image, name: str, i: int) -> np.ndarray:
    s, x, y = REG[name]
    if name == "idle":
        y = IDLE_CONTACT[i]
    tx = ANCHOR[0] - x * s
    ty = ANCHOR[1] - y * s
    if name == "eat":
        tx += 2
    a = as_premult(im)
    return cv2.warpAffine(a, np.float32([[s, 0, tx], [0, s, ty]]), (N, N), flags=cv2.INTER_AREA)


def prepare_flow(f: np.ndarray) -> np.ndarray:
    c = f[..., :3] + (1 - f[..., 3:]) * 0.38
    return cv2.cvtColor(np.uint8(np.rint(c * 255)), cv2.COLOR_RGB2GRAY)


def blend(a: np.ndarray, b: np.ndarray, t: float | np.ndarray) -> np.ndarray:
    return a * (1 - t) + b * t


def over(top: np.ndarray, bottom: np.ndarray) -> np.ndarray:
    return top + bottom * (1 - top[..., 3:])


def tween(
    a: np.ndarray, b: np.ndarray, times: list[float], limit: float = 24.0
) -> list[np.ndarray]:
    if not times:
        return []
    f = cv2.DISOpticalFlow_create(cv2.DISOPTICAL_FLOW_PRESET_MEDIUM)
    left, right = prepare_flow(a), prepare_flow(b)
    uv = f.calc(left, right, None)
    vu = f.calc(right, left, None)

    def smooth(flow: np.ndarray) -> np.ndarray:
        mags = np.linalg.norm(flow, axis=2)
        flow = flow * (limit / np.maximum(limit, mags))[..., None]
        return cv2.GaussianBlur(flow, (5, 5), 1.1)

    uv = smooth(uv)
    vu = smooth(vu)
    return [
        blend(
            cv2.remap(a, GRID - t * uv, None, cv2.INTER_LINEAR),
            cv2.remap(b, GRID - (1 - t) * vu, None, cv2.INTER_LINEAR),
            t,
        )
        for t in times
    ]


def easing(t: float) -> float:
    return t * t * (3 - 2 * t)


def body_bridge(a: np.ndarray, b: np.ndarray, shape: str, prev: bool = False) -> list[np.ndarray]:
    # Bowl/tub entrance and removal are baked, not an opaque placeholder or UI fade.
    times = [easing(i / 6) for i in range(1, 6)]
    if shape == "eat":
        # Neutral endpoints have clear separation between the food bowl and the pet.
        split = 90
        pet = b.copy()
        pet[:, :split] = 0
        bowl = b.copy()
        bowl[:, split:] = 0
        moved = tween(a, pet, times, 16.0)
        result = [over(bowl * t, actor) for t, actor in zip(times, moved, strict=True)]
    else:
        # Keep the head as one moving subject while the front of the tub occludes the legs.
        # The water/limb overlap is an edited bridge, not motion inferred from a different model.
        # Top uses motion compensation; below the waterline keep the tub's rim/paint rigid.
        mids = tween(a, b, times, 20.0)
        bottom = np.clip((YY - 211) / 23, 0, 1)[..., None]
        result = []
        for m, t in zip(mids, times, strict=True):
            # Reveal the solid front from the ground up, not a ghost of the paws through ceramic.
            aperture = np.clip((YY - (326 - 124 * t)) / 13, 0, 1)[..., None]
            result.append(m * (1 - bottom) + blend(a, b, aperture) * bottom)
    if prev:
        result.reverse()
    return result


def bake(inputs: dict[str, bytes], out: Path) -> None:
    manifest = {
        "canvas": [N, N],
        "anchor_px": ANCHOR,
        "encoding": "animated WebP, lossless RGBA",
        "subject": "Pip, Despertar / HATCHLING",
        "clips": {},
    }
    cuts = {}
    for name in REG:
        im = Image.open(BytesIO(inputs[name]))
        frames = []
        durations = []
        for i in range(im.n_frames):
            im.seek(i)
            source = im.convert("RGB")
            clip = prematte(source, name, i)
            aligned = register(clip, name, i)
            frames.append(aligned)
            durations.append(im.info["duration"])
        cuts[name] = (frames, durations)
    neutral = cuts["idle"][0][0]
    out.mkdir(parents=True, exist_ok=True)
    poster = out / "neutral.webp"
    as_image(neutral).save(poster, lossless=True, method=4)
    manifest["poster_sha256"] = sha256(poster.read_bytes()).hexdigest()
    for name in REG:
        frames, src = cuts[name]
        art = []
        holds = []
        originals = []

        def add(
            f: np.ndarray, d: int, art: list[Image.Image] = art, holds: list[int] = holds
        ) -> None:
            art.append(as_image(f))
            holds.append(d)

        if name != "idle":
            add(neutral, 100)
            for frame in body_bridge(neutral, frames[0], name):
                add(frame, 83)
        for i, (frame, hold) in enumerate(zip(frames, src, strict=True)):
            originals.append(sum(holds))
            j = i + 1 if i + 1 < len(frames) else (0 if name == "idle" else None)
            if j is None:
                add(frame, hold)
            else:
                # Auditably keep the place of each approved pose in the source cadence; transition
                # samples occur within its hold. Do not ask the app to resample at 60Hz.
                steps = 4 if hold == 700 else 3
                tick = 100
                add(frame, hold - steps * tick)
                for m in tween(
                    frame, frames[j], [easing(k / (steps + 1)) for k in range(1, steps + 1)]
                ):
                    add(m, tick)
        if name != "idle":
            for frame in body_bridge(neutral, frames[-1], name, True):
                add(frame, 83)
            add(neutral, 100)
        path = out / f"{name}.webp"
        art[0].save(
            path,
            save_all=True,
            append_images=art[1:],
            duration=holds,
            loop=0 if name == "idle" else 1,
            lossless=True,
            method=4,
            minimize_size=True,
        )
        image = Image.open(path)
        assert image.n_frames == len(art), (name, image.n_frames, len(art))
        for i, frame in enumerate(art):
            image.seek(i)
            rgba = image.convert("RGBA")
            assert np.array_equal(as_premult(rgba), as_premult(frame))
            bbox = rgba.getbbox()
            assert bbox and min(bbox[0], bbox[1], N - bbox[2], N - bbox[3]) >= 1
            assert rgba.getchannel("A").getextrema() == (0, 255)
        if name != "idle":
            assert art[0].tobytes() == art[-1].tobytes() == as_image(neutral).tobytes()
        b = path.read_bytes()
        manifest["clips"][name] = dict(
            frames=len(art),
            duration_ms=sum(holds),
            loop=name == "idle",
            durations_ms=holds,
            source_key_ms=originals,
            source_holds_ms=src,
            asset_bytes=len(b),
            asset_sha256=sha256(b).hexdigest(),
            source_sha256=sha256(inputs[name]).hexdigest(),
            source_size=im.size,
        )
    (out / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
    print(
        {n: (v["frames"], v["duration_ms"], v["asset_bytes"]) for n, v in manifest["clips"].items()}
    )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("approved_archive", type=Path)
    parser.add_argument("eat_gif", type=Path)
    parser.add_argument("bath_gif", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    with ZipFile(args.approved_archive) as approved:
        inputs = {
            "idle": approved.read(ARCHIVE_FRAME),
            "eat": args.eat_gif.read_bytes(),
            "bath": args.bath_gif.read_bytes(),
        }
    if any(sha256(content).hexdigest() != SOURCE[name] for name, content in inputs.items()):
        parser.error("Expected the three exact Pip source GIFs; do not substitute other art.")
    bake(inputs, args.output)


if __name__ == "__main__":
    main()
