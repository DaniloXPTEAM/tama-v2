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
FRAME_CONTEXT = """
WITH {phases},
display AS (
  SELECT display_frame_token, MIN(upid) AS upid, MIN(ts) AS ts, MIN(ts + dur) AS ns,
         MIN(present_type) AS present_type
  FROM actual_frame_timeline_slice
  WHERE ts > 0 AND dur > 0 AND display_frame_token > 0
    AND (surface_frame_token IS NULL OR surface_frame_token <= 0)
    AND upid IN (SELECT upid FROM process WHERE name GLOB '*surfaceflinger')
  GROUP BY display_frame_token HAVING COUNT(*) = 1
),
app_frames AS (
  SELECT phase.mode, phase.end_ts, f.display_frame_token, f.surface_frame_token,
         f.ts, f.dur, f.present_type, f.jank_type
  FROM actual_frame_timeline_slice f JOIN process p USING (upid)
       JOIN phases phase ON p.pid = phase.pid AND f.ts >= phase.ts AND f.ts < phase.end_ts
  WHERE f.surface_frame_token > 0
)
"""
PRESENT = (
    FRAME_CONTEXT
    + """
SELECT a.mode, a.display_frame_token, a.surface_frame_token, a.present_type, a.jank_type,
       CAST(d.ns AS INTEGER) AS display_ns,
       CAST(d.ns - a.ts AS INTEGER) AS app_to_present_ns,
       CASE WHEN a.dur > 0 THEN CAST(d.ns - (a.ts + a.dur) AS INTEGER) END AS ready_to_present_ns
FROM app_frames a LEFT JOIN display d
  ON a.display_frame_token = d.display_frame_token AND d.ns >= a.ts
  AND d.present_type IN ('On-time Present', 'Early Present', 'Late Present')
ORDER BY a.mode, a.ts
"""
)
# Use the duration of the compositor's call, not the duration of the DisplayFrame.
# A token-bearing slice can prove composition without proving a valid present fence.
COMPOSITION = (
    FRAME_CONTEXT
    + """
, matching AS (
  SELECT a.mode, d.display_frame_token, d.upid, d.ts, d.ns, d.present_type,
         a.end_ts, MIN(a.ts) AS app_ts
  FROM app_frames a JOIN display d USING (display_frame_token)
  WHERE a.present_type <> 'Dropped Frame'
  GROUP BY a.mode, d.display_frame_token, d.upid, d.ts, d.ns, d.present_type, a.end_ts
)
SELECT m.mode, CAST(MIN(s.dur) AS INTEGER) AS composite_wall_ns
FROM matching m JOIN thread t USING (upid)
JOIN thread_track tt USING (utid)
JOIN slice s ON s.track_id = tt.id
WHERE s.dur > 0 AND s.ts >= MAX(m.ts, m.app_ts) AND s.ts < m.end_ts
  AND (s.name = 'composite ' || m.display_frame_token
       OR (s.name = 'composite' AND s.ts < m.ns
           AND m.present_type IN ('On-time Present', 'Early Present', 'Late Present')))
GROUP BY m.mode, m.display_frame_token
HAVING COUNT(*) = 1
"""
)

# Diagnostic only if the marker exists but no application DisplayFrame can be matched.
COMPOSITOR_WINDOW = """
WITH {phases}
SELECT phase.mode, s.dur AS composite_wall_ns
FROM slice s JOIN thread_track tt ON s.track_id = tt.id
JOIN thread t USING (utid) JOIN process p USING (upid)
JOIN phases phase ON s.ts >= phase.ts AND s.ts < phase.end_ts
WHERE p.name GLOB '*surfaceflinger' AND s.dur > 0
  AND (s.name = 'composite' OR s.name GLOB 'composite [0-9]*')
"""
CPU = """
WITH {phases}
SELECT phase.mode, COUNT(s.id) AS worker_slices,
       CAST(SUM(MIN(s.ts + s.dur, phase.end_ts) - MAX(s.ts, phase.ts)) AS INTEGER) AS worker_cpu_ns
FROM phases phase
JOIN sched s ON s.ts < phase.end_ts AND s.ts + s.dur > phase.ts
JOIN thread t USING (utid)
JOIN process p USING (upid)
WHERE p.pid = phase.pid AND t.name GLOB 'AnimatedImage*' AND s.dur > 0
GROUP BY phase.mode
"""
COVERAGE = """
WITH {phases}
SELECT CAST((trace_end() - trace_start()) / 1000000 AS INTEGER) AS trace_duration_ms,
       (SELECT COUNT(*) FROM sched) AS scheduler_slices,
       (SELECT COUNT(*) FROM phases
        WHERE ts >= trace_start() AND end_ts <= trace_end()) AS boot_windows_covered,
       (SELECT COUNT(*) FROM slice WHERE name GLOB 'PipCadence_*') AS trace_markers,
       COUNT(*) AS surface_and_display_events,
       SUM(CASE WHEN surface_frame_token > 0 AND p.pid IN (SELECT pid FROM phases)
           THEN 1 ELSE 0 END) AS app_events_by_pid,
       SUM(CASE WHEN surface_frame_token IS NULL OR surface_frame_token <= 0
           THEN 1 ELSE 0 END) AS display_events
FROM actual_frame_timeline_slice f JOIN process p USING (upid)
"""


