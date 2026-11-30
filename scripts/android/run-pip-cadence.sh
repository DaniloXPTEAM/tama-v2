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
remote_trace=/data/misc/perfetto-traces/pip-cadence.pftrace
max_trace_bytes=80000000
capture=
stage=preflight
cleanup() {
    if [[ -n $capture ]]; then kill "$capture" 2>/dev/null || true; fi
    timeout 5 adb -s emulator-5554 shell rm -f "$remote_trace" >/dev/null 2>&1 || true
    rm -rf -- "$work"
}
trace_size() {
    timeout 3 adb -s emulator-5554 shell stat -c %s "$remote_trace" 2>/dev/null | tr -d '\r'
}
trace_notice() {
    local status=$1 bytes=$2 complete=$3 reason=${4:-ok}
    if [[ $reason != ok ]]; then
        # Perfetto output may contain file paths or ADB details. Emit only known failure labels.
        if grep -Eqi 'Could not open.*(Permission denied|No such file)' "$work/perfetto"; then
            reason=config_unreadable
        elif grep -Eqi 'TraceConfig is empty|[Ee]rror parsing (the )?[Tt]race[Cc]onfig|[Uu]nknown field' "$work/perfetto"; then
            reason=config_invalid
        elif grep -Fq 'Failed to open' "$work/perfetto"; then
            reason=output_unavailable
        elif grep -Eqi 'Service error:|([Ff]ailed|[Uu]nable) to connect|[Dd]isconnect(ed|ion)' "$work/perfetto"; then
            reason=service_error
        fi
    fi
    printf '::notice title=pip-trace-%s::shell=%s bytes=%s started=%s complete=%s reason=%s\n' \
        "$renderer" "$status" "$bytes" "$trace_started" "$complete" "$reason"
}
trap cleanup EXIT
trap 'printf "::error title=Pip cadence %s::Failed stage %s. No raw logs or trace were exported.\n" "$renderer" "$stage"' ERR
apks=android/src/android/app/build/outputs/apk
bt="$ANDROID_HOME/build-tools/35.0.0"
apk_hashes=()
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
    apk_sha=$(sha256sum "$apk" | cut -d' ' -f1)
    [[ $apk_sha =~ ^[0-9a-f]{64}$ ]]
    guest install "$apk" > "$work/install" 2>&1
    grep -Fxq Success "$work/install"
    apk_hashes+=("$apk_sha")
done
guest shell 'settings put system screen_off_timeout 2147483647 && svc power stayon true && input keyevent 224 && wm dismiss-keyguard && settings put global animator_duration_scale 1' >/dev/null
stage=start_frametimeline
duration_ms=113000
trace_timeout=130
pull_timeout=24
extra_category=
reader_opts=()
opts=()
test_class=PipCadenceInstrumentedTest
if [[ ${TAMA_PIP_HABITAT_ONLY:-false} == true ]]; then
    stage=hwui_trace_setup
    [[ ${TAMA_PIP_PRESENTATION_ONLY:-false} != true ]]
    # Only on this fresh guest, before the app process starts. Collect both known Skia upload
    # scopes on ATrace, without enabling the resource dump or changing the renderer.
    guest shell 'setprop debug.hwui.skia_tracing_enabled true && setprop debug.hwui.skia_use_perfetto_track_events false && setprop debug.hwui.trace_gpu_resources false'
    [[ $(guest shell getprop debug.hwui.skia_tracing_enabled | tr -d '\r') == true ]]
    # Allow the richer HWUI trace to stay active throughout the 150 s instrumentation
    # deadline and startup. Keep a bounded file even if one renderer emits more events.
    duration_ms=175000
    trace_timeout=193
    max_trace_bytes=256000000
    pull_timeout=50
    extra_category='atrace_categories: "view"'
    reader_opts=(--habitat)
    test_class=PipCadenceHabitatInstrumentedTest
elif [[ ${TAMA_PIP_PRESENTATION_ONLY:-false} == true ]]; then
    opts=(-e tama_pip_presentation_only true)
