#!/usr/bin/env bash
# One fresh, hosted Android guest. Keep raw emulator/ADB output in the runner.
set -euo pipefail
umask 077
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted && ${GITHUB_REPOSITORY:-} == DaniloXPTEAM/tama-v2 ]]
[[ ${GITHUB_REF:-} == refs/heads/arena/a4704b56-tama-v2 && $(git rev-parse HEAD) == "$GITHUB_SHA" ]]

mode=${1:-reference}
workflow="$GITHUB_REPOSITORY/.github/workflows"
integration="$workflow/tama-android-integration.yml@$GITHUB_REF"
api=35
image='system-images;android-35;google_apis;x86_64'
case "$mode" in
    reference) ;;
    poco-clean|poco-upgrade)
        case ${GITHUB_WORKFLOW_REF:-} in
            "$workflow/tama-poco-upgrade.yml@$GITHUB_REF"|"$workflow/tama-poco-final.yml@$GITHUB_REF") ;;
            "$integration") [[ "$mode" == poco-clean ]] ;;
            *) exit 1 ;;
        esac
        ;;
    poco-functional)
        [[ ${GITHUB_WORKFLOW_REF:-} == "$workflow/tama-poco-final.yml@$GITHUB_REF" ||
           ${GITHUB_WORKFLOW_REF:-} == "$integration" ]]
        ;;
    poco-api26)
        [[ ${GITHUB_WORKFLOW_REF:-} == "$integration" ]]
        api=26
        image=${TAMA_API26_IMAGE:?}
        [[ $image == 'system-images;android-26;google_apis;x86_64' || $image == 'system-images;android-26;google_apis;x86' ]]
        ;;
    *) exit 1 ;;
esac

serial=emulator-5554
avd=tama-reference-disposable
renderer=swiftshader
work=$(mktemp -d "$RUNNER_TEMP/tama-reference-guest.XXXXXX")
export ANDROID_AVD_HOME="$work/avd"
mkdir -- "$ANDROID_AVD_HOME"
log="$RUNNER_TEMP/tama-reference-boot.log"
[[ $api != 26 ]] || log="$RUNNER_TEMP/tama-android-26-boot.log"
phase=KVM
owns_adb=false
cleanup() {
    if [[ -n ${pid:-} ]]; then
        timeout 4 adb -s "$serial" emu kill >/dev/null 2>&1 || true
        if kill -0 "$pid" 2>/dev/null; then
            kill "$pid" 2>/dev/null || true
            for _ in 1 2 3 4; do
                kill -0 "$pid" 2>/dev/null || break
                sleep 1
            done
            kill -KILL "$pid" 2>/dev/null || true
        fi
    fi
    if [[ "$owns_adb" == true ]]; then timeout 4 adb kill-server >/dev/null 2>&1 || true; fi
    rm -rf -- "$work"
}
trap cleanup EXIT
trap 'exit 143' TERM INT
boot_fail() {
    printf '%s FAIL\n' "$phase" >> "$log"
    printf '::error title=Reference emulator boot::Stopped at %s before app tests.\n' "$phase"
    exit 1
}
emulator="$ANDROID_HOME/emulator/emulator"
[[ -c /dev/kvm && -r /dev/kvm && -w /dev/kvm ]] || boot_fail
timeout 12 "$emulator" -accel-check > "$work/accel.log" 2>&1 || boot_fail
echo 'KVM PASS' >> "$log"
phase=ADB_EMPTY
timeout 12 adb start-server > "$work/adb.log" 2>&1 || boot_fail
devices=$(timeout 6 adb devices 2>>"$work/adb.log") || boot_fail
[[ -z $(awk 'NR > 1 && NF {print $1}' <<< "$devices") ]] || boot_fail
owns_adb=true
echo 'ADB_EMPTY PASS' >> "$log"
phase=AVD_CREATE
timeout 30 avdmanager create avd --force --name "$avd" --package "$image" \
    --device pixel_2 --path "$ANDROID_AVD_HOME/$avd.avd" <<< no > "$work/avd.log" 2>&1 || boot_fail
config="$ANDROID_AVD_HOME/$avd.avd/config.ini"
sed -i '/^hw.ramSize[ =]/d; /^vm.heapSize[ =]/d; /^disk.dataPartition.size[ =]/d' "$config" || boot_fail
printf '\nhw.ramSize=4096\nvm.heapSize=512\ndisk.dataPartition.size=4G\n' >> "$config"
echo 'AVD_CREATE PASS' >> "$log"
printf 'renderer=%s available_bytes=%s\n' "$renderer" "$(df -PB1 "$ANDROID_AVD_HOME" | awk 'NR == 2 {print $4}')" >> "$log"

"$emulator" -avd "$avd" -port 5554 -no-window -gpu "$renderer" -accel on -feature -Vulkan \
    -no-snapshot -noaudio -no-boot-anim -camera-back none -camera-front none > "$work/emulator.log" 2>&1 &
