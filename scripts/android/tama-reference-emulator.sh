#!/usr/bin/env bash
# Disposable guest only. Raw instrumentation output stays local.
set -euo pipefail
umask 077
refuse_guest() {
    # Only fixed stages, not adb output, identifiers or guest state.
    printf '::error title=Isolated emulator preflight::%s. No APK installed.\n' "$1"
    exit 1
}
suite=${TAMA_REFERENCE_SUITE:-}
integration=false
local_qa=false
provider_focus=
if [[ ${1:-} == local ]]; then
    [[ $suite == poco-functional ]] || refuse_guest 'Unexpected local QA suite'
    . scripts/android/tama-handoff-context.sh
    provider_focus=${2:-}
    [[ $# -le 2 ]] || refuse_guest 'Unexpected number of arguments'
    [[ -z $provider_focus ]] || tama_handoff_valid_provider_case "$provider_focus" || refuse_guest 'Unknown provider focus'
    tama_handoff_guest_context
    tama_handoff_confirm_avd
    [[ ${APP_SOURCE:-} == "$TAMA_LOCAL_QA_SOURCE" ]] || refuse_guest 'Unexpected local QA source'
    local_qa=true
    integration=true
    harness_source=$TAMA_LOCAL_QA_SOURCE
else
    [[ ${GITHUB_ACTIONS:-} == true && ${GITHUB_REPOSITORY:-} == DaniloXPTEAM/tama-v2 ]] || refuse_guest 'Unexpected runner'
    [[ ${GITHUB_REF:-} == refs/heads/arena/a4704b56-tama-v2 ]] || refuse_guest 'Unexpected branch'
    case "$suite" in
        editor|browser|normal|chat-follow|photo-queue|smoke) ;;
        poco-functional)
            [[ ${RUNNER_ENVIRONMENT:-} == github-hosted ]] || refuse_guest 'Unexpected POCO runner'
            case ${GITHUB_WORKFLOW_REF:-} in
                "$GITHUB_REPOSITORY/.github/workflows/tama-poco-final.yml@$GITHUB_REF") ;;
                "$GITHUB_REPOSITORY/.github/workflows/tama-android-integration.yml@$GITHUB_REF") integration=true ;;
                *) refuse_guest 'Unexpected POCO functional workflow' ;;
            esac
            [[ $(git rev-parse HEAD) == "$GITHUB_SHA" ]] || refuse_guest 'Unexpected POCO commit'
            ;;
        *) refuse_guest 'Unexpected test suite' ;;
    esac
    harness_source=$GITHUB_SHA
fi