def window_query(path: Path) -> str:
    """Use Android's BOOTTIME and local PID, not asynchronous marker names, for alignment."""
    rows = []
    pids, labels = set(), []
    for line in path.read_text(encoding="ascii").splitlines():
        name, start, end, pid = line.split("\t")
        lo, hi, proc = int(start), int(end), int(pid)
        if name not in MODES or not (
            0 < lo < hi and 12_000_000_000 <= hi - lo <= 15_000_000_000 and proc > 1
        ):
            raise ValueError("Unexpected local window bounds")
        pids.add(proc)
        labels.append(name)
        rows.append(f"('{name}',{lo},{hi},{proc})")
    if tuple(labels) != MODES or len(pids) != 1:
        raise ValueError("The four ordered windows must use one app process")
    return "phases(mode, ts, end_ts, pid) AS (VALUES " + ",".join(rows) + ")"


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
    unique: dict[tuple[str, str], dict[str, str] | None] = {}
    for r in rows:
        if r["mode"] != mode:
            continue
        # Deduplicate identical receipts. Conflicting ones cannot prove a presentation.
        token = (r["surface_frame_token"], r["display_frame_token"])
        unique[token] = r if token not in unique or unique[token] == r else None
    samples = [sample for sample in unique.values() if sample is not None]
    known = {"On-time Present", "Early Present", "Late Present"}
    displayed = [
        r
        for r in samples
        if r["present_type"] in known
        and r["display_ns"].isdigit()
        and r["app_to_present_ns"].isdigit()
    ]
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
    p.add_argument("windows", type=Path)
    p.add_argument("renderer", choices=["swangle", "swiftshader"])
    args = p.parse_args()
    perf = args.report.read_text(encoding="utf-8")
    allowed = re.compile(r"[a-z0-9 _=\.\-\[\]\n]+")
    if not allowed.fullmatch(perf) or len(perf) > 9900 or "\ncontrols=pass\n" not in perf:
        p.error("Missing instrumented receipt")
    by_mode = {}
    independent = []
    for block in re.split(r"\n(?=\[[a-z0-9_]+\])", perf):
        block = block.strip()
        match = re.match(r"\[([a-z0-9_]+)\]", block)
        if match and match[1] in MODES:
            by_mode[match[1]] = block
        else:
            independent.append(block)
    # Only six notices per renderer. Actions keeps a limited number per step.
    for mode in MODES:
        if mode not in by_mode:
            p.error("Missing window receipt")
    text = "%0A%0A".join(b.replace(chr(10), "%0A") for b in independent)
    print(f"::notice title=pip-inputs-{args.renderer}::{text}", flush=True)
    phases = window_query(args.windows)
    compact = {"trace_bytes": args.trace.stat().st_size if args.trace.is_file() else 0}
    worker = {}
    frames = []
    matched_composition = []
    window_composition = []
    if compact["trace_bytes"]:
        try:
            (coverage,) = query(args.tool, args.trace, COVERAGE.format(phases=phases))
            compact.update({k: int(v) if v.isdigit() else None for k, v in coverage.items()})
            frames = query(args.tool, args.trace, PRESENT.format(phases=phases))
            worker = {r["mode"]: r for r in query(args.tool, args.trace, CPU.format(phases=phases))}
        except (ValueError, subprocess.TimeoutExpired):
            compact["timeline_query_error"] = True
        try:
            matched_composition = query(args.tool, args.trace, COMPOSITION.format(phases=phases))
            window_composition = query(
                args.tool, args.trace, COMPOSITOR_WINDOW.format(phases=phases)
            )
        except (ValueError, subprocess.TimeoutExpired):
            compact["composition_query_error"] = True
    print(
        f"::notice title=pip-coverage-{args.renderer}::{json.dumps(compact, separators=(',', ':'))}",
        flush=True,
    )
    covered = compact.get("boot_windows_covered") == len(MODES)
    confirmed = set()
    composition_verified = set()
    for mode in MODES:
        result = summarize(frames, mode)
        w = worker.get(mode)
        result["animated_image_worker_slices"] = int(w["worker_slices"]) if w else 0
        result["animated_image_worker_cpu_us"] = int(w["worker_cpu_ns"]) // 1000 if w else None
        raw = by_mode[mode]
        counts = {key: int(v) for key, v in re.findall(r"(\w+)=(-?[0-9]+)(?=\s|$)", raw)}
        if covered and result["display_frames"] >= 75:
            confirmed.add(mode)
            result["presentation_source"] = "frametimeline"
        elif counts.get("sf_actual_presents", 0) >= 75:
            confirmed.add(mode)
            result["presentation_source"] = "window_content_frame_stats"
        else:
            result["presentation_source"] = None
        result["sf_composite_matched_wall"] = micros(
            [int(r["composite_wall_ns"]) for r in matched_composition if r["mode"] == mode]
        )
        result["sf_composite_global_window_wall"] = micros(
            [int(r["composite_wall_ns"]) for r in window_composition if r["mode"] == mode]
        )
        if covered and result["sf_composite_matched_wall"]["n"] >= 60:
            composition_verified.add(mode)
        text = raw.replace(chr(10), "%0A")
        print(
            f"::notice title=pip-phase-{args.renderer}-{mode}::{text}%0A"
            f"presentation={json.dumps(result, separators=(',', ':'))}",
            flush=True,
        )
    if len(confirmed) != len(MODES) or len(composition_verified) != len(MODES):
        p.error("Incomplete presentation or token-matched composition coverage")


if __name__ == "__main__":
    main()
