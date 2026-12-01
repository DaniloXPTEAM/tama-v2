#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Source after setting -euo pipefail. Shared by the local and hosted QA runners.

handoff_receipt_matches() {
    local candidate=$1 dir=$2 phase=$3 status=$4 source=$5 app_sha=$6 probe_sha=$7
    cmp -s -- "$candidate/candidate.txt" "$dir/candidate.txt" &&
        cmp -s -- "$dir/handoff-status.txt" <(printf '%s\n' \
            "source=$source" "app_sha256=$app_sha" "probe_sha256=$probe_sha" 'delivery=forbidden' \
            "phase=$phase exit=$status" "scope=$phase exit=$status")
}

clean_receipt_passed() {
    local dir=$1 api=$2 app_sha=$3 probe_sha=$4 size=$5 extra=''
    if [[ $api == 35 ]]; then extra='; http_403_history_reopened=pass'; fi
    grep -Fxq "sha256=$app_sha bytes=$size primaryCpuAbi=arm64-v8a matches_seal=true" "$dir/smoke-api$api.txt" &&
        grep -Fxq "launch=pass; junit=1/1; checkpoints=12/12; screen_samples=pass; app_crash_anr_markers=0; guest_egress=loopback-only; sha256=$app_sha" "$dir/smoke-api$api.txt" &&
        grep -Fxq "probe_sha256=$probe_sha; matches_seal=true" "$dir/clean-probe-api$api.txt" &&
        grep -Fxq "api=$api; process_stop=pass; room_stream_reopened=pass; habitat_care_reopened=pass$extra; sha256=$app_sha" "$dir/reopen-api$api.txt"
}

# These focus cases require the exact emitted START/PASS pairs in each one-test receipt.
# No duplicate, unrelated PASS or partial/reused step file can stand in for a case.
focus_case_passed() {
    local dir=$1 name=$2 step
    shift 2
    [[ -f $dir/$name.log && ! -L $dir/$name.log && -f $dir/$name-steps.log && ! -L $dir/$name-steps.log ]] &&
        cmp -s -- "$dir/$name.log" <(printf '%s PASS (AndroidJUnitRunner, 1 test)\n' "$name") &&
        cmp -s -- "$dir/$name-steps.log" <(for step in "$@"; do printf '%s START\n%s PASS\n' "$step" "$step"; done)
}

p21_cases_passed() {
    local dir=$1
    grep -Fxq 'p21_loopback_ports=pass' "$dir/device.log" &&
        grep -Fxq 'p21_process_stop=pass' "$dir/device.log" &&
        focus_case_passed "$dir" p21-once P21_ALARM_ONCE_HANDOFF P21_FOREGROUND_SERVICE P21_ONCE_OWN_ROOM_AND_WAKE \
            P21_NOTICE_TEXT_AND_TARGET P21_REPLAY_REJECTED &&
        focus_case_passed "$dir" p21-reopen P21_DISTINCT_PROCESS P21_REOPENED_ROOM_HISTORY_WAKE &&
        focus_case_passed "$dir" p21-daily P21_EDIT_CANCEL_STALE_REJECTED P21_COST_VETO_WITHOUT_POST_OR_QUEUE \
            P21_DAILY_REARM_DELIVERS_GOAL &&
        focus_case_passed "$dir" p21-stop P21_LOCAL_WRONG_TURN_STOP_REFUSED P21_LOCAL_QUEUE_WAITS_FOR_ALARM \
            P21_HUB_SOCKET_STOP_ISOLATED P21_QUEUE_STOP_KEEPS_OWN_HISTORY
}

p21_receipt_passed() {
    local dir=$1 app_sha=$2 probe_sha=$3
    [[ -f $dir/p21-receipt.txt && ! -L $dir/p21-receipt.txt ]] &&
        cmp -s -- "$dir/p21-receipt.txt" <(printf 'p21=4/4; app_sha256=%s; probe_sha256=%s\n' "$app_sha" "$probe_sha") &&
        p21_cases_passed "$dir"
}

