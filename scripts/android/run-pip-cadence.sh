#!/usr/bin/env bash
# Called only after the existing disposable guest preflight has fenced IPv4/IPv6.
set -Eeuo pipefail
umask 077
renderer=${TAMA_PIP_RENDERER:-swangle}
[[ $renderer == swangle || $renderer == swiftshader ]]
[[ ${GITHUB_ACTIONS:-} == true && ${TAMA_PIP_CADENCE_ONLY:-} == true ]]
[[ ${GITHUB_REPOSITORY:-} == DaniloXPTEAM/tama-v2 && ${GITHUB_REF:-} == refs/heads/arena/a4704b56-tama-v2 ]]
[[ ${GITHUB_WORKFLOW_REF:-} == "$GITHUB_REPOSITORY/.github/workflows/tama-pip-cadence.yml@$GITHUB_REF" ]]
[[ $(git rev-parse HEAD) == "$GITHUB_SHA" && -c /dev/kvm ]]
[[ $(adb devices | awk 'NR>1&&NF {print $1,$2}') == 'emulator-5554 device' ]]
guest() { adb -s emulator-5554 "$@"; }
[[ $(guest shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
[[ $(guest shell getprop ro.build.version.sdk | tr -d '\r') == 35 ]]
[[ $(guest shell getprop ro.product.cpu.abi | tr -d '\r') == x86_64 ]]
guest shell 'iptables -w -C OUTPUT ! -o lo -j DROP && ip6tables -w -C OUTPUT ! -o lo -j DROP'
app=ai.tama.assistant.tamav2test
packages=$(guest shell pm list packages)
! grep -Eq '^package:ai\.tama\.assistant(\.|[[:space:]]|$)' <<< "$packages" || exit 1
work=$(mktemp -d "$RUNNER_TEMP/pip-cadence.XXXXXX")
trace=/data/misc/perfetto-traces/pip-cadence.pftrace
remote_cfg=/data/local/tmp/pip-cadence.cfg
capture=
stage=preflight
cleanup() {
    if [[ -n $capture ]]; then kill "$capture" 2>/dev/null || true; fi
    timeout 5 adb -s emulator-5554 shell rm -f "$trace" "$remote_cfg" >/dev/null 2>&1 || true
    rm -rf -- "$work"
}
trap cleanup EXIT
trap 'printf "::error title=Pip cadence %s::Failed stage %s. No raw logs or trace were exported.\n" "$renderer" "$stage"' ERR
apks=android/src/android/app/build/outputs/apk
bt="$ANDROID_HOME/build-tools/35.0.0"
for variant in tamaTest androidTest/tamaTest; do
    stage=isolated_x86_install
    mapfile -t paths < <(find "$apks/$variant" -maxdepth 1 -type f -name '*.apk')
    test "${#paths[@]}" = 1
    apk=${paths[0]}
    expect=$app
    if [[ $variant == androidTest/tamaTest ]]; then expect=$app.test; fi
    "$bt/aapt" dump badging "$apk" > "$work/badging"
    test "$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" "$work/badging")" = "$expect"
    "$bt/apksigner" verify "$apk" >/dev/null
    if [[ $variant == tamaTest ]]; then
        grep -Eq "^native-code: 'x86_64'[[:space:]]*$" "$work/badging"
    fi
    guest install "$apk" > "$work/install" 2>&1
    grep -Fxq Success "$work/install"
done
guest shell 'settings put system screen_off_timeout 2147483647 && svc power stayon true && input keyevent 224 && wm dismiss-keyguard && settings put global animator_duration_scale 1' >/dev/null
stage=start_frametimeline
cat > "$work/trace.cfg" <<EOF
buffers { size_kb: 8192 fill_policy: RING_BUFFER }
buffers { size_kb: 24576 fill_policy: RING_BUFFER }
duration_ms: 122000
write_into_file: true
file_write_period_ms: 2500
max_file_size_bytes: 80000000
data_sources { config { name: "android.surfaceflinger.frametimeline" } }
data_sources { config { name: "linux.process_stats" process_stats_config { scan_all_processes_on_start: true } } }
data_sources {
  config {
    name: "linux.ftrace"
    target_buffer: 1
    ftrace_config {
      ftrace_events: "sched/sched_switch"
      ftrace_events: "sched/sched_process_exit"
      atrace_apps: "$app"
      atrace_categories: "gfx"
      drain_period_ms: 250
    }
  }
}
EOF
sf=unlisted
ftrace=unlisted
timeout 8 adb -s emulator-5554 shell -n -T perfetto --query > "$work/producers" 2>/dev/null || true
if grep -Fq android.surfaceflinger.frametimeline "$work/producers"; then sf=listed; fi
if grep -Fq linux.ftrace "$work/producers"; then ftrace=listed; fi
printf '::notice title=pip-producers-%s::frametimeline=%s ftrace=%s\n' "$renderer" "$sf" "$ftrace"
guest push "$work/trace.cfg" "$remote_cfg" > /dev/null
# Keep the consumer connected and let traced flush the file without signaling the guest process.
timeout -k 5 140 adb -s emulator-5554 shell -n -T perfetto --txt -c "$remote_cfg" -o "$trace" > "$work/perfetto" 2>&1 &
capture=$!
ready=false
for _ in {1..13}; do
    kill -0 "$capture" 2>/dev/null || break
    size=$(timeout 3 adb -s emulator-5554 shell stat -c %s "$trace" 2>/dev/null | tr -d '\r' || true)
    if [[ $size =~ ^[0-9]+$ && $size -gt 1000 ]]; then ready=true; break; fi
    sleep 0.5
done
stage=android_instrumentation
opts=()
if [[ ${TAMA_PIP_PRESENTATION_ONLY:-false} == true ]]; then opts=(-e tama_pip_presentation_only true); fi
status=0
timeout 150 adb -s emulator-5554 shell am instrument -w -r -e tama_isolated true -e tama_pip_renderer "$renderer" \
    "${opts[@]}" -e class io.github.nanomuse.isolated.PipCadenceInstrumentedTest "$app.test/androidx.test.runner.AndroidJUnitRunner" \
    > "$work/instrument" 2>&1 || status=$?
if [[ $status != 0 ]] || ! grep -Eq '^OK \(1 test\)[[:space:]]*$' "$work/instrument" ||
    grep -Eq '^INSTRUMENTATION_FAILED|^INSTRUMENTATION_RESULT: shortMsg=|^INSTRUMENTATION_STATUS_CODE: -[1-4]\b' "$work/instrument"; then
    printf '::notice title=Pip cadence %s::Instrumentation shell status %s.\n' "$renderer" "$status"
    grep -Eo 'PipCadence(InstrumentedTest|TextureProbe)\.kt:[0-9]{1,5}|^INSTRUMENTATION_STATUS_CODE: -[1-4]\b' "$work/instrument" | sort -u || true
    false
fi
stage=stop_frametimeline
captured=false
if wait "$capture" && [[ $ready == true ]]; then
    guard_trace=$(guest shell stat -c %s "$trace" | tr -d '\r')
    if [[ $guard_trace =~ ^[0-9]+$ && $guard_trace -gt 1000 && $guard_trace -le 80000000 ]]; then
        guest exec-out cat "$trace" > "$work/trace"
        test "$(wc -c < "$work/trace")" = "$guard_trace"
        captured=true
    fi
fi
capture=
if [[ $captured == false ]]; then
    printf '::notice title=pip-trace-%s::No complete streamed trace; check only independent presentation timestamps.\n' "$renderer"
fi
guest exec-out run-as "$app" cat cache/pip-cadence.txt > "$work/report"
guest exec-out run-as "$app" cat cache/pip-cadence-windows.tsv > "$work/windows"
stage=postflight
guest shell 'iptables -w -C OUTPUT ! -o lo -j DROP && ip6tables -w -C OUTPUT ! -o lo -j DROP'
printf '::notice title=pip-cadence-scope::source=%s API=35 abi=x86_64 renderer=%s network=loopback_only_ipv4_ipv6 instrumentation=pass recorder=absent\n' "$GITHUB_SHA" "$renderer"
stage=frametimeline_readback
python3 scripts/android/summarize-pip-cadence.py "$PIP_TRACE_PROCESSOR" "$work/trace" "$work/report" "$work/windows" "$renderer"
