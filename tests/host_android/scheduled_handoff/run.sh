#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Real alarm/store/runner/HeadlessChatRunner, fake services, settings storage and chat.
set -euo pipefail
umask 077
here=$(cd -- "$(dirname -- "$0")" && pwd)
root=$(cd -- "$here/../../.." && pwd)
main="$root/android/src/android/app/src/main/java"
schedule="$here/../scheduled/stubs"
case ${1:-test} in
    test) id=ai.tama.assistant.tamav2test ;;
    normal) id=ai.tama.assistant ;;
    *) echo 'Usage: bash tests/host_android/scheduled_handoff/run.sh [test|normal]' >&2; exit 2 ;;
esac
: "${TAMA_JARS_DIR:?Set TAMA_JARS_DIR to a directory with JUnit, Hamcrest and JSON JARs}"
: "${COROUTINES_JAR:?Set COROUTINES_JAR to the kotlinx-coroutines-core-jvm JAR}"
junit=${JUNIT_JAR:-$TAMA_JARS_DIR/junit-4.13.2-source.jar}
hamcrest=${HAMCREST_JAR:-$TAMA_JARS_DIR/hamcrest-core-1.3.jar}
json=${JSON_JAR:-$TAMA_JARS_DIR/json-20231013-source.jar}
for dependency in "$junit" "$hamcrest" "$json" "$COROUTINES_JAR"; do
    [ -f "$dependency" ] || { echo "Missing host dependency: $dependency" >&2; exit 1; }
done
cp="$junit:$hamcrest:$json:$COROUTINES_JAR"
out=$(mktemp -d)
trap 'rm -rf -- "$out"' EXIT
cat > "$out/BuildConfig.kt" <<BUILD_CONFIG
package com.openminis.app
object BuildConfig { const val APPLICATION_ID = "$id" }
BUILD_CONFIG
mkdir -p "$out/META-INF/services"
printf '%s\n' ai.tama.scheduled.RoutineMainFactory > "$out/META-INF/services/kotlinx.coroutines.internal.MainDispatcherFactory"
python3 "$here/prepare_prompt.py" "$out"
stubs=()
for stub in "$here"/stubs/*.kt; do
    case ${stub##*/} in ChatViewModel.kt|FeedFlow.kt) ;; *) stubs+=("$stub") ;; esac
done
kotlinc -jvm-target 17 -cp "$cp" -include-runtime -d "$out/tests.jar" \
    "$main"/com/openminis/app/scheduled/{ScheduledTask,ScheduledTaskStore,ScheduledTaskManager,ScheduledTaskAlarmReceiver,ScheduledAgentRunner}.kt \
    "$main/com/openminis/app/debug/HeadlessChatRunner.kt" \
    "$main/io/github/nanomuse/hub/HeadlessTurn.kt" "$main/com/openminis/app/data/db/MessageEntity.kt" \
    "$main"/io/github/nanomuse/chat/{RoutineWakes,SessionAddenda,PromptCacheLayout,PromptDiet}.kt "$main/io/github/nanomuse/cloud/Provenance.kt" \
    "$main"/com/openminis/app/data/model/{LLMMessage,AgentContentPart,AgentToolDefinition}.kt \
    "$main"/ai/tama/chat/{PromptProfiles,PromptSize,CompactFullPrompt,ChatSetupLaunch,ChatSessionJobs}.kt \
    "$main"/ai/tama/router/{Profile,AutoModelStore,ShortcutParser,ImageShortcutEligibility}.kt \
    "$main"/ai/tama/scheduled/*.kt "$main/ai/tama/pricing/ModelCostGuard.kt" \
    "$main/io/github/nanomuse/ui/feedback/TurnFeedback.kt" "$main/io/github/nanomuse/pet/PetRunBindings.kt" \
    "$here"/../chat_setup/stubs/{Room,ChatSessionEntity}.kt \
    "$schedule"/{AppLogger,BroadcastReceiver,Build,Context,Services,Uri}.kt \
    "$here"/*.kt "${stubs[@]}" "$out"/{BuildConfig,ChatViewModel,FeedFlow}.kt
java -Dkotlinx.coroutines.fast.service.loader=false -cp "$out:$out/tests.jar:$cp" ai.tama.scheduled.RoutineMainKt
