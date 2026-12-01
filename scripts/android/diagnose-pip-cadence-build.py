#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Classify a failed cadence build without exposing its Gradle log or request URLs."""

from __future__ import annotations

import argparse
import re
from pathlib import Path

# Fixed labels only, not the URL, project, artifact coordinates, or environment values.
REPOSITORIES = (
    ("google_maven", r"(?:dl\.google\.com|maven\.google\.com)"),
    ("maven_central", r"(?:repo\.maven\.apache\.org|repo1\.maven\.org)"),
    ("gradle_plugins", r"plugins\.gradle\.org"),
    ("gradle_distribution", r"(?:services|downloads)\.gradle\.org"),
    ("jitpack", r"jitpack\.io"),
)
HTTP_CODE = re.compile(r"\b(?:status code[: ]+|HTTP(?:/\d(?:\.\d)?)?\s+)([45]\d\d)\b", re.I)


def classify(text: str, status: int) -> tuple[str, str, str, bool]:
    stage = "assembly" if re.search(r"^> Task :", text, re.M) else "before_tasks"
    hosts = [
        name for name, pattern in REPOSITORIES if re.search(rf"https?://{pattern}[/\s'\"]", text)
    ]
    sources = ",".join(hosts) or "unidentified"
    if status in (137, 143) or re.search(
        r"OutOfMemoryError|daemon disappeared|No space left", text, re.I
    ):
        return stage, "runner_resource", sources, False
    if re.search(
        r"^e: .*\.(?:kt|kts):|compilation (?:failed|error)|resource linking failed",
        text,
        re.I | re.M,
    ):
        return stage, "source_or_resource", sources, False
    codes = set(map(int, HTTP_CODE.findall(text)))
    if codes & {401, 403, 407}:
        return stage, "repository_access", sources, False
    if re.search(
        r"PKIX path building failed|certificate(?:_unknown| verify failed)|SSLHandshakeException",
        text,
        re.I,
    ):
        return stage, "tls_handshake", sources, False
    for pattern, reason in (
        (r"UnknownHostException|Temporary failure in name resolution", "dns"),
        (
            r"(?:connect|read|connection|socket|operation) timed out|SocketTimeoutException",
            "timeout",
        ),
        (
            r"Connection (?:reset|refused)|Remote host terminated the connection|NoHttpResponseException",
            "connection",
        ),
    ):
        if re.search(pattern, text, re.I):
            return stage, reason, sources, True
    if temporary := sorted(codes & {408, 429, 500, 502, 503, 504}):
        return stage, f"http_{temporary[0]}", sources, True
    if 404 in codes:
        return stage, "repository_not_found", sources, False
    if re.search(r"Could not (?:download|resolve|find)|Plugin .+ was not found", text, re.I):
        return stage, "unclassified_resolution", sources, False
    return stage, "unclassified_build", sources, False


def main() -> int:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("log", type=Path)
    p.add_argument("status", type=int)
    args = p.parse_args()
    try:
        with args.log.open("rb") as f:
            f.seek(0, 2)
            f.seek(max(0, f.tell() - 8_000_000))
            text = f.read(8_000_000).decode("utf-8", errors="replace")
    except OSError:
        print("stage=unavailable reason=log_unavailable repositories=unidentified retryable=false")
        return 1
    stage, cause, sources, retry = classify(text, args.status)
    print(
        f"stage={stage} reason={cause} repositories={sources} retryable={'true' if retry else 'false'}"
    )
    return 0 if retry else 1


if __name__ == "__main__":
    raise SystemExit(main())
