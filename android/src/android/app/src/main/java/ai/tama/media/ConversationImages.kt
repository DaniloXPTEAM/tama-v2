package ai.tama.media

import ai.tama.net.NativeOffloadSession
import java.io.File

/** Local reference proposals, never permission to send. No directory scans or Markdown URL resolution. */
internal object ConversationImages {
    // Only set by the app from a verified handler receipt. Not parsed out of assistant text.
    const val SAVED_OUTPUT_FIELD = "tamaSavedImage"
    private const val ATTACHMENT_URL = "minis://attachments/"
    private const val UUID = "[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"
    private val generatedName = Regex("nanomuse-[0-9]{8}-[0-9]{6}-$UUID\\.png")
    private val mediaPath = Regex("[0-9]{4}/[0-9]{2}/[0-9]{2}/[^/]+/$UUID\\.[A-Za-z0-9]{1,10}")
    private val imageMarkup = Regex("!\\[[^\\]\\r\\n]*]\\(([^)\\s]+)\\)")

    data class Row(
        val id: String,
        val attachmentCount: Int = 0,
        val onlyAttachment: File? = null,
        val assistantText: String? = null,
        val savedOutput: String? = null,
        val hasToolImage: Boolean = false,
    )

    data class Source(val messageId: String, val file: File)

    fun outputName(path: String?): String? = path?.substringAfterLast('/')?.takeIf(generatedName::matches)

    // URLs are used only as a visibility/ambiguity check. A legacy line containing
    // an image can prevent an older file from winning, but cannot nominate a file.
    fun latest(filesDir: File, sessionId: String, newestFirst: Sequence<Row>): Source? {
        for (row in newestFirst) {
            if (row.attachmentCount != 0) {
                return row.onlyAttachment?.takeIf { row.attachmentCount == 1 }
                    ?.let { ownedFile(filesDir, sessionId, it) }?.let { Source(row.id, it) }
            }
            val urls = row.assistantText?.let { imageMarkup.findAll(it).take(2).map { match -> match.groupValues[1] }.toList() }.orEmpty()
            if (row.hasToolImage || row.savedOutput != null || urls.isNotEmpty()) {
                if (row.hasToolImage) return null
                val name = row.savedOutput?.takeIf(generatedName::matches) ?: return null
                if (urls.singleOrNull() != "$ATTACHMENT_URL$name") return null
                val file = outputFile(filesDir, sessionId, "$ATTACHMENT_URL$name") ?: return null
                return Source(row.id, file)
            }
        }
        return null
    }

    /** Legacy gallery: only an explicit tap on a displayed local image may propose it. */
    fun outputFile(filesDir: File, sessionId: String, displayedUrl: String): File? {
        if (!displayedUrl.startsWith(ATTACHMENT_URL)) return null
        val name = displayedUrl.removePrefix(ATTACHMENT_URL).takeIf(generatedName::matches) ?: return null
        return ownedFile(filesDir, sessionId, File(filesDir, "minis-sessions/$sessionId/attachments/$name"))
    }

    fun displaysOutput(text: String, name: String): Boolean = generatedName.matches(name) &&
        imageMarkup.findAll(text).any { it.groupValues[1] == "$ATTACHMENT_URL$name" }

    /** Whitelist the exact path layout used by the app, and reject aliases and other chats. */
    fun ownedFile(filesDir: File, sessionId: String, candidate: File): File? = runCatching {
        if (!NativeOffloadSession.valid(true, sessionId)) return null
        val root = filesDir.canonicalFile
        val path = candidate.absoluteFile.toPath()
        val base = filesDir.absoluteFile.toPath().takeIf { path.startsWith(it) } ?: root.toPath()
        if (!path.startsWith(base) || path.normalize() != path) return null
        val relative = base.relativize(path).toString()
        val outputDir = "minis-sessions/$sessionId/attachments/"
        val allowed = when {
            relative.startsWith(outputDir) -> generatedName.matches(relative.removePrefix(outputDir))
            relative.startsWith("media/") -> mediaPath.matches(relative.removePrefix("media/")) &&
                path.parent?.fileName?.toString() == sessionId
            else -> false
        }
        root.resolve(relative).takeIf { allowed && it.canonicalFile == it && it.isFile && it.canRead() }
    }.getOrNull()
}
