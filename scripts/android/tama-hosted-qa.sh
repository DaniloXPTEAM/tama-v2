#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# QA receipts and experimental download gate, never a release or upgrade.
set +x
set -euo pipefail
umask 077

run_android_qa() (
    cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.."
    . scripts/android/tama-handoff-context.sh
    . scripts/android/tama-qa-evidence.sh
    tama_handoff_hosted_context && tama_handoff_context || exit 3
    [[ -d ${RUNNER_TEMP:?} && -w ${GITHUB_STEP_SUMMARY:?} && -w ${GITHUB_OUTPUT:?} ]]
    TAMA_QA_SUMMARY=$GITHUB_STEP_SUMMARY
    local qa=scripts/android/tama-integration-handoff.sh candidate run_dir clean='' focus='' phase
    local status app_sha limit api26='NOT_RUN_NO_PREPARED_OFFICIAL_IMAGE' failed=0
    local artifact="$RUNNER_TEMP/tama-qa-experimental"
    [[ ! -e $artifact ]]
    work=$(mktemp -d "$(realpath -e -- "$RUNNER_TEMP")/tama-android-qa.XXXXXX")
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
        run_dir=$(read_directory private_run_dir "$work/api26.log" "$candidate" 'run.*') || run_dir=''
        if [[ -n $run_dir ]]; then print_receipts "$run_dir" api26; fi
        api26=$(stage_api26_outcome "$candidate" "$run_dir" "$status" "$GITHUB_SHA") || {
            record "API 26 compatibilidade interrompida (exit $status); sem download."
            exit 1
        }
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
    cp -- "$focus"/tama-reference-evidence/{device.log,functional-receipt.txt,p21-receipt.txt,p21-ui-receipt.txt,p21-*.log,hub-turn-stop-receipt.txt,hub-turn-*.log,p21-ui-agenda.png,p21-ui-chat.png,p21-ui-reopened.png,p21-ui-denied.png,poco-bootstrap.log,provider-*.log,browser-*.log,reference-*.log,pip-*.log} "$artifact/evidence/"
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
