#!/usr/bin/env bash
# Build the signed arm64 package(s) only in an authorized private runner.
set +x
set -euo pipefail
umask 077
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted && ${GITHUB_EVENT_NAME:-} == push ]]
[[ ${GITHUB_REPOSITORY:-} == DaniloXPTEAM/tama-v2 && ${GITHUB_REF:-} == refs/heads/arena/a4704b56-tama-v2 ]]
[[ ${GITHUB_RUN_ATTEMPT:-} == 1 && $(git rev-parse HEAD) == "$GITHUB_SHA" ]]
mode=${1:?Select candidate or baseline}
case ${GITHUB_WORKFLOW_REF:-} in
    "$GITHUB_REPOSITORY/.github/workflows/tama-poco-upgrade.yml@$GITHUB_REF") [[ "$mode" == candidate || "$mode" == baseline ]] ;;
    "$GITHUB_REPOSITORY/.github/workflows/tama-poco-final.yml@$GITHUB_REF"|\
    "$GITHUB_REPOSITORY/.github/workflows/tama-android-integration.yml@$GITHUB_REF") [[ "$mode" == candidate ]] ;;
    *) exit 1 ;;
esac
root=$(git rev-parse --show-toplevel)
app="$root/android/src/android/app"
stage="$RUNNER_TEMP/tama-poco-validation"
old_source=${TAMA_BASELINE_SOURCE:?}
[[ $old_source == 00039bc7385dc2c580502b30c064219802ab200c ]]
for name in TAMA_TEST_KEYSTORE_BASE64 TAMA_TEST_STORE_PASSWORD TAMA_TEST_KEY_ALIAS TAMA_TEST_KEY_PASSWORD; do
    if [[ -z ${!name:-} ]]; then
        printf '::error::Required signing setting %s missing; no debug fallback.\n' "$name"
        exit 1
    fi
done
work=$(mktemp -d "$RUNNER_TEMP/tama-poco-build.XXXXXX")
trap 'rm -rf -- "$work"' EXIT
trap 'exit 143' TERM INT
export TAMA_TEST_KEYSTORE_FILE="$work/test-signer.p12"
printf '%s' "$TAMA_TEST_KEYSTORE_BASE64" | base64 --decode > "$TAMA_TEST_KEYSTORE_FILE"
unset TAMA_TEST_KEYSTORE_BASE64
[[ $TAMA_TEST_STORE_PASSWORD == "$TAMA_TEST_KEY_PASSWORD" ]] || {
    echo '::error::The historical PKCS12 password settings do not agree.'
    exit 1
}
ks_fp=$(LC_ALL=C keytool -list -v -keystore "$TAMA_TEST_KEYSTORE_FILE" -storetype PKCS12 \
    -storepass:env TAMA_TEST_STORE_PASSWORD -alias "$TAMA_TEST_KEY_ALIAS" 2>/dev/null |
    sed -nE 's/^[[:space:]]*SHA256: (.*)$/\1/p')
[[ "$ks_fp" == E5:9C:BA:96:EF:A4:EB:21:9E:D5:A1:90:3F:D6:8F:87:AA:BB:6C:D2:75:07:CD:6F:88:D1:04:E2:5E:0F:93:4F ]] || {
    echo '::error::The signer differs from the historical TAMA Test certificate.'
    exit 1
}

cd "$root"
if [[ $mode == candidate ]]; then
    cd android/src/android
    tasks=(:app:assembleTamaTest :app:assembleTamaTestAndroidTest)
    edition=(-PtamaPocoEdition=9)
else
    # Rebuild the pinned .8 source, not the current source with an older version code.
    # Natives are reused only after the workflow has checked their pinned sources.
    archive="$work/baseline"
    mkdir -- "$archive"
    git archive "$old_source" -- android/src/android android/src/shared android/scripts/gen_debug_skill_android.sh \
        | tar -xf - -C "$archive"
    cd "$archive/android/src/android"
    mkdir -p app/libs app/src/main/jniLibs
    cp -a -- "$app/libs/rclone.aar" app/libs/
    cp -a -- "$app/src/main/jniLibs/." app/src/main/jniLibs/
    cp -a -- "$app/src/main/assets/"{proot-aarch64,alpine-minirootfs.tar.gz} app/src/main/assets/
    # Move only the historical *build gate* to this validation job in the scratch tree.
    # Use the real workflow identity, never override GITHUB_WORKFLOW_REF. The .9 probe
    # is used on both versions, so no historical probe needs to be assembled.
    python3 - <<'PY'
from pathlib import Path

path = Path('app/build.gradle.kts')
source = path.read_text()
old = '''"DaniloXPTEAM/tama-v2/.github/workflows/tama-poco-evaluation.yml@refs/heads/arena/a4704b56-tama-v2"'''
tasks = 'gradle.startParameter.taskNames == listOf(":app:assembleTamaTest", ":app:assembleTamaTestAndroidTest")'
assert source.count(old) == source.count(tasks) == 1
path.write_text(source.replace(old, old.replace('tama-poco-evaluation', 'tama-poco-upgrade'))
                      .replace(tasks, 'gradle.startParameter.taskNames == listOf(":app:assembleTamaTest")'))
PY
    tasks=(:app:assembleTamaTest)
    edition=()
fi

export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/$NDK_VERSION"
log="$work/build.log"
for attempt in 1 2; do
    if ./gradlew "${tasks[@]}" -Pnm.abi=arm64-v8a -PtamaPocoEvaluation=true "${edition[@]}" \
        --max-workers=1 --console=plain --no-daemon --no-build-cache --no-configuration-cache \
        '-Dorg.gradle.jvmargs=-Xmx4608m -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8' \
        -Pkotlin.compiler.execution.strategy=in-process -Pkotlin.incremental=false > "$log" 2>&1; then
        break
    else
        status=$?
    fi
    if [[ $attempt == 1 ]] && ! grep -Eq '^e: .*app/src/.*[.]kt:' "$log" &&
        grep -Eqi 'Could not (download|GET|HEAD|resolve[[:space:]])|Connection timed out|UnknownHostException' "$log"; then
        echo '::warning::Dependency transport failed; retrying assembly once.'
        sleep 15
        continue
    fi
    python3 "$root/scripts/android/summarize-build-failure.py" "$log" "$status" || true
    exit "$status"
done

out=app/build/outputs/apk
if [[ $mode == candidate ]]; then
    mkdir -m 0700 -- "$stage"
    probe=("$out"/androidTest/tamaTest/*.apk)
    [[ ${#probe[@]} == 1 && -s ${probe[0]} ]]
    install -m 0600 "$out/tamaTest/app-tamaTest.apk" "$stage/candidate.apk"
    install -m 0600 "${probe[0]}" "$stage/guest-androidTest.apk"
else
    [[ -d "$stage" ]]
    install -m 0600 "$out/tamaTest/app-tamaTest.apk" "$stage/upgrade-baseline.apk"
fi
printf 'Arm64 %s built in the runner. No transfer.\n' "$mode"
