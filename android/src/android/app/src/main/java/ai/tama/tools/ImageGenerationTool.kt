package ai.tama.tools

import com.openminis.app.tools.*

import android.content.Context
import com.openminis.app.BuildConfig
import com.openminis.app.R
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.sandbox.NativeOffloadResult
import ai.tama.media.ImageDispatch
import ai.tama.media.CustomImageRoute
import ai.tama.media.ImageToolPresentation
import io.github.nanomuse.media.MediaOffloadHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Native text-to-image tool. It shares the CLI's consent, route and output handling. */
object ImageGenerationTool {
    const val NAME = "generate_image"
    private val parallel get() = BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"

    fun definition() = AgentToolDefinition(
        name = NAME,
        description = "Generate one image only when the user asks. May incur a charge. " +
            (if (parallel) "The app shows a saved image. Do not print the tool JSON or image path. "
                else "Use the returned markdown in the answer. ") + "Do not retry a failed image request.",
        parameters = mapOf(
            "prompt" to AgentToolParam("string", "Description of the image to generate."),
            "size" to AgentToolParam("string", "Optional WIDTHxHEIGHT, each from 128 to 4096, for example 1024x1024."),
        ),
        required = listOf("prompt"),
        propertyOrdering = listOf("prompt", "size"),
    )

    suspend fun execute(
        argsJson: String, sessionId: String, context: Context, ownKeyChat: Boolean = false,
        freeOnly: Boolean = false, chatFreeOnly: Boolean = false, personShortcut: Boolean = false,
    ): ToolExecutionResult {
        val title = context.getString(R.string.nm_models_image_title)
        val result = try {
            withContext(Dispatchers.IO) {
                val attachments = if (parallel) File(context.filesDir, "minis-sessions/$sessionId/attachments") else null
                execute(argsJson, title, attachments) { prompt, size ->
                    MediaOffloadHandler(context).generateImage(prompt, size, sessionId, freeOnly, chatFreeOnly, personShortcut)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!parallel) throw e
            ToolExecutionResult("{}", false, toolTitle = title)
        }
        if (!parallel || result.success) return result
        // The provider may echo the person's prompt or a credential in any error.
        // Only locally authored text and fixed settings links enter history or the model.
        return result.copy(output = ImageToolPresentation.sanitizedFailure(
            result.output, failureMessages(context, ownKeyChat), context.getString(
                if (ownKeyChat) R.string.nm_image_detail_failed else R.string.nm_image_request_failed,
            ),
            neutralCharge = ownKeyChat,
            retryHint = { message, seconds -> CustomImageRoute.withRetryHint(context, message, seconds) },
            explainCostRefusal = if (ownKeyChat && !io.github.nanomuse.avatar.ImageGen.isChosen(context))
                ({ ai.tama.media.OwnKeyChatImage.costFailureCode(context) }) else null,
        ))
    }

    /** Localized fixed text shared by the native tool and its shortcut presentation. */
    internal fun failureMessages(context: Context, ownKeyChat: Boolean = false): Map<String, String> = mapOf(
        "no_image_model" to context.getString(R.string.nm_image_provider_missing),
        "no_approved_image_model" to context.getString(R.string.nm_auto_image_missing),
        "automatic_image_cost_unverified" to context.getString(R.string.nm_auto_reason_unverified_cost),
        "image_cost_unverified" to context.getString(R.string.nm_model_cost_blocked),
        "image_authorization_changed" to context.getString(R.string.nm_auto_image_changed),
        "permission_denied" to context.getString(R.string.nm_image_permission_denied),
        "automatic_image_edit_unavailable" to context.getString(R.string.nm_auto_image_edit_blocked),
        "media_model_change_blocked" to context.getString(R.string.nm_media_model_change_blocked),
        "invalid_image_request" to context.getString(R.string.nm_image_guard_invalid),
        "no_confirmed_image_generator" to context.getString(R.string.nm_own_image_no_generator),
        "no_verified_free_image_generator" to context.getString(R.string.nm_free_image_unavailable),
        "image_attachment_missing" to context.getString(R.string.filepreview_image_load_error),
        "image_failed" to context.getString(if (ownKeyChat) R.string.nm_image_detail_failed else R.string.nm_image_request_failed),
    ) + ai.tama.media.CustomImageRoute.Problem.entries.associate { it.code to context.getString(it.message) }

    /** Injectable edge for tests; no client is created unless all arguments are valid. */
    internal suspend fun execute(
        argsJson: String,
        title: String,
        attachmentsDir: File? = null,
        send: suspend (prompt: String, size: String?) -> NativeOffloadResult,
    ): ToolExecutionResult {
        val args = try { JSONObject(argsJson) } catch (_: Exception) {
            return ToolExecutionResult("Invalid generate_image arguments; no image was requested.", false, toolTitle = title)
        }
        if (args.keys().asSequence().any { it != "prompt" && it != "size" }) {
            return ToolExecutionResult("Unsupported generate_image parameter; no image was requested.", false, toolTitle = title)
        }
        val prompt = (args.opt("prompt") as? String)?.trim()
        if (prompt.isNullOrBlank() || prompt.length > 4_000) {
            return ToolExecutionResult("A non-empty image prompt of at most 4000 characters is required.", false, toolTitle = title)
        }
        val rawSize = args.opt("size")
        val size = when {
            !args.has("size") || args.isNull("size") -> null
            rawSize is String && ImageDispatch.validSize(rawSize) -> rawSize
            else -> return ToolExecutionResult("Image size must be WIDTHxHEIGHT, each from 128 to 4096; no image was requested.", false, toolTitle = title)
        }
        val result = send(prompt, size)
        val toolResult = ToolExecutionResult(result.output, result.exitCode == 0, toolTitle = title)
        return if (attachmentsDir == null) toolResult else ImageToolPresentation.attachSavedPng(toolResult, attachmentsDir)
    }
}