pid=$!
phase=ANDROID_BOOT
booted=false
# Each ADB probe has a timeout as well as a wall-clock bound for the full boot.
for ((deadline=SECONDS+240; SECONDS<deadline; )); do
    kill -0 "$pid" 2>/dev/null || break
    if boot=$(timeout 3 adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null) && [[ ${boot//$'\r'/} == 1 ]]; then
        booted=true
        break
    fi
    sleep 2
done
if [[ "$booted" != true ]]; then
    status=running
    if ! kill -0 "$pid" 2>/dev/null; then
        status=0
        wait "$pid" || status=$?
    fi
    state=$(timeout 3 adb -s "$serial" get-state 2>/dev/null || true)
    [[ "$state" =~ ^(device|offline|unauthorized)$ ]] || state=unreachable
    printf 'emulator_process=%s adb=%s\n' "$status" "$state" >> "$log"
    # Report only fixed hints. No emulator stderr, paths, process command lines or logcat.
    python3 - "$work/emulator.log" >> "$log" <<'PY'
from pathlib import Path
import re
import sys

with Path(sys.argv[1]).open('rb') as fh:
    fh.seek(0, 2)
    fh.seek(max(0, fh.tell() - 180_000))
    data = fh.read().decode(errors='replace')
for name, pattern in {
    'storage': r'No space left on device|not enough (?:disk )?space|out of disk space|could not write.*?qcow',
    'graphics': r'(?:fatal|error|failed).*?(?:EGL|Vulkan|SwiftShader|ANGLE|OpenGL)|(?:EGL|Vulkan|ANGLE).*?(?:fatal|failed)',
    'kvm': r'KVM.*?(?:fail|error|not supported|cannot)',
    'avd': r'Broken AVD|Missing system image|Cannot find AVD|unknown option|invalid GPU mode',
    'library': r'error while loading shared libraries|cannot open shared object|could not load the Qt platform plugin',
    'port': r'address already in use|port .* already in use',
    'fatal': r'\b(?:fatal error|assertion .*failed|segmentation fault|abort(?:ed)?|panic)\b',
}.items():
    if re.search(pattern, data, re.I):
        print(f'boot_hint={name}')
PY
    boot_fail
fi
echo 'ANDROID_BOOT PASS' >> "$log"
printf '::notice title=Reference emulator boot::API %s completed boot. Checking guest identity and fence.\n' "$api"
case "$mode" in
    reference) bash scripts/android/tama-reference-emulator.sh ;;
    poco-functional) TAMA_REFERENCE_SUITE=poco-functional APP_SOURCE="$GITHUB_SHA" bash scripts/android/tama-reference-emulator.sh ;;
    poco-clean) bash scripts/android/tama-poco-smoke.sh ;;
    poco-api26)
        [[ $(timeout 8 adb -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
        [[ $(timeout 8 adb -s "$serial" shell getprop ro.build.version.sdk | tr -d '\r') == 26 ]]
        host_abi=$(timeout 8 adb -s "$serial" shell getprop ro.product.cpu.abi | tr -d '\r')
        abi64=$(timeout 8 adb -s "$serial" shell getprop ro.product.cpu.abilist64 | tr -d '\r')
        bridge=$(timeout 8 adb -s "$serial" shell getprop ro.dalvik.vm.native.bridge | tr -d '\r')
        [[ $host_abi == x86 || $host_abi == x86_64 ]]
        [[ $abi64 =~ ^[a-zA-Z0-9_,.-]*$ && $bridge =~ ^[a-zA-Z0-9_.-]*$ ]]
        receipt="$RUNNER_TEMP/tama-integration-evidence/api26.txt"
        printf 'android_api=26\ncpu_abi=%s\nabi64=%s\nbridge=%s\ncandidate_sha256=%s\n' \
            "$host_abi" "${abi64:-none}" "${bridge:-none}" "$TAMA_EVAL_SHA256" > "$receipt"
        if [[ ,$abi64, != *,arm64-v8a,* || ! $bridge =~ ^[a-zA-Z0-9_.-]+\.so$ ]]; then
            echo 'result=blocked_no_arm64_translation_install_not_attempted' >> "$receipt"
            echo '::notice title=API 26 compatibility::No arm64-v8a native bridge on the booted image. No substitute APK or forced installation.'
            exit 3
        fi
        if TAMA_QA_API=26 bash scripts/android/tama-poco-smoke.sh; then
            echo 'result=clean_pass' >> "$receipt"
        else
            status=$?
            printf 'result=clean_failed\nexit=%s\n' "$status" >> "$receipt"
            exit "$status"
        fi
        ;;
    poco-upgrade) bash scripts/android/tama-poco-smoke.sh upgrade ;;
esac
