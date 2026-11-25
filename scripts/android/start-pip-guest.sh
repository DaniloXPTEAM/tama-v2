#!/usr/bin/env bash
# Disposable GitHub runner only. Keep emulator and Android logs private to the job.
set -euo pipefail
umask 077
[[ ${GITHUB_ACTIONS:-} == true && ${GITHUB_REPOSITORY:-} == DaniloXPTEAM/tama-v2 ]]
[[ ${GITHUB_REF:-} == refs/heads/arena/a4704b56-tama-v2 && $(git rev-parse HEAD) == "$GITHUB_SHA" ]]
[[ -c /dev/kvm ]]
renderer=${TAMA_PIP_RENDERER:-swangle}
[[ $renderer == swangle || $renderer == swiftshader ]]
serial=emulator-5554
avd=tama-pip-disposable
work=$(mktemp -d "$RUNNER_TEMP/tama-pip-guest.XXXXXX")
export ANDROID_AVD_HOME="$work/avd"
mkdir -p "$ANDROID_AVD_HOME"
owns_adb=false
cleanup() {
    # This workflow owns a previously empty runner and one known emulator. Close its transport
    # before launching the independent renderer; otherwise ADB can still list an offline guest.
    if [[ $owns_adb == true && -n ${pid:-} ]]; then
        timeout 4 adb -s "$serial" emu kill > /dev/null 2>&1 || true
    fi
    if [[ -n ${pid:-} ]] && kill -0 "$pid" 2>/dev/null; then
        kill "$pid" 2>/dev/null || true
        if [[ ${TAMA_PIP_CADENCE_ONLY:-false} == true ]]; then
            # This dedicated runner may have a stalled guest backend. Do not block on D-state
            # after receipts are already emitted. The hosted runner is destroyed after the job.
            for _ in 1 2 3 4 5; do
                kill -0 "$pid" 2>/dev/null || break
                sleep 1
            done
            kill -KILL "$pid" 2>/dev/null || true
        else
            wait "$pid" 2>/dev/null || true
        fi
    fi
    if [[ $owns_adb == true ]]; then timeout 4 adb kill-server >/dev/null 2>&1 || true; fi
    rm -rf -- "$work"
}
trap cleanup EXIT
trap 'exit 143' TERM INT

adb start-server > "$work/adb.log" 2>&1
if [[ $(adb devices | awk 'NR > 1 && NF {print $1}') != '' ]]; then
    printf '::error title=Pip guest preflight::ADB is not empty before starting %s.\n' "$renderer"
    exit 1
fi
owns_adb=true
avdmanager create avd --force --name "$avd" --package 'system-images;android-35;google_apis;x86_64' \
    --device pixel_2 --path "$ANDROID_AVD_HOME/$avd.avd" <<< no > "$work/avd.log" 2>&1 || {
    printf '::error title=Pip guest preflight::Could not create the isolated API 35 AVD.\n'
    exit 1
}
config="$ANDROID_AVD_HOME/$avd.avd/config.ini"
sed -i '/^hw.ramSize[ =]/d; /^vm.heapSize[ =]/d; /^disk.dataPartition.size[ =]/d' "$config"
disk_size=6G
if [[ ${TAMA_PIP_HABITAT_ONLY:-false} == true ]]; then
    # This guest installs just the two test APKs, no capture or upgrade fixture. Keep the
    # framebuffer, memory and renderer unchanged, but leave space for the raw trace.
    disk_size=4G
    printf '::notice title=Pip Habitat boot storage::available_bytes=%s data_partition=%s\n' \
        "$(df -PB1 "$RUNNER_TEMP" | awk 'NR == 2 {print $4}')" "$disk_size"
fi
printf '\nhw.ramSize=4096\nvm.heapSize=512\ndisk.dataPartition.size=%s\n' "$disk_size" >> "$config"
"$ANDROID_HOME/emulator/emulator" -avd "$avd" -port 5554 -no-window -gpu "$renderer" \
    -accel on -feature -Vulkan -no-snapshot -noaudio -no-boot-anim -camera-back none -camera-front none \
    > "$work/emulator.log" 2>&1 &
pid=$!

# Distinguish a lost ADB transport from the emulator process exiting on its own.
report() {
    local exit_code=running state
    if ! kill -0 "$pid" 2>/dev/null; then
        exit_code=0
        wait "$pid" 2>/dev/null || exit_code=$?
    fi
    state=$(timeout 3 adb -s "$serial" get-state 2>/dev/null || true)
    [[ "$state" =~ ^(device|offline|unauthorized)$ ]] || state=unreachable
    python3 - "$work/emulator.log" "$exit_code" "$state" "$renderer" <<'PY'
import re
import sys
from pathlib import Path

text = Path(sys.argv[1]).read_text(errors='replace')[-180_000:]
facts = [f'emulator_process={sys.argv[2]}', f'adb={sys.argv[3]}', f'renderer={sys.argv[4]}']
if version := re.search(r'Android emulator version ([0-9.]+)', text):
    facts.append(f'version={version[1]}')
for name, pattern in {
    'shutdown': r'(?:VM|Guest) (?:requested shutdown|shutdown request)|qemu.*?terminating on signal|emulator:.*?shutting down',
    'graphics': r'(?:fatal|err(?:or)?|failed).*?(?:EGL|Vulkan|SwiftShader|ANGLE|OpenGL)|(?:EGL|Vulkan|ANGLE).*?(?:fatal|failed)',
    'kvm': r'KVM.*?(?:fail|error|not supported|cannot)',
    'storage': r'No space left on device|not enough (?:disk )?space|image.*?is already in use|out of disk space|could not write.*?qcow',
    'config': r'Broken AVD|Missing system image|Cannot find AVD|unknown option|invalid GPU mode',
    'library': r'error while loading shared libraries|cannot open shared object|could not load the Qt platform plugin',
    'port': r'address already in use|port .* already in use',
    'fatal': r'\b(?:fatal error|assertion .*failed|segmentation fault|abort(?:ed)?|panic)\b',
}.items():
    if re.search(pattern, text, re.I):
        facts.append(f'{name}=observed')
# Publish fixed fields only, not emulator stderr, paths, logcat or raw instrumentation.
print('::notice title=tama-pip-guest-process::' + ' '.join(facts))
PY
}
ready=false
for ((attempt=0; attempt<75; attempt++)); do
    kill -0 "$pid" 2>/dev/null || break
    if boot=$(timeout 3 adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null) && [[ ${boot//$'\r'/} == 1 ]]; then
        ready=true
        break
    fi
    sleep 2
done
if [[ "$ready" != true ]]; then
    report
    if [[ ${TAMA_PIP_HABITAT_ONLY:-false} == true ]]; then
        # The caller may create one more fresh guest; the app was not installed here.
        printf '::warning title=Pip guest preflight::The disposable guest did not finish booting.\n'
        exit 75
    fi
    printf '::error title=Pip guest preflight::The disposable guest did not finish booting.\n'
    exit 1
fi
status=0
bash scripts/android/tama-pip-emulator.sh || status=$?
report
exit "$status"
