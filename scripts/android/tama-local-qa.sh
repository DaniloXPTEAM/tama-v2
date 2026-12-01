#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Full Android Test QA in an authorized disposable Linux VM, without Actions.
set +x
set -euo pipefail
umask 077

usage() {
    cat <<'EOF'
Usage: bash scripts/android/tama-local-qa.sh run SOURCE_SHA [SEALED_BUILD_DIR]

Build once and run clean35 and the full focus35. To repeat them without
recompiling, pass the sealed build directory in the original build checkout.
API 26 runs only with a prepared official image and checks ABI before install.
No upload. Results and APKs stay private on the VM. See TAMA_V2_HANDOFF_ANDROID_QA.md.
0 = required QA passed, 1 = test/audit failure, 2 = usage, 3 = prerequisite.
EOF
}

blocked() { printf 'blocked=%s\n' "$1" >&2; exit 3; }

if [[ $# == 1 && ( $1 == --help || $1 == -h ) ]]; then usage; exit 0; fi
if [[ $# -lt 2 || $# -gt 3 || $1 != run || ! $2 =~ ^[a-f0-9]{40}$ ]]; then usage >&2; exit 2; fi
cd -P -- "$(dirname -- "${BASH_SOURCE[0]}")/../.."
. scripts/android/tama-handoff-context.sh
. scripts/android/tama-qa-evidence.sh
[[ -z ${TAMA_HOSTED_INTEGRATION_QA:-} ]] || blocked local_execution_only
tama_handoff_context
source_sha=$2
[[ $(git rev-parse --verify HEAD) == "$source_sha" ]] || blocked source_mismatch
source_tree=$(git rev-parse --verify 'HEAD^{tree}') || blocked source_unreadable
changes=$(git status --porcelain --untracked-files=normal --ignore-submodules=none) || blocked source_unreadable
[[ -z $changes ]] || blocked dirty_checkout

# Only check existing localhost listener ports, without talking to ADB.
tama_handoff_empty_adb_ports
base=$(realpath -e -- "${TMPDIR:-/tmp}") || blocked scratch_missing
[[ -d $base && -w $base && $base != "$PWD" && $base != "$PWD/"* ]] || blocked scratch_must_be_outside_checkout
private=$(mktemp -d "$base/tama-qa-local.XXXXXX")
export TMPDIR="$private"
TAMA_QA_SUMMARY="$private/recibos.md"
result="$private/resultado.txt"
: > "$TAMA_QA_SUMMARY"
printf 'source=%s\ntree=%s\nexecutor=local_disposable_vm\nsecurity_release=BLOCKED\napk_delivery=NOT_PERFORMED\n' \
    "$source_sha" "$source_tree" > "$result"
printf 'private_result_dir=%s\n' "$private"
finish() {
    printf 'api35=%s\napi26=%s\nexit=%s\n' "$1" "$2" "$3" >> "$result"
    printf 'android_api35=%s; api26=%s; exit=%s\n' "$1" "$2" "$3"
    exit "$3"
}
qa=scripts/android/tama-integration-handoff.sh

if [[ $# == 2 ]]; then
    if [[ $(uname -s) != Linux || $(uname -m) != x86_64 ]]; then
        echo 'blocked=local_native_build_needs_linux_x86_64' | tee -a "$result" >&2
        finish NOT_RUN NOT_RUN 3
    fi
    status=0
    run_logged "$private/preflight.log" bash "$qa" preflight all || status=$?
    printf 'preflight_exit=%s\n' "$status" >> "$result"
    if [[ $status != 0 ]]; then
        [[ $status == 3 ]] || status=1
        finish NOT_RUN NOT_RUN "$status"
    fi
    run_logged "$private/build.log" timeout -k 20s 50m bash "$qa" build || status=$?
    candidate=$(read_directory private_build_dir "$private/build.log" "$private" 'tama-handoff-qa.*') || candidate=''
    printf 'build_exit=%s\n' "$status" >> "$result"
    if [[ $status != 0 || -z $candidate ]]; then
        if [[ -n $candidate && -s $candidate/build.private.log ]]; then
            python3 scripts/android/summarize-build-failure.py "$candidate/build.private.log" "$status" |
                tee -a "$TAMA_QA_SUMMARY" || true
        fi
        [[ $status == 3 ]] || status=1
        finish NOT_RUN NOT_RUN "$status"
    fi
else
    candidate=$(realpath -e -- "$3") || candidate=''
    printf 'build=reused_without_recompiling\n' >> "$result"
    printf 'private_build_dir=%s\n' "$candidate"
fi
if [[ ! -d $candidate || ! -O $candidate || $(stat -c '%a' -- "$candidate") != 700 ||
      ! -f $candidate/source.sha || -L $candidate/source.sha || $(<"$candidate/source.sha") != "$source_sha" ]]; then
    echo 'blocked=sealed_source_mismatch' | tee -a "$result" >&2
    finish NOT_RUN NOT_RUN 3
fi

# The handoff audits the same sealed pair again before each fresh guest.
# No provider-only or legacy APK receipts can satisfy the full gate.
run_phase() {
    local phase=$1 limit=$2
    phase_exit=0
    run_logged "$private/$phase.log" timeout -k 20s "$limit" bash "$qa" run "$candidate" "$phase" || phase_exit=$?
    phase_dir=$(read_directory private_run_dir "$private/$phase.log" "$candidate" 'run.*') || phase_dir=''
    printf '%s_exit=%s\n' "$phase" "$phase_exit" >> "$result"
    if [[ -n $phase_dir ]]; then
        print_receipts "$phase_dir" "$phase"
    elif [[ $phase_exit == 0 ]]; then
        printf '%s_receipts=MISSING\n' "$phase" >> "$result"
        phase_exit=1
    fi
}
run_phase clean35 22m
clean_dir=$phase_dir
clean_exit=$phase_exit
if [[ $clean_exit == 3 ]]; then finish NOT_RUN NOT_RUN 3; fi
run_phase focus35 56m
focus_dir=$phase_dir
focus_exit=$phase_exit
if [[ $clean_exit != 0 || ( $focus_exit != 0 && $focus_exit != 3 ) ]]; then finish INCOMPLETE NOT_RUN 1; fi
if [[ $focus_exit == 3 ]]; then finish INCOMPLETE NOT_RUN 3; fi
if ! stage_passed "$candidate" "$clean_dir" "$focus_dir" "$source_sha"; then
    echo 'receipt_gate=FAIL' >> "$result"
    finish INCOMPLETE NOT_RUN 1
fi
# Keep only the allowlisted P21 pictures beside the sanitized local summary.
# This does not copy or deliver either APK, and never includes raw UI dumps.
mkdir -- "$private/p21-ui"
for image in p21-ui-{agenda,chat,reopened,denied}.png; do
    cp -- "$focus_dir/tama-reference-evidence/$image" "$private/p21-ui/$image"
done
printf 'receipt_gate=PASS\np21=4/4\np21_mainactivity=3/3\nhub_turn_stop=2/2\n' >> "$result"
grep -xE '^(apk_sha256|probe_sha256)=[a-f0-9]{64}$|^size=[0-9]+$' "$candidate/candidate.txt" >> "$result"
printf 'certificate_sha256=%s\n' "$(<"$candidate/cert.sha")" >> "$result"
cp -- "$candidate/candidate.txt" "$private/candidato.txt"
api26=NOT_RUN_NO_PREPARED_OFFICIAL_IMAGE
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
case "$(uname -m)" in
    x86_64) image=x86_64 ;;
    aarch64) image=arm64-v8a ;;
    *) image=unsupported ;;
esac
if [[ -n $sdk && -s $sdk/system-images/android-26/google_apis/$image/system.img ]]; then
    run_phase api26 22m
    if ! api26=$(stage_api26_outcome "$candidate" "$phase_dir" "$phase_exit" "$source_sha"); then
        [[ $phase_exit == 3 ]] || phase_exit=1
        finish PASS INCOMPLETE "$phase_exit"
    fi
fi
finish PASS "$api26" 0