# MainActivity is a separate proof. Direct alarm/Room instrumentation or
# a screenshot by itself cannot satisfy any of these user journeys.
p21_ui_cases_passed() {
    local dir=$1 image
    grep -Fxq 'p21_ui_process_stop=pass' "$dir/device.log" &&
        grep -Fxq 'p21_ui_loopback_ports=pass' "$dir/device.log" &&
        focus_case_passed "$dir" p21-ui-write P21_UI_REMINDERS_SAVED P21_UI_CANCELLED_IN_AGENDA \
            P21_UI_ALARM_WITHOUT_ACTIVITY P21_UI_NOTICE_AUTHORIZED P21_UI_HISTORY_OPENS_CHAT &&
        focus_case_passed "$dir" p21-ui-reopen P21_UI_DISTINCT_PROCESS P21_UI_AGENDA_AFTER_RESTART \
            P21_UI_NO_DUPLICATE_AFTER_REPLAY &&
        focus_case_passed "$dir" p21-ui-denied P21_UI_NOTIFICATION_DENIED P21_UI_ALARM_WITHOUT_NOTICE \
            P21_UI_DENIED_HISTORY_OPENS_CHAT || return 1
    for image in p21-ui-{agenda,chat,reopened,denied}.png; do
        [[ -s $dir/$image && ! -L $dir/$image ]] && grep -Fxq "validated=$image" "$dir/device.log" || return 1
    done
}

p21_ui_receipt_passed() {
    local dir=$1 app_sha=$2 probe_sha=$3
    [[ -f $dir/p21-ui-receipt.txt && ! -L $dir/p21-ui-receipt.txt ]] &&
        cmp -s -- "$dir/p21-ui-receipt.txt" <(printf 'p21_ui=3/3; app_sha256=%s; probe_sha256=%s\n' "$app_sha" "$probe_sha") &&
        p21_ui_cases_passed "$dir"
}

# Persistent Hub Stop is not the legacy stop {call} from P21.
hub_turn_cases_passed() {
    local dir=$1
    grep -Fxq 'hub_turn_process_stop=pass' "$dir/device.log" &&
        grep -Fxq 'hub_turn_loopback_ports=pass' "$dir/device.log" &&
        focus_case_passed "$dir" hub-turn-write HUB_TURN_SEEDED_HISTORY HUB_TURN_PREPARE_VETO \
            HUB_TURN_IN_FLIGHT_SCOPE HUB_TURN_IN_FLIGHT_STOP &&
        focus_case_passed "$dir" hub-turn-reopen HUB_TURN_DISTINCT_PROCESS HUB_TURN_REOPENED_JOURNAL \
            HUB_TURN_DEDUP_ZERO_POSTS
}

hub_turn_receipt_passed() {
    local dir=$1 app_sha=$2 probe_sha=$3
    [[ -f $dir/hub-turn-stop-receipt.txt && ! -L $dir/hub-turn-stop-receipt.txt ]] &&
        cmp -s -- "$dir/hub-turn-stop-receipt.txt" <(printf 'hub_turn_stop=2/2; app_sha256=%s; probe_sha256=%s\n' "$app_sha" "$probe_sha") &&
        hub_turn_cases_passed "$dir"
}

