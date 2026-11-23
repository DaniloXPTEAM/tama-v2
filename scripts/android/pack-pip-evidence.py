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


def encode(source: Path, output: Path, duration: float, width: int, quality: int, fps: int) -> None:
    # Expanded Habitat is centered in the Android dialog. Drop status/navigation and unrelated UI.
    vf = f'crop=iw:trunc(iw*0.86/2)*2:0:(ih-oh)/2,scale={width}:-2,fps={fps}'
    subprocess.run(['ffmpeg', '-hide_banner', '-loglevel', 'error', '-y', '-i', str(source), '-t', str(duration),
                    '-map', '0:v:0', '-map_metadata', '-1', '-an', '-vf', vf, '-c:v', 'libx264',
                    '-preset', 'slow', '-crf', str(quality), '-pix_fmt', 'yuv420p', '-movflags', '+faststart',
                    str(output)], check=True, timeout=120)


def package(raw: Path, out: Path) -> None:
    source = raw / 'recording.mp4'
    assert 10_000 < source.stat().st_size < 12_000_000
    info = json.loads(subprocess.check_output(['ffprobe', '-v', 'error', '-show_streams', '-show_format', '-of', 'json', source]))
    [stream] = info['streams']
    assert stream['codec_type'] == 'video' and (stream['width'], stream['height']) == (720, 1280)
    length = float(info['format']['duration'])
    assert 18.0 < length < 25.5
    cues = (raw / 'cues.txt').read_text().splitlines()
    observed = [re.fullmatch(r'(\d{1,5}) ([A-Z_]+)', line) for line in cues]
    assert all(observed) and tuple(c[2] for c in observed) == CUES
    times = [int(c[1]) for c in observed]
    assert times == sorted(set(times)) and times[-1] + 3_000 < length * 1_000
    (out / 'cues.txt').write_text('\n'.join(cues) + '\n')
    metrics = (raw / 'metrics.txt').read_text().splitlines()
    assert 5 <= len(metrics) <= 13
    assert tuple(line.split('=')[0] for line in metrics[:5]) == (
        'idle_ms', 'idle_app_cpu_ms', 'app_pss_kib', 'mesh_vertices', 'mesh_arrays_bytes',
    )
    assert all(re.fullmatch(r'[a-z0-9_]+=\d+', line) for line in metrics[:5])
    assert all(re.fullmatch(r'(Total frames rendered|Janky frames|[0-9]+th percentile): [0-9]+(?:ms| \([0-9.]+%\))?', line)
               for line in metrics[5:])
    (out / 'metrics.txt').write_text('\n'.join(metrics) + '\n')
    print('\n'.join(metrics))
    duration = round(min(length, (times[-1] + 3_750) / 1000), 3)
    encode(source, out / 'pip-p1.mp4', duration, 720, 20, 24)
    # Small copy for environments that cannot follow GitHub's artifact storage redirect.
    preview = out / 'pip-preview.mp4'
    for width, quality in ((520, 26), (480, 29), (420, 32), (360, 35), (320, 38)):
        encode(source, preview, duration, width, quality, 20 if width > 360 else 16)
        if 2_000 < preview.stat().st_size <= PREVIEW_LIMIT:
            break
    else:
        raise ValueError('The real preview did not fit the bounded evidence budget')
    video = (out / 'pip-p1.mp4').read_bytes()
    print(f'Media: {len(video)} bytes, SHA-256 {hashlib.sha256(video).hexdigest()}, {duration:.3f}s.')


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
        package(Path(sys.argv[1]), Path(sys.argv[2]))
