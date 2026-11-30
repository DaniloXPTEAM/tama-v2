#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Transport only verified synthetic Pip evidence when Actions artifact storage is unreachable."""

import argparse
import base64
import hashlib
import json
import re
import zlib
from pathlib import Path

CHUNK = 3_900
PER_STEP = 9
PAGES = 5
VIDEO_LANES = 8


def evidence(root: Path, kind: str) -> bytes:
    if kind == "video":
        path = root / "pip-habitat-f1-continuo.mp4"
        assert 2_000 < path.stat().st_size <= CHUNK * PER_STEP * PAGES * VIDEO_LANES * 3 // 4
        data = path.read_bytes()
        assert data[4:8] == b"ftyp"
        return data
    # Numeric traces and summaries only. Never package the instrumented app or raw runner logs.
    approved = re.compile(
        r"(?:care-(?:perf-(?:swangle|swiftshader)|walk(?:-trace)?|sequence(?:-recorded)?(?:-trace|-cues|-timeline)?)"
        r"|test-summary)\.txt"
    )
    fields = {}
    for path in sorted(root.glob("*/*.txt")):
        if not approved.fullmatch(path.name):
            continue
        assert path.parent.name in {"tama-pip-evidence", "tama-pip-perf-swiftshader"}
        assert path.stat().st_size < 256_000
        fields[f"{path.parent.name}/{path.name}"] = path.read_text()
    assert len(fields) <= 20
    assert fields["tama-pip-evidence/care-perf-swangle.txt"].endswith("controls=pass\n")
    assert fields["tama-pip-perf-swiftshader/care-perf-swiftshader.txt"].endswith("controls=pass\n")
    data = zlib.compress(json.dumps(fields, separators=(",", ":")).encode("ascii"), 9)
    assert 0 < len(data) <= CHUNK * PER_STEP * PAGES * 3 // 4
    return data


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    parser.add_argument("source_run", type=int)
    parser.add_argument("source_sha")
    parser.add_argument("lane")
    parser.add_argument("page", type=int)
    args = parser.parse_args()
    assert re.fullmatch(r"[0-9a-f]{40}", args.source_sha)
    assert args.source_run > 0 and 0 <= args.page < PAGES
    kind = "metrics" if args.lane == "metrics" else "video"
    lane = 0 if kind == "metrics" else int(args.lane)
    assert 0 <= lane < VIDEO_LANES
    data = evidence(args.root, kind)
    text = base64.b64encode(data).decode("ascii")
    count = (len(text) + CHUNK - 1) // CHUNK
    prefix = f"tama-pip-readback-{kind}"
    if args.page == 0 and lane == 0:
        print(
            f"::notice title={prefix}-receipt::run={args.source_run} source={args.source_sha} "
            f"sha256={hashlib.sha256(data).hexdigest()} bytes={len(data)} parts={count}"
        )
    base = (lane * PAGES + args.page) * PER_STEP
    for i in range(base, min(base + PER_STEP, count)):
        print(f"::notice title={prefix}-{i + 1:03d}::{text[i * CHUNK : (i + 1) * CHUNK]}")


if __name__ == "__main__":
    main()