stage_passed() {
    local candidate=$1 clean=$2 focus=$3 source=$4 app_sha probe_sha size name
    local app=ai.tama.assistant.tamav2test
    local clean_receipts="$clean/tama-integration-evidence" focus_receipts="$focus/tama-reference-evidence"
    [[ -n $clean && -n $focus && $clean != "$focus" && $source =~ ^[0-9a-f]{40}$ &&
       -s $candidate/candidate.txt && -s $candidate/cert.sha && -s $candidate/source.sha ]] || return 1
    [[ $(<"$candidate/source.sha") == "$source" && $(<"$candidate/cert.sha") =~ ^[a-f0-9]{64}$ ]] || return 1
    app_sha=$(sed -n 's/^apk_sha256=//p' "$candidate/candidate.txt")
    probe_sha=$(sed -n 's/^probe_sha256=//p' "$candidate/candidate.txt")
    size=$(sed -n 's/^size=//p' "$candidate/candidate.txt")
    [[ $app_sha =~ ^[0-9a-f]{64}$ && $probe_sha =~ ^[0-9a-f]{64}$ && $size =~ ^[0-9]+$ ]] || return 1
    [[ $(sha256sum < "$candidate/candidate.apk") == "$app_sha  -" &&
       $(sha256sum < "$candidate/guest-androidTest.apk") == "$probe_sha  -" &&
       $(stat -c %s -- "$candidate/candidate.apk") == "$size" ]] || return 1
    handoff_receipt_matches "$candidate" "$clean_receipts" clean35 0 "$source" "$app_sha" "$probe_sha" &&
        handoff_receipt_matches "$candidate" "$focus/tama-integration-evidence" focus35 0 "$source" "$app_sha" "$probe_sha" || return 1
    clean_receipt_passed "$clean_receipts" 35 "$app_sha" "$probe_sha" "$size" &&
        grep -Fxq 'LOOPBACK_STREAM_PARTIAL PASS' "$clean_receipts/clean-api35.txt" &&
        grep -Fxq 'LOOPBACK_403_PREVIOUS_REPLY_UNCHANGED PASS' "$clean_receipts/clean-api35.txt" || return 1
    grep -Fxq "source=$source" "$focus_receipts/device.log" &&
        grep -Fxq "installed=$app sha256=$app_sha" "$focus_receipts/device.log" &&
        grep -Fxq "installed=$app.test sha256=$probe_sha" "$focus_receipts/device.log" &&
        grep -Fxq 'translated_launcher=pass; command_exit=0' "$focus_receipts/device.log" &&
        grep -Fxq 'egress_fence_after_tests=pass' "$focus_receipts/device.log" &&
        grep -Fxq 'app_crash_anr_markers=0' "$focus_receipts/device.log" &&
        grep -Fxq "browser=10/10; editor=2/2; habitat=3/3; provider=8/8; sha256=$app_sha" "$focus_receipts/functional-receipt.txt" || return 1
    for name in poco-bootstrap provider-{401,402,403,404,429-retry,429-stop,cost,cost-retry} \
        browser-{loopback,anime,http-error,history,public,empty,redirect,timeout,stop,tab} \
        reference-{gallery,refusals} pip-{pack,pause,reduced}; do
        grep -Fxq "$name PASS (AndroidJUnitRunner, 1 test)" "$focus_receipts/$name.log" || return 1
        if [[ $name != poco-bootstrap ]]; then
            grep -Eq '^[A-Z0-9_]{2,40} PASS$' "$focus_receipts/$name-steps.log" &&
                ! grep -q ' FAIL$' "$focus_receipts/$name-steps.log" || return 1
        fi
    done
    # An unrelated success cannot replace the UI+Room stages of a refusal or
    # the actual retry/Stop/cost outcome of the selected provider case.
    local code marker
    for code in 401 402 403 404; do
        for marker in CARD DETAILS ROOM_AND_COUNT; do
            grep -Fxq "HTTP_${code}_${marker} PASS" "$focus_receipts/provider-$code-steps.log" || return 1
        done
    done
    grep -Fxq 'REOPENED_PRIOR_REPLY_CLEAN PASS' "$focus_receipts/provider-403-steps.log" &&
        grep -Fxq 'RATE_LIMIT_ONE_BOUNDED_RETRY PASS' "$focus_receipts/provider-429-retry-steps.log" &&
        grep -Fxq 'RATE_LIMIT_STOP_BEFORE_REDISPATCH PASS' "$focus_receipts/provider-429-stop-steps.log" &&
        grep -Fxq 'COST_VETO_ZERO_POSTS PASS' "$focus_receipts/provider-cost-steps.log" &&
        grep -Fxq 'COST_VETO_BEFORE_REDISPATCH PASS' "$focus_receipts/provider-cost-retry-steps.log" &&
        p21_receipt_passed "$focus_receipts" "$app_sha" "$probe_sha" &&
        p21_ui_receipt_passed "$focus_receipts" "$app_sha" "$probe_sha" &&
        hub_turn_receipt_passed "$focus_receipts" "$app_sha" "$probe_sha"
}

