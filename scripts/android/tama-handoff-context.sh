#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# This QA lane always rejects the private signer. Ordinary CI is not a QA host.
tama_handoff_hosted_context() {
    [[ ${TAMA_HOSTED_INTEGRATION_QA:-} == true && ${CI:-} == true && ${GITHUB_ACTIONS:-} == true &&
       ${GITHUB_EVENT_NAME:-} == push && ${RUNNER_ENVIRONMENT:-} == github-hosted &&
       ${GITHUB_REPOSITORY:-} == DaniloXPTEAM/tama-v2 && ${GITHUB_JOB:-} == android-guest &&
       ${GITHUB_REF:-} == refs/heads/arena/a4704b56-tama-v2 &&
       ${GITHUB_WORKFLOW_REF:-} == "DaniloXPTEAM/tama-v2/.github/workflows/tama-android-real-qa.yml@$GITHUB_REF" &&
       ${GITHUB_SHA:-} =~ ^[a-f0-9]{40}$ && ${GITHUB_WORKFLOW_SHA:-} == "$GITHUB_SHA" &&
       $(git rev-parse --verify HEAD) == "$GITHUB_SHA" ]]
}

tama_handoff_context() {
    local name
    local blocked_settings=(TAMA_TEST_KEYSTORE_FILE TAMA_TEST_KEYSTORE_BASE64 TAMA_TEST_STORE_PASSWORD
        TAMA_TEST_KEY_ALIAS TAMA_TEST_KEY_PASSWORD)
    if [[ -n ${TAMA_HOSTED_INTEGRATION_QA:-} ]]; then
        tama_handoff_hosted_context || { echo 'blocked=untrusted_hosted_qa_context' >&2; return 3; }
    else
        blocked_settings+=(CI GITHUB_ACTIONS GITHUB_WORKFLOW_REF RUNNER_ENVIRONMENT)
    fi
    for name in "${blocked_settings[@]}"; do
        if [[ -n ${!name:-} ]]; then
            printf 'blocked=local_only_or_signing_environment; setting=%s\n' "$name" >&2
            return 3
        fi
    done
    for name in android/keystore.properties android/src/android/keystore.properties \
        android/src/android/app/provider-customization.properties; do
        if [[ -e $name || -L $name ]]; then
            echo 'blocked=checkout_contains_private_android_configuration' >&2
            return 3
        fi
    done
}

