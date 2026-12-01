#!/usr/bin/env bash
# Pure JVM policy and DOM fixtures, no SDK, WebView, provider or network.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../../.." && pwd)
MAIN="$ROOT/android/src/android/app/src/main/java"
TEST="$ROOT/android/src/android/app/src/test/java"
: "${TAMA_JARS_DIR:?Set TAMA_JARS_DIR to a directory with JUnit, Hamcrest and JSON JARs}"
CP="${JUNIT_JAR:-$TAMA_JARS_DIR/junit-4.13.2-source.jar}:${HAMCREST_JAR:-$TAMA_JARS_DIR/hamcrest-core-1.3.jar}:${JSON_JAR:-$TAMA_JARS_DIR/json-20231013-source.jar}"
KOTLIN_HOME=$(cd "$(dirname "$(readlink -f "$(command -v kotlinc)")")/.." && pwd)
COROUTINES_JAR=${COROUTINES_JAR:-$KOTLIN_HOME/lib/kotlinx-coroutines-core-jvm.jar}
[ -f "$COROUTINES_JAR" ] || { echo "Set COROUTINES_JAR to the Kotlin coroutines JAR" >&2; exit 1; }
CP="$CP:$COROUTINES_JAR"
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
kotlinc -cp "$CP" -include-runtime -d "$OUT/tool-tests.jar" \
    "$MAIN"/ai/tama/chat/{AttachmentVision,CompactFullPrompt,PromptProfiles,PromptSize}.kt \
    "$MAIN"/ai/tama/router/{Profile,TurnRouter,TurnRequestPlanner,ShortcutParser,ReferenceEditIntent,ImageConversationQuestion,ImageShortcutEligibility,ImageTurnGuard,ModelRouter,ModelHealth,CapabilityEvidence,AutoChatEvidenceRecovery,AutoImageRouter}.kt \
    "$MAIN"/ai/tama/tools/{BrowserFollowThrough,BrowserArtifactStore}.kt \
    "$MAIN"/ai/tama/net/NativeOffloadSession.kt \
    "$MAIN"/ai/tama/media/{ImageRawToolFilter,ImageToolStream,MediaPrompt}.kt \
    "$MAIN"/ai/tama/diagnostics/{DiagnosticReport,LocalEligibility}.kt \
    "$MAIN"/io/github/nanomuse/chat/{PromptCacheLayout,PromptDiet}.kt \
    "$MAIN"/com/openminis/app/data/model/{AgentContentPart,AgentToolDefinition,LLMMessage,LLMUsage,LLMStreamChunk}.kt \
    "$MAIN"/com/openminis/app/browser/{BrowserAction,BrowserActionResult}.kt \
    "$MAIN"/com/openminis/app/tools/ToolExecutionResult.kt \
    "$ROOT"/tests/host_android/provider_endpoints/SerializationStub.kt \
    "$TEST"/ai/tama/chat/AttachmentVisionTest.kt \
    "$TEST"/ai/tama/tools/{BrowserFollowThroughTest,BrowserArtifactStoreTest}.kt \
    "$TEST"/ai/tama/media/{ImageRawToolFilterTest,MediaPromptTest}.kt \
    "$TEST"/ai/tama/router/{ShortcutParserTest,ReferenceEditIntentTest,ImageConversationQuestionTest,ImageShortcutEligibilityTest,ImageTurnGuardTest,ModelRouterTest,AutoImageRouterTest}.kt \
    "$TEST"/ai/tama/diagnostics/DiagnosticReportTest.kt
java -cp "$OUT/tool-tests.jar:$CP" org.junit.runner.JUnitCore \
    ai.tama.chat.AttachmentVisionTest ai.tama.tools.BrowserFollowThroughTest ai.tama.tools.BrowserArtifactStoreTest \
    ai.tama.media.ImageRawToolFilterTest ai.tama.media.MediaPromptTest \
    ai.tama.router.ShortcutParserTest ai.tama.router.ReferenceEditIntentTest ai.tama.router.ImageConversationQuestionTest ai.tama.router.ImageShortcutEligibilityTest ai.tama.router.ImageTurnGuardTest \
    ai.tama.diagnostics.DiagnosticReportTest ai.tama.router.ModelRouterTest ai.tama.router.AutoImageRouterTest
node --test "$ROOT/tests/host_android/tool_continuation/BrowserDom.test.cjs"
