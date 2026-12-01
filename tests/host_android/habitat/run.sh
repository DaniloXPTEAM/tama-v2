#!/usr/bin/env bash
# Real Kotlin lifecycle, care, XP and motion logic. No Android renderer or device.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../../.." && pwd)
SRC="$ROOT/android/src/android/app/src"
MAIN="$SRC/main/java"
TEST="$SRC/test/java"
: "${TAMA_JARS_DIR:?Set TAMA_JARS_DIR to the JUnit and Hamcrest jars}"
: "${COROUTINES_JAR:?Set COROUTINES_JAR to the Kotlin coroutines jar}"
cp="${JUNIT_JAR:-$TAMA_JARS_DIR/junit-4.13.2-source.jar}:${HAMCREST_JAR:-$TAMA_JARS_DIR/hamcrest-core-1.3.jar}:$COROUTINES_JAR"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
habitat=(HabitatAppearance HabitatChoreography PetAnimationController PetWorldLifecycle PipMotion PipWalk)
progress=(PetChatAttribution PetLive PetNeeds PetOutfit PetProgress PetRewards PetStreak PetTurnLedger)
src=("$MAIN"/ai/tama/pet/PipApprovedBeats.kt "$MAIN"/io/github/nanomuse/pet/{PetActivities,PetLife}.kt)
suites=()
for suite in "${habitat[@]}"; do
    src+=("$MAIN/ai/tama/pet/$suite.kt" "$TEST/ai/tama/pet/${suite}Test.kt")
    suites+=("ai.tama.pet.${suite}Test")
done
for suite in "${progress[@]}"; do
    src+=("$MAIN/io/github/nanomuse/pet/$suite.kt" "$TEST/io/github/nanomuse/pet/${suite}Test.kt")
    suites+=("io.github.nanomuse.pet.${suite}Test")
done
kotlinc -cp "$cp" -include-runtime -d "$out/habitat-tests.jar" "${src[@]}"
java -cp "$out/habitat-tests.jar:$cp" org.junit.runner.JUnitCore "${suites[@]}"
