#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# QA receipts and experimental download gate, never a release or upgrade.
set +x
set -euo pipefail
umask 077

stage_passed() {
    local candidate=$1 clean=$2 focus=$3 source=$4 app_sha probe_sha size phase name
    local app=ai.tama.assistant.tamav2test
    local clean_receipts="$clean/tama-integration-evidence" focus_receipts="$focus/tama-reference-evidence"
    [[ $source =~ ^[0-9a-f]{40}$ && -s $candidate/candidate.txt && -s $candidate/cert.sha ]] || return 1
    [[ $(<"$candidate/source.sha") == "$source" ]] || return 1
    app_sha=$(sed -n 's/^apk_sha256=//p' "$candidate/candidate.txt")
    probe_sha=$(sed -n 's/^probe_sha256=//p' "$candidate/candidate.txt")
    size=$(sed -n 's/^size=//p' "$candidate/candidate.txt")
    [[ $app_sha =~ ^[0-9a-f]{64}$ && $probe_sha =~ ^[0-9a-f]{64}$ && $size =~ ^[0-9]+$ ]] || return 1
    [[ $(sha256sum < "$candidate/candidate.apk") == "$app_sha  -" &&
       $(sha256sum < "$candidate/guest-androidTest.apk") == "$probe_sha  -" &&
       $(stat -c %s -- "$candidate/candidate.apk") == "$size" ]] || return 1
    for phase in clean35 focus35; do
        local dir="$clean_receipts"
        if [[ $phase == focus35 ]]; then dir="$focus/tama-integration-evidence"; fi
        cmp -s -- "$candidate/candidate.txt" "$dir/candidate.txt" &&
            grep -Fxq "source=$source" "$dir/handoff-status.txt" &&
            grep -Fxq "app_sha256=$app_sha" "$dir/handoff-status.txt" &&
            grep -Fxq "probe_sha256=$probe_sha" "$dir/handoff-status.txt" &&
            grep -Fxq "phase=$phase exit=0" "$dir/handoff-status.txt" &&
            grep -Fxq "scope=$phase exit=0" "$dir/handoff-status.txt" || return 1
    done
    grep -Fxq "sha256=$app_sha bytes=$size primaryCpuAbi=arm64-v8a matches_seal=true" "$clean_receipts/smoke-api35.txt" &&
        grep -Fxq "launch=pass; junit=1/1; checkpoints=12/12; screen_samples=pass; app_crash_anr_markers=0; guest_egress=loopback-only; sha256=$app_sha" "$clean_receipts/smoke-api35.txt" &&
        grep -Fxq 'LOOPBACK_STREAM_PARTIAL PASS' "$clean_receipts/clean-api35.txt" &&
        grep -Fxq 'LOOPBACK_403_PREVIOUS_REPLY_UNCHANGED PASS' "$clean_receipts/clean-api35.txt" &&
        grep -Fxq "probe_sha256=$probe_sha; matches_seal=true" "$clean_receipts/clean-probe-api35.txt" &&
        grep -Fxq "api=35; process_stop=pass; room_stream_reopened=pass; habitat_care_reopened=pass; http_403_history_reopened=pass; sha256=$app_sha" "$clean_receipts/reopen-api35.txt" || return 1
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
}

record() {
    printf '%s\n' "$1" | tee -a "$GITHUB_STEP_SUMMARY"
}

