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
raw=$(mktemp -d "$RUNNER_TEMP/tama-pip-raw.XXXXXX")
trap 'rm -rf -- "$raw"' EXIT
out="$RUNNER_TEMP/tama-pip-evidence"
mkdir -- "$out"
app=ai.tama.assistant.tamav2test
apks=android/src/android/app/build/outputs/apk
for pair in "tamaTest:$app" "androidTest/tamaTest:$app.test"; do
    path=${pair%%:*}; expected=${pair##*:}
    mapfile -t files < <(find "$apks/$path" -maxdepth 1 -type f -name '*.apk')
    [[ ${#files[@]} == 1 ]]
    apk=${files[0]}
    package=$("$ANDROID_HOME/build-tools/35.0.0/aapt" dump badging "$apk" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
    [[ "$package" == "$expected" ]]
    "$ANDROID_HOME/build-tools/35.0.0/apksigner" verify "$apk"
    guest install "$apk" > "$raw/install.log" 2>&1
    grep -qx Success "$raw/install.log"
done
guest shell wm dismiss-keyguard >/dev/null
guest shell wm size 720x1280
guest shell wm density 280
guest shell settings put global animator_duration_scale 1
printf 'source=%s\napi=35\nabi=x86_64\nnetwork=loopback_only_ipv4_ipv6\n' "$GITHUB_SHA" > "$out/test-summary.txt"
run_test() {
    local label="$1" tests="$2" count="$3" opts=() status=0
    if [[ "$label" == demo ]]; then opts=(-e tama_pip_demo true); fi
    fence
    timeout 205 adb -s emulator-5554 shell am instrument -w -r -e tama_isolated true "${opts[@]}" \
        -e class "$tests" "$app.test/androidx.test.runner.AndroidJUnitRunner" > "$raw/$label.log" 2>&1 || status=$?
    if [[ "$status" != 0 ]] || ! grep -Eq "^OK \\($count tests?\\)\s*$" "$raw/$label.log" ||
        grep -Eq '^INSTRUMENTATION_FAILED|^INSTRUMENTATION_RESULT: shortMsg=|^INSTRUMENTATION_STATUS_CODE: -[1-4]\b' "$raw/$label.log"; then
        printf '::error title=Pip %s::Instrumentation did not pass (command status %s).\n' "$label" "$status"
        # Only fixed exception classes/source frames, never raw messages or preference values.
        grep -Eo '(^INSTRUMENTATION_STATUS: stack=)[a-zA-Z0-9_.$]{1,90}|io\.github\.nanomuse\.(isolated|pet)\.[a-zA-Z0-9_.$]{1,95}\([a-zA-Z0-9_]+\.kt:[0-9]{1,5}\)' "$raw/$label.log" | head -18 || true
        exit 1
    fi
    printf '%s PASS (%s tests)\n' "$label" "$count" | tee -a "$out/test-summary.txt"
    fence
}
cls=io.github.nanomuse.isolated.PipPresenceInstrumentedTest
run_test presence "$cls#foregroundMotionTouchAndReentryDoNotChangeProgressOrCare,$cls#workAndConfirmedResultsInterruptDozingButStopNeverCelebrates,$cls#allSixApprovedStageBitmapsCanBlinkWithoutBeingReplaced" 3
run_test persistence io.github.nanomuse.pet.PetPersistenceInstrumentedTest 8
run_test habitat io.github.nanomuse.pet.PetScreenInstrumentedTest 3
run_test demo "$cls#recordSyntheticEmulatorDemo" 1
guest pull /data/local/tmp/tama-p1-screen.mp4 "$raw/recording.mp4" >/dev/null
guest shell -T run-as "$app" cat cache/tama-pip-cues.txt > "$raw/cues.txt"
guest shell -T run-as "$app" cat cache/tama-pip-metrics.txt > "$raw/metrics.txt"
fence
python3 scripts/android/pack-pip-evidence.py "$raw" "$out"
printf 'network_after_tests=loopback_only_ipv4_ipv6\n' | tee -a "$out/test-summary.txt"
