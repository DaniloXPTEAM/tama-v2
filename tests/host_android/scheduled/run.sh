#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Real schedule model/store/manager/receiver; fake preferences, alarm calls and runner.
set -euo pipefail
umask 077
here=$(cd -- "$(dirname -- "$0")" && pwd)
root=$(cd -- "$here/../../.." && pwd)
src="$root/android/src/android/app/src"
case ${1:-test} in
    test) id=ai.tama.assistant.tamav2test ;;
    normal) id=ai.tama.assistant ;;
    *) echo 'Usage: bash tests/host_android/scheduled/run.sh [test|normal]' >&2; exit 2 ;;
esac
: "${TAMA_JARS_DIR:?Set TAMA_JARS_DIR to a directory with JUnit, Hamcrest and JSON JARs}"
: "${COROUTINES_JAR:?Set COROUTINES_JAR to the kotlinx-coroutines-core-jvm JAR}"
cp="${JUNIT_JAR:-$TAMA_JARS_DIR/junit-4.13.2-source.jar}:${HAMCREST_JAR:-$TAMA_JARS_DIR/hamcrest-core-1.3.jar}:${JSON_JAR:-$TAMA_JARS_DIR/json-20231013-source.jar}:$COROUTINES_JAR"
out=$(mktemp -d)
trap 'rm -rf -- "$out"' EXIT
cat > "$out/BuildConfig.kt" <<BUILD_CONFIG
package com.openminis.app
object BuildConfig { const val APPLICATION_ID = "$id" }
BUILD_CONFIG
kotlinc -jvm-target 17 -cp "$cp" -include-runtime -d "$out/tests.jar" \
    "$src"/main/java/com/openminis/app/scheduled/{ScheduledTask,ScheduledTaskStore,ScheduledTaskManager,ScheduledTaskAlarmReceiver}.kt \
    "$src"/main/java/ai/tama/scheduled/{RoutineAlarmIdentity,TestRoutineDeliveryFence,TestRoutineWrites}.kt \
    "$src/test/java/com/openminis/app/scheduled/ScheduledTaskTimesTest.kt" \
    "$here/stubs/"*.kt "$here/"*.kt "$out/BuildConfig.kt"
java -cp "$out/tests.jar:$cp" org.junit.runner.JUnitCore \
    ai.tama.scheduled.ScheduledAlarmIdentityHostTest ai.tama.scheduled.ScheduledTaskMutationsHostTest \
    ai.tama.scheduled.ScheduledAlarmDeliveryHostTest com.openminis.app.scheduled.ScheduledTaskTimesTest
