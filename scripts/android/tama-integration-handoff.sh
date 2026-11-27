#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Local Android Test QA, never private signing, distribution or a phone attach.
set +x
set -euo pipefail
umask 077
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.."
. scripts/android/tama-handoff-context.sh

usage() {
    cat <<'EOF'
Usage:
  bash scripts/android/tama-integration-handoff.sh preflight [build|guest|all]
  bash scripts/android/tama-integration-handoff.sh build
  bash scripts/android/tama-integration-handoff.sh run BUILD_DIR [clean35|focus35|api26|all]
  bash scripts/android/tama-integration-handoff.sh run BUILD_DIR focus35 PROVIDER_CASE

Linux disposable VM with official Android SDK, no other ADB/emulator and no credentials.
Build creates a private directory with a non-deliverable arm64 APK and its separate probe.
Run audits that same pair and starts fresh AVDs. 0 = requested checks passed, 1 = failed,
2 = usage, 3 = missing prerequisite. See docs/TAMA_V2_HANDOFF_ANDROID_QA.md.
EOF
}
blocked() { printf 'blocked=%s\n' "$1" >&2; exit 3; }
[[ $# -gt 0 ]] || { usage; exit 2; }
case "$1" in
    -h|--help) usage; exit 0 ;;
    preflight) [[ $# -le 2 && ${2:-all} =~ ^(build|guest|all)$ ]] || { usage; exit 2; } ;;
    build) [[ $# -eq 1 ]] || { usage; exit 2; } ;;
    run)
        [[ $# -ge 2 && $# -le 4 && ${3:-all} =~ ^(clean35|focus35|api26|all)$ ]] || { usage; exit 2; }
        if [[ $# == 4 ]]; then
            [[ $3 == focus35 ]] && tama_handoff_valid_provider_case "$4" || { usage; exit 2; }
        fi
        ;;
    *) usage; exit 2 ;;
esac
tama_handoff_context

export ANDROID_HOME=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
[[ -z $ANDROID_HOME || -z ${ANDROID_SDK_ROOT:-} || $ANDROID_HOME == "$ANDROID_SDK_ROOT" ]] || blocked conflicting_android_sdk_paths
[[ -z $ANDROID_HOME || $ANDROID_HOME == /* ]] || blocked nonabsolute_android_sdk_path
export ANDROID_SDK_ROOT=$ANDROID_HOME
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
if [[ -n $ANDROID_HOME ]]; then
    export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
fi
if [[ -n ${JAVA_HOME:-} ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
readonly tools="$ANDROID_HOME/build-tools/35.0.0"
case "$(uname -m)" in
    x86_64) export TAMA_LOCAL_QA_ARCH=x86_64 ;;
    aarch64) export TAMA_LOCAL_QA_ARCH=arm64-v8a ;;
    *) export TAMA_LOCAL_QA_ARCH=unsupported ;;
esac

preflight() {
    local scope="$1" status=0 tool available minimum java_info image
    need() {
        local label=$1; shift
        if "$@"; then printf '%s=ready\n' "$label"; else printf '%s=missing\n' "$label"; status=3; fi
    }
    need linux test "$(uname -s)" = Linux
    need host_abi test "$TAMA_LOCAL_QA_ARCH" != unsupported
    for tool in git timeout realpath sha256sum stat cmp java; do
        if command -v "$tool" >/dev/null; then printf '%s=ready\n' "$tool"; else printf '%s=missing\n' "$tool"; status=3; fi
    done
    need python_3_11 python3 -c 'import sys; raise SystemExit(sys.version_info < (3,11))'
    need android_sdk test -n "$ANDROID_HOME"
    need aapt test -x "$tools/aapt"
    need apksigner test -x "$tools/apksigner"
    if [[ $scope != guest ]]; then
        java_info=$(java -version 2>&1 || true)
        if [[ $java_info =~ version\ \"21[.\"] ]]; then echo java_21=ready; else echo java_21=missing; status=3; fi
        for tool in javac go keytool make tar curl; do
            if command -v "$tool" >/dev/null; then printf '%s=ready\n' "$tool"; else printf '%s=missing\n' "$tool"; status=3; fi
        done
        need platform_36 test -r "$ANDROID_HOME/platforms/android-36/android.jar"
        need ndk_r27c test -r "$ANDROID_NDK_HOME/source.properties"
        need cmake_3_22_1 test -x "$ANDROID_HOME/cmake/3.22.1/bin/cmake"
    fi
    if [[ $scope != build ]]; then
        need sdk_adb test -x "$ANDROID_HOME/platform-tools/adb"
        need sdk_avdmanager test -x "$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager"
        need sdk_emulator test -x "$ANDROID_HOME/emulator/emulator"
        need kvm_character_device test -c /dev/kvm
        need kvm_readable test -r /dev/kvm
        need kvm_writable test -w /dev/kvm
        if [[ -c /dev/kvm && -r /dev/kvm && -w /dev/kvm && -x $ANDROID_HOME/emulator/emulator ]]; then
            if timeout 12 "$ANDROID_HOME/emulator/emulator" -accel-check >/dev/null 2>&1; then
                echo kvm_acceleration=ready
            else
                echo kvm_acceleration=missing; status=3
            fi
        fi
        for image in 35 26; do
            if [[ -f $ANDROID_HOME/system-images/android-$image/google_apis/$TAMA_LOCAL_QA_ARCH/system.img ]]; then
                printf 'api%s_image=ready\n' "$image"
            else
                printf 'api%s_image=missing\n' "$image"
                if [[ $image == 35 && ${requested:-all} != api26 ]]; then status=3; fi
            fi
        done
    fi
    minimum=10
    [[ $scope == guest ]] || minimum=25
    available=$(df -PB1 "${TMPDIR:-/tmp}" | awk 'NR==2 {print $4}')
    printf 'scratch_free_bytes=%s\n' "$available"
    need "scratch_${minimum}GiB" test "$available" -ge "$((minimum * 1024**3))"
    if [[ $scope != guest ]]; then
        available=$(df -PB1 . | awk 'NR==2 {print $4}')
        printf 'checkout_free_bytes=%s\n' "$available"
        need checkout_25GiB test "$available" -ge "$((25 * 1024**3))"
    fi
    available=$(awk '$1=="MemTotal:" {print $2}' /proc/meminfo)
    printf 'host_mem_kib=%s\n' "$available"
    # Runner-class memory, not a promise that a VM/cgroup can allocate it.
    need host_7GiB test "$available" -ge "$((7 * 1024**2))"
    printf 'preflight_exit=%s\n' "$status"
    return "$status"
}

if [[ $1 == preflight ]]; then
    preflight "${2:-all}"
    exit 0
fi

require_pinned_tree() {
    local changes
    changes=$(git status --porcelain --untracked-files=normal --ignore-submodules=none) || blocked unreadable_checkout
    [[ -z $changes ]] || blocked dirty_checkout
    export TAMA_LOCAL_QA_SOURCE
    TAMA_LOCAL_QA_SOURCE=$(git rev-parse --verify HEAD) || blocked unpinned_checkout
    [[ $TAMA_LOCAL_QA_SOURCE =~ ^[a-f0-9]{40}$ ]] || blocked unpinned_checkout
}

# Never source a manifest from an earlier build. Treat all fields as data.
audit_candidate() {
    python3 scripts/android/verify-poco-evaluation.py --build-tools "$tools" \
        --source "$TAMA_LOCAL_QA_SOURCE" --edition 9 --local-qa-cert "$cert" \
        "$stage/candidate.apk" "$stage/guest-androidTest.apk"
}

if [[ $1 == build ]]; then
    require_pinned_tree
    tama_handoff_build_inputs
    preflight build
    stage=$(mktemp -d "${TMPDIR:-/tmp}/tama-handoff-qa.XXXXXX")
    printf 'private_build_dir=%s\nsource=%s\n' "$stage" "$TAMA_LOCAL_QA_SOURCE"
    key_dir=$(mktemp -d "$stage/key.XXXXXX")
    trap 'rm -f -- "$key_dir/disposable.jks"; rmdir -- "$key_dir"' EXIT
    trap 'exit 143' TERM INT
    export TAMA_LOCAL_QA_STORE="$key_dir/disposable.jks"
    # Same well-known parameters as Android debug signing; the generated key is never reused.
    keytool -genkeypair -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 180 \
        -dname 'CN=Tama Disposable QA' -keystore "$TAMA_LOCAL_QA_STORE" -storetype JKS \
        -storepass android -keypass android -noprompt > "$stage/build.private.log" 2>&1
    cert=$(keytool -exportcert -alias androiddebugkey -keystore "$TAMA_LOCAL_QA_STORE" \
        -storetype JKS -storepass android | sha256sum | cut -d' ' -f1)
    export GOROOT="$(go env GOROOT)" GOPATH="$(go env GOPATH)"
    export PATH="$GOPATH/bin:$PATH"
    if ! bash scripts/android/build-natives.sh >> "$stage/build.private.log" 2>&1; then
        echo 'result=native_build_failed; see build.private.log locally' >&2; exit 1
    fi
    (
        cd android/src/android
        timeout 2400 ./gradlew :app:assembleTamaTest :app:assembleTamaTestAndroidTest \
            -Pnm.abi=arm64-v8a -PtamaLocalIntegrationQa=true --max-workers=1 --console=plain \
            --no-daemon --no-build-cache --no-configuration-cache \
            '-Dorg.gradle.jvmargs=-Xmx4608m -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8' \
            -Pkotlin.compiler.execution.strategy=in-process -Pkotlin.incremental=false
    ) >> "$stage/build.private.log" 2>&1 || { echo 'result=gradle_failed; see build.private.log locally' >&2; exit 1; }
    changes=$(git status --porcelain --untracked-files=normal --ignore-submodules=none) || blocked unreadable_checkout_after_build
    [[ $(git rev-parse HEAD) == "$TAMA_LOCAL_QA_SOURCE" && -z $changes ]] || blocked tree_changed_during_build
    out=android/src/android/app/build/outputs/apk
    shopt -s nullglob
    probes=("$out"/androidTest/tamaTest/*.apk)
    [[ ${#probes[@]} == 1 ]] || { echo 'result=unexpected_probe_output' >&2; exit 1; }
    install -m 0600 -- "$out/tamaTest/app-tamaTest.apk" "$stage/candidate.apk"
    install -m 0600 -- "${probes[0]}" "$stage/guest-androidTest.apk"
    audit_candidate > "$stage/candidate.pending"
    mv -- "$stage/candidate.pending" "$stage/candidate.txt"
    printf '%s\n' "$TAMA_LOCAL_QA_SOURCE" > "$stage/source.sha"
    printf '%s\n' "$cert" > "$stage/cert.sha"
    git submodule status -- android/deps/proot | sed -E 's/ \([^)]*\)$//' > "$stage/native-source.txt"
    sha256sum -- android/src/android/app/src/main/assets/{alpine-minirootfs.tar.gz,proot-aarch64} \
        android/src/android/app/libs/rclone.aar >> "$stage/native-source.txt"
    cat "$stage/candidate.txt"
    printf 'result=built_and_audited_only; android=NOT_RUN; delivery=forbidden\n'
    exit 0
fi

requested=${3:-all}
provider_focus=${4:-}
preflight guest
require_pinned_tree
stage=$(realpath -e -- "$2") || blocked missing_build_directory
[[ -d $stage && -O $stage && $(stat -c '%a' "$stage") == 700 ]] || blocked nonprivate_build_directory
for name in source.sha cert.sha candidate.txt candidate.apk guest-androidTest.apk; do
    [[ -f $stage/$name && ! -L $stage/$name && -O $stage/$name && $(stat -c '%a' "$stage/$name") == 600 ]] || blocked missing_or_nonprivate_candidate_file
done
[[ $(<"$stage/source.sha") == "$TAMA_LOCAL_QA_SOURCE" ]] || blocked source_differs_from_candidate
cert=$(<"$stage/cert.sha")
[[ $cert =~ ^[a-f0-9]{64}$ ]] || blocked invalid_candidate_cert
export RUNNER_TEMP
RUNNER_TEMP=$(mktemp -d "$stage/run.XXXXXX")
printf 'private_run_dir=%s\n' "$RUNNER_TEMP"
mkdir -- "$RUNNER_TEMP/tama-integration-evidence"
audit_candidate > "$RUNNER_TEMP/tama-integration-evidence/candidate.txt"
cmp -s -- "$stage/candidate.txt" "$RUNNER_TEMP/tama-integration-evidence/candidate.txt" || blocked candidate_receipt_does_not_match
export TAMA_EVAL_APK="$stage/candidate.apk" TAMA_EVAL_PROBE="$stage/guest-androidTest.apk"
export TAMA_EVAL_SHA256 TAMA_LOCAL_QA_PROBE_SHA256
TAMA_EVAL_SHA256=$(sed -n 's/^apk_sha256=//p' "$stage/candidate.txt")
TAMA_LOCAL_QA_PROBE_SHA256=$(sed -n 's/^probe_sha256=//p' "$stage/candidate.txt")
tama_handoff_guest_context

summary="$RUNNER_TEMP/tama-integration-evidence/handoff-status.txt"
printf 'source=%s\napp_sha256=%s\nprobe_sha256=%s\ndelivery=forbidden\n' \
    "$TAMA_LOCAL_QA_SOURCE" "$TAMA_EVAL_SHA256" "$TAMA_LOCAL_QA_PROBE_SHA256" > "$summary"
[[ -z $provider_focus ]] || printf 'provider_case=%s\n' "$provider_focus" >> "$summary"
status=0
for phase in clean35 focus35 api26; do
    [[ $requested == all || $requested == "$phase" ]] || continue
    phase_exit=0
    case "$phase" in
        clean35) bash scripts/android/start-reference-guest.sh local-clean || phase_exit=$? ;;
        focus35) bash scripts/android/start-reference-guest.sh local-functional "$provider_focus" || phase_exit=$? ;;
        api26) bash scripts/android/start-reference-guest.sh local-api26 || phase_exit=$? ;;
    esac
    printf 'phase=%s exit=%s\n' "$phase" "$phase_exit" | tee -a "$summary"
    if [[ $phase_exit == 3 && $status == 0 ]]; then status=3
    elif [[ $phase_exit != 0 && $phase_exit != 3 ]]; then status=1; fi
done
printf 'scope=%s exit=%s\n' "$requested" "$status" | tee -a "$summary"
exit "$status"
