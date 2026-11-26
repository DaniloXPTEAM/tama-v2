#!/usr/bin/env bash
# Smoke only the sealed personal Test APK in its dedicated hosted guest. Never use on a phone.
set -euo pipefail
umask 077
stage=preflight
trap 'printf "::error title=POCO smoke::Interrupted at %s (line %s). No upload.\n" "$stage" "$LINENO" >&2' ERR
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
[[ ${GITHUB_REPOSITORY:-} == DaniloXPTEAM/tama-v2 && ${GITHUB_REF:-} == refs/heads/arena/a4704b56-tama-v2 ]]
mode=${1:-clean}
workflow_prefix="$GITHUB_REPOSITORY/.github/workflows"
case "${GITHUB_WORKFLOW_REF:-}" in
    "$workflow_prefix/tama-poco-evaluation.yml@$GITHUB_REF")
        [[ "$mode" == clean ]]
        editor=false
        ;;
    "$workflow_prefix/tama-poco-upgrade.yml@$GITHUB_REF"|"$workflow_prefix/tama-poco-final.yml@$GITHUB_REF")
        [[ "$mode" == clean || "$mode" == upgrade ]]
        editor=true
        ;;
    *) exit 1 ;;
esac
[[ $(git rev-parse HEAD) == "$GITHUB_SHA" ]]
serial=emulator-5554
pkg=ai.tama.assistant.tamav2test
test_pkg=$pkg.test
apk=${TAMA_EVAL_APK:?}
probe=${TAMA_EVAL_PROBE:?}
sha=${TAMA_EVAL_SHA256:?}
[[ $sha =~ ^[0-9a-f]{64}$ && $(sha256sum "$apk" | cut -d' ' -f1) == "$sha" ]]
raw=$(mktemp -d "$RUNNER_TEMP/tama-poco-smoke.XXXXXX")
trap 'rm -rf -- "$raw"' EXIT
adb_guest() { timeout 45 adb -s "$serial" "$@"; }
property() { adb_guest shell getprop "$1" | tr -d '\r'; }
[[ $(adb devices | awk 'NR > 1 && NF {print $1, $2}') == "$serial device" ]]
[[ $(property ro.kernel.qemu) == 1 && $(property ro.build.version.sdk) == 35 ]]
[[ $(property ro.product.cpu.abi) == x86_64 ]]
abi64=$(property ro.product.cpu.abilist64)
bridge=$(property ro.dalvik.vm.native.bridge)
[[ ,$abi64, == *,arm64-v8a,* && $abi64 =~ ^[a-zA-Z0-9_,.-]+$ ]]
[[ $bridge =~ ^[a-zA-Z0-9_.-]+\.so$ ]]

stage=egress-fence
adb_guest root > "$raw/root.log" 2>&1
for ((attempt=0; attempt<20; attempt++)); do
    uid=$(timeout 3 adb -s "$serial" shell id -u 2>/dev/null | tr -d '\r') || uid=''
    [[ $uid != 0 ]] || break
    sleep 1
done
[[ $uid == 0 ]]
[[ $(property ro.kernel.qemu) == 1 ]]
adb_guest shell 'svc wifi disable && svc data disable && iptables -w -I OUTPUT 1 ! -o lo -j DROP && ip6tables -w -I OUTPUT 1 ! -o lo -j DROP' > "$raw/fence.log" 2>&1
fence() {
    adb_guest shell 'iptables -w -C OUTPUT ! -o lo -j DROP && ip6tables -w -C OUTPUT ! -o lo -j DROP' > "$raw/fence.log" 2>&1
}
fence
[[ -z $(adb_guest reverse --list) ]]
[[ -z $(adb forward --list) ]]
packages=$(adb_guest shell pm list packages -u | tr -d '\r')
! grep -Eq '^package:ai\.tama\.assistant(\.|$)' <<< "$packages" || { echo '::error::Guest is not clean.'; exit 1; }
adb_guest shell 'settings put system screen_off_timeout 2147483647 && svc power stayon true && input keyevent 224 && wm dismiss-keyguard' > "$raw/display.log" 2>&1
printf '::notice title=POCO test guest::API=35 arch=x86_64 abi64=%s bridge=%s clean=true IPv4/IPv6=loopback-only\n' "$abi64" "$bridge"

