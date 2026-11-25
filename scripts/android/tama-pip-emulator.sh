#!/usr/bin/env bash
# Test APKs, fixture preferences and uncropped captures stay in this disposable CI guest/runner.
set -Eeuo pipefail
trap 'printf "::error title=Pip emulator harness::A checked command failed at harness line %s.\n" "$LINENO"' ERR
umask 077
[[ ${GITHUB_ACTIONS:-} == true && ${GITHUB_REPOSITORY:-} == DaniloXPTEAM/tama-v2 ]]
[[ ${GITHUB_REF:-} == refs/heads/arena/a4704b56-tama-v2 && $(git rev-parse HEAD) == "$GITHUB_SHA" ]]
mapfile -t devices < <(adb devices | awk 'NR > 1 && NF {print $1, $2}')
[[ ${#devices[@]} == 1 && ${devices[0]} == 'emulator-5554 device' ]]
guest() { adb -s emulator-5554 "$@"; }
prop() { guest shell getprop "$1" | tr -d '\r'; }
[[ $(prop ro.kernel.qemu) == 1 && $(prop ro.build.version.sdk) == 35 && $(prop ro.product.cpu.abi) == x86_64 ]]
[[ $(prop ro.build.type) == userdebug || $(prop ro.build.type) == eng ]]
guest root >/dev/null
for ((i=0; i<20; i++)); do
    if uid=$(timeout 3 adb -s emulator-5554 shell id -u 2>/dev/null | tr -d '\r') && [[ "$uid" == 0 ]]; then break; fi
    sleep 1
done
[[ ${uid:-} == 0 ]]
guest shell 'svc wifi disable; svc data disable' >/dev/null
guest shell 'iptables -w -I OUTPUT 1 ! -o lo -j DROP && ip6tables -w -I OUTPUT 1 ! -o lo -j DROP' >/dev/null
fence() { guest shell 'iptables -w -C OUTPUT ! -o lo -j DROP && ip6tables -w -C OUTPUT ! -o lo -j DROP'; }
fence
[[ -z $(guest reverse --list) ]]
packages=$(guest shell pm list packages | tr -d '\r')
! grep -Eq '^package:ai\.tama\.assistant(\.|$)' <<< "$packages" || exit 1
printf 'Fresh emulator API 35 x86_64, IPv4 and IPv6 egress fenced before installation.\n'
if [[ ${TAMA_PIP_CADENCE_ONLY:-false} == true ]]; then
    # Do not fall through to any former proof, screen recorder or gameplay fixture.
    exec bash scripts/android/run-pip-cadence.sh
fi
raw=$(mktemp -d "$RUNNER_TEMP/tama-pip-raw.XXXXXX")
trap 'rm -rf -- "$raw"' EXIT
renderer=${TAMA_PIP_RENDERER:-swangle}
profile_only=${TAMA_WORLD_CARE_PROFILE_ONLY:-false}
[[ $renderer == swangle || $renderer == swiftshader ]]
out="$RUNNER_TEMP/tama-pip-evidence"
if [[ $profile_only == true ]]; then out="$RUNNER_TEMP/tama-pip-perf-$renderer"; fi
mkdir -- "$out"
app=ai.tama.assistant.tamav2test
apks=android/src/android/app/build/outputs/apk
upgrade_only=${TAMA_WORLD_UPGRADE_ONLY:-false}
clips_only=${TAMA_WORLD_CLIPS_ONLY:-false}
care_preview=${TAMA_HABITAT_CARE_PREVIEW:-false}
if [[ $care_preview == true ]]; then [[ $clips_only == true ]]; fi
care_capture_only=${TAMA_WORLD_CARE_CAPTURE_ONLY:-false}
if [[ $care_capture_only == true || $profile_only == true ]]; then [[ $care_preview == true && $clips_only == true ]]; fi
if [[ $clips_only == true ]]; then
    [[ ${TAMA_WORLD_REHEARSAL:-false} == true && $upgrade_only != true && ${TAMA_WORLD_UI_ONLY:-false} != true && ${TAMA_WORLD_PROFILE_ONLY:-false} != true ]]
fi
if [[ $upgrade_only == true ]]; then
    [[ ${TAMA_WORLD_REHEARSAL:-false} == true && ${TAMA_WORLD_UI_ONLY:-false} != true && ${TAMA_WORLD_PROFILE_ONLY:-false} != true ]]
fi
aapt="$ANDROID_HOME/build-tools/35.0.0/aapt"
apksigner="$ANDROID_HOME/build-tools/35.0.0/apksigner"
cert_sha() { "$apksigner" verify --print-certs "$1" | awk '/^Signer #1 certificate SHA-256 digest:/ {print $NF}'; }
native_abi() { unzip -Z1 "$1" | awk -F/ '$1 == "lib" && $NF ~ /[.]so$/ {print $2}' | sort -u | paste -sd, -; }
for pair in "tamaTest:$app" "androidTest/tamaTest:$app.test"; do
    path=${pair%%:*}; expected=${pair##*:}
    mapfile -t files < <(find "$apks/$path" -maxdepth 1 -type f -name '*.apk')
    [[ ${#files[@]} == 1 ]]
    apk=${files[0]}
    badging=$("$aapt" dump badging "$apk")
    package=$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" <<< "$badging")
    [[ "$package" == "$expected" ]]
    "$apksigner" verify "$apk"
    if [[ $clips_only == true ]]; then
        assets=$(unzip -Z1 "$apk" | awk '/^assets\/pet\/clips\// {print}')
        if [[ "$expected" == "$app" ]]; then
            [[ -z "$assets" ]]
            printf 'clip_fixtures_absent_from_target=true\n' >> "$out/world-apk.txt"
        else
            for file in egg-probe.gif egg-probe.mp4 egg-hatch.gif qa-receipt.gif probe.json; do
                grep -qxF "assets/pet/clips/$file" <<< "$assets"
            done
            printf 'clip_fixtures_present_in_instrumentation=true\n' >> "$out/world-apk.txt"
        fi
        sed -n "s/^package: .*versionCode='\([^']*\)' versionName='\([^']*\)'.*/version_code=\1 version_name=\2/p" <<< "$badging" >> "$out/world-apk.txt"
    fi
    pack_assets=$(unzip -Z1 "$apk" | awk '/^assets\/pet\/pip-care\// {print}')
    if [[ $care_preview == true && $expected == "$app" ]]; then
        python3 - "$apk" >> "$out/world-apk.txt" <<'PYAPK'
import hashlib
import json
import sys
import zipfile
from pathlib import Path
p = Path('android/src/android/app/src/tamaHabitatCarePreview/assets/pet/pip-care')
with zipfile.ZipFile(sys.argv[1]) as apk:
    names = {'idle.webp', 'eat.webp', 'bath.webp', 'neutral.webp', 'manifest.json',
             'gait.webp', 'gait.json', 'bath-exit.webp'}
    assert {s.split('/')[-1] for s in apk.namelist() if s.startswith('assets/pet/pip-care/')} == names
    for name in sorted(names):
        content = apk.read('assets/pet/pip-care/' + name)
        assert content == (p / name).read_bytes()
        print(f'care_asset={name} bytes={len(content)} sha256={hashlib.sha256(content).hexdigest()}')
    manifest = json.loads((p / 'manifest.json').read_bytes())
    assert manifest['canvas'] == [320, 320]
PYAPK
    else
        [[ -z "$pack_assets" ]]
    fi
    if [[ ${TAMA_WORLD_REHEARSAL:-false} == true ]]; then
        cert=$(cert_sha "$apk")
        [[ "$cert" =~ ^[a-fA-F0-9]{64}$ ]]
        apk_digest=$(sha256sum "$apk" | cut -d ' ' -f 1)
        abis=$(native_abi "$apk")
        if [[ "$expected" == "$app" ]]; then [[ "$abis" == x86_64 ]]; fi
        printf 'package=%s abi=%s apk_sha256=%s signer_sha256=%s
' "$package" "${abis:-no_native_libs}" "$apk_digest" "$cert" >> "$out/world-apk.txt"
    fi
    installed_apk=$apk
    if [[ $upgrade_only == true && $expected == "$app" ]]; then
        legacy="$RUNNER_TEMP/tama-pip-legacy.apk"
        [[ $(native_abi "$legacy") == x86_64 && $(cert_sha "$legacy") == "$cert" ]]
        legacy_facts=$("$aapt" dump badging "$legacy")
        legacy_package=$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" <<< "$legacy_facts")
        legacy_code=$(sed -n "s/^package: .* versionCode='\([0-9]\{1,9\}\)'.*/\1/p" <<< "$legacy_facts")
        current_code=$(sed -n "s/^package: .* versionCode='\([0-9]\{1,9\}\)'.*/\1/p" <<< "$badging")
        [[ "$legacy_package" == "$app" && -n "$legacy_code" && -n "$current_code" && $current_code -ge $legacy_code ]]
        legacy_hash=$(sha256sum "$legacy" | cut -d ' ' -f 1)
        [[ "$legacy_hash" != "$apk_digest" ]]
        printf 'legacy_source=91502d23600277152fab1ac395e6e0eb80b8ac26 package=%s abi=x86_64 apk_sha256=%s signer_sha256=%s old_version_code=%s new_version_code=%s\n' \
            "$app" "$legacy_hash" "$cert" "$legacy_code" "$current_code" >> "$out/world-apk.txt"
        replacement=$apk
        replacement_cert=$cert
        installed_apk=$legacy
    elif [[ $upgrade_only == true ]]; then
        [[ "$replacement_cert" == "$cert" && "$expected" == "$app.test" ]]
    fi
    guest install "$installed_apk" > "$raw/install.log" 2>&1
    grep -qx Success "$raw/install.log"
done
guest shell 'settings put system screen_off_timeout 2147483647 && svc power stayon true && input keyevent 224 && wm dismiss-keyguard' >/dev/null
# Keep the AVD display at its native profile. Only screenrecord downsizes the capture.
guest shell settings put global animator_duration_scale 1
printf 'source=%s\napi=35\nabi=x86_64\nnetwork=loopback_only_ipv4_ipv6\n' "$GITHUB_SHA" > "$out/test-summary.txt"
run_test() {
    local label="$1" tests="$2" count="$3" opts=() status=0 facts state available oom kernel_fault kernel_log
    case "$label" in
        demo) opts=(-e tama_pip_demo true) ;;
        assistant-chat) opts=(-e tama_loopback_fenced true) ;;
        upgrade-before|upgrade-after) opts=(-e tama_upgrade_fixture true) ;;
        care-perf) opts=(-e tama_pip_renderer "$renderer") ;;
        care-sequence-recorded)
            [[ ${record_origin:-} =~ ^[0-9]+$ ]] || return 1
            opts=(-e tama_profile_recorded true -e tama_profile_capture_start_ms "$record_origin") ;;
        world-profile-recorded|clips-ab-recorded) opts=(-e tama_profile_recorded true) ;;
    esac
    fence || exit 1
    guest shell 'input keyevent 224 && wm dismiss-keyguard' >/dev/null
    timeout 205 adb -s emulator-5554 shell am instrument -w -r -e tama_isolated true "${opts[@]}" \
        -e class "$tests" "$app.test/androidx.test.runner.AndroidJUnitRunner" > "$raw/$label.log" 2>&1 || status=$?
    if [[ "$status" != 0 ]] || ! grep -Eq "^OK \\($count tests?\\)\s*$" "$raw/$label.log" ||
        grep -Eq '^INSTRUMENTATION_FAILED|^INSTRUMENTATION_RESULT: shortMsg=|^INSTRUMENTATION_STATUS_CODE: -[1-4]\b' "$raw/$label.log"; then
        printf '%s FAIL (instrumentation status %s)\n' "$label" "$status" >> "$out/test-summary.txt"
        # Only identifiers and source frames, never exception messages, prefs or logcat.
        facts=$(grep -Eo '(^INSTRUMENTATION_STATUS: (stack|test)=)[a-zA-Z0-9_.$-]{1,100}|(io\.github\.nanomuse\.(isolated|pet)|ai\.tama\.pet|androidx\.activity\.compose)\.[a-zA-Z0-9_.$]{1,115}\([a-zA-Z0-9_]+\.kt:[0-9]{1,5}\)|^INSTRUMENTATION_STATUS: tama_pip_stage=[A-Z_]{1,32}$|^OK \([0-9]+ tests?\)|^INSTRUMENTATION_STATUS_CODE: -[1-4]\b' "$raw/$label.log" | awk '!seen[$0]++ && ++n <= 24' || true)
        if (( status != 0 )); then
            state=$(timeout 3 adb -s emulator-5554 get-state 2>/dev/null || true)
            [[ "$state" =~ ^(device|offline|unauthorized)$ ]] || state=unreachable
            available=$(awk '$1 == "MemAvailable:" { print $2; exit }' /proc/meminfo)
            oom=$(awk '$1 == "oom_kill" { print $2; exit }' /sys/fs/cgroup/memory.events 2>/dev/null || true)
            kernel_fault=unknown
            if kernel_log=$(sudo -n dmesg --color=never 2>/dev/null); then
                kernel_fault=none_detected
                if grep -Eqi '(qemu[^[:space:]]*.*(segfault|general protection fault)|killed process [0-9]+ \(qemu)' <<< "$kernel_log"; then
                    kernel_fault=qemu_fault_or_kill
                fi
            fi
            printf '::notice title=Pip guest health::state=%s host_available_kib=%s host_oom_kills=%s kernel=%s\n' \
                "$state" "${available:-unknown}" "${oom:-unknown}" "$kernel_fault"
        fi
        printf '::error title=Pip %s::Instrumentation did not pass (command status %s).%%0A%s\n' \
            "$label" "$status" "${facts//$'\n'/%0A}"
        return 1
    fi
    printf '%s PASS (%s tests)\n' "$label" "$count" | tee -a "$out/test-summary.txt"
}
stop_recorder() {
    # The disposable guest has no other recorder. Do not contaminate later no-recorder samples.
    guest shell 'pids=$(pidof screenrecord || true); if [ -n "$pids" ]; then kill -INT $pids; fi'
}
capture_habitat() {
    local capture_status=0
    local demo_cls=io.github.nanomuse.isolated.PipDemoInstrumentedTest
    run_test control "$demo_cls#controlFrameIsVisibleBeforeTestingHabitat" 1 || return 1
    # Keep any validated recording as evidence even if a later independent assertion fails.
    guest shell settings put system show_touches 1 || return 1
    if run_test demo "$demo_cls#recordSyntheticEmulatorDemo" 1; then
        fence || return 1
        printf 'network_after_demo=loopback_only_ipv4_ipv6\n' >> "$out/test-summary.txt"
        if guest pull /data/local/tmp/tama-habitat-screen.mp4 "$raw/recording.mp4" >/dev/null 2>&1 &&
            guest shell -T run-as "$app" cat cache/tama-pip-cues.txt > "$raw/cues.txt" 2>/dev/null &&
            guest shell -T run-as "$app" cat cache/tama-pip-metrics.txt > "$raw/metrics.txt" 2>/dev/null &&
            guest shell -T run-as "$app" cat cache/tama-pip-metrics-recorded.txt > "$raw/metrics-recorded.txt" 2>/dev/null &&
            python3 scripts/android/pack-pip-evidence.py "$raw" "$out"; then
            printf 'network_after_capture=loopback_only_ipv4_ipv6\n' >> "$out/test-summary.txt"
            touch "$out/capture-verified"
        else
            # Evidence packaging is independent of the remaining Android suites.
            printf 'capture_packaging=failed\n' >> "$out/test-summary.txt"
            capture_status=1
        fi
    else
        stop_recorder || return 1
        capture_status=1
    fi
    guest shell settings put system show_touches 0 || return 1
    return "$capture_status"
}
if [[ $upgrade_only == true ]]; then
    printf 'scope=world_upgrade_only\n' >> "$out/test-summary.txt"
    upgrade=io.github.nanomuse.isolated.PipWorldUpgradeInstrumentedTest
    run_test upgrade-before "$upgrade#saveOnTheLegacyApk" 1
    fence
    guest shell am force-stop "$app"
    guest install -r "$replacement" > "$raw/replace.log" 2>&1
    grep -qx Success "$raw/replace.log"
    printf 'same_signer_replace=success\n' >> "$out/test-summary.txt"
    fail=0
    run_test upgrade-after "$upgrade#readAfterSameSignerReplacement" 1 || fail=1
    fence
    printf 'network_after_tests=loopback_only_ipv4_ipv6\n' >> "$out/test-summary.txt"
    exit "$fail"
fi
run_care_profile() {
    local status=0
    run_test care-perf io.github.nanomuse.isolated.PipCarePerformanceInstrumentedTest 1 || status=1
    guest shell -T run-as "$app" cat cache/tama-care-perf.txt > "$out/care-perf-$renderer.txt" || return 1
    grep -qx 'controls=pass' "$out/care-perf-$renderer.txt" || return 1
    return "$status"
}
if [[ $profile_only == true ]]; then
    fail=0
    printf 'scope=care_performance_only\nrenderer=%s\n' "$renderer" >> "$out/test-summary.txt"
    run_care_profile || fail=1
    fence
    printf 'network_after_tests=loopback_only_ipv4_ipv6\n' >> "$out/test-summary.txt"
    exit "$fail"
fi
if [[ $clips_only == true ]]; then
    fail=0
    if [[ $care_capture_only == true ]]; then
        # The same app code passed the clip regressions in a full run. Retry just the
        # compositor/gait evidence when only the capture protocol has changed.
        printf 'scope=habitat_care_capture_only\n' >> "$out/test-summary.txt"
    else
        printf 'scope=habitat_clip_receipts_and_gif_avc_only\n' >> "$out/test-summary.txt"
        clip=io.github.nanomuse.isolated.PipClipHabitatInstrumentedTest
        probe=io.github.nanomuse.isolated.PipClipPlaybackInstrumentedTest
        run_test clips-habitat "$clip#careReceiptsPlayOnceAndReturnToIdle,$clip#pauseCancelsAnEventAndResumeDoesNotReplayIt" 2 || fail=1
        run_test clips-egg io.github.nanomuse.isolated.PipClipEggInstrumentedTest 2 || fail=1
        guest shell settings put global animator_duration_scale 0
        run_test clips-reduced "$clip#reducedMotionKeepsCareButNeverStartsTheDecoder" 1 || fail=1
        guest shell settings put global animator_duration_scale 1
        run_test portraits io.github.nanomuse.pet.PetScreenInstrumentedTest#readyPortraitSelectionsStayInHabitatAndSurviveReopening 1 || fail=1
        collect_clip_probe() {
            guest shell -T run-as "$app" cat cache/tama-clip-probe.txt > "$out/$1.txt" || return 1
            grep -q '^disposed=pass$' "$out/$1.txt"
        }
        if run_test clips-ab "$probe" 1; then
            collect_clip_probe clip-probe || fail=1
        else
            collect_clip_probe clip-probe || true
            fail=1
        fi
        fence
        guest shell -T run-as "$app" rm -f cache/tama-clip-probe.txt
        guest shell rm -f /data/local/tmp/tama-clip-probe.mp4
        guest shell screenrecord --size 720x1280 --time-limit 100 --bit-rate 1800000 /data/local/tmp/tama-clip-probe.mp4 > "$raw/clip-rec.log" 2>&1 &
        recorder=$!
        sleep 2
        if run_test clips-ab-recorded "$probe" 1; then
            collect_clip_probe clip-probe-recorded || fail=1
        else
            collect_clip_probe clip-probe-recorded || true
            fail=1
        fi
        stop_recorder || fail=1
        if ! wait "$recorder" || ! guest shell 'test -s /data/local/tmp/tama-clip-probe.mp4'; then
            rm -f "$out/clip-probe-recorded.txt"
            printf 'clip_probe_recording=not_verified\n' >> "$out/test-summary.txt"
            fail=1
        fi
        # The A/B probe recorder is only load; the care preview has its own validated captures.
        guest shell rm -f /data/local/tmp/tama-clip-probe.mp4
    fi
    if [[ $care_preview == true ]]; then
        visual=io.github.nanomuse.isolated.PipCareArtInstrumentedTest
        sequence="$visual#playContinuousPreviewThroughBothVisitsAndCare"
        collect_trial() {
            local mode=$1 label=$2
            guest shell -T run-as "$app" cat "cache/tama-$mode.txt" > "$out/$label.txt" || return 1
            guest shell -T run-as "$app" cat "cache/tama-$mode-trace.txt" > "$out/$label-trace.txt" || return 1
        }
        capture_sequence() {
            local remote=/data/local/tmp/tama-care-sequence.mp4 dir="$raw/care-sequence"
            mkdir -- "$dir" || return 1
            local record_origin recorder trial_status=0 recorder_status=0
            guest shell rm -f "$remote" || return 1
            record_origin=$(guest shell -T cat /proc/uptime | awk 'NR==1 && $1 ~ /^[0-9]+[.][0-9]+$/ {printf "%.0f", 1000*$1}')
            [[ "$record_origin" =~ ^[0-9]+$ ]] || return 1
            timeout 110 adb -s emulator-5554 shell screenrecord --size 540x960 --time-limit 95 --bit-rate 1800000 "$remote" > "$dir/recorder.log" 2>&1 &
            recorder=$!
            sleep 1.2
            if kill -0 "$recorder" 2>/dev/null; then
                run_test care-sequence-recorded "$sequence" 1 || trial_status=1
                stop_recorder || recorder_status=1
            else
                recorder_status=1
            fi
            wait "$recorder" || recorder_status=$?
            fence || return 1
            collect_trial care-sequence care-sequence-recorded || trial_status=1
            if (( trial_status != 0 || recorder_status != 0 )); then
                printf '::error title=Pip care recorder::Verification failed (test=%s recorder=%s). No video is marked verified.\n' "$trial_status" "$recorder_status"
                guest shell rm -f "$remote" || true
                return 1
            fi
            guest pull "$remote" "$dir/recording.mp4" >/dev/null 2>&1 || return 1
            guest shell rm -f "$remote" || return 1
            guest shell -T run-as "$app" cat cache/tama-care-sequence-cues.txt > "$dir/cues.txt" || return 1
            grep -qx 'recorder=true' "$out/care-sequence-recorded.txt" || return 1
            grep -qx 'functional=pass' "$out/care-sequence-recorded.txt" || return 1
            python3 scripts/android/pack-pip-evidence.py "$dir" "$out" care-sequence || return 1
            touch "$out/pip-habitat-f1-continuo-verified"
        }
        clear_trial() {
            guest shell -T run-as "$app" rm -f "cache/tama-$1.txt" "cache/tama-$1-trace.txt" "cache/tama-$1-cues.txt"
        }
        clear_trial care-walk
        run_test care-walk "$visual#inspectLegacyGaitWithThePackOff" 1 || fail=1
        collect_trial care-walk care-walk || fail=1
        clear_trial care-sequence
        run_test care-sequence "$sequence" 1 || fail=1
        collect_trial care-sequence care-sequence || fail=1
        clear_trial care-sequence
        guest shell settings put system show_touches 1
        capture_sequence || fail=1
        guest shell settings put system show_touches 0
        if [[ $care_capture_only != true ]]; then run_care_profile || fail=1; fi
    fi
    fence
    printf 'network_after_tests=loopback_only_ipv4_ipv6\n' >> "$out/test-summary.txt"
    exit "$fail"
fi
cls=io.github.nanomuse.isolated.PipPresenceInstrumentedTest
fail=0
if [[ ${TAMA_WORLD_REHEARSAL:-false} == true ]]; then
    world=io.github.nanomuse.isolated.PipWorldInstrumentedTest
    cold=io.github.nanomuse.isolated.PipWorldColdStartInstrumentedTest
    profile=io.github.nanomuse.isolated.PipWorldProfileInstrumentedTest
    ui_only=${TAMA_WORLD_UI_ONLY:-false}
    profile_only=${TAMA_WORLD_PROFILE_ONLY:-false}
    [[ $ui_only != true || $profile_only != true ]] || exit 1
    if [[ $profile_only != true && $ui_only != true ]]; then
        run_test world "$world" 4 || fail=1
        if run_test birth-before-process-death "$cold#commitBirth" 1; then
            guest shell am force-stop "$app"
            run_test birth-after-process-death "$cold#recoverBirthInAnotherProcess" 1 || fail=1
        else
            fail=1
        fi
        run_test habitat io.github.nanomuse.pet.PetScreenInstrumentedTest 5 || fail=1
        run_test presence "$cls#foregroundMotionTouchAndReentryDoNotChangeProgressOrCare,$cls#workAndConfirmedResultsInterruptDozingButStopNeverCelebrates,$cls#aRecordedSuccessLiftsTheVisiblePipButReentryDoesNotReplayIt,$cls#allSixApprovedStageBitmapsCanBlinkWithoutBeingReplaced" 4 || fail=1
        run_test persistence io.github.nanomuse.pet.PetPersistenceInstrumentedTest 8 || fail=1
        guest shell settings put global animator_duration_scale 0
        run_test reduced "$cls#reducedMotionKeepsThePetTouchableWithoutAFrameClock" 1 || fail=1
        guest shell settings put global animator_duration_scale 1

        capture_habitat || fail=1
    fi
    if [[ $profile_only != true ]]; then
        if [[ $ui_only == true ]]; then printf 'scope=world_ui_only\n' >> "$out/test-summary.txt"; fi
        ref=io.github.nanomuse.isolated.ReferenceRegressionInstrumentedTest
        run_test assistant-chat "$ref#tamaTestChatBlocksUnapprovedLoopback,$ref#tamaTestChatSendsAndRendersOnLoopback" 2 || fail=1
        if run_test world-cycle io.github.nanomuse.isolated.PipWorldHabitatInstrumentedTest 1; then
            fence
            mkdir -- "$raw/world"
            if guest pull /data/local/tmp/tama-world-cycle.mp4 "$raw/world/recording.mp4" >/dev/null 2>&1 &&
                guest shell -T run-as "$app" cat cache/tama-world-cycle-cues.txt > "$raw/world/cues.txt" 2>/dev/null &&
                python3 scripts/android/pack-pip-evidence.py "$raw/world" "$out" --world; then
                touch "$out/world-capture-verified"
            else
                printf 'world_capture_packaging=failed\n' >> "$out/test-summary.txt"
                fail=1
            fi
        else
            stop_recorder
            fail=1
        fi
    else
        printf 'scope=renderer_comparison_only\n' >> "$out/test-summary.txt"
    fi
    if [[ $ui_only == true ]]; then
        fence
        printf 'network_after_tests=loopback_only_ipv4_ipv6\n' >> "$out/test-summary.txt"
        exit "$fail"
    fi
    pull_profile() {
        # These files contain only fixture labels, numeric timings and renderer counters.
        guest shell -T run-as "$app" cat cache/tama-world-profile.txt > "$out/$1.txt" || return 1
        grep -q '^\[apng4android_webp\]$' "$out/$1.txt"
    }
    if run_test world-profile "$profile" 1; then
        pull_profile world-profile || fail=1
    else
        # Preserve isolated measurements from earlier modes even if a later player failed.
        pull_profile world-profile || true
        fail=1
    fi
    fence
    guest shell -T run-as "$app" rm -f cache/tama-world-profile.txt
    guest shell rm -f /data/local/tmp/tama-world-profile.mp4
    guest shell screenrecord --size 720x1280 --time-limit 135 --bit-rate 1800000 /data/local/tmp/tama-world-profile.mp4 > "$raw/profile-recorder.log" 2>&1 &
    recorder=$!
    sleep 2
    if run_test world-profile-recorded "$profile" 1; then
        pull_profile world-profile-recorded || fail=1
    else
        pull_profile world-profile-recorded || true
        fail=1
    fi
    stop_recorder || fail=1
    if ! wait "$recorder" || ! guest shell 'test -s /data/local/tmp/tama-world-profile.mp4'; then
        rm -f "$out/world-profile-recorded.txt"
        printf 'profile_recording=not_verified\n' >> "$out/test-summary.txt"
        fail=1
    fi
    guest shell rm -f /data/local/tmp/tama-world-profile.mp4
    fence
    printf 'network_after_tests=loopback_only_ipv4_ipv6
' >> "$out/test-summary.txt"
    exit "$fail"
fi
capture_habitat || fail=1
fence
egg_cls=io.github.nanomuse.isolated.PipEggInstrumentedTest
if run_test egg "$egg_cls#recordIntactEggOneHatchAndReopen" 1; then
    fence
    mkdir -- "$raw/egg"
    if guest pull /data/local/tmp/tama-pip-egg.mp4 "$raw/egg/recording.mp4" >/dev/null 2>&1 &&
        guest shell -T run-as "$app" cat cache/tama-pip-egg-cues.txt > "$raw/egg/cues.txt" 2>/dev/null &&
        guest shell -T run-as "$app" cat cache/tama-pip-egg-metrics.txt > "$raw/egg/metrics.txt" 2>/dev/null &&
        python3 scripts/android/pack-pip-evidence.py "$raw/egg" "$out" --egg; then
        printf 'network_after_egg_capture=loopback_only_ipv4_ipv6\n' >> "$out/test-summary.txt"
        touch "$out/egg-capture-verified"
    else
        printf 'egg_capture_packaging=failed\n' >> "$out/test-summary.txt"
        fail=1
    fi
else
    fail=1
fi
run_test egg-interrupted "$egg_cls#interruptedHatchIsConsumedAtStartAndNeverRerolled" 1 || fail=1
fence
run_test presence "$cls#foregroundMotionTouchAndReentryDoNotChangeProgressOrCare,$cls#workAndConfirmedResultsInterruptDozingButStopNeverCelebrates,$cls#aRecordedSuccessLiftsTheVisiblePipButReentryDoesNotReplayIt,$cls#allSixApprovedStageBitmapsCanBlinkWithoutBeingReplaced" 4 || fail=1
fence
run_test persistence io.github.nanomuse.pet.PetPersistenceInstrumentedTest 8 || fail=1
fence
run_test habitat io.github.nanomuse.pet.PetScreenInstrumentedTest 5 || fail=1
fence
guest shell settings put global animator_duration_scale 0
run_test reduced "$cls#reducedMotionKeepsThePetTouchableWithoutAFrameClock" 1 || fail=1
fence
printf 'network_after_tests=loopback_only_ipv4_ipv6\n' | tee -a "$out/test-summary.txt"
exit "$fail"
