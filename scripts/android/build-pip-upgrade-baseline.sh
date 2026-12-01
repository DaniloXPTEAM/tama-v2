#!/usr/bin/env bash
# Build the pinned pre-F1 Test package beside the current tree, without an alternate branch.
# Only the fresh CI runner's temporary debug signer is used. No APKs are uploaded.
set -euo pipefail
umask 077
legacy=91502d23600277152fab1ac395e6e0eb80b8ac26
[[ ${GITHUB_ACTIONS:-} == true && ${GITHUB_REPOSITORY:-} == DaniloXPTEAM/tama-v2 ]]
[[ ${GITHUB_REF:-} == refs/heads/arena/a4704b56-tama-v2 && $(git rev-parse HEAD) == "$GITHUB_SHA" ]]
[[ ${TAMA_WORLD_REHEARSAL:-false} == true && ${TAMA_WORLD_UPGRADE_ONLY:-false} == true ]]
[[ -z ${TAMA_TEST_KEYSTORE_FILE:-} && -n ${RUNNER_TEMP:-} ]]

root=$(pwd)
work=$(mktemp -d "$RUNNER_TEMP/tama-pip-legacy.XXXXXX")
trap 'rm -rf -- "$work"' EXIT
if ! git cat-file -e "$legacy^{commit}"; then
    git fetch --quiet --no-tags --depth=1 origin "$legacy"
fi
test "$(git rev-parse "$legacy^{commit}")" = "$legacy"
# These are the same pinned build inputs; the real legacy app sources still come from its commit.
git diff --quiet "$legacy" HEAD -- android/deps scripts/android/build-natives.sh android/src/android/app/src/main/jniLibs
git archive "$legacy" | tar -xf - -C "$work"
app=android/src/android/app
for path in src/main/assets/proot-aarch64 src/main/assets/alpine-minirootfs.tar.gz src/main/jniLibs libs/rclone.aar; do
    if [[ -d "$root/$app/$path" ]]; then
        mkdir -p "$work/$app/$path"
        cp -a -- "$root/$app/$path/." "$work/$app/$path/"
    else
        mkdir -p "$work/$app/$(dirname "$path")"
        cp -a -- "$root/$app/$path" "$work/$app/$path"
    fi
done
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/$NDK_VERSION"
cd "$work/android/src/android"
log="$work/build.log"
./gradlew --max-workers=1 --no-daemon --console=plain \
    '-Dorg.gradle.jvmargs=-Xmx4608m -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8' \
    -Pkotlin.compiler.execution.strategy=in-process -Pkotlin.incremental=false \
    -Pnm.abi=x86_64 :app:assembleTamaTest >"$log" 2>&1 || {
        status=$?
        python3 "$root/scripts/android/summarize-build-failure.py" "$log" "$status"
        exit "$status"
    }
install -m 600 -- app/build/outputs/apk/tamaTest/app-tamaTest.apk "$RUNNER_TEMP/tama-pip-legacy.apk"