run_upgrade_probe() {
    local method="$1" status=0
    timeout 130 adb -s "$serial" shell am instrument -w -r -e tama_isolated true -e tama_poco_fenced true \
        -e class "io.github.nanomuse.isolated.PocoUpgradeInstrumentedTest#$method" \
        "$test_pkg/androidx.test.runner.AndroidJUnitRunner" > "$raw/upgrade-test" 2>&1 || status=$?
    if [[ $status != 0 || $(grep -Ec '^OK \(1 test\)[[:space:]]*$' "$raw/upgrade-test") != 1 ]] ||
        grep -Eq '^INSTRUMENTATION_FAILED|^INSTRUMENTATION_RESULT: shortMsg=|^INSTRUMENTATION_STATUS_CODE: -[1-4]\b' "$raw/upgrade-test"; then
        grep -Eo 'PocoUpgradeInstrumentedTest[.]kt:[0-9]{1,5}' "$raw/upgrade-test" | sort -u || true
        return 1
    fi
    fence
}
install_app() {
    adb_guest install "$@" > "$raw/install" 2>&1 && grep -qx 'Success' "$raw/install" || {
        grep -Eo 'INSTALL_(FAILED|PARSE_FAILED)_[A-Z_]+' "$raw/install" | sort -u >&2 || true
        return 1
    }
}
package_uid() {
    adb_guest shell pm list packages -U "$pkg" | tr -d '\r' |
        awk -v name="package:$pkg" '$1 == name && NF == 2 && $2 ~ /^uid:[0-9]+$/ { print $2 }'
}
readback() {
    local expected="$1" size="$2" path attempt
    path=$(adb_guest shell pm path "$pkg" | tr -d '\r') || return 1
    [[ $path =~ ^package:(/data/app/[a-zA-Z0-9_~=.\/-]+/base\.apk)$ ]] || return 1
    path=${BASH_REMATCH[1]}
    for attempt in 1 2; do
        if adb_guest shell -T cat "$path" > "$raw/base.apk" 2>/dev/null &&
            [[ $(stat -c %s "$raw/base.apk") == "$size" && $(sha256sum "$raw/base.apk" | cut -d' ' -f1) == "$expected" ]]; then
            rm -f -- "$raw/base.apk"
            adb_guest shell dumpsys package "$pkg" > "$raw/package.log" || return 1
            grep -Eq '^[[:space:]]*primaryCpuAbi=arm64-v8a[[:space:]]*$' "$raw/package.log"
            return $?
        fi
    done
    return 1
}

stage=install
if [[ $mode == upgrade ]]; then
    baseline="$RUNNER_TEMP/tama-poco-validation/upgrade-baseline.apk"
    baseline_sha=${TAMA_BASELINE_SHA256:?}
    delivered_sha=${TAMA_DELIVERED_8_SHA256:?}
    [[ $baseline_sha =~ ^[0-9a-f]{64}$ && $delivered_sha =~ ^[0-9a-f]{64}$ ]]
    [[ -s "$baseline" && $(sha256sum "$baseline" | cut -d' ' -f1) == "$baseline_sha" ]]
    if [[ "$GITHUB_WORKFLOW_REF" == "$workflow_prefix/tama-poco-final.yml@$GITHUB_REF" ]]; then
        [[ "$baseline_sha" == "$delivered_sha" ]]
    fi
    install_app "$baseline"
    readback "$baseline_sha" "$(stat -c %s "$baseline")"
    original_user=$(package_uid)
    [[ "$original_user" =~ ^uid:[0-9]+$ ]]
    matches_delivered=false
    [[ $baseline_sha != "$delivered_sha" ]] || matches_delivered=true
    printf '::notice title=POCO installed baseline::versionCode=531; sha256=%s; primaryCpuAbi=arm64-v8a; matches_delivered=%s\n' \
        "$baseline_sha" "$matches_delivered"
else
    # Clean install: no -r, -d, -g, or clear. Only the separate test package is testOnly.
    install_app "$apk"
fi
adb_guest install -t "$probe" > "$raw/probe" 2>&1 && grep -qx 'Success' "$raw/probe" || {
    grep -Eo 'INSTALL_(FAILED|PARSE_FAILED)_[A-Z_]+' "$raw/probe" | sort -u >&2 || true
    echo '::error::Separate AndroidTest APK was not installed.'
    exit 1
}
if [[ $mode == upgrade ]]; then
    stage=upgrade-seed
    run_upgrade_probe seedOldVersion
    echo '::notice title=POCO upgrade seed::Version 531 stored the synthetic chat, PNG, onboarding and Habitat state.'
    stage=in-place-update
    # Never uninstall or clear data to make an update work.
    install_app -r "$apk"
fi

stage=installed-apk-readback
size=$(stat -c %s "$apk")
readback "$sha" "$size"
printf -v installed 'sha256=%s bytes=%s primaryCpuAbi=arm64-v8a matches_seal=true' "$sha" "$size"
printf '::notice title=POCO installed APK::%s\n' "$installed"

if [[ $mode == upgrade ]]; then
    stage=upgraded-app-data
    [[ $(package_uid) == "$original_user" ]]
    run_upgrade_probe readUpgradedVersion
    printf '::notice title=POCO upgrade complete::baseline=531; target=532; baseline_sha256=%s; matches_delivered=%s; in_place=pass; chat_media_first_run_habitat=pass; guest_egress=loopback-only; sha256=%s\n' \
        "$baseline_sha" "$matches_delivered" "$sha"
    printf 'original_upgrade=%s; baseline_sha256=%s; candidate_sha256=%s\n' "$matches_delivered" "$baseline_sha" "$sha" \
        > "${apk%/*}/upgrade-receipt.txt"
    exit 0
fi

stage=launch
adb_guest logcat -b crash -b events -b main -c
adb_guest shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER \
    -n "$pkg/com.openminis.app.MainActivityIconAuto" > "$raw/launch" 2>&1
