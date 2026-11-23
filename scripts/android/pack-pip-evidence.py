#!/usr/bin/env python3
"""Crop an actual screenrecord from the isolated Android guest; export only synthetic media."""
import base64
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys

CHUNK = 3_000
PER_STEP = 9
PREVIEW_LIMIT = 81_000
CUES = ('IDLE', 'TOUCH_LEFT', 'TOUCH_RIGHT', 'WORKING', 'SUCCESS', 'WORKING', 'ERROR', 'WORKING', 'STOP', 'TIRED')


class EvidenceError(Exception):
    """Fixed diagnostics or checked numeric fields only; never print raw media metadata."""


def require(condition: bool, reason: str) -> None:
    if not condition:
        raise EvidenceError(reason)


def encode(source: Path, output: Path, duration: float, width: int, quality: int, fps: int) -> None:
    # Expanded Habitat is centered in the Android dialog. Drop status/navigation and unrelated UI.
    vf = f'crop=iw:trunc(iw*0.86/2)*2:0:(ih-oh)/2,scale={width}:-2,fps={fps}'
    try:
        subprocess.run(['ffmpeg', '-hide_banner', '-loglevel', 'error', '-y', '-i', str(source), '-t', str(duration),
                        '-map', '0:v:0', '-map_metadata', '-1', '-an', '-vf', vf, '-c:v', 'libx264',
                        '-preset', 'fast', '-crf', str(quality), '-pix_fmt', 'yuv420p', '-movflags', '+faststart',
                        str(output)], check=True, timeout=80, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except (OSError, subprocess.SubprocessError) as err:
        raise EvidenceError(f'Encoding failed at width={width}.') from err


def capture_facts(raw: Path, out: Path) -> list[int]:
    metrics = (raw / 'metrics.txt').read_text().splitlines()
    require(5 <= len(metrics) <= 13, 'Unexpected metric count.')
    require(tuple(line.split('=')[0] for line in metrics[:5]) == (
        'idle_ms', 'idle_app_cpu_ms', 'app_pss_kib', 'mesh_vertices', 'mesh_arrays_bytes',
    ) and all(re.fullmatch(r'[a-z0-9_]+=\d+', line) for line in metrics[:5]), 'Unexpected app metrics.')
    require(all(re.fullmatch(r'(Total frames rendered|Janky frames|[0-9]+th percentile): [0-9]+(?:ms| \([0-9.]+%\))?', line)
                for line in metrics[5:]), 'Unexpected gfxinfo format.')
    (out / 'metrics.txt').write_text('\n'.join(metrics) + '\n')
    cues = (raw / 'cues.txt').read_text().splitlines()
    observed = [re.fullmatch(r'(\d{1,5}) ([A-Z_]+)', line) for line in cues]
    require(all(observed) and tuple(c[2] for c in observed) == CUES, 'Missing or unexpected capture cues.')
    times = [int(c[1]) for c in observed]
    require(times == sorted(set(times)), 'Capture cues were not in chronological order.')
    (out / 'cues.txt').write_text('\n'.join(cues) + '\n')
    return times


def package(raw: Path, out: Path) -> None:
    times = capture_facts(raw, out)
    source = raw / 'recording.mp4'
    size = source.stat().st_size
    require(10_000 < size < 12_000_000, f'Recorder file outside size bounds: bytes={size}.')
    try:
        info = json.loads(subprocess.check_output(['ffprobe', '-v', 'error', '-show_streams', '-show_format',
                                                  '-of', 'json', source], stderr=subprocess.DEVNULL, timeout=20))
    except (OSError, subprocess.SubprocessError, ValueError) as err:
        raise EvidenceError(f'Could not probe the recorder file: bytes={size}.') from err
    streams = info.get('streams', [])
    videos = [stream for stream in streams if stream.get('codec_type') == 'video']
    require(len(videos) == 1 and not any(s.get('codec_type') == 'audio' for s in streams),
            f'Unexpected recorder tracks: video={len(videos)} total={len(streams)}.')
    stream = videos[0]
    width, height = int(stream.get('width', 0)), int(stream.get('height', 0))
    length = float(info.get('format', {}).get('duration', 0))
    require(480 <= width <= 1080 and 800 <= height <= 1920 and .53 <= width / height <= .60,
            f'Unexpected Android portrait dimensions: width={width} height={height}.')
    require(0 < length < 25.5 and times[-1] + 3_000 < length * 1_000,
            f'Recording did not cover the final cue: duration_s={length:.3f} tired_ms={times[-1]}.')
    print(f'Android recorder: bytes={size} width={width} height={height} duration_s={length:.3f}.', flush=True)
    duration = round(min(length, (times[-1] + 3_750) / 1000), 3)
    encode(source, out / 'pip-p1.mp4', duration, 720, 20, 24)
    video = (out / 'pip-p1.mp4').read_bytes()
    require(len(video) > 2_000 and video[4:8] == b'ftyp', 'The cropped recording is not an MP4.')
    print(f'Media: {len(video)} bytes, SHA-256 {hashlib.sha256(video).hexdigest()}, {duration:.3f}s.')
    # A small copy for environments that cannot follow the GitHub artifact storage redirect.
    preview = out / 'pip-preview.mp4'
    try:
        for width, quality in ((520, 26), (480, 29), (420, 32), (360, 35), (320, 38), (300, 40)):
            encode(source, preview, duration, width, quality, 20 if width > 360 else 16)
            if 2_000 < preview.stat().st_size <= PREVIEW_LIMIT:
                return
        raise EvidenceError('The compact copy did not fit the evidence budget.')
    except EvidenceError as err:
        preview.unlink(missing_ok=True)
        print(f'::warning title=Pip compact copy::{err} Full validated recording retained.')


def emit(path: Path, page: int) -> None:
    data = path.read_bytes()
    assert 2_000 < len(data) <= PREVIEW_LIMIT
    text = base64.b64encode(data).decode('ascii')
    chunks = [text[i:i + CHUNK] for i in range(0, len(text), CHUNK)]
    assert 1 <= len(chunks) <= 4 * PER_STEP
    if page == 0:
        print(f'::notice title=tama-pip-preview-sha256::{hashlib.sha256(data).hexdigest()}')
    for index in range(page * PER_STEP, min(len(chunks), (page + 1) * PER_STEP)):
        print(f'::notice title=tama-pip-preview-{index + 1:02d}-of-{len(chunks):02d}::{chunks[index]}')


if __name__ == '__main__':
    if sys.argv[1] == 'emit':
        emit(Path(sys.argv[2]), int(sys.argv[3]))
    else:
        try:
            package(Path(sys.argv[1]), Path(sys.argv[2]))
        except EvidenceError as err:
            print(f'::error title=Pip evidence::{err}')
            sys.exit(1)
        except (KeyError, OSError, TypeError, ValueError):
            print('::error title=Pip evidence::Unable to read capture files or numeric recorder metadata.')
            sys.exit(1)
