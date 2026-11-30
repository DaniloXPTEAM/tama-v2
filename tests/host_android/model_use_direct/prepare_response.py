"""Isolate the real VM's transcript rewind and admission checks for loopback tests.

This substitutes synchronous UI snapshots and fixture history for the Android VM.
It does not instantiate the agent loop, write Room, or run a tool executor.
"""

import sys
from pathlib import Path
from textwrap import dedent, indent

MAIN = Path(__file__).resolve().parents[3] / "android/src/android/app/src/main/java"


def section(source: str, start: str, end: str) -> str:
    if source.count(start) != 1 or source.count(end) != 1:
        raise ValueError(f"Could not isolate section starting with {start}")
    return start + source.split(start, 1)[1].split(end, 1)[0]


def prepare(out: Path) -> None:
    out.mkdir(parents=True, exist_ok=True)
    vm = (MAIN / "com/openminis/app/ui/chat/ChatViewModel.kt").read_text(encoding="utf-8")
    request = section(
        vm, "    private fun nmLatestUserRequest():", "    /** Reclassify a new user turn"
    )
    filtering = section(
        vm,
        "                        val visibleStream = if (tamaV2Test) ai.tama.media.ImageToolStream.filter(sourceStream) {",
        "                        visibleStream.collect { chunk ->",
    ).replace("Dispatchers.Main", "Dispatchers.Unconfined")
    completion = section(
        vm,
        "                        if (nmTextToolTranscript) { // nanoMuse: keep complete native calls",
        "                        if (nmTicket != null && (if (tamaV2Test) nmCleanCompletion",
    )
    witness = (
        section(
            vm,
            "ai.tama.router.GroupFallback.confirmsRoute(\n                                turnFinishReason, nmModelTextPresent,",
            "                            )) withContext(NonCancellable + Dispatchers.Main)",
        )
        + ")"
    )
    image = (MAIN / "ai/tama/tools/ImageGenerationTool.kt").read_text(encoding="utf-8")
    definition = section(image, "    const val NAME =", "    suspend fun execute(")
    (out / "ImageToolSchema.kt").write_text(
        "package ai.tama.tools\n\nimport com.openminis.app.BuildConfig\n"
        "import com.openminis.app.data.model.AgentToolDefinition\nimport com.openminis.app.data.model.AgentToolParam\n"
        "\nobject ImageGenerationTool {\n" + definition + "}\n",
        encoding="utf-8",
    )
    (out / "ResponseFixture.kt").write_text(
        """package testfixtures.serialization

import ai.tama.router.ImageTurnGuard
import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.LLMError
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.LLMStreamChunk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal class ResponseFixture(private val agentHistory: List<LLMMessage> = emptyList()) {
    private object R { object string { const val nm_stream_unconfirmed = 1 } }
    private object context { fun getString(id: Int) = "unconfirmed fixture" }
    private val activeSessionId = "owner"
    private var queuedSnapshotsCleared = false
    private var preview: String? = null
    private fun clearStreamFlushState(id: String) { queuedSnapshotsCleared = true }
    private fun updateAssistantMessage(id: String, text: String, streaming: Boolean, blocks: List<AssistantBlock>) {
        preview = text
    }
    fun resumeRequest() = nmLatestUserRequest()

    data class Response(
        val transcriptOnly: Boolean, val healthWitness: Boolean, val bindingWitness: Boolean,
        val nativeIds: List<String>, val visibleText: String, val rewindPublished: Boolean,
    )

    suspend fun collectAttempt(
        sourceStream: Flow<LLMStreamChunk>, allToolBlocks: MutableList<AssistantBlock>, turnStartBlockIndex: Int,
        tamaV2Test: Boolean, accumulatedText: String,
    ): Response {
        val nmLoopSession = activeSessionId
        val assistantId = "fixture"
        val nmImageGuard = ImageTurnGuard(false)
        val nmDispatchedFreeChat = false
        var nmReceivedFreeChatChunk = false
        val turnTextSb = StringBuilder()
        val pendingChunkSb = StringBuilder()
        var currentTextBlockSb: StringBuilder? = null
        var turnTextBlockIdx = -1
        var nmTextToolTranscript = false
        var turnFinishReason: String? = null
        val toolCalls = mutableListOf<Triple<String, String, JSONObject>>()
        val serializer = SerializationFixture()
        val nmRewindToolTranscript = serializer::rewindText
        val nmDropUnfinishedTranscriptCalls = serializer::dropUnfinishedCalls
"""
        + indent(dedent(filtering).strip(), "        ")
        + """
        visibleStream.collect { chunk ->
            when (chunk) {
                is LLMStreamChunk.Text -> {
                    turnTextSb.append(chunk.text)
                    pendingChunkSb.append(chunk.text)
                    val text = AssistantBlock("text_0_${allToolBlocks.size}", "text", chunk.text)
                    val firstTool = allToolBlocks.subList(turnStartBlockIndex, allToolBlocks.size).indexOfFirst { it.kind == "tool_use" }
                    allToolBlocks.add(if (firstTool < 0) allToolBlocks.size else turnStartBlockIndex + firstTool, text)
                    updateAssistantMessage(assistantId, accumulatedText + turnTextSb, true, allToolBlocks)
                }
                is LLMStreamChunk.ToolUseStart -> allToolBlocks.add(AssistantBlock(chunk.id, "tool_use", toolName = chunk.name))
                is LLMStreamChunk.ToolCallComplete -> toolCalls.add(Triple(chunk.id, chunk.name, chunk.args))
                is LLMStreamChunk.Finished -> turnFinishReason = chunk.stopReason
                else -> Unit
            }
        }
"""
        + indent(dedent(completion).strip(), "        ")
        + "\n        val bound = "
        + witness
        + "\n"
        + """
        return Response(transcriptOnly, nmCleanCompletion, bound, toolCalls.map { it.first }, turnTextSb.toString(),
            queuedSnapshotsCleared && preview == accumulatedText)
    }
"""
        + request
        + "}\n",
        encoding="utf-8",
    )


if __name__ == "__main__":
    prepare(Path(sys.argv[1]))