grep -qx 'Status: ok' "$raw/launch"
adb_guest shell pidof "$pkg" > "$raw/pid"
[[ $(<"$raw/pid") =~ ^[0-9]+$ ]]
fence

stage=instrumentation
status=0
timeout 400 adb -s "$serial" shell am instrument -w -r -e tama_isolated true -e tama_poco_fenced true -e tama_editor_smoke "$editor" \
    -e class io.github.nanomuse.isolated.PocoEvaluationSmokeInstrumentedTest \
    "$test_pkg/androidx.test.runner.AndroidJUnitRunner" > "$raw/instrument" 2>&1 || status=$?
adb_guest logcat -d -b main -s -v raw TamaPocoSmoke:I > "$raw/steps"
adb_guest logcat -d -b events -b crash -v brief > "$raw/health"
python3 - "$raw" "$status" "$pkg" "$editor" <<'PY'
import re
import sys
from pathlib import Path

root, status, package = Path(sys.argv[1]), sys.argv[2], sys.argv[3]
steps = ('WELCOME', 'DEBUG_RPC_OFF', 'LOCAL_SETUP', 'CHAT')
if sys.argv[4] == 'true':
    steps += ('EDITOR_TWO_REFERENCES',)
steps += ('HOME_TABS', 'PROFILE_AND_AVATAR', 'SETTINGS', 'HABITAT_PIP', 'HABITAT_EXPAND', 'HABITAT_FEED')
expected = [f'{step} {phase}' for step in steps for phase in ('START', 'PASS')]
lines = (root/'steps').read_text(errors='replace').splitlines()
records = [line for line in lines if line in expected]
print('::notice title=POCO smoke steps::' + '; '.join(records))
anchors = ('WELCOME', 'CHAT', 'PROFILE', 'AVATAR', 'SETTINGS', 'HABITAT_PIP', 'HABITAT_FEED')
frames, frame_receipts, chat_receipts = [], [], []
for line in lines:
    match = re.fullmatch(r'FRAME (' + '|'.join(anchors) + r') '
                         r'(?:(pass|no_contrast) (\d{1,5})x(\d{1,5}) low=(\d{1,3}) high=(\d{1,3})|'
                         r'(unfocused|missing_anchor|no_capture|small_bounds))', line)
    if not match:
        if re.fullmatch(r'EDITOR total=\d{1,4} visible=\d{1,4} chat=(?:true|false) attach=(?:true|false) '
                        r'drawer=(?:true|false) focused=(?:true|false)|LOCAL_CHAT posts=\d{1,4} errors=\d{1,4}', line):
            chat_receipts.append(line)
        continue
    frame_receipts.append(line)
    name, state, width, height, low, high, _ = match.groups()
    ok = (state == 'pass' and min(int(width), int(height)) >= 8
          and 0 <= int(low) < int(high) <= 255 and int(high) - int(low) >= 32)
    frames.append((name, ok))
if frame_receipts:
    print('::notice title=POCO contrast samples::' + '; '.join(frame_receipts[:len(anchors)]))
if chat_receipts:
    print('::notice title=POCO chat check::' + '; '.join(chat_receipts[:5]))
raw = (root/'instrument').read_text(errors='replace')
health = (root/'health').read_text(errors='replace')
count = sum(bool(re.search(r'am_(?:anr|crash)\b|FATAL EXCEPTION|Process:', line))
            and bool(re.search(re.escape(package) + r'(?![\w.])', line)) for line in health.splitlines())
passed = (status == '0' and len(re.findall(r'^OK \(1 test\)\s*$', raw, re.M)) == 1
          and not re.search(r'^INSTRUMENTATION_FAILED|^INSTRUMENTATION_RESULT: shortMsg=|'
                            r'^INSTRUMENTATION_STATUS_CODE: -[1-4]\b', raw, re.M)
          and records == expected and frames == [(anchor, True) for anchor in anchors] and count == 0)
if not passed:
    causes = re.findall(r'^(?:INSTRUMENTATION_STATUS: stack=|Caused by: )([\w.$]{1,120})(?::|$)', raw, re.M)
    frames = re.findall(r'^\s*at (io\.github\.nanomuse\.isolated\.PocoEvaluationSmoke[\w.$]*'
                        r'\(PocoEvaluationSmokeInstrumentedTest\.kt:\d{1,5}\))$', raw, re.M)
    for line in dict.fromkeys(causes[:4] + frames[:8]):
        print('::notice title=POCO smoke failure frame::' + line)
    raise SystemExit(f'POCO smoke did not pass (instrument shell={status}, app crash/ANR markers={count}). No upload.')
PY
fence
checkpoints=10
[[ "$editor" != true ]] || checkpoints=11
printf -v complete 'launch=pass; junit=1/1; checkpoints=%s/%s; screen_samples=pass; app_crash_anr_markers=0; guest_egress=loopback-only; sha256=%s' "$checkpoints" "$checkpoints" "$sha"
printf '%s\n%s\n' "$installed" "$complete" > "${apk%/*}/smoke-receipt.txt"
printf '::notice title=POCO smoke complete::%s\n' "$complete"
