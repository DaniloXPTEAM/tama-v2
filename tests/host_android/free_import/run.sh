#!/usr/bin/env bash
# Local policy test with in-memory JSON and model stubs; no network or service.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../../.." && pwd)
MAIN="$ROOT/android/src/android/app/src/main/java/ai/tama/pricing"
HERE="$ROOT/tests/host_android/free_import"
KOTLINC=$(command -v kotlinc)
KOTLIN_HOME=$(cd "$(dirname "$(readlink -f "$KOTLINC")")/.." && pwd)
COROUTINES_JAR=${COROUTINES_JAR:-$KOTLIN_HOME/lib/kotlinx-coroutines-core-jvm.jar}
[ -f "$COROUTINES_JAR" ] || { echo "Set COROUTINES_JAR to the Kotlin coroutines JAR" >&2; exit 1; }
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
kotlinc -nowarn -cp "$COROUTINES_JAR" -include-runtime -d "$OUT/check.jar" \
  "$HERE/JsonStubs.kt" "$HERE/ModelStubs.kt" "$HERE/FreeImportHostTest.kt" \
  "$MAIN/OpenRouterPricing.kt" "$MAIN/FreeModelImport.kt" "$MAIN/FreeModelBulk.kt" "$MAIN/FreeModelList.kt" "$MAIN/DocumentedFreeChat.kt" \
  "$MAIN/../providers/ModelModalities.kt" \
  "$MAIN/DocumentedChatDispatch.kt" "$MAIN/ModelCostGuard.kt" \
  "$HERE/../model_use_direct/stubs/BuildConfig.kt"
java -cp "$OUT/check.jar:$COROUTINES_JAR" ai.tama.pricing.FreeImportHostTestKt