fi
stage=start_frametimeline
cat > "$work/trace.cfg" <<EOF
buffers { size_kb: 8192 fill_policy: RING_BUFFER }
buffers { size_kb: 32768 fill_policy: RING_BUFFER }
duration_ms: $duration_ms
write_into_file: true
file_write_period_ms: 2500
max_file_size_bytes: $max_trace_bytes
data_sources { config { name: "android.surfaceflinger.frametimeline" } }
data_sources { config { name: "linux.process_stats" process_stats_config { scan_all_processes_on_start: true proc_stats_poll_ms: 1000 } } }
data_sources {
  config {
    name: "linux.ftrace"
    target_buffer: 1
    ftrace_config {
      ftrace_events: "sched/sched_switch"
      ftrace_events: "sched/sched_process_exit"
      atrace_apps: "$app"
      atrace_categories: "gfx"
      $extra_category
      compact_sched { enabled: true }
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
# Perfetto's SELinux domain can read stdin, not a shell-owned file in /data/local/tmp.
# Use the service's trace directory and normal close; keep SELinux and guest fencing intact.
timeout -k 5 "$trace_timeout" adb -s emulator-5554 shell -T perfetto --txt -c - -o "$remote_trace" \
    < "$work/trace.cfg" > "$work/perfetto" 2>&1 &
capture=$!
trace_begin_s=$SECONDS
trace_started=false
for _ in {1..16}; do
    kill -0 "$capture" 2>/dev/null || break
    bytes=$(trace_size || true)
    if [[ $bytes =~ ^[0-9]{1,9}$ ]] && (( bytes > 1000 && bytes < max_trace_bytes )); then
        trace_started=true
        break
    fi
    sleep 0.5
done
if [[ $trace_started != true ]]; then
    # Fail before repeating the measured windows if the collector did not write any packets.
    trace_status=0
    reason=no_initial_packets
    if kill -0 "$capture" 2>/dev/null; then
        reason=collector_not_ready
        trace_status=unknown
    else
        wait "$capture" || trace_status=$?
        capture=
    fi
    trace_notice "$trace_status" 0 false "$reason"
    exit 2
fi
stage=android_instrumentation
status=0
timeout 150 adb -s emulator-5554 shell am instrument -w -r -e tama_isolated true -e tama_pip_renderer "$renderer" \
    "${opts[@]}" -e class "io.github.nanomuse.isolated.$test_class" "$app.test/androidx.test.runner.AndroidJUnitRunner" \
    > "$work/instrument" 2>&1 || status=$?
if [[ $status != 0 ]] || ! grep -Eq '^OK \(1 test\)[[:space:]]*$' "$work/instrument" ||
    grep -Eq '^INSTRUMENTATION_FAILED|^INSTRUMENTATION_RESULT: shortMsg=|^INSTRUMENTATION_STATUS_CODE: -[1-4]\b' "$work/instrument"; then
    checkpoint=$(timeout 5 adb -s emulator-5554 exec-out run-as "$app" cat cache/pip-cadence-stage.txt || true)
    point='mount|first_draw|actor_lookup|stop_webp|install_rgba|warmup|window_start|window_end|stop_actor|sample_memory|window_done'
    if ! [[ $checkpoint =~ ^(preflight|inputs|webp_[12]|rgba_[12]|final_checks|completed)$ ||
        ( ${TAMA_PIP_HABITAT_ONLY:-false} == true &&
            ( $checkpoint =~ ^(host_launch|cleanup)$ ||
                $checkpoint =~ ^(webp_[12]|rgba_[12]):($point)(:(queued|running|rejected|failed|timed_out))?$ ) ) ]]; then
        checkpoint=unavailable
    fi
    # Sanitize both location and failure kind, never forward stdout/logcat.
    refs=$(grep -Eo 'PipCadence((Habitat)?InstrumentedTest|HabitatUiStep|TextureProbe)\.kt:[0-9]{1,5}' "$work/instrument" | sort -u | head -5 | tr '\n' ' ' || true)
    kind=$(grep -Eo 'habitat_(idle_not_drawn|trace_not_enabled|actor_changed|actor_missing|native_missing|native_changed|control_cadence|ui_dispatch_failed|host_not_resumed)|window_not_ready|window_metrics_timeout|window_metrics_insufficient|AssertionError|IllegalStateException|SecurityException|DeadObjectException|INSTRUMENTATION_FAILED' \
        "$work/instrument" | sort -u | head -5 | tr '\n' ' ' || true)
    count=$(grep -Eoc '^OK \(1 test\)[[:space:]]*$' "$work/instrument" || true)
    facts=
    if [[ ${TAMA_PIP_HABITAT_ONLY:-false} == true ]]; then
        bytes=$(trace_size || true)
        [[ $bytes =~ ^[0-9]{1,9}$ ]] || bytes=unavailable
        collector=running
        if ! kill -0 "$capture" 2>/dev/null; then
            code=0
            wait "$capture" || code=$?
            capture=
            collector="exited_$code"
        fi
        facts=" collector=$collector trace_bytes=$bytes trace_limit=$max_trace_bytes trace_elapsed_s=$((SECONDS - trace_begin_s))"
    fi
    printf '::notice title=pip-instrument-%s::shell=%s phase=%s junit_ok=%s kind=%s locations=%s%s\n' \
        "$renderer" "$status" "$checkpoint" "$count" "${kind:-unavailable}" "${refs:-unavailable}" "$facts"
    false
fi
stage=stop_frametimeline
trace_status=0
wait "$capture" || trace_status=$?
capture=
trace_bytes=0
complete=false
reason=collector_exit
if (( trace_status == 0 )); then
    bytes=$(trace_size || true)
    reason=trace_size_out_of_bounds
    if [[ $bytes =~ ^[0-9]{1,9}$ ]] && (( bytes > 1000 && bytes < max_trace_bytes )); then
        reason=read_failed
        if timeout -k 5 "$pull_timeout" adb -s emulator-5554 exec-out cat "$remote_trace" > "$work/trace.pftrace" 2>/dev/null; then
            trace_bytes=$(wc -c < "$work/trace.pftrace")
            reason=byte_count_mismatch
            if [[ $trace_bytes == "$bytes" ]]; then
                complete=true
                reason=ok
            fi
        fi
    fi
fi
trace_notice "$trace_status" "$trace_bytes" "$complete" "$reason"
if [[ $complete != true ]]; then rm -f -- "$work/trace.pftrace"; fi
guest exec-out run-as "$app" cat cache/pip-cadence.txt > "$work/report"
guest exec-out run-as "$app" cat cache/pip-cadence-windows.tsv > "$work/windows"
stage=postflight
guest shell 'iptables -w -C OUTPUT ! -o lo -j DROP && ip6tables -w -C OUTPUT ! -o lo -j DROP'
printf '::notice title=pip-cadence-scope::source=%s API=35 abi=x86_64 renderer=%s network=loopback_only_ipv4_ipv6 instrumentation=pass recorder=absent test_sha256=%s instrumentation_sha256=%s\n' \
    "$GITHUB_SHA" "$renderer" "${apk_hashes[0]}" "${apk_hashes[1]}"
stage=frametimeline_readback
python3 scripts/android/summarize-pip-cadence.py "$PIP_TRACE_PROCESSOR" "$work/trace.pftrace" "$work/report" "$work/windows" "$renderer" "${reader_opts[@]}"