print_receipts() {
    local directory=$1 label=$2 file name
    printf '\n#### %s\n\n```text\n' "$label" >> "$GITHUB_STEP_SUMMARY"
    for file in "$directory"/tama-integration-evidence/{handoff-status,smoke-api35,clean-api35,clean-probe-api35,reopen-api35,api26,smoke-api26,reopen-api26}.txt \
        "$directory"/tama-reference-boot.log "$directory"/tama-android-26-boot.log \
        "$directory"/tama-reference-evidence/{device.log,functional-receipt.txt,poco-bootstrap.log,provider-*.log,browser-*.log,reference-*.log,pip-*.log}; do
        [[ -f $file && ! -L $file && $(stat -c %s "$file") -le 16384 ]] || continue
        name=${file##*/}
        printf '%s:\n' "$name" >> "$GITHUB_STEP_SUMMARY"
        # These are allowlisted receipts from the guest scripts, not raw logs.
        tee -a "$GITHUB_STEP_SUMMARY" < "$file"
    done
    printf '```\n' >> "$GITHUB_STEP_SUMMARY"
}

# Accept exactly one directory emitted by the handoff, under the expected private root.
read_directory() {
    local key=$1 log=$2 parent=$3 pattern=$4 dir
    dir=$(sed -n "s/^$key=//p" "$log")
    [[ -d $dir && ! -L $dir && $(dirname -- "$dir") == "$parent" && ${dir##*/} == $pattern ]] || return 1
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

run_android_qa() (
    cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.."
    . scripts/android/tama-handoff-context.sh
    tama_handoff_hosted_context && tama_handoff_context || exit 3
    [[ -d ${RUNNER_TEMP:?} && -w ${GITHUB_STEP_SUMMARY:?} && -w ${GITHUB_OUTPUT:?} ]]
    local qa=scripts/android/tama-integration-handoff.sh candidate run_dir clean='' focus='' phase
    local status app_sha limit api26='NOT_RUN_NO_PREPARED_OFFICIAL_IMAGE' failed=0
    local artifact="$RUNNER_TEMP/tama-qa-experimental"
    [[ ! -e $artifact ]]
    work=$(mktemp -d "$RUNNER_TEMP/tama-android-qa.XXXXXX")
    # Own only the private scratch just created. The staged download, if any, is separate.
    trap 'rm -rf -- "$work"' EXIT
    trap 'exit 143' TERM INT
    export TMPDIR="$work" GRADLE_USER_HOME="$work/gradle"
    record "### Android Test QA, source \`$GITHUB_SHA\`"
    : "${ANDROID_HOME:?}"
    bash "$qa" preflight all | tee -a "$work/preflight.log" || {
        record 'Preflight bloqueado no executor; build/instalação Android não iniciados.'
        exit 3
    }
    status=0
    run_logged "$work/build.log" timeout -k 15s 45m bash "$qa" build || status=$?
    candidate=$(read_directory private_build_dir "$work/build.log" "$work" 'tama-handoff-qa.*') || candidate=''
    if [[ $status != 0 || -z $candidate ]]; then
        if [[ -n $candidate && -s $candidate/build.private.log ]]; then
            python3 scripts/android/summarize-build-failure.py "$candidate/build.private.log" "$status" || true
        fi
        record "Montagem/auditoria interrompida (exit $status); nenhum APK instalado."
        exit 1
    fi
    [[ -s $candidate/candidate.txt && $(<"$candidate/source.sha") == "$GITHUB_SHA" ]]
    printf '\n```text\n' >> "$GITHUB_STEP_SUMMARY"
    cat "$candidate/candidate.txt" "$candidate/native-source.txt" >> "$GITHUB_STEP_SUMMARY"
    printf '```\n' >> "$GITHUB_STEP_SUMMARY"
    # The two sealed files are outside Gradle outputs. No rebuild between guests.
    rm -rf -- android/src/android/app/build/{intermediates,outputs,tmp} "$GRADLE_USER_HOME"
    for phase in clean35 focus35; do
        status=0
        [[ $phase == clean35 ]] && limit=21m || limit=56m
        run_logged "$work/$phase.log" timeout -k 20s "$limit" bash "$qa" run "$candidate" "$phase" || status=$?
        record "$phase exit=$status"
        run_dir=$(read_directory private_run_dir "$work/$phase.log" "$candidate" 'run.*') || run_dir=''
        if [[ -n $run_dir ]]; then print_receipts "$run_dir" "$phase"; fi
        if [[ $status != 0 || -z $run_dir ]]; then failed=1; fi
        if [[ $phase == clean35 ]]; then clean=$run_dir; else focus=$run_dir; fi
    done
    if [[ $failed != 0 ]] || ! stage_passed "$candidate" "$clean" "$focus" "$GITHUB_SHA"; then
        record 'Android QA incompleta ou recibos não coincidem com o par selado. Sem APK para download.'
        exit 1
    fi
    # On this x86_64 runner API 26 is optional. Do not force arm64 or download an unknown image.
    if [[ -s $ANDROID_HOME/system-images/android-26/google_apis/x86_64/system.img ]]; then
        status=0
        run_logged "$work/api26.log" timeout -k 20s 21m bash "$qa" run "$candidate" api26 || status=$?
        run_dir=$(read_directory private_run_dir "$work/api26.log" "$candidate" 'run.*')
        print_receipts "$run_dir" api26
        if [[ $status == 0 ]]; then api26=PASS
        elif [[ $status == 3 ]] && grep -Fxq 'result=blocked_no_arm64_translation_install_not_attempted' \
            "$run_dir/tama-integration-evidence/api26.txt"; then api26=NOT_RUN_NO_ARM64_BRIDGE
        else record "API 26 compatibilidade interrompida (exit $status); sem download."; exit 1; fi
    fi
    record "Emulador API 35: clean35 e foco completo aprovados no mesmo par. API 26: $api26. Não é aceite de dispositivo físico ou release."

    mkdir -- "$artifact" "$artifact/evidence"
    local filename="TAMA_V2_Test_532_arm64_QA_${GITHUB_SHA:0:12}.apk" file
    install -m 600 -- "$candidate/candidate.apk" "$artifact/$filename"
    app_sha=$(sed -n 's/^apk_sha256=//p' "$candidate/candidate.txt")
    [[ $(sha256sum < "$artifact/$filename") == "$app_sha  -" ]]
    cp -- "$candidate"/{candidate.txt,native-source.txt,cert.sha,source.sha} "$artifact/evidence/"
    cp -- "$clean"/tama-integration-evidence/{handoff-status,smoke-api35,clean-api35,clean-probe-api35,reopen-api35}.txt "$artifact/evidence/"
    cp -- "$focus/tama-integration-evidence/handoff-status.txt" "$artifact/evidence/focus-status.txt"
    cp -- "$focus"/tama-reference-evidence/{device.log,functional-receipt.txt,poco-bootstrap.log,provider-*.log,browser-*.log,reference-*.log,pip-*.log} "$artifact/evidence/"
    for file in "$clean"/tama-integration-evidence/api35-{habitat,stream,reopened}.png; do
        if [[ -f $file ]]; then cp -- "$file" "$artifact/evidence/"; fi
    done
    printf 'api26=%s\n' "$api26" > "$artifact/evidence/compatibility.txt"
    printf '%s\n' 'APK experimental com certificado descartável. Não atualiza a .8-poco.' \
        'Somente para instalação limpa em ambiente descartável autorizado, não no POCO.' \
        'SECURITY_RELEASE=BLOCKED; não é release nem aceite de aparelho físico.' > "$artifact/LEIA.txt"
    (cd -- "$artifact" && sha256sum -- "$filename" > SHA256SUMS.txt)
    echo 'verified=true' >> "$GITHUB_OUTPUT"
)

if [[ ${BASH_SOURCE[0]} == "$0" ]]; then run_android_qa; fi
