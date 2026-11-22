#!/usr/bin/env bash
# Pure JVM policy and DOM fixtures, no SDK, WebView, provider or network.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../../.." && pwd)
MAIN="$ROOT/android/src/android/app/src/main/java"
TEST="$ROOT/android/src/android/app/src/test/java"
: "${TAMA_JARS_DIR:?Set TAMA_JARS_DIR to a directory with JUnit, Hamcrest and JSON JARs}"
CP="${JUNIT_JAR:-$TAMA_JARS_DIR/junit-4.13.2-source.jar}:${HAMCREST_JAR:-$TAMA_JARS_DIR/hamcrest-core-1.3.jar}:${JSON_JAR:-$TAMA_JARS_DIR/json-20231013-source.jar}"
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
kotlinc -cp "$CP" -include-runtime -d "$OUT/tool-tests.jar" \
    "$MAIN"/ai/tama/chat/{AttachmentVision,CompactFullPrompt,PromptProfiles,PromptSize}.kt \
    "$MAIN"/ai/tama/router/{Profile,TurnRouter,TurnRequestPlanner}.kt \
    "$MAIN"/ai/tama/tools/BrowserFollowThrough.kt \
    "$MAIN"/io/github/nanomuse/chat/{PromptCacheLayout,PromptDiet}.kt \
    "$MAIN"/com/openminis/app/data/model/{AgentContentPart,AgentToolDefinition,LLMMessage,LLMUsage}.kt \
    "$MAIN"/com/openminis/app/browser/{BrowserAction,BrowserActionResult}.kt \
    "$MAIN"/com/openminis/app/tools/ToolExecutionResult.kt \
    "$ROOT"/tests/host_android/provider_endpoints/SerializationStub.kt \
    "$TEST"/ai/tama/chat/AttachmentVisionTest.kt \
    "$TEST"/ai/tama/tools/BrowserFollowThroughTest.kt
java -cp "$OUT/tool-tests.jar:$CP" org.junit.runner.JUnitCore ai.tama.chat.AttachmentVisionTest ai.tama.tools.BrowserFollowThroughTest
node --test "$ROOT/tests/host_android/tool_continuation/BrowserDom.test.cjs"
