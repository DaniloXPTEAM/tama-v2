"""Compile the actual agent-row serializers with fake persistence on the host.

The rewind helpers, block builder, JSON serializers and saved-row decoder are
copied from production. UI models, route metadata, URIs and database writes are
fakes; this does not run the whole agent loop, Room, or the Android UI.
"""

import argparse
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
MAIN = ROOT / "android/src/android/app/src/main/java"
VM = MAIN / "com/openminis/app/ui/chat/ChatViewModel.kt"
REFERENCE_ATTACHMENT = MAIN / "ai/tama/media/ReferenceEditAttachment.kt"


def section(source: str, start: str, end: str) -> str:
    if source.count(start) != 1 or source.count(end) != 1:
        raise RuntimeError(f"Cannot uniquely extract {start!r}")
    return start + source.split(start, 1)[1].split(end, 1)[0]


def prepare(output: Path, with_model_history: bool = False) -> None:
    source = VM.read_text(encoding="utf-8")
    rewind = section(
        source,
        "    private fun nmInstallFallbackNotice(\n",
        "    // nanoMuse: preserve the sequential dispatch and its guards",
    )
    blocks = section(
        source, "    private fun buildTurnParts(\n", "    /**\n     * Persist a single agent turn:"
    )
    assistant = section(
        source,
        "    private fun buildAssistantPartsJson(\n",
        "    private suspend fun persistAssistantTurn(",
    )
    result = section(
        source,
        "    private suspend fun persistToolResultMessage(",
        "    // nanoMuse: retries and fallbacks derive",
    )
    escape = section(
        source,
        "    private fun escapeJson(text: String): String {",
        "    /**\n     * Convert a flat list of MessageEntity",
    )
    reopen = section(
        source,
        "    private val systemReminderRegex =\n",
        "    private fun MessageEntity.toLLMMessage():",
    )
    cancelled = section(
        source,
        "        const val CANCELLED_MARKER =",
        "        /**\n         * Number of recent user-text turns",
    )
    statuses = section(
        VM.with_name("ChatModels.kt").read_text(encoding="utf-8"),
        "enum class ToolBlockStatus",
        "/** Slash command descriptor",
    )
    # The marker is part of the saved-row contract. Copy its actual declaration
    # and predicate, not the Android ContentResolver/MediaStore code.
    attachment = REFERENCE_ATTACHMENT.read_text(encoding="utf-8")
    marker = section(attachment, "    const val MAX_COUNT", "    data class Saved(")
    local_edit = section(attachment, "    private fun isLocalEdit(", "\n}\n")
    saved_output_marker = section(
        REFERENCE_ATTACHMENT.with_name("ConversationImages.kt").read_text(encoding="utf-8"),
        "    const val SAVED_OUTPUT_FIELD",
        "    private const val ATTACHMENT_URL",
    )
    history_import = ""
    history_code = ""
    if with_model_history:
        history_import = "import com.openminis.app.data.model.LLMMessage\n"
        pasted = VM.with_name("PastedTextBuffer.kt").read_text(encoding="utf-8")
        history_code = (
            section(pasted, "object PastedMedia {", "\n/**\n * [T-android-paste-oversize]")
            + """
    private object AppLogger { fun warning(tag: String, message: String) = Unit }
    private fun visionPlaceholderFor(linuxPath: String?): String? = null
    fun modelHistory(row: MessageEntity): LLMMessage = row.toLLMMessage()
"""
            + section(
                source,
                "    private fun MessageEntity.toLLMMessage():",
                "    /**\n     * Extract a string value",
            )
        )
    output.mkdir(parents=True, exist_ok=True)
    (output / "SerializationFixture.kt").write_text(
        """package testfixtures.serialization
import com.openminis.app.data.db.MessageEntity
import com.openminis.app.data.model.AgentContentPart
"""
        + history_import
        + """import ai.tama.router.ReferenceEditIntent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

"""
        + statuses
        + """
private object ReferenceEditAttachment {
"""
        + marker
        + local_edit
        + """
}
private object ConversationImages {
"""
        + saved_output_marker
        + """
}
internal data class AssistantBlock(
    val id: String, val kind: String, val content: String = "", val toolName: String = "",
    val toolTitle: String? = null, val browserURL: String? = null, val imageFilePath: String? = null,
    val thoughtSignature: String? = null, val toolArgs: String = "", val toolStatus: ToolBlockStatus? = null,
) {
    val isText: Boolean get() = kind == "text"
}
internal data class Uri(val value: String) {
    companion object { fun fromFile(file: File) = Uri(file.toURI().toString()) }
}
internal data class ChatMessage(
    val id: String, val role: String, val content: String, val imageUris: List<Uri>,
    val attachmentNames: List<String>, val attachmentUris: List<Uri>,
    val toolBlocks: List<AssistantBlock>, val sourceDbIds: List<String>, val error: String?,
    val isLocalReferenceEdit: Boolean = false,
    val savedLocalImage: String? = null, val persistedImageCount: Int = imageUris.size,
)
internal class FakeRepository {
    val rows = mutableListOf<MessageEntity>()
    suspend fun appendMessage(sessionId: String, role: String, parts: String): MessageEntity =
        MessageEntity("result-" + rows.size, sessionId, role, parts, 0, sortOrder = rows.size).also(rows::add)
}
internal class SerializationFixture(private val mediaBaseDir: File? = null) {
    private data class MediaStore(val mediaBaseDir: File)
    private val mediaStore get() = MediaStore(checkNotNull(mediaBaseDir))
    private object R { object string { const val filepreview_image_load_error = 1 } }
    private object context { fun getString(id: Int) = "Image not available" }
    private object Log { fun w(tag: String, message: String) = Unit }
    private companion object {
        const val TAG = "SavedRowsFixture"
"""
        + cancelled
        + """    }
    val chatRepository = FakeRepository()
    val realSessionId = "session"
    val sessionId = "session"
    fun reopen(rows: List<MessageEntity>): List<ChatMessage> = rows.toChatMessages()
    fun assistant(
        blocks: List<AssistantBlock>, inputs: Map<String, String> = emptyMap(), route: String? = null,
        start: Int = 0, completed: Boolean = false,
    ): String = buildAssistantPartsJson(buildTurnParts(blocks, start, inputs), blocks.associateBy { it.id }, route, completed)
    fun fallback(blocks: MutableList<AssistantBlock>, start: Int, notice: AssistantBlock, parallelTest: Boolean) =
        nmInstallFallbackNotice(blocks, start, notice, parallelTest)
    fun rewindText(blocks: MutableList<AssistantBlock>, start: Int, text: StringBuilder, pending: StringBuilder) =
        nmRewindToolTranscript(blocks, start, text, pending)
    fun dropUnfinishedCalls(blocks: MutableList<AssistantBlock>, start: Int, calls: List<Triple<String, String, JSONObject>>) =
        nmDropUnfinishedTranscriptCalls(blocks, start, calls)
    suspend fun results(parts: List<AgentContentPart>): MessageEntity? {
        val id = persistToolResultMessage(parts) ?: return null
        return chatRepository.rows.first { it.id == id }
    }
"""
        + rewind
        + blocks
        + assistant
        + result
        + escape
        + reopen
        + history_code
        + "}\n",
        encoding="utf-8",
    )
    (output / "RouteHistory.kt").write_text(
        """package ai.tama.router
internal object ModelRouteHistory {
    fun validFingerprint(value: String?) = value != null && Regex("[0-9a-f]{64}").matches(value)
    fun fingerprintFromPartsJson(partsJson: String): String? = null
}
""",
        encoding="utf-8",
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--with-model-history", action="store_true")
    args = parser.parse_args()
    prepare(args.output, args.with_model_history)