# `build_proot.sh` consumes the vendored talloc sources in place. They are
# inputs, not stale build output. Check the directory itself (including files
# ignored by Git) and compare the actual bytes to the pinned tree.
tama_handoff_talloc_input() (
    local dir=android/deps/talloc path mode type sha name count=0
    [[ -d $dir && ! -L $dir ]] || return 1
    shopt -s nullglob dotglob
    for path in "$dir"/*; do
        case "$path" in
            "$dir"/talloc.c|"$dir"/talloc.h|"$dir"/replace.h) ;;
            *) return 1 ;;
        esac
        [[ -f $path && ! -L $path ]] || return 1
        read -r mode type sha name < <(git ls-tree HEAD -- "$path") || return 1
        [[ $mode == 100644 && $type == blob && $name == "$path" &&
           $(git hash-object --no-filters -- "$path") == "$sha" ]] || return 1
        count=$((count + 1))
    done
    [[ $count == 3 ]]
)

# QA builds require an already prepared submodule. In particular the local
# runner must not fall through to build-natives.sh's automatic remote checkout.
tama_handoff_build_inputs() {
    local proot=android/deps/proot gradle=android/src/android mode type pin name changes path
    if ! read -r mode type pin name < <(git ls-tree HEAD -- "$proot") ||
        [[ $mode != 160000 || $type != commit || $name != "$proot" ||
           $(git -C "$proot" rev-parse --verify HEAD 2>/dev/null) != "$pin" ]] ||
        [[ ! -f $proot/GNUmakefile && ! -f $proot/src/GNUmakefile ]]; then
        echo 'blocked=prepare_pinned_proot_before_build' >&2
        return 3
    fi
    # A clean tracked tree alone does not exclude ignored old object files or
    # native inputs that build-natives.sh would reuse. Refuse, never delete.
    changes=$(git -C "$proot" status --porcelain --untracked-files=all --ignored --ignore-submodules=none) || return 3
    if [[ -n $changes ]]; then
        echo 'blocked=proot_build_input_not_fresh' >&2
        return 3
    fi
    if [[ -e android/deps/talloc || -L android/deps/talloc ]] ||
        [[ -n $(git ls-tree HEAD -- android/deps/talloc) ]]; then
        tama_handoff_talloc_input || { echo 'blocked=noncanonical_vendor_talloc_input' >&2; return 3; }
    fi
    changes=$(git ls-files --others --ignored --exclude-standard -- "$gradle/app/src" "$gradle/app/libs") || return 3
    for path in android/deps/build/{proot-android,rclone} \
        "$gradle"/{local.properties,app/build,app/.cxx}; do
        if [[ -e $path || -L $path ]]; then
            echo 'blocked=preexisting_build_payload_use_fresh_checkout' >&2
            return 3
        fi
    done
    if [[ -n $changes ]]; then
        echo 'blocked=preexisting_build_payload_use_fresh_checkout' >&2
        return 3
    fi
}

tama_handoff_guest_context() {
    tama_handoff_context || return $?
    [[ ${TAMA_LOCAL_QA_SOURCE:-} =~ ^[a-f0-9]{40}$ && $(git rev-parse HEAD) == "$TAMA_LOCAL_QA_SOURCE" ]] || return 3
    [[ ${TAMA_LOCAL_QA_ARCH:-} == x86_64 || ${TAMA_LOCAL_QA_ARCH:-} == arm64-v8a ]] || return 3
    [[ -d ${RUNNER_TEMP:-} && -O $RUNNER_TEMP && $(stat -c '%a' "$RUNNER_TEMP") == 700 ]] || return 3
    [[ ${TAMA_EVAL_SHA256:-} =~ ^[a-f0-9]{64}$ && ${TAMA_LOCAL_QA_PROBE_SHA256:-} =~ ^[a-f0-9]{64}$ ]] || return 3
    [[ $(sha256sum -- "${TAMA_EVAL_APK:?}" | cut -d' ' -f1) == "$TAMA_EVAL_SHA256" &&
       $(sha256sum -- "${TAMA_EVAL_PROBE:?}" | cut -d' ' -f1) == "$TAMA_LOCAL_QA_PROBE_SHA256" ]] || return 3
    # `run` performs the full signature/payload audit. Also reject a historical or Normal
    # APK at the guest boundary if an operator calls a lower-level script directly.
    local identity
    identity=$(timeout 12 "$ANDROID_HOME/build-tools/35.0.0/aapt" dump badging "$TAMA_EVAL_APK" 2>/dev/null) || return 3
    [[ $identity == "package: name='ai.tama.assistant.tamav2test' versionCode='532' versionName='1.0.9-tama.1-teste.9-poco-qa-local'"* ]] || return 3
}

tama_handoff_confirm_avd() {
    local name
    [[ ${TAMA_LOCAL_QA_AVD:-} =~ ^tama-reference-disposable-[0-9A-Za-z]+$ ]] || return 3
    name=$(timeout 8 adb -s emulator-5554 emu avd name 2>/dev/null | tr -d '\r' | sed -n '1p') || return 3
    [[ $name == "$TAMA_LOCAL_QA_AVD" ]]
}

# Never point a local QA run at somebody else's ADB server or emulator console.
tama_handoff_empty_adb_ports() {
    local name
    for name in ADB_SERVER_SOCKET ANDROID_ADB_SERVER_ADDRESS ANDROID_ADB_SERVER_PORT ADB_SERVER_PORT ANDROID_SERIAL ADB_VENDOR_KEYS; do
        [[ -z ${!name:-} ]] || { echo 'blocked=ambient_adb_settings' >&2; return 3; }
    done
    python3 - <<'PY' || { echo 'blocked=adb_or_emulator_port_already_in_use' >&2; return 3; }
import socket

for port in (5037, 5554, 5555):
    with socket.socket() as s:
        s.settimeout(0.5)
        if s.connect_ex(('127.0.0.1', port)) == 0:
            raise SystemExit(1)
PY
}

# Shared by the local handoff command and the disposable runner. No custom
# instrumentation target, URL or command is accepted from the argument.
tama_handoff_provider_cases() {
    printf '%s\n' \
        'provider-401:rejected401' 'provider-402:noCredit402' \
        'provider-403:forbidden403' 'provider-404:missing404' \
        'provider-429-retry:ordinary429RetriesOnceAfterWait' 'provider-429-stop:stopDuring429WaitDoesNotReplay' \
        'provider-cost:costVetoStopsUnknownCostBeforeFirstPost' 'provider-cost-retry:costRevokedDuring429WaitDoesNotReplay'
}

tama_handoff_valid_provider_case() {
    local entry
    while IFS= read -r entry; do
        [[ $1 != "${entry%%:*}" ]] || return 0
    done < <(tama_handoff_provider_cases)
    return 1
}
