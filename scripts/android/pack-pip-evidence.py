#!/usr/bin/env python3
"""Keep the continuous, unaccelerated Habitat recordings from the disposable guest."""

import base64
import hashlib
import json
import re
import subprocess
import sys
from pathlib import Path

# GitHub check annotations silently truncate each message to 4096 characters.
CHUNK = 3_900
PER_STEP = 9
PAGES = 5
# GitHub also caps the check run at 50 annotations in total. Each clip gets its own job.
PREVIEW_LIMIT = 126_000
HABITAT_NAMES = ("pip-habitat-60s", "pip-habitat-interacoes")
HABITAT_CUES = (
    "IDLE",
    "TOUCH_LEFT",
    "TOUCH_RIGHT",
    "AFFECTION",
    "FLOOR",
    "WORKING",
    "SUCCESS",
    "WORKING",
    "ERROR",
    "WORKING",
    "STOP",
    "TIRED",
    "OUTSIDE",
    "RETURN",
)
EGG_NAMES = ("pip-ovo-e-eclosao",)
EGG_CUES = ("EGG", "NOTICE", "BIRTH", "HATCHED", "REOPENED", "STILL_SAVED")
WORLD_NAMES = ("pip-ciclo-f1",)
CARE_CAPTURES = {
    "care-sequence": (
        "pip-habitat-f1-continuo",
        (
            "REPOUSO",
            "ESQUERDA",
            "CHEGOU_ESQUERDA",
            "DIREITA",
            "CHEGOU_DIREITA",
            "COMER",
            "VOLTOU_DO_COMER",
            "BANHO",
            "VOLTOU_DO_BANHO",
        ),
    ),
    "care-art": (
        "pip-cuidados-f1",
        ("REPOUSO", "COMER", "VOLTOU_DO_COMER", "BANHO", "VOLTOU_DO_BANHO"),
    ),
    "care-walk": ("pip-marcha-f1", ("RIG_LEGADO", "ESQUERDA", "DIREITA", "PARADA")),
}
CARE_NAMES = tuple(value[0] for value in CARE_CAPTURES.values())
WORLD_CUES = (
    "OVO",
    "AVISO",
    "PRONTO",
    "ECLOSAO",
    "FILHOTE",
    "JUVENIL",
    "COMER",
    "BANHO",
    "BRINCAR",
    "DESCANSAR",
    "ADULTO",
    "REABERTO",
    "MEMORIAL",
    "NOVO_OVO_HISTORICO",
    "SEM_DUPLICAR",
)


class EvidenceError(Exception):
    """Fixed diagnostics and checked numeric fields only."""


def require(condition: bool, reason: str) -> None:
    if not condition:
        raise EvidenceError(reason)


