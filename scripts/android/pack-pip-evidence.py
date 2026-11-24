#!/usr/bin/env python3
"""Keep the continuous, unaccelerated Habitat recordings from the disposable guest."""
import base64
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys

# GitHub check annotations silently truncate each message to 4096 characters.
CHUNK = 3_900
PER_STEP = 9
PAGES = 6
PREVIEW_LIMIT = 154_000
NAMES = ('pip-habitat-60s', 'pip-habitat-interacoes')
CUES = ('IDLE', 'TOUCH_LEFT', 'TOUCH_RIGHT', 'AFFECTION', 'FLOOR', 'WORKING', 'SUCCESS', 'WORKING',
        'ERROR', 'WORKING', 'STOP', 'TIRED')


class EvidenceError(Exception):
    """Fixed diagnostics and checked numeric fields only."""


def require(condition: bool, reason: str) -> None:
    if not condition:
        raise EvidenceError(reason)


def encode(source: Path, output: Path, start: float, duration: float, width: int, quality: int, fps: int) -> None:
    vf = f'crop=iw:trunc(iw*0.75/2)*2:0:(ih-oh)/2,scale={width}:-2,fps={fps}'
    try:
        subprocess.run(['ffmpeg', '-hide_banner', '-loglevel', 'error', '-y', '-ss', f'{start:.3f}', '-i', str(source),
                        '-t', f'{duration:.3f}', '-map', '0:v:0', '-map_metadata', '-1', '-map_chapters', '-1',
                        '-an', '-sn', '-dn', '-vf', vf,
                        '-c:v', 'libx264', '-preset', 'fast', '-crf', str(quality), '-pix_fmt', 'yuv420p',
                        '-movflags', '+faststart', str(output)], check=True, timeout=125,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except (OSError, subprocess.SubprocessError) as err:
        raise EvidenceError(f'Encoding failed at width={width}.') from err


def probe(path: Path, *, android_source: bool = False) -> tuple[int, int, float]:
    try:
        info = json.loads(subprocess.check_output(['ffprobe', '-v', 'error', '-show_streams', '-show_format',
                                                  '-of', 'json', path], stderr=subprocess.DEVNULL, timeout=20))
    except (OSError, subprocess.SubprocessError, ValueError) as err:
        raise EvidenceError('Could not read the recording metadata.') from err
    streams = info.get('streams', [])
    videos = [stream for stream in streams if stream.get('codec_type') == 'video']
    # screenrecord may add a compositor metadata track. Never copy it to the two exports.
    require(len(videos) == 1 and not any(s.get('codec_type') == 'audio' for s in streams),
            f'Unexpected recorder tracks: video={len(videos)} total={len(streams)}.')
    require(android_source or len(streams) == 1, 'The exported file must contain only the video track.')
    video = videos[0]
    return int(video['width']), int(video['height']), float(video.get('duration', info['format']['duration']))


def capture_facts(raw: Path, out: Path) -> list[int]:
    metrics = (raw / 'metrics.txt').read_text().splitlines()
    require(5 <= len(metrics) <= 11, 'Unexpected metric count.')
    require(tuple(line.split('=')[0] for line in metrics[:5]) == (
        'idle_ms', 'idle_app_cpu_ms', 'app_pss_kib', 'mesh_vertices', 'mesh_arrays_bytes',
    ) and all(re.fullmatch(r'[a-z0-9_]+=\d+', line) for line in metrics[:5]), 'Unexpected app metrics.')
    require(all(re.fullmatch(r'(Total frames rendered|Janky frames|[0-9]+th percentile): [0-9]+(?:ms| \([0-9.]+%\))?', line)
                for line in metrics[5:]), 'Unexpected gfxinfo format.')
    (out / 'metrics.txt').write_text('\n'.join(metrics) + '\n')
    cues = (raw / 'cues.txt').read_text().splitlines()
    observed = [re.fullmatch(r'(\d{1,6}) ([A-Z_]+)', line) for line in cues]
    require(all(observed) and tuple(c[2] for c in observed) == CUES, 'Missing or unexpected capture cues.')
    times = [int(c[1]) for c in observed]
    require(times == sorted(set(times)) and times[1] - times[0] >= 64_000, 'Required untouched interval not recorded.')
    (out / 'cues.txt').write_text('\n'.join(cues) + '\n')
    return times


def package(raw: Path, out: Path) -> None:
    times = capture_facts(raw, out)
    source = raw / 'recording.mp4'
    require(64_000 < source.stat().st_size < 32_000_000, 'Recorder file outside size bounds.')
    width, height, length = probe(source, android_source=True)
    require(480 <= width <= 1080 and 800 <= height <= 1920 and .53 <= width / height <= .60,
            f'Unexpected Android portrait dimensions: width={width} height={height}.')
    require(65 < length < 91 and times[-1] + 2_100 < length * 1_000,
            f'Recording did not cover the final cue: duration_s={length:.3f} tired_ms={times[-1]}.')
    # The 65s untouched window leaves margin for Android recorder startup and exact trimming.
    reactions = times[1] / 1000 - 2.0
    cuts = ((1., 60.), (reactions, min(length, (times[-1] + 2_800) / 1000) - reactions))
    for name, (start, duration) in zip(NAMES, cuts, strict=True):
        path = out / f'{name}.mp4'
        encode(source, path, start, duration, 720, 20, 24)
        require(abs(probe(path)[2] - duration) < .15, f'Unexpected duration for {name}.')
        print(f'{name}: {path.stat().st_size} bytes, {duration:.3f}s, SHA-256 {hashlib.sha256(path.read_bytes()).hexdigest()}.')

    # Portable copies for workspaces that cannot follow the GitHub artifact-storage redirect.
    preview = out / 'portable.json'
    try:
        for width, quality, fps in ((440, 30, 18), (384, 33, 16), (352, 36, 15), (320, 40, 12)):
            items = {}
            for name, (start, duration) in zip(NAMES, cuts, strict=True):
                tmp = out / 'preview-tmp.mp4'
                encode(source, tmp, start, duration, width, quality, fps)
                data = tmp.read_bytes()
                require(abs(probe(tmp)[2] - duration) < .15, 'Portable trim lost frames at an endpoint.')
                require(len(data) > 2_000 and data[4:8] == b'ftyp', 'Portable recording is not a valid MP4.')
                items[name] = {'mp4': base64.b64encode(data).decode('ascii'), 'sha256': hashlib.sha256(data).hexdigest()}
                tmp.unlink()
            payload = json.dumps(items, separators=(',', ':')).encode('ascii')
            if len(payload) <= PREVIEW_LIMIT:
                preview.write_bytes(payload)
                return
        raise EvidenceError('Compact copies exceed the portable evidence budget.')
    except EvidenceError as err:
        preview.unlink(missing_ok=True)
        print(f'::warning title=Pip portable video::{err} Full recordings retained.')


def emit(path: Path, page: int) -> None:
    data = path.read_bytes()
    assert 2_000 < len(data) <= PREVIEW_LIMIT
    text = base64.b64encode(data).decode('ascii')
    parts = [text[i:i + CHUNK] for i in range(0, len(text), CHUNK)]
    assert 1 <= len(parts) <= PAGES * PER_STEP
    if page == 0:
        print(f'::notice title=tama-pip-v2-clip-sha256::{hashlib.sha256(data).hexdigest()}')
    for index in range(page * PER_STEP, min(len(parts), (page + 1) * PER_STEP)):
        print(f'::notice title=tama-pip-v2-clip-{index + 1:02d}-of-{len(parts):02d}::{parts[index]}')


if __name__ == '__main__':
    try:
        if sys.argv[1] == 'emit':
            emit(Path(sys.argv[2]), int(sys.argv[3]))
        else:
            package(Path(sys.argv[1]), Path(sys.argv[2]))
    except EvidenceError as err:
        print(f'::error title=Pip evidence::{err}')
        sys.exit(1)
    except (KeyError, OSError, TypeError, ValueError):
        print('::error title=Pip evidence::Unable to read capture files or numeric recorder metadata.')
        sys.exit(1)