serial=emulator-5554
export ANDROID_SERIAL="$serial"
mapfile -t devices < <(timeout 6 adb devices 2>/dev/null | awk 'NR > 1 && NF {print $1, $2}')
[[ ${#devices[@]} == 1 && ${devices[0]} == "$serial device" ]] || refuse_guest 'Expected one connected emulator'
adb_guest() { timeout 35 adb -s "$serial" "$@"; }
property() { adb_guest shell getprop "$1" | tr -d '\r'; }
[[ $(property ro.kernel.qemu) == 1 && $(property ro.build.version.sdk) == 35 ]] || refuse_guest 'Unexpected emulator or API level'
arch=$(property ro.product.cpu.abi)
[[ $arch == x86_64 || ( $local_qa == true && $arch == arm64-v8a && $TAMA_LOCAL_QA_ARCH == arm64-v8a ) ]] ||
    refuse_guest 'Unexpected emulator architecture'
[[ $(property ro.build.type) == userdebug || $(property ro.build.type) == eng ]] || refuse_guest 'Emulator is not a debug guest'

# root acknowledges the request before adbd has necessarily restarted.
# Wait for the new daemon, not just any device, and never install without the fence.
adb_guest root >/dev/null 2>&1 || refuse_guest 'Could not request root on the disposable guest'
root_ready=false
for ((attempt=0; attempt<20; attempt++)); do
    if uid=$(timeout 3 adb -s "$serial" shell id -u 2>/dev/null | tr -d '\r') && [[ "$uid" == 0 ]]; then
        root_ready=true
        break
    fi
    sleep 1
done
[[ "$root_ready" == true ]] || refuse_guest 'Root daemon did not become ready'
adb_guest shell 'svc wifi disable; svc data disable' >/dev/null 2>&1 || refuse_guest 'Could not disable guest radios'
adb_guest shell 'iptables -w -I OUTPUT 1 ! -o lo -j DROP && ip6tables -w -I OUTPUT 1 ! -o lo -j DROP' >/dev/null 2>&1 ||
    refuse_guest 'Could not set both loopback fences'
check_fence() {
    adb_guest shell 'iptables -w -C OUTPUT ! -o lo -j DROP && ip6tables -w -C OUTPUT ! -o lo -j DROP'
}
check_fence >/dev/null 2>&1 || refuse_guest 'Loopback fence verification failed'
reverse=$(adb_guest reverse --list 2>/dev/null) || refuse_guest 'Could not check reverse ports'
[[ -z "$reverse" ]] || refuse_guest 'Unexpected reverse port'
if [[ $local_qa == true ]]; then
    forwards=$(adb forward --list 2>/dev/null) || refuse_guest 'Could not check forward ports'
    [[ -z $forwards ]] || refuse_guest 'Unexpected forward port'
fi
packages=$(adb_guest shell pm list packages 2>/dev/null | tr -d '\r') || refuse_guest 'Package service not ready'
! grep -Eq '^package:ai\.tama\.assistant(\.|$)' <<< "$packages" || refuse_guest 'Not a clean emulator installation'
# Compose actions do not necessarily count as physical touches. On a cold guest
# the display can go idle during the suite, invalidating screenshots and clipboard
# reads even while the test still sees an attached Compose tree.
adb_guest shell 'settings put system screen_off_timeout 2147483647 && svc power stayon true' >/dev/null 2>&1 ||
    refuse_guest 'Could not keep the disposable display on'
wake_guest() {
    adb_guest shell 'input keyevent 224 && wm dismiss-keyguard' >/dev/null 2>&1
}
wake_guest || refuse_guest 'Could not unlock the test guest'

out="$RUNNER_TEMP/tama-reference-evidence"
mkdir -- "$out"
raw=$(mktemp -d "$RUNNER_TEMP/tama-raw.XXXXXX")
trap 'rm -rf -- "$raw"' EXIT
printf 'source=%s\ntest_harness=%s\nandroid_api=35\nabi=%s\nfresh_packages=true\negress=ipv4_and_ipv6_loopback_only\nsuite=%s\n' \
    "$APP_SOURCE" "$harness_source" "$arch" "$suite" > "$out/device.log"

apk_dir=android/src/android/app/build/outputs/apk
apksigner="$ANDROID_HOME/build-tools/35.0.0/apksigner"
aapt="$ANDROID_HOME/build-tools/35.0.0/aapt"
install_pair() {
    local variant="$1" app_id="$2" apk test_apk file expected seal installed apk_path
    if [[ "$suite" == poco-functional ]]; then
        apk=${TAMA_EVAL_APK:?}; test_apk=${TAMA_EVAL_PROBE:?}
        [[ ${TAMA_EVAL_SHA256:-} =~ ^[a-f0-9]{64}$ && $(sha256sum "$apk" | cut -d' ' -f1) == "$TAMA_EVAL_SHA256" ]]
        [[ ,$(property ro.product.cpu.abilist64), == *,arm64-v8a,* ]]
        local bridge
        bridge=$(property ro.dalvik.vm.native.bridge)
        [[ $arch == arm64-v8a || $bridge =~ ^[a-zA-Z0-9_.-]+\.so$ ]]
        printf 'candidate_arch=arm64-v8a native_bridge=%s\n' "${bridge:-none}" >> "$out/device.log"
    else
        mapfile -t main < <(find "$apk_dir/$variant" -maxdepth 1 -name '*.apk' -type f)
        mapfile -t tests < <(find "$apk_dir/androidTest/$variant" -maxdepth 1 -name '*.apk' -type f)
        [[ ${#main[@]} == 1 && ${#tests[@]} == 1 ]]
        apk=${main[0]}; test_apk=${tests[0]}
    fi
    for file in "$apk" "$test_apk"; do
        expected="$app_id"
        if [[ "$file" == "$test_apk" ]]; then expected+=.test; fi
        [[ $("$aapt" dump badging "$file" | sed -n "s/^package: name='\([^']*\)'.*/\1/p") == "$expected" ]]
        "$apksigner" verify "$file"
        seal=$(sha256sum "$file" | awk '{print $1}')
        if [[ $local_qa == true ]]; then
            if [[ $file == "$test_apk" ]]; then [[ $seal == "$TAMA_LOCAL_QA_PROBE_SHA256" ]]
            else [[ $seal == "$TAMA_EVAL_SHA256" ]]; fi
        fi
        if [[ "$suite" == poco-functional && "$file" == "$test_apk" ]]; then
            adb_guest install -t "$file" > "$raw/install.log" 2>&1
        else
            adb_guest install "$file" > "$raw/install.log" 2>&1
        fi
        grep -qx 'Success' "$raw/install.log"
        apk_path=$(adb_guest shell pm path "$expected" | tr -d '\r' | sed -n 's/^package:\(.*\/base\.apk\)$/\1/p')
        [[ "$apk_path" == /data/app/*/base.apk && "$apk_path" != *$'\n'* ]]
        installed=$(adb_guest shell sha256sum "$apk_path" | awk '{print $1}')
        [[ "$seal" == "$installed" ]]
        if [[ "$suite" == poco-functional && "$file" == "$apk" ]]; then
            adb_guest shell dumpsys package "$app_id" > "$raw/package.log"
            grep -Eq '^[[:space:]]*primaryCpuAbi=arm64-v8a[[:space:]]*$' "$raw/package.log"
        fi
        printf 'installed=%s sha256=%s\n' "$expected" "$seal" >> "$out/device.log"
    done
}
fail=0
run_test() {
    local target="$1" clazz="$2" label="$3" run_status=0 limit=275
    shift 3
    check_fence || exit 1
    wake_guest || { printf '::error title=Emulator display::Could not wake the disposable guest before %s.\n' "$label"; exit 1; }
    local extra=()
    if [[ "$suite" == poco-functional ]]; then extra=(-e tama_poco_fenced true); fi
    if [[ $integration == true && "$label" == browser-* ]]; then extra+=(-e tama_browser_integration true); fi
    # The UI writer saves and cancels via the real form before waiting for the guest minute.
    if [[ $label == p21-ui-write ]]; then limit=330; fi
    timeout "$limit" adb -s "$serial" shell am instrument -w -r -e tama_isolated true "${extra[@]}" -e class "$clazz" "$@" \
        "$target.test/androidx.test.runner.AndroidJUnitRunner" > "$raw/$label.log" 2>&1 || run_status=$?
    python3 - "$raw/$label.log" "$label" "$run_status" "$out/$label.log" <<'PY' || fail=1
import re
import sys
from pathlib import Path

source, label, status, output = sys.argv[1:]
text = Path(source).read_text(encoding="utf-8", errors="replace")
passed = status == "0" and re.search(r"^OK \(1 test\)\s*$", text, re.M) and not re.search(
    r"^INSTRUMENTATION_FAILED|^INSTRUMENTATION_RESULT: shortMsg=|^INSTRUMENTATION_STATUS_CODE: -[1-4]\b", text, re.M)
if passed:
    lines = [f"{label} PASS (AndroidJUnitRunner, 1 test)"]
else:
    lines = [f"{label} FAIL (AndroidJUnitRunner, command exit {status})"]
    # Do not publish device logs, exception messages, arbitrary status values or payloads.
    exceptions = re.findall(r"^(?:INSTRUMENTATION_STATUS: stack=|\s*Caused by: )([\w.$]{1,120})(?::|$)", text, re.M)
    for marker, pattern in {
        "APP_CREATE": r"Unable to (?:create|instantiate) application",
        "RUNNER_CREATE": r"Unable to instantiate instrumentation",
        "CLASS_LOAD": r"(?:ClassNotFoundException|NoClassDefFoundError)",
        "NATIVE_LOAD": r"(?:UnsatisfiedLinkError|dlopen failed)",
        "PROCESS_CRASH": r"INSTRUMENTATION_RESULT: shortMsg=Process crashed",
        "SIGNATURE": r"Permission Denial:.*(?i:signature)",
        "EMPTY_SELECTION": r"(?:No tests found|Tests run: 0|OK \(0 tests\))",
    }.items():
        if re.search(pattern, text):
            lines.append("bootstrap_hint=" + marker)
    frames = re.findall(r"^\s*at (io\.github\.nanomuse\.isolated\.[\w.$]{1,140}\([\w]+\.kt:\d{1,5}\))$", text, re.M)
    lines += [f"exception={e}" for e in dict.fromkeys(exceptions[:6])]
    lines += [f"frame={frame}" for frame in dict.fromkeys(frames[:12])]
    if re.search(r'^INSTRUMENTATION_STATUS: stack=java\.lang\.IllegalArgumentException: Key .{1,500} was already used\.', text, re.M):
        lines += ["layout_error=duplicate_lazy_key"]
    if not frames:
        compose_frames = re.findall(
            r"^\s*at (androidx\.compose\.(?:foundation|ui|runtime)\.[\w.$]{1,140}\([\w]+\.kt:\d{1,5}\))$", text, re.M)
        lines += [f"frame={frame}" for frame in dict.fromkeys(compose_frames[:6])]
Path(output).write_text("\n".join(lines) + "\n", encoding="ascii")
print(lines[0])
if not passed:
    print(f"::error title={label}::Android instrumentation did not pass; see sanitized evidence")
raise SystemExit(0 if passed else 1)
PY
    check_fence
}
copy_evidence() {
    local package="$1" name="$2" temp="$raw/$2"
    # Shell v2 without a PTY preserves binary stdout, separates stderr and
    # reports cat's exit status. exec-out does not reliably report it.
    if ! adb_guest shell -T run-as "$package" cat "cache/tama-reference-evidence/$name" > "$temp" 2>/dev/null; then
        printf '::error title=Emulator evidence::Could not read %s.\n' "$name"
        fail=1
        return 0
    fi
    if python3 - "$temp" "$out/$name" <<'PY'
import re
import struct
import sys
from pathlib import Path

path, output = map(Path, sys.argv[1:])
if not 0 < path.stat().st_size <= 4_000_000:
    raise SystemExit(1)
data = path.read_bytes()
if output.suffix == ".png":
    if len(data) < 45 or not data.startswith(b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR"):
        raise SystemExit(1)
    if not all(1 <= n <= 4096 for n in struct.unpack(">II", data[16:24])):
        raise SystemExit(1)
    if not data.endswith(b"\x00\x00\x00\x00IEND\xaeB`\x82"):
        raise SystemExit(1)
elif output.suffix == ".log":
    if len(data) > 2048 or not all(re.fullmatch(rb"[A-Z0-9_]{2,40} (?:START|PASS|FAIL|OBSERVED)", line) for line in data.splitlines()):
        raise SystemExit(1)
else:
    raise SystemExit(1)
output.write_bytes(data)
PY
    then
        printf 'validated=%s\n' "$name" >> "$out/device.log"
    else
        printf '::error title=Emulator evidence::Invalid or incomplete %s.\n' "$name"
        fail=1
    fi
}

base=io.github.nanomuse.isolated
target=ai.tama.assistant.tamav2test

# Local full focus only. No external relay or temporary ADB tunnel for these cases.
focus_no_ports() {
    local reverse forwards
    reverse=$(adb_guest reverse --list 2>/dev/null) &&
        forwards=$(timeout 6 adb forward --list 2>/dev/null) &&
        [[ -z $reverse && -z $forwards ]] && check_fence
}

focus_force_stop() {
    local label=$1 pid
    # Instrumentation can finish its own process. Re-launch only if needed
    # so there is a live process to stop; never clear data or reinstall.
    pid=$(adb_guest shell pidof "$target" | tr -d '\r') || pid=''
    if [[ -z $pid ]]; then
        adb_guest shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER \
            -n "$target/com.openminis.app.MainActivityIconAuto" > "$raw/$label-relaunch.log" 2>&1 || return 1
        grep -Eq '^Status: ok\r?$' "$raw/$label-relaunch.log" || return 1
        pid=$(adb_guest shell pidof "$target" | tr -d '\r') || return 1
    fi
    [[ $pid =~ ^[1-9][0-9]*$ ]] || return 1
    adb_guest shell am force-stop "$target" > "$raw/$label-force-stop.log" 2>&1 || return 1
    pid=$(adb_guest shell "pidof $target || true" | tr -d '\r') || return 1
    [[ -z $pid ]]
}

run_p21_routines() (
    . scripts/android/tama-qa-evidence.sh || exit 1
    local denied_status=0 image
    fail=0
    p21_test() {
        run_test "$target" "$base.ScheduledRoutineInstrumentedTest#$2" "$1" -e tama_p21_routines true || return 1
        copy_evidence "$target" "$1-steps.log" && [[ "$fail" == 0 ]]
    }
    focus_no_ports || exit 1
    # Explicitly grant only on this fresh, already fenced API 35 guest. The
    # probe requires exact alarms; an inexact fallback isn't precise evidence.
    adb_guest shell appops set "$target" SCHEDULE_EXACT_ALARM allow > "$raw/p21-alarm-op.log" 2>&1 || exit 1
    adb_guest shell pm grant "$target" android.permission.POST_NOTIFICATIONS > "$raw/p21-notify-grant.log" 2>&1 || exit 1
    p21_test p21-once onceAlarmHandsOffAndNotifiesForItsOwnNewChat || exit 1
    focus_force_stop p21 || exit 1
    echo 'p21_process_stop=pass' >> "$out/device.log"
    p21_test p21-reopen reopensOnceHistoryRoomAndWakeInAnotherProcess || exit 1
    p21_test p21-daily editsAndCancelsStaleAlarmsAndRearmsDailyAfterVeto || exit 1
    p21_test p21-stop socketStopAndLocalQueueDoNotTakeTheAlarmTurn || exit 1
    focus_no_ports || exit 1
    echo 'p21_loopback_ports=pass' >> "$out/device.log"
    p21_cases_passed "$out" || exit 1
    printf 'p21=4/4; app_sha256=%s; probe_sha256=%s\n' "$TAMA_EVAL_SHA256" "$TAMA_LOCAL_QA_PROBE_SHA256" > "$out/p21-receipt.txt"

    p21_test p21-ui-write mainActivitySavesCancelsAndOpensTheRealAlarmChat || exit 1
    focus_force_stop p21-ui || exit 1
    echo 'p21_ui_process_stop=pass' >> "$out/device.log"
    p21_test p21-ui-reopen mainActivityRecoversAgendaAndChatWithoutDuplicatingTheAlarm || exit 1
    # Do not revoke inside instrumentation: the platform can kill its process.
    adb_guest shell pm revoke "$target" android.permission.POST_NOTIFICATIONS > "$raw/p21-ui-notify-revoke.log" 2>&1 || exit 1
    p21_test p21-ui-denied mainActivityAlarmStillReachesChatWithNotificationsDenied || denied_status=$?
    adb_guest shell pm grant "$target" android.permission.POST_NOTIFICATIONS > "$raw/p21-ui-notify-restore.log" 2>&1 || exit 1
    [[ $denied_status == 0 ]] || exit 1
    for image in p21-ui-{agenda,chat,reopened,denied}.png; do copy_evidence "$target" "$image"; done
    [[ $fail == 0 ]] && focus_no_ports || exit 1
    echo 'p21_ui_loopback_ports=pass' >> "$out/device.log"
    p21_ui_cases_passed "$out" || exit 1
    printf 'p21_ui=3/3; app_sha256=%s; probe_sha256=%s\n' "$TAMA_EVAL_SHA256" "$TAMA_LOCAL_QA_PROBE_SHA256" > "$out/p21-ui-receipt.txt"
)

# Separate from P21's stop {call}. Only the full sealed-pair lane calls this.
run_hub_turn_stop() (
    . scripts/android/tama-qa-evidence.sh || exit 1
    fail=0
    hub_turn_test() {
        run_test "$target" "$base.PersistentHubTurnInstrumentedTest#$2" "$1" -e tama_hub_turn_stop true || return 1
        copy_evidence "$target" "$1-steps.log" && [[ "$fail" == 0 ]]
    }
    focus_no_ports || exit 1
    hub_turn_test hub-turn-write stopsOnlyTheOwnedTurnBeforeOrAfterDispatch || exit 1
    focus_force_stop hub-turn || exit 1
    echo 'hub_turn_process_stop=pass' >> "$out/device.log"
    hub_turn_test hub-turn-reopen reopensJournalAndDoesNotReplayTerminalTurns || exit 1
    focus_no_ports || exit 1
    echo 'hub_turn_loopback_ports=pass' >> "$out/device.log"
    hub_turn_cases_passed "$out" || exit 1
    printf 'hub_turn_stop=2/2; app_sha256=%s; probe_sha256=%s\n' "$TAMA_EVAL_SHA256" "$TAMA_LOCAL_QA_PROBE_SHA256" > "$out/hub-turn-stop-receipt.txt"
)

# Only a browser test can open one temporary reverse port.
# IPv4/IPv6 guest fences stay installed; no provider credentials or general proxy.
run_public_browser() (
    fail=0
    check_fence || exit 1
    reverse=$(adb_guest reverse --list) || exit 1
    [[ -z "$reverse" ]] || exit 1
    timeout 255 python3 scripts/android/pypi-webview-probe.py "$raw/pypi.port" "$raw/pypi.connected" "$raw/pypi.transferred" &
    relay=$!
    proxy=''
    trap 'if [[ -n "$proxy" ]]; then adb_guest reverse --remove "tcp:$proxy" >/dev/null 2>&1; fi; kill "$relay" 2>/dev/null || true' EXIT
    for ((attempt=0; attempt<30; attempt++)); do
        [[ ! -s "$raw/pypi.port" ]] || break
        kill -0 "$relay" 2>/dev/null || exit 1
        sleep .2
    done
    proxy=$(<"$raw/pypi.port")
    [[ $proxy =~ ^[0-9]{4,5}$ && $proxy -ge 1024 && $proxy -le 65535 ]] || exit 1
    adb_guest reverse --no-rebind "tcp:$proxy" "tcp:$proxy" >/dev/null 2>&1 || exit 1
    if [[ ${1:-} == ui-only ]]; then
        run_test "$target" "$base.BrowserChatInstrumentedTest#publicHttpsReadsPyPiThroughOneOriginTunnel" browser-public \
            -e tama_pypi_proxy "$proxy" -e tama_browser_ui_only true
        exit "$fail"
    fi
    run_test "$target" "$base.BrowserChatInstrumentedTest#publicHttpsReadsPyPiThroughOneOriginTunnel" browser-public -e tama_pypi_proxy "$proxy"
    if [[ -f "$raw/pypi.connected" ]]; then
        echo 'public_tunnel_upstream_tcp=connected' >> "$out/device.log"
    else
        echo 'public_tunnel_upstream_tcp=unconfirmed' >> "$out/device.log"
        fail=1
    fi
    if [[ -f "$raw/pypi.transferred" ]]; then
        echo 'public_tunnel_upstream_bytes=received' >> "$out/device.log"
    else
        echo 'public_tunnel_upstream_bytes=unconfirmed' >> "$out/device.log"
        fail=1
    fi
    # Independent host control after the app attempt. Never use its response
    # as evidence for the guest or add any origin to the tunnel.
    if status=$(curl -s --proto '=https' --tlsv1.2 --connect-timeout 8 --max-time 15 --max-filesize 1048576 \
        --output "$raw/host-sampleproject.json" --write-out '%{http_code}' https://pypi.org/pypi/sampleproject/4.0.0/json); then
        [[ "$status" =~ ^[1-5][0-9]{2}$ ]] && printf 'host_control_https_status=%s\n' "$status" >> "$out/device.log"
        if grep -Fq 'sampleproject-4.0.0-py3-none-any.whl' "$raw/host-sampleproject.json"; then
            echo 'host_control_body_marker=present' >> "$out/device.log"
        fi
    else
        echo 'host_control_https_status=unconfirmed' >> "$out/device.log"
    fi
    exit "$fail"
)
finish_local_guest() {
    local markers reverse forwards
    check_fence
    echo 'egress_fence_after_tests=pass' >> "$out/device.log"
    reverse=$(adb_guest reverse --list 2>/dev/null)
    forwards=$(timeout 6 adb forward --list 2>/dev/null)
    [[ -z $reverse && -z $forwards ]] || fail=1
    adb_guest logcat -d -b events -b crash -v brief > "$raw/health.log"
    markers=$(awk '/am_(anr|crash)|FATAL EXCEPTION|Process:/ && /ai\.tama\.assistant\.tamav2test([^[:alnum:]_.]|$)/ {n++} END {print n+0}' "$raw/health.log")
    printf 'app_crash_anr_markers=%s\n' "$markers" >> "$out/device.log"
    [[ $markers == 0 ]] || fail=1
}

case "$suite" in
    smoke)
        install_pair tamaTest "$target"
        run_test "$target" "$base.PocoEvaluationSmokeInstrumentedTest#openChatProfileAvatarSettingsAndHabitat" test-smoke \
            -e tama_poco_fenced true -e tama_pre_delivery_smoke true
        adb_guest logcat -d -b main -s -v raw TamaPocoSmoke:I | \
            awk '/^(WELCOME|LOCAL_SETUP|CHAT|EDITOR_TWO_REFERENCES|EDITOR_PENDING|EDITOR_DIALOG|EDITOR_CONFIRM|HOME_TABS|PROFILE_AND_AVATAR|SETTINGS|HABITAT_PIP|HABITAT_EXPAND|HABITAT_FEED) (START|PASS|FAIL)$/ { print }' \
            > "$out/test-smoke-steps.log"
        ;;
    chat-follow|poco-functional)
        install_pair tamaTest "$target"
        if [[ "$suite" == poco-functional ]]; then
            # Match the known-good translated-APK startup in the clean smoke. Test
            # initializers on a cold first process are not a usable UI outcome.
            if [[ "$integration" == true ]]; then
                # The first QA guest passed with the launcher; the second installed both
                # APKs but reported no launcher verdict. Distinguish command, Activity and
                # PID failures, and allow one bounded cold translated launch (no retry).
                check_fence >/dev/null || { echo 'translated_launcher=fence_failed' >> "$out/device.log"; exit 1; }
                wake_guest || { echo 'translated_launcher=display_not_ready' >> "$out/device.log"; exit 1; }
                status=0
                timeout 90 adb -s "$serial" shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER \
                    -n "$target/com.openminis.app.MainActivityIconAuto" > "$raw/start.log" 2>&1 || status=$?
                launch=pass
                if [[ "$status" == 124 ]]; then launch=adb_timeout
                elif [[ "$status" != 0 ]]; then launch=adb_command_failed
                elif ! tr -d '\r' < "$raw/start.log" | grep -Fx 'Status: ok' >/dev/null; then launch=activity_not_ready
                else
                    pid=$(timeout 12 adb -s "$serial" shell pidof "$target" 2>/dev/null | tr -d '\r') || pid=''
                    [[ $pid =~ ^[1-9][0-9]*$ ]] || launch=app_pid_not_confirmed
                fi
                printf 'translated_launcher=%s; command_exit=%s\n' "$launch" "$status" >> "$out/device.log"
                if [[ "$launch" != pass ]]; then
                    printf '::error title=QA translated launcher::%s (ADB exit %s). No Android focus tests credited.\n' "$launch" "$status"
                    exit 1
                fi
            else
                adb_guest shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER \
                    -n "$target/com.openminis.app.MainActivityIconAuto" > "$raw/start.log" 2>&1
                grep -qx 'Status: ok' "$raw/start.log"
                adb_guest shell pidof "$target" > "$raw/pid.log"
                [[ $(<"$raw/pid.log") =~ ^[0-9]+$ ]]
                echo 'translated_launcher=pass' >> "$out/device.log"
            fi
            run_test "$target" "$base.PocoUpgradeInstrumentedTest#qualificationBootstrap" poco-bootstrap
            [[ "$fail" == 0 ]] || exit 1
        fi
        if [[ "$local_qa" == true ]]; then
            # Keep the keyless provider suite distinct from signed/legacy QA, and
            # execute it before the browser's temporary PyPI reverse port exists.
            if ! reverse=$(adb_guest reverse --list 2>/dev/null) ||
                ! forwards=$(timeout 6 adb forward --list 2>/dev/null) ||
                [[ -n $reverse || -n $forwards ]]; then
                echo 'provider_ports=not_isolated' >> "$out/device.log"
                echo '::error title=Provider QA::Expected verifiably empty forward and reverse ports.'
                exit 1
            fi
            while IFS= read -r entry; do
                name=${entry%%:*}
                [[ -z $provider_focus || $name == "$provider_focus" ]] || continue
                run_test "$target" "$base.ProviderWireInstrumentedTest#${entry#*:}" "$name" -e tama_provider_wire true
                copy_evidence "$target" "$name-steps.log"
            done < <(tama_handoff_provider_cases)
            if [[ -n $provider_focus ]]; then
                finish_local_guest
                if [[ $fail == 0 ]]; then
                    printf 'case=%s; provider=1/1; sha256=%s; probe_sha256=%s\n' \
                        "$provider_focus" "$TAMA_EVAL_SHA256" "$TAMA_LOCAL_QA_PROBE_SHA256" > "$out/provider-only-receipt.txt"
                fi
                exit "$fail"
            fi
            if ! run_p21_routines; then
                echo '::error title=P21 Android QA::Missing handoff, process reopen, schedule or Stop evidence.'
                fail=1
            fi
            if ! run_hub_turn_stop; then
                echo '::error title=Persistent Hub Stop Android QA::Missing dispatch veto, scoped Stop or journal reopen evidence.'
                fail=1
            fi
        fi
        run_test "$target" "$base.BrowserChatInstrumentedTest#explicitUrlReturnsPageTextInChat" browser-loopback
        copy_evidence "$target" browser-loopback-steps.log
        run_test "$target" "$base.BrowserChatInstrumentedTest#currentYearAnimeLookupUsesTheBrowser" browser-anime
        copy_evidence "$target" browser-anime-steps.log
        run_test "$target" "$base.BrowserChatInstrumentedTest#http404DoesNotBecomeARead" browser-http-error
        copy_evidence "$target" browser-http-error-steps.log
        run_test "$target" "$base.BrowserChatInstrumentedTest#readingOlderMessagesKeepsTheAnchorUntilJumpToLatest" browser-history
        copy_evidence "$target" browser-history-steps.log
        run_public_browser ui-only || fail=1
        reverse=$(adb_guest reverse --list) || exit 1
        [[ -z "$reverse" ]] || exit 1
        copy_evidence "$target" browser-public-steps.log
        if [[ "$integration" == true ]]; then
            for entry in 'browser-empty:emptyDocumentDoesNotUseItsTitleAsEvidence' \
                'browser-redirect:sameOriginRedirectUsesTheFinalDocument' 'browser-timeout:stalledDocumentDoesNotBecomeARead' \
                'browser-stop:browserStopFinishesWithoutWaitingForTheNavigationTimeout' \
                'browser-tab:aMissingTabDoesNotReadTheSelectedTab'; do
                name=${entry%%:*}
                run_test "$target" "$base.BrowserChatInstrumentedTest#${entry#*:}" "$name"
                copy_evidence "$target" "$name-steps.log"
            done
        fi
        if [[ "$suite" == poco-functional ]]; then
            run_test "$target" "$base.MultiReferenceEditInstrumentedTest#earlierChatPhotoAndQueuedEditsHaveSeparateApprovals" reference-gallery
            copy_evidence "$target" reference-gallery-steps.log
            run_test "$target" "$base.MultiReferenceEditInstrumentedTest#incompleteAndDeniedDraftsDoNotPost" reference-refusals
            copy_evidence "$target" reference-refusals-steps.log
            run_test "$target" "$base.PipCareArtInstrumentedTest#playContinuousPreviewThroughBothVisitsAndCare" pip-pack
            if grep -Fxq 'pip-pack PASS (AndroidJUnitRunner, 1 test)' "$out/pip-pack.log"; then
                # The test verifies actual native draws and pixels, not an injected clip library.
                printf '%s\n' 'PIP_LEFT PASS' 'PIP_RIGHT PASS' 'PIP_IDLE_EAT_BATH_ALPHA PASS' 'PIP_CARE_RECEIPTS PASS' > "$out/pip-pack-steps.log"
            fi
            run_test "$target" "$base.PipCareArtInstrumentedTest#pauseAndReopenDoNotRepeatCareOrBirth" pip-pause
            copy_evidence "$target" pip-pause-steps.log
            # Change only the fresh disposable guest's animator setting for this test.
            adb_guest shell settings put global animator_duration_scale 0 >/dev/null
            run_test "$target" "$base.PipCareArtInstrumentedTest#reducedMotionRetainsCareWithoutPlayingPack" pip-reduced
            copy_evidence "$target" pip-reduced-steps.log
            adb_guest shell settings put global animator_duration_scale 1 >/dev/null
        fi
        ;;
    photo-queue)
        install_pair tamaTest "$target"
        run_test "$target" "$base.MultiReferenceEditInstrumentedTest#earlierChatPhotoAndQueuedEditsHaveSeparateApprovals" reference-gallery
        copy_evidence "$target" reference-gallery-steps.log
        run_test "$target" "$base.MultiReferenceEditInstrumentedTest#incompleteAndDeniedDraftsDoNotPost" reference-refusals
        copy_evidence "$target" reference-refusals-steps.log
        ;;
    browser)
        install_pair tamaTest "$target"
        run_test "$target" "$base.BrowserChatInstrumentedTest#explicitUrlReturnsPageTextInChat" browser-loopback
        copy_evidence "$target" browser-loopback-steps.log
        run_test "$target" "$base.BrowserChatInstrumentedTest#currentYearAnimeLookupUsesTheBrowser" browser-anime
        copy_evidence "$target" browser-anime-steps.log
        run_test "$target" "$base.BrowserChatInstrumentedTest#http404DoesNotBecomeARead" browser-http-error
        copy_evidence "$target" browser-http-error-steps.log
        run_test "$target" "$base.BrowserChatInstrumentedTest#aMissingSelectorDoesNotBecomeARead" browser-selector
        copy_evidence "$target" browser-selector-steps.log
        run_test "$target" "$base.BrowserChatInstrumentedTest#aMissingTabDoesNotReadTheSelectedTab" browser-tab
        copy_evidence "$target" browser-tab-steps.log
        run_test "$target" "$base.BrowserChatInstrumentedTest#noBrowserCallDoesNotBecomeAConsultation" browser-no-receipt
        copy_evidence "$target" browser-no-receipt-steps.log
        run_test "$target" "$base.BrowserGuardInstrumentedTest#browserClickAndTypeChecksRejectSyntheticRisks" browser-guard
        run_test "$target" "$base.BrowserGuardInstrumentedTest#measuresTextReadWithAndWithoutThePageScriptSandbox" browser-policy
        copy_evidence "$target" browser-policy-steps.log
        if [[ ${TAMA_PYPI_WEBVIEW_PROBE:-false} == true ]]; then
            run_public_browser || fail=1
            reverse=$(adb_guest reverse --list) || exit 1
            [[ -z "$reverse" ]] || exit 1
            copy_evidence "$target" browser-public-steps.log
        else
            echo 'public_https=skipped_not_requested' >> "$out/device.log"
        fi
        ;;
    editor)
        install_pair tamaTest "$target"
        run_test "$target" "$base.MultiReferenceEditInstrumentedTest#orderedEditsRestoreOriginalPreviewsWithoutReplaying" multi-reference
        copy_evidence "$target" multi-reference-steps.log
        run_test "$target" "$base.MultiReferenceEditInstrumentedTest#incompleteAndDeniedDraftsDoNotPost" reference-refusals
        copy_evidence "$target" reference-refusals-steps.log
        run_test "$target" "$base.MultiReferenceEditInstrumentedTest#earlierChatPhotoAndQueuedEditsHaveSeparateApprovals" reference-gallery
        copy_evidence "$target" reference-gallery-steps.log
        run_test "$target" "$base.ReferenceEditJourneyInstrumentedTest" reference
        run_test "$target" "$base.ReferenceEditScreenInstrumentedTest" screen
        run_test "$target" "$base.AgnesQuickTestInstrumentedTest" quick-image
        run_test "$target" "$base.ReferenceRegressionInstrumentedTest#literalToolTextIsNotACommand" literal-tool
        run_test "$target" "$base.ReferenceRegressionInstrumentedTest#standaloneGenerationSavesOneRenderedPng" simple-generation
        run_test "$target" "$base.DiagnosticDialogInstrumentedTest" diagnostic-dialog
        for name in screen-steps.log quick-image-steps.log reference-auto.png reference-approval.png reference-result.png \
            reference-reopened.png reference-setting-result.png generation-result.png quick-image-result.png; do
            copy_evidence "$target" "$name"
        done
        ;;
    normal)
        install_pair debug ai.tama.assistant
        run_test ai.tama.assistant "$base.ReferenceRegressionInstrumentedTest#normalChatSendsAndRendersOnLoopback" normal-chat
        copy_evidence ai.tama.assistant normal-chat.png
        ;;
esac
if [[ $local_qa == true ]]; then
    finish_local_guest
else
    check_fence
    echo 'egress_fence_after_tests=pass' >> "$out/device.log"
fi
if [[ "$suite" == poco-functional && "$fail" == 0 ]]; then
    if [[ $local_qa != true ]]; then
        [[ -z $(adb_guest reverse --list) && -z $(adb forward --list) ]]
    fi
    browser=5
    [[ "$integration" != true ]] || browser=10
    receipt_dir="${TAMA_EVAL_APK%/*}"
    provider_receipt=''
    if [[ $local_qa == true ]]; then
        receipt_dir="$out"
        provider_receipt='; provider=8/8'
    fi
    printf 'browser=%s/%s; editor=2/2; habitat=3/3%s; sha256=%s\n' "$browser" "$browser" "$provider_receipt" "$TAMA_EVAL_SHA256" \
        > "$receipt_dir/functional-receipt.txt"
fi
exit "$fail"
