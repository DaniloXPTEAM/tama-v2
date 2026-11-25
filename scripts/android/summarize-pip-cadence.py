#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Print only bounded numeric receipts, never a raw trace, path, or device logs."""

from __future__ import annotations

import argparse
import csv
import json
import math
import re
import subprocess
from itertools import pairwise
from pathlib import Path

MODES = ("webp_1", "rgba_1", "rgba_2", "webp_2")
PHASES = """phases AS (
  SELECT substr(name, 12) AS mode, ts, ts + dur AS end_ts
  FROM slice
  WHERE name IN ('PipCadence_webp_1', 'PipCadence_rgba_1', 'PipCadence_rgba_2', 'PipCadence_webp_2')
    AND dur >= 12000000000 AND dur <= 15000000000
)"""
APP = "ai.tama.assistant.tamav2test"
PRESENT = f"""
WITH {PHASES},
display AS (
  SELECT display_frame_token, MAX(f.ts + f.dur) AS ns
  FROM actual_frame_timeline_slice f JOIN process p USING (upid)
  WHERE p.name GLOB '*surfaceflinger' AND f.dur > 0 AND display_frame_token > 0
    AND present_type NOT IN ('Dropped Frame', 'Unknown Present', 'Unspecified Present')
  GROUP BY display_frame_token
),
app_frames AS (
  SELECT phase.mode, f.display_frame_token, f.surface_frame_token,
         f.ts, f.dur, f.present_type, f.jank_type
  FROM actual_frame_timeline_slice f JOIN process p USING (upid)
       JOIN phases phase ON f.ts >= phase.ts AND f.ts < phase.end_ts
  WHERE p.name = '{APP}' AND f.surface_frame_token > 0
)
SELECT a.mode, a.display_frame_token, a.surface_frame_token, a.present_type, a.jank_type,
       CAST(d.ns AS INTEGER) AS display_ns,
       CAST(d.ns - a.ts AS INTEGER) AS app_to_present_ns,
       CASE WHEN a.dur > 0 THEN CAST(d.ns - (a.ts + a.dur) AS INTEGER) END AS ready_to_present_ns
FROM app_frames a LEFT JOIN display d USING (display_frame_token)
ORDER BY a.mode, a.ts
"""
CPU = f"""
WITH {PHASES}
SELECT phase.mode, COUNT(s.id) AS worker_slices,
       CAST(SUM(MIN(s.ts + s.dur, phase.end_ts) - MAX(s.ts, phase.ts)) AS INTEGER) AS worker_cpu_ns
FROM phases phase
JOIN sched s ON s.ts < phase.end_ts AND s.ts + s.dur > phase.ts
JOIN thread t USING (utid)
JOIN process p USING (upid)
WHERE p.name = '{APP}' AND t.name GLOB 'AnimatedImage*' AND s.dur > 0
GROUP BY phase.mode
"""


def query(tool: Path, trace: Path, sql: str) -> list[dict[str, str]]:
    result = subprocess.run(
        [str(tool), "-Q", sql, str(trace)], capture_output=True, text=True, timeout=45, check=False
    )
    if result.returncode:
        raise ValueError("Trace query did not complete")
    return list(csv.DictReader(result.stdout.strip().splitlines()))


def micros(values: list[int]) -> dict[str, int | None]:
    samples = sorted(x for x in values if x >= 0)
    return {
        "n": len(samples),
        "p50_us": samples[math.ceil(len(samples) * 0.5) - 1] // 1000 if samples else None,
        "p95_us": samples[math.ceil(len(samples) * 0.95) - 1] // 1000 if samples else None,
    }


def summarize(rows: list[dict[str, str]], mode: str) -> dict:
    unique = {}
    for r in rows:
        if r["mode"] != mode:
            continue
        # A resubmitted layer can show more than one record per surface token.
        token = (r["surface_frame_token"], r["display_frame_token"])
        unique[token] = r
    samples = list(unique.values())
    known = {"On-time Present", "Early Present", "Late Present"}
    displayed = [r for r in samples if r["present_type"] in known and r["display_ns"].isdigit()]
    present_times = sorted({int(r["display_ns"]) for r in displayed})
    return {
        "surface_events": len(samples),
        "presented_surface_events": len(displayed),
        "display_frames": len(present_times),
        "late_present": sum(r["present_type"] == "Late Present" for r in samples),
        "dropped": sum(r["present_type"] == "Dropped Frame" for r in samples),
        "app_deadline_missed": sum("App Deadline Missed" in r["jank_type"] for r in samples),
        "without_verified_present": len(samples) - len(displayed),
        "app_to_display": micros(
            [int(r["app_to_present_ns"]) for r in displayed if r["app_to_present_ns"].isdigit()]
        ),
        "ready_to_display": micros(
            [int(r["ready_to_present_ns"]) for r in displayed if r["ready_to_present_ns"].isdigit()]
        ),
        "display_gap": micros([b - a for a, b in pairwise(present_times)]),
    }


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("tool", type=Path)
    p.add_argument("trace", type=Path)
    p.add_argument("report", type=Path)
    p.add_argument("renderer", choices=["swangle", "swiftshader"])
    args = p.parse_args()
    worker = {r["mode"]: r for r in query(args.tool, args.trace, CPU)}
    frames = query(args.tool, args.trace, PRESENT)
    perf = args.report.read_text(encoding="utf-8")
    allowed = re.compile(r"[a-z0-9 _=\.\-\[\]\n]+")
    if not allowed.fullmatch(perf) or len(perf) > 9900 or "\ncontrols=pass\n" not in perf:
        p.error("Missing instrumented receipt")
    for i, block in enumerate(re.split(r"\n(?=\[[a-z0-9_]+\])", perf)):
        print(
            f"::notice title=pip-cadence-{args.renderer}-{i:02}::{block.strip().replace(chr(10), '%0A')}"
        )
    quality = True
    for mode in MODES:
        result = summarize(frames, mode)
        w = worker.get(mode)
        result["animated_image_worker_slices"] = int(w["worker_slices"]) if w else 0
        result["animated_image_worker_cpu_us"] = int(w["worker_cpu_ns"]) // 1000 if w else None
        quality &= result["display_frames"] >= 30
        print(
            f"::notice title=pip-present-{args.renderer}-{mode}::{json.dumps(result, separators=(',', ':'))}"
        )
    if not quality:
        p.error("The trace did not verify at least 30 display frames in every window")


if __name__ == "__main__":
    main()
