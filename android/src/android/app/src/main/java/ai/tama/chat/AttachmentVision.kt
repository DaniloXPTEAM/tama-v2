package ai.tama.chat

import ai.tama.router.Need
import ai.tama.router.Profile
import ai.tama.router.Route
import ai.tama.router.ToolGroup
import ai.tama.router.ShortcutParser
import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.LLMMessage
import java.io.File

/** Request-only view for a text model. Saved attachments and native-vision requests are unchanged. */
internal object AttachmentVision {
    private val describe = Regex(
        "^(?:(?:por favor|please) )?(?:(?:descreva|descreve|analise|leia|transcreva) (?:o texto d[ae] )?(?:esta |essa |a )?(?:foto|imagem|captura de tela)|" +
            "(?:o que (?:ha|tem|aparece|esta escrito) (?:na|nesta|nessa) (?:foto|imagem|captura de tela))|" +
            "(?:describe|analyze|analyse|read|transcribe|what is in) (?:(?:the text in )?(?:this |that |the )?)(?:image|photo|picture|screenshot))[.?!]*$",
    )

    // An explicit visual question needs native vision, not tools just because the image has upload metadata.
    fun automaticDescription(text: String, hasImage: Boolean, configuredProfile: Profile?): Route.Chat? =
        if (hasImage && configuredProfile == null && describe.matches(ShortcutParser.normalized(text.trim())))
            Route.Chat(Profile.LEAN, emptySet(), setOf(Need.CHAT, Need.VISION), referenceImage = true)
        else null

    // The existing documented chat tickets do not license a request with pixels.
    fun automaticPixelsAllowed(generalCost: Boolean, automaticCost: Boolean, freeOnly: Boolean): Boolean =
        generalCost && automaticCost && !freeOnly

    fun withReadTool(route: Route.Chat, override: Profile?): Route.Chat {
        if (Need.VISION !in route.needs) return route
        val raise = override == null && route.profile == Profile.LEAN && !route.budgetLimited
        return route.copy(
            profile = if (raise) Profile.BASIC else route.profile,
            hints = route.hints + ToolGroup.VISION,
        )
    }

    fun withNativeVision(route: Route.Chat): Route.Chat = if (ToolGroup.VISION !in route.hints) route else route.copy(
        profile = if (route.requestedProfile == Profile.LEAN && !route.budgetLimited && route.profile == Profile.BASIC)
            Profile.LEAN else route.profile,
        hints = route.hints - ToolGroup.VISION,
    )

    /** A retry by the model is not a new request by the person. */
    class ReadAttempt(alreadyReturned: Boolean = false) {
        @Volatile var consumed: Boolean = alreadyReturned
            private set

        @Synchronized fun take(): Boolean {
            if (consumed) return false
            consumed = true
            return true
        }
    }

    /** Keeps the current request's reservation when Stop/Resume restarts the agent loop. */
    class RequestReads {
        private var requestId: String? = null
        private var attempt = ReadAttempt()

        @Synchronized fun forRequest(id: String?, alreadyReturned: Boolean = false): ReadAttempt {
            // Auxiliary vision should be tied to a person request that already owns a saved row.
            if (id == null) return ReadAttempt(alreadyReturned = true)
            if (requestId != id) {
                requestId = id
                attempt = ReadAttempt()
            }
            if (alreadyReturned) attempt.take()
            return attempt
        }
    }