# Used only after the full API 35 gate, with the same candidate.
stage_api26_outcome() {
    local candidate=$1 run=$2 status=$3 source=$4 app_sha probe_sha size
    local dir="$run/tama-integration-evidence"
    [[ -n $run && ( $status == 0 || $status == 3 ) ]] || return 1
    app_sha=$(sed -n 's/^apk_sha256=//p' "$candidate/candidate.txt")
    probe_sha=$(sed -n 's/^probe_sha256=//p' "$candidate/candidate.txt")
    size=$(sed -n 's/^size=//p' "$candidate/candidate.txt")
    handoff_receipt_matches "$candidate" "$dir" api26 "$status" "$source" "$app_sha" "$probe_sha" &&
        grep -Fxq 'android_api=26' "$dir/api26.txt" &&
        grep -Fxq "candidate_sha256=$app_sha" "$dir/api26.txt" || return 1
    if [[ $status == 0 ]]; then
        grep -Fxq 'result=clean_pass' "$dir/api26.txt" &&
            clean_receipt_passed "$dir" 26 "$app_sha" "$probe_sha" "$size" || return 1
        echo PASS
    elif grep -Fxq 'result=blocked_no_arm64_translation_install_not_attempted' "$dir/api26.txt"; then
        echo NOT_RUN_NO_ARM64_BRIDGE
    elif grep -Fxq 'result=blocked_no_official_image_install_not_attempted' "$dir/api26.txt"; then
        echo NOT_RUN_NO_PREPARED_OFFICIAL_IMAGE
    else
        return 1
    fi
}

record() {
    printf '%s\n' "$1" | tee -a "$TAMA_QA_SUMMARY"
}

print_receipts() {
    local directory=$1 label=$2 file name
    printf '\n#### %s\n\n```text\n' "$label" >> "$TAMA_QA_SUMMARY"
    for file in "$directory"/tama-integration-evidence/{handoff-status,smoke-api35,clean-api35,clean-probe-api35,reopen-api35,api26,smoke-api26,clean-api26,clean-probe-api26,reopen-api26}.txt \
        "$directory"/tama-reference-boot.log "$directory"/tama-android-26-boot.log \
        "$directory"/tama-reference-evidence/{device.log,functional-receipt.txt,p21-receipt.txt,p21-ui-receipt.txt,p21-*.log,hub-turn-stop-receipt.txt,hub-turn-*.log,poco-bootstrap.log,provider-*.log,browser-*.log,reference-*.log,pip-*.log}; do
        [[ -f $file && ! -L $file && $(stat -c %s -- "$file") -le 16384 ]] || continue
        name=${file##*/}
        printf '%s:\n' "$name" >> "$TAMA_QA_SUMMARY"
        # These are allowlisted receipts from the guest scripts, not raw logs.
        tee -a "$TAMA_QA_SUMMARY" < "$file"
    done
    printf '```\n' >> "$TAMA_QA_SUMMARY"
}

# Accept exactly one directory emitted by the handoff, under the expected private root.
read_directory() {
    local key=$1 log=$2 parent=$3 pattern=$4 dir
    local -a paths
    mapfile -t paths < <(sed -n "s/^$key=//p" "$log")
    [[ ${#paths[@]} == 1 ]] || return 1
    dir=${paths[0]}
    [[ -d $dir && ! -L $dir && -O $dir && $(stat -c %a -- "$dir") == 700 &&
       $(realpath -e -- "$dir") == "$dir" && ${dir%/*} == "$parent" && ${dir##*/} == $pattern ]] || return 1
    printf '%s\n' "$dir"
}

run_logged() {
    local file=$1
    shift
    local -a result
    ("$@") 2>&1 | tee "$file" && return 0
    result=("${PIPESTATUS[@]}")
    if [[ ${result[0]} == 0 ]]; then return 1; fi
    return "${result[0]}"
}
