#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Recover bounded timing receipts without repeating the Android experiment or exporting its logs."""

from __future__ import annotations

import argparse
import json
import re
from pathlib import Path

MODES = ("webp_1", "rgba_1", "rgba_2", "webp_2")
TIMESTAMP = re.compile(r"^[0-9TZ:.\-]{20,40} ")
HEADER = re.compile(r"\[(webp_[12]|rgba_[12])\]$")
BENCH = re.compile(r"wall_ms=\d{1,6} cpu_ms=\d{1,6} pss_kib=\d{1,9} scheduled_updates=\d{1,4}")
GEOMETRY = re.compile(r"actor_px=\d{1,4}x\d{1,4} refresh_hz=\d{1,3}")
KEY = re.compile(r"[a-z0-9_]{1,64}")


def numeric_metrics(value: object) -> bool:
    if not isinstance(value, dict) or not 1 <= len(value) <= 32:
        return False

    def integer_or_null(item: object) -> bool:
        return item is None or type(item) is int and 0 <= item <= 10**12

    for name, obj in value.items():
        if not KEY.fullmatch(name):
            return False
        if isinstance(obj, dict):
            if set(obj) != {"n", "p50_us", "p95_us"} or not all(
                integer_or_null(i) for i in obj.values()
            ):
                return False
        elif not integer_or_null(obj):
            return False
    return {"display_frames", "complete_token_chains", "renderthread_matched_wall"} <= value.keys()


def readback(text: str) -> dict[str, str]:
    mode = None
    bench = []
    windows = {}
    for raw in text.replace("%0A", "\n").splitlines():
        line = TIMESTAMP.sub("", raw).strip()
        if phase := HEADER.search(line):
            mode = phase.group(1)
            bench = []
        elif mode and (BENCH.fullmatch(line) or GEOMETRY.fullmatch(line)):
            bench.append(line)
        elif mode and line.startswith("habitat=") and len(line) < 3000:
            metrics = json.loads(line.removeprefix("habitat="))
            if len(bench) != 2 or not numeric_metrics(metrics) or mode in windows:
                raise ValueError("Invalid or repeated Habitat window receipt")
            windows[mode] = "\n".join(
                [f"[{mode}]", *bench, "habitat=" + json.dumps(metrics, separators=(",", ":"))]
            )
            mode = None
    if tuple(windows) != MODES:
        raise ValueError("Four ordered Habitat receipts were not recovered")
    return windows


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("log", type=Path)
    p.add_argument("renderer", choices=["swangle", "swiftshader"])
    args = p.parse_args()
    if not 0 < args.log.stat().st_size < 4_000_000:
        p.error("Job log missing or outside the readback limit")
    try:
        windows = readback(args.log.read_text(encoding="utf-8", errors="replace"))
    except ValueError:
        p.error(f"Missing or ambiguous numeric receipts for {args.renderer}")
    for mode, receipt in windows.items():
        print(f"::notice title=pip-phase-{args.renderer}-{mode}::{receipt.replace(chr(10), '%0A')}")


if __name__ == "__main__":
    main()