    fun linuxPath(path: String): String? = try {
        val linux = if (path.startsWith("minis://")) "/var/minis/" +
            java.net.URLDecoder.decode(path.removePrefix("minis://"), "UTF-8") else path
        linux.takeIf { it.startsWith('/') && '\u0000' !in it && it.split('/').none { part -> part == ".." || part == "." } }
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Validate the resolver's real target before reading session-local files. */
    fun sessionFile(sessions: File, sessionId: String, linuxPath: String, resolved: File): File? = try {
        val root = sessions.canonicalFile.toPath()
        val owner = sessions.resolve(sessionId).canonicalFile.toPath()
        val target = resolved.canonicalFile
        val subdir = linuxPath.removePrefix("/var/minis/").substringBefore('/')
        val sessionNamespace = linuxPath.startsWith("/var/minis/") &&
            subdir in setOf("attachments", "offloads", "workspace", "browser")
        val allowed = if (sessionNamespace) target.toPath().startsWith(owner.resolve(subdir))
            else !target.toPath().startsWith(root) || target.toPath().startsWith(owner)
        target.takeIf { owner.parent == root && owner.fileName.toString() == sessionId &&
            allowed && target.isFile && target.canRead() }
    } catch (_: Exception) {
        null
    }

    fun paths(message: LLMMessage): List<String?> = message.contentParts
        .filterIsInstance<AgentContentPart.ImageData>().map { it.linuxPath }
        .ifEmpty { message.imageParts.map { it.linuxPath } }

    fun hasPixels(message: LLMMessage): Boolean = message.imageParts.isNotEmpty() || message.contentParts.any {
        it is AgentContentPart.ImageData || (it is AgentContentPart.ToolResult && it.imageData != null)
    }

    fun pixelsForReview(message: LLMMessage): List<ByteArray> = if (message.contentParts.isEmpty()) {
        message.imageParts.map { it.data }
    } else message.contentParts.mapNotNull {
        when (it) {
            is AgentContentPart.ImageData -> it.data
            is AgentContentPart.ToolResult -> it.imageData
            else -> null
        }
    }

    /** Old pixels are not a fresh request. Retain text, descriptions and structured tool pairs. */
    fun currentPixels(history: List<LLMMessage>, request: LLMMessage?): List<LLMMessage> {
        val start = if (request == null) -1 else history.indexOfLast {
            it === request || (request.dbMessageId != null && it.dbMessageId == request.dbMessageId)
        }
        return history.mapIndexed { index, message ->
            if ((start >= 0 && index >= start) || !hasPixels(message)) return@mapIndexed message
            val parts = message.contentParts.mapNotNull {
                when (it) {
                    is AgentContentPart.ImageData -> null
                    is AgentContentPart.ToolResult -> if (it.imageData == null) it else it.copy(
                        imageData = null, imageMimeType = null, imageLinuxPath = null,
                    )
                    else -> it
                }
            }
            val content = if (parts.isEmpty() && message.content.isBlank() && message.audioParts.isEmpty())
                "[Earlier image not included in this request.]" else message.content
            message.copy(imageParts = emptyList(), content = content, contentParts = parts)
        }
    }

    fun forTextModel(history: List<LLMMessage>): List<LLMMessage> = history.map { message ->
        if (message.role != LLMMessage.Role.USER) return@map message
        val paths = paths(message)
        val partsWithoutToolPixels = message.contentParts.map { part ->
            if (part is AgentContentPart.ToolResult && part.imageData != null) {
                val location = part.imageLinuxPath?.let { " Source file: $it." }.orEmpty()
                part.copy(content = part.content + "\n[The tool also returned an image; this chat cannot see those pixels.$location]",
                    imageData = null, imageMimeType = null)
            } else part
        }
        if (paths.isEmpty()) return@map if (partsWithoutToolPixels == message.contentParts) message
            else message.copy(contentParts = partsWithoutToolPixels)
        fun hint(path: String?) = AgentContentPart.Text(if (path == null) {
            "[Image attached but no readable session file is available. Do not claim to see it.]"
        } else {
            "[Image attached at $path. This chat cannot see pixels. If read_image is offered, call it with this " +
                "path before interpreting the image, unless the conversation already has a result for this file. " +
                "The auxiliary group can attempt one file per user request, not retry a failure. Its result is a description, not an image edit. For a reference image, use an " +
                "eligible, authorized edit route that takes the file. A new image based on a description is not an " +
                "edit or an exact reference; do not substitute it without the user's agreement.]"
        })
        val parts = if (message.contentParts.any { it is AgentContentPart.ImageData }) {
            partsWithoutToolPixels.map { if (it is AgentContentPart.ImageData) hint(it.linuxPath) else it }
        } else if (message.contentParts.isEmpty() && message.content.isNotEmpty()) {
            listOf(AgentContentPart.Text(message.content)) + paths.map(::hint)
        } else partsWithoutToolPixels + paths.map(::hint)
        message.copy(imageParts = emptyList(), contentParts = parts)
    }
}