def encode(
    source: Path,
    output: Path,
    start: float,
    duration: float,
    width: int,
    quality: int,
    fps: int,
    *,
    portrait: bool = False,
) -> None:
    crop = "" if portrait else "crop=iw:trunc(iw*0.75/2)*2:0:(ih-oh)/2,"
    vf = f"{crop}scale={width}:-2,fps={fps}"
    try:
        subprocess.run(
            [
                "ffmpeg",
                "-hide_banner",
                "-loglevel",
                "error",
                "-y",
                "-ss",
                f"{start:.3f}",
                "-i",
                str(source),
                "-t",
                f"{duration:.3f}",
                "-map",
                "0:v:0",
                "-map_metadata",
                "-1",
                "-map_chapters",
                "-1",
                "-an",
                "-sn",
                "-dn",
                "-vf",
                vf,
                "-c:v",
                "libx264",
                "-preset",
                "fast",
                "-crf",
                str(quality),
                "-pix_fmt",
                "yuv420p",
                "-movflags",
                "+faststart",
                str(output),
            ],
            check=True,
            timeout=125,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
    except (OSError, subprocess.SubprocessError) as err:
        raise EvidenceError(f"Encoding failed at width={width}.") from err


def probe(path: Path, *, android_source: bool = False) -> tuple[int, int, float]:
    try:
        info = json.loads(
            subprocess.check_output(
                ["ffprobe", "-v", "error", "-show_streams", "-show_format", "-of", "json", path],
                stderr=subprocess.DEVNULL,
                timeout=20,
            )
        )
    except (OSError, subprocess.SubprocessError, ValueError) as err:
        raise EvidenceError("Could not read the recording metadata.") from err
    streams = info.get("streams", [])
    videos = [stream for stream in streams if stream.get("codec_type") == "video"]
    # screenrecord may add a compositor metadata track. Never copy it to the two exports.
    require(
        len(videos) == 1 and not any(s.get("codec_type") == "audio" for s in streams),
        f"Unexpected recorder tracks: video={len(videos)} total={len(streams)}.",
    )
    require(
        android_source or len(streams) == 1, "The exported file must contain only the video track."
    )
    video = videos[0]
    return (
        int(video["width"]),
        int(video["height"]),
        float(video.get("duration", info["format"]["duration"])),
    )


def check_metrics(source: Path, destination: Path, egg: bool) -> None:
    metrics = source.read_text().splitlines()
    keys = (
        ("egg_idle_ms", "egg_idle_app_cpu_ms", "egg_app_pss_kib", "egg_atlas_bytes")
        if egg
        else (
            "idle_ms",
            "idle_app_cpu_ms",
            "app_pss_kib",
            "mesh_vertices",
            "mesh_arrays_bytes",
        )
    )
    count = len(keys)
    require(count <= len(metrics) <= count + 6, "Unexpected metric count.")
    require(
        tuple(line.split("=")[0] for line in metrics[:count]) == keys
        and all(re.fullmatch(r"[a-z0-9_]+=\d+", line) for line in metrics[:count]),
        "Unexpected app metrics.",
    )
    require(
        all(
            re.fullmatch(
                r"(Total frames rendered|Janky frames|[0-9]+th percentile): [0-9]+(?:ms| \([0-9.]+%\))?",
                line,
            )
            for line in metrics[count:]
        ),
        "Unexpected gfxinfo format.",
    )
    destination.write_text("\n".join(metrics) + "\n")


def capture_facts(raw: Path, out: Path, egg: bool) -> list[int]:
    prefix = "egg-" if egg else ""
    check_metrics(raw / "metrics.txt", out / f"{prefix}metrics.txt", egg)
    recorded = raw / "metrics-recorded.txt"
    if not egg and recorded.exists():
        check_metrics(recorded, out / "metrics-recorded.txt", False)
    times = read_cues(raw, out, EGG_CUES if egg else HABITAT_CUES, f"{prefix}cues.txt")
    if egg:
        require(
            times[1] - times[0] >= 62_800 and times[2] - times[1] >= 1_600,
            "Missing intact egg or advance notice interval.",
        )
        require(
            4_480 <= times[3] - times[2] <= 6_800 and times[5] - times[4] >= 5_200,
            "Hatch or reopened interval not recorded in full.",
        )
    else:
        require(times[1] - times[0] >= 64_000, "Required untouched Habitat interval not recorded.")
    return times


def read_cues(
    raw: Path, out: Path, expected: tuple[str, ...], filename: str, *, first_limit_ms: int = 1000
) -> list[int]:
    cues = (raw / "cues.txt").read_text().splitlines()
    observed = [re.fullmatch(r"(\d{1,6}) ([A-Z_]+)", line) for line in cues]
    require(
        all(observed) and tuple(c[2] for c in observed if c) == expected,
        "Missing or unexpected capture cues.",
    )
    times = [int(c[1]) for c in observed if c]
    require(
        times == sorted(set(times)) and times[0] < first_limit_ms,
        "Capture cues out of order or late start.",
    )
    (out / filename).write_text("\n".join(cues) + "\n")
    return times


def package(
    raw: Path, out: Path, egg: bool = False, world: bool = False, care: str | None = None
) -> None:
    if care:
        name, labels = CARE_CAPTURES[care]
        times = read_cues(raw, out, labels, f"{care}-cues.txt", first_limit_ms=28_000)
        # Real-time Android actions and at least one visible final hold. This is not a storyboard.
        intervals = [b - a for a, b in zip(times, times[1:], strict=False)]
        minimum = {
            "care-sequence": (6300, 1200, 650, 1800, 650, 5400, 650, 6350),
            "care-art": (6300, 5400, 650, 5400),
            "care-walk": (650, 2350, 2350),
        }[care]
        require(
            all(x >= y for x, y in zip(intervals, minimum, strict=True)),
            "Care capture lost a phase.",
        )
    elif world:
        times = read_cues(raw, out, WORLD_CUES, "world-cycle-cues.txt")
        require(
            times[1] - times[0] >= 7_100
            and times[2] - times[1] >= 2_150
            and times[4] - times[3] >= 4_100
            and times[-1] >= 30_000,
            "The Android cycle recording did not cover its required intervals.",
        )
    else:
        times = capture_facts(raw, out, egg)
    source = raw / "recording.mp4"
    require(64_000 < source.stat().st_size < 32_000_000, "Recorder file outside size bounds.")
    width, height, length = probe(source, android_source=True)
    require(
        480 <= width <= 1080 and 800 <= height <= 1920 and 0.53 <= width / height <= 0.60,
        f"Unexpected Android portrait dimensions: width={width} height={height}.",
    )
    end_margin = 820 if care else 1_450 if world else 450 if egg else 2_600
    lower, upper = (9, 62) if care else (34, 79) if world else (65, 104)
    if care == "care-sequence":
        lower, upper = 22, 95
    require(
        lower < length < upper and times[-1] + end_margin < length * 1_000,
        f"Recording did not cover the final cue: duration_s={length:.3f} final_ms={times[-1]}.",
    )
    if care:
        names = (name,)
        # The external recorder starts before instrumentation. Drop launch UI, but retain a
        # continuous cut and translate the cue offsets to that same timeline.
        start_ms = max(0, times[0] - 450)
        cuts = ((start_ms / 1_000, (times[-1] + end_margin - start_ms) / 1_000),)
        (out / f"{care}-cues.txt").write_text(
            "".join(f"{time - start_ms} {cue}\n" for time, cue in zip(times, labels, strict=True))
        )
        if care == "care-sequence":
            (out / "care-sequence-timeline.txt").write_text(
                f"cut_start_ms={start_ms} source_duration_s={length:.3f} source_width={width} source_height={height}\n"
            )
    elif world:
        names = WORLD_NAMES
        cuts = ((0.650, (times[-1] + end_margin) / 1_000 - 0.650),)
    elif egg:
        names = EGG_NAMES
        cuts = ((1.0, (times[-1] + end_margin) / 1_000 - 1.0),)
    else:
        names = HABITAT_NAMES
        reactions = times[1] / 1_000 - 2.0
        cuts = ((1.0, 60.0), (reactions, (times[-1] + end_margin) / 1_000 - reactions))
    for name, (start, duration) in zip(names, cuts, strict=True):
        path = out / f"{name}.mp4"
        encode(source, path, start, duration, 720, 20, 24, portrait=world or care is not None)
        require(abs(probe(path)[2] - duration) < 0.15, f"Unexpected duration for {name}.")
        print(
            f"{name}: {path.stat().st_size} bytes, {duration:.3f}s, SHA-256 {hashlib.sha256(path.read_bytes()).hexdigest()}."
        )

    # Portable copies for workspaces that cannot follow the GitHub artifact-storage redirect.
    for name, cut in zip(names, cuts, strict=True):
        preview = out / f"{name}.portable.json"
        tmp = out / "preview-tmp.mp4"
        try:
            sizes = (
                (480, 28, 20),
                (416, 31, 18),
                (384, 34, 16),
                (352, 36, 15),
                (320, 40, 12),
            )
            if world or care:
                sizes += ((288, 41, 12), (252, 43, 10))
            for width, quality, fps in sizes:
                encode(source, tmp, *cut, width, quality, fps, portrait=world or care is not None)
                data = tmp.read_bytes()
                require(
                    abs(probe(tmp)[2] - cut[1]) < 0.15, "Portable trim lost frames at an endpoint."
                )
                require(
                    len(data) > 2000 and data[4:8] == b"ftyp",
                    "Portable recording is not a valid MP4.",
                )
                items = {
                    name: {
                        "mp4": base64.b64encode(data).decode("ascii"),
                        "sha256": hashlib.sha256(data).hexdigest(),
                    }
                }
                payload = json.dumps(items, separators=(",", ":")).encode("ascii")
                if len(payload) <= PREVIEW_LIMIT:
                    preview.write_bytes(payload)
                    break
            else:
                if care != "care-sequence":
                    raise EvidenceError("Compact copy exceeds the portable evidence budget.")
                print(
                    "::notice title=Pip evidence::Portable budget exceeded; full continuous artifact retained."
                )
        except EvidenceError as err:
            preview.unlink(missing_ok=True)
            print(f"::warning title=Pip portable video::{name}: {err} Full recording retained.")
        finally:
            tmp.unlink(missing_ok=True)


def emit(path: Path, name: str, page: int) -> None:
    assert name in HABITAT_NAMES + EGG_NAMES + WORLD_NAMES + CARE_NAMES and 0 <= page < PAGES
    data = path.read_bytes()
    assert 2_000 < len(data) <= PREVIEW_LIMIT and set(json.loads(data)) == {name}
    prefix = f"tama-pip-{name}-clip"
    text = base64.b64encode(data).decode("ascii")
    parts = [text[i : i + CHUNK] for i in range(0, len(text), CHUNK)]
    assert 1 <= len(parts) <= PAGES * PER_STEP
    if page == 0:
        print(f"::notice title={prefix}-sha256::{hashlib.sha256(data).hexdigest()}")
    for index in range(page * PER_STEP, min(len(parts), (page + 1) * PER_STEP)):
        print(f"::notice title={prefix}-{index + 1:02d}-of-{len(parts):02d}::{parts[index]}")


if __name__ == "__main__":
    try:
        args = sys.argv[1:]
        egg = bool(args and args[-1] == "--egg")
        world = bool(args and args[-1] == "--world")
        care = args.pop() if args and args[-1] in CARE_CAPTURES else None
        if egg or world:
            args.pop()
        if args[0] == "emit":
            emit(Path(args[1]), args[2], int(args[3]))
        else:
            package(Path(args[0]), Path(args[1]), egg, world, care)
    except EvidenceError as err:
        print(f"::error title=Pip evidence::{err}")
        sys.exit(1)
    except (KeyError, OSError, TypeError, ValueError):
        print(
            "::error title=Pip evidence::Unable to read capture files or numeric recorder metadata."
        )
        sys.exit(1)
