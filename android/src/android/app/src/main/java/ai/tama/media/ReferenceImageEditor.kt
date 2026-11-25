package ai.tama.media

import ai.tama.diagnostics.DiagnosticReport
import ai.tama.diagnostics.LocalEligibility
import ai.tama.diagnostics.DiagnosticReport.ImageApproval
import ai.tama.diagnostics.DiagnosticReport.ImageAttempt
import ai.tama.diagnostics.DiagnosticReport.ImageDispatch as DispatchEvidence
import ai.tama.diagnostics.DiagnosticReport.ImageLane
import ai.tama.diagnostics.DiagnosticReport.ImageOutcome
import ai.tama.diagnostics.DiagnosticReport.ImageRoute
import ai.tama.diagnostics.DiagnosticReport.ImageStage
import ai.tama.net.NativeOffloadSession
import ai.tama.pricing.ModelCostGuard
import ai.tama.router.Shortcut
import com.openminis.app.BuildConfig
import com.openminis.app.R
import com.openminis.app.tools.ToolExecutionResult
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.nanomuse.avatar.ImageGen
import io.github.nanomuse.media.MediaOffloadHandler
import java.io.DataInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Host-owned adapter to the existing Agnes reference editor. No chat, shell or remembered grant. */
internal class ReferenceImageEditor(
    private val context: Context,
    private val images: MediaImageServices = AndroidMediaImageServices(context),
    private val permission: MediaImageGate = AndroidMediaImageGate(context, actionTitle = R.string.nm_reference_edit_title),
    private val decodable: (File) -> Boolean = ::canDecode,
) {
    sealed interface Result {
        data class Saved(val markdown: String, val imageName: String) : Result
        data class Blocked(
            val message: Int, val settings: String? = null, val route: String? = null, val retryAfterSeconds: Int? = null,
        ) : Result
    }

    /** [chatFreeOnly] describes the conversation, not the independently approved edit. */
    suspend fun run(
        sessionId: String, edit: Shortcut.ReferenceEdit, sources: List<ReferenceEditAttachment.Saved>, chatFreeOnly: Boolean,
        profile: DiagnosticReport.SelectedProfile = DiagnosticReport.SelectedProfile.UNAVAILABLE,
        showReferencePreview: Boolean = false,
        onSelection: (LocalEligibility) -> Unit = {},
        onEvidence: (ImageAttempt) -> Unit = {},
    ): Result = withContext(Dispatchers.IO) {
        if (BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test") return@withContext failed()
        val prompt = edit.prompt
        val managedFreeAtStart = CliImageScope.freeDuringTurn(sessionId)
        val revision = images.automaticPolicyRevision()
        val automatic = images.automatic()
        val generalCost = images.modelCostAllowed()
        val automaticCost = images.automaticCostAllowed()
        val stableMode = revision == images.automaticPolicyRevision()
        var evidence = ImageAttempt(
            automatic.takeIf { stableMode }, generalCost, automaticCost.takeIf { stableMode },
            profile, DiagnosticReport.LastProfile.NOT_USED, ImageLane.REFERENCE_EDIT, ImageStage.MODE,
        )
        fun record(next: ImageAttempt) { evidence = next; onEvidence(next) }
        fun stage(at: ImageStage) = record(evidence.copy(stage = at))
        var selectedRoute: String? = null
        var eligibility: DiagnosticReport.Eligibility? = null
        fun block(reason: ImageOutcome, reply: Result.Blocked): Result.Blocked {
            record(evidence.copy(outcome = reason))
            return reply.copy(route = selectedRoute)
        }
        fun changed() = block(ImageOutcome.AUTHORIZATION_CHANGED, modelSettings(R.string.nm_auto_image_changed))
        fun missingFile(message: Int = R.string.nm_reference_edit_attachment) =
            block(ImageOutcome.REFERENCE_UNAVAILABLE, Result.Blocked(message))
        fun unverifiedCost() = block(ImageOutcome.MODEL_COST_BLOCKED, modelSettings(
            if (automatic) R.string.nm_model_cost_blocked else R.string.nm_reference_edit_cost,
        ))
        fun freeOnly() = block(ImageOutcome.FREE_ONLY_BLOCKED, mediaSettings(R.string.nm_image_free_only_action))
        fun noRoute(message: Int = R.string.nm_reference_edit_route) =
            block(ImageOutcome.MANUAL_ROUTE_UNAVAILABLE, mediaSettings(message))
        fun unconfirmed() = block(ImageOutcome.EDIT_UNCONFIRMED, failed())
        record(evidence)
        if (!NativeOffloadSession.valid(true, sessionId) || prompt.isBlank() || prompt.length > 4_000) return@withContext missingFile()
        if (!stableMode) return@withContext changed()
        stage(ImageStage.ATTACHMENT)
        val slot = images.imageChoiceRevision()
        val account = images.accountRevision()
        val owner = currentCoroutineContext()
        val attachments = File(context.filesDir.canonicalFile, "minis-sessions/$sessionId/attachments")
        if (edit.minimumReferences !in 1..ReferenceEditAttachment.MAX_COUNT ||
            sources.size !in edit.minimumReferences..ReferenceEditAttachment.MAX_COUNT) return@withContext missingFile()
        val media = File(context.filesDir.canonicalFile, "media")
        fun originalIsOwned(source: ReferenceEditAttachment.Saved): Boolean {
            val original = source.original.absoluteFile
            val expected = media.resolve(source.ref.relativePath)
            return original.canonicalFile == expected && expected.toPath().normalize() == expected.toPath() &&
                expected.toPath().startsWith(media.toPath()) && expected.parentFile?.name == sessionId &&
                original.isFile && original.canRead()
        }
        val originals = sources.toList()
        val referenceBytes = originals.map { source ->
            owner.ensureActive()
            try {
                if (!originalIsOwned(source)) return@withContext missingFile()
                val length = source.original.length()
                if (length > AgnesImages.STUDIO_REFERENCE_BYTES) return@withContext missingFile(R.string.nm_agnes_image_reference_size)
                if (length < 12) return@withContext missingFile(R.string.nm_agnes_image_reference_format)
                // Bounded exact read. A concurrent extension/truncation is not another reference.
                val bytes = ByteArray(length.toInt())
                DataInputStream(Files.newInputStream(source.original.toPath(), LinkOption.NOFOLLOW_LINKS)).use { input ->
                    input.readFully(bytes)
                    if (input.read() != -1) return@withContext missingFile()
                }
                if (AgnesImages.mimeType(bytes) == null || !decodable(source.original)) {
                    return@withContext missingFile(R.string.nm_agnes_image_reference_format)
                }
                bytes
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@withContext missingFile()
            }
        }
        val digests = referenceBytes.map { MessageDigest.getInstance("SHA-256").digest(it) }
        owner.ensureActive()
        stage(ImageStage.EDITOR_SELECTION)
        val scope = try {
            images.observeReferenceScope(sessionId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withContext changed()
        }
        val binding = scope()
        if (binding == CliImageScope.State.CHANGED) return@withContext changed()
        val sessionRestricted = chatFreeOnly || binding == CliImageScope.State.FREE_ONLY ||
            managedFreeAtStart || CliImageScope.freeDuringTurn(sessionId)
        val selection = if (automatic) {
            // The selector checks the exact editor and its image approval. It
            // treats an inherited chat restriction separately from Studio consent.
            images.chooseReferenceEditor(sessionRestricted) { decision ->
                eligibility = decision.report
                onSelection(decision)
                record(evidence.copy(eligibility = decision.report))
            } ?: run {
                val gates = eligibility?.rows.orEmpty().map { it.gate }.toSet()
                val problem = images.automaticSelectionProblem() ?: images.selectionProblem()
                return@withContext when {
                    DiagnosticReport.EligibilityGate.FREE_ONLY_BLOCKED in gates -> freeOnly()
                    DiagnosticReport.EligibilityGate.PAYMENT_REQUIRED in gates ->
                        block(ImageOutcome.AUTO_NO_EDIT_ROUTE, mediaSettings(R.string.nm_agnes_image_payment))
                    DiagnosticReport.EligibilityGate.NOT_APPROVED in gates ->
                        block(ImageOutcome.AUTO_NO_EDIT_ROUTE, mediaSettings(R.string.nm_agnes_review_image_help))
                    DiagnosticReport.EligibilityGate.NO_CREDENTIAL in gates ->
                        block(ImageOutcome.AUTO_NO_EDIT_ROUTE, mediaSettings(R.string.nm_image_key_missing))
                    DiagnosticReport.EligibilityGate.UNKNOWN_CAPABILITY in gates ->
                        block(ImageOutcome.AUTO_NO_EDIT_ROUTE, mediaSettings(R.string.nm_image_capability_missing))
                    else -> block(ImageOutcome.AUTO_NO_EDIT_ROUTE, mediaSettings(problem?.message ?: R.string.nm_reference_edit_route))
                }
            }
        } else null
        if (!automatic) images.selectionProblem()?.let { return@withContext noRoute(it.message) }
        val endpoint = if (selection != null) images.revalidate(selection) ?: return@withContext changed()
            else images.scopedManualEndpoint() ?: return@withContext noRoute()
        if (!AgnesImages.route(endpoint.instance) || AgnesImages.model(endpoint.model) == null || endpoint.apiKey.isBlank()) {
            return@withContext if (automatic) block(ImageOutcome.AUTO_NO_EDIT_ROUTE, mediaSettings(R.string.nm_reference_edit_route)) else noRoute()
        }

        val studio21 = AgnesImages.studio21(endpoint.instance, endpoint.model)
        if (!studio21 && referenceBytes.any { it.size > AgnesImages.MAX_REFERENCE_BYTES })
            return@withContext missingFile(R.string.nm_agnes_image_reference_size)
        images.referenceProblem(endpoint)?.let { return@withContext noRoute(it.message) }
        selectedRoute = io.github.nanomuse.net.ProviderReach.redactedText(
            "${endpoint.model} (${endpoint.label})", listOf(endpoint.apiKey), 128,
        ).replace(Regex("[\\[\\]()*_!`<>]"), "")
        fun current() {
            owner.ensureActive()
            if (images.automatic() != automatic || images.automaticPolicyRevision() != revision || images.imageChoiceRevision() != slot ||
                images.accountRevision() != account || scope() == CliImageScope.State.CHANGED ||
                images.referenceProblem(endpoint) != null ||
                (if (selection == null) images.scopedManualEndpoint() else images.revalidate(selection)) != endpoint) {
                throw ImageDispatch.AuthorizationChanged()
            }
        }
        // Pin the preflight's choice until the handler's own boundary checks. In
        // particular, a changed slot may not turn this into another editor or a generation.
        var referenceChanged = false
        val reviewedEditor = selection
        val pinned = object : MediaImageServices by images {
            override fun manualEndpoint(): ImageGen.Endpoint {
                current()
                if (automatic) throw ImageDispatch.AuthorizationChanged()
                return endpoint
            }
            override fun choose() = selection
            override fun revalidate(selection: AutoImageSelection.Selection): ImageGen.Endpoint? {
                current()
                return endpoint.takeIf { selection == reviewedEditor }
            }
            override suspend fun observeCliImageScope(sessionId: String?): () -> CliImageScope.State = scope
            override suspend fun generate(
                endpoint: ImageGen.Endpoint, prompt: String, size: String, allowFormatRetry: Boolean, beforeRequest: (() -> Unit)?,
            ): MediaPicture = throw ImageDispatch.AuthorizationChanged()
            override suspend fun edit(endpoint: ImageGen.Endpoint, reference: Bitmap, prompt: String, beforeRequest: (() -> Unit)?): MediaPicture =
                throw ImageDispatch.AuthorizationChanged()
            override suspend fun scopedAgnes(
                endpoint: ImageGen.Endpoint, references: List<ByteArray>, prompt: String, size: String,
                consent: AgnesImageConsent, beforeRequest: (() -> Unit)?,
            ): MediaPicture {
                current()
                if (references.size != referenceBytes.size || references.indices.any { references[it] !== referenceBytes[it] }) {
                    referenceChanged = true
                    throw ImageDispatch.AuthorizationChanged()
                }
                return images.scopedAgnes(endpoint, references, prompt, size, consent) {
                    val unchanged = originals.indices.all { i ->
                        owner.ensureActive()
                        runCatching {
                            originalIsOwned(originals[i]) &&
                                fingerprint(originals[i].original, referenceBytes[i].size)?.contentEquals(digests[i]) == true
                        }.getOrDefault(false)
                    }
                    if (!unchanged) {
                        referenceChanged = true
                        throw ImageDispatch.AuthorizationChanged()
                    }
                    current()
                    checkNotNull(beforeRequest).invoke()
                    // No assertion that the service received it or charged. This is
                    // after all the existing guards, at the transport boundary.
                    record(evidence.copy(stage = ImageStage.TRANSPORT,
                        route = if (automatic) ImageRoute.AUTOMATIC_AGNES_EDIT else ImageRoute.MANUAL_AGNES_EDIT,
                        dispatch = DispatchEvidence.BOUNDARY_PASSED))
                }
            }
        }
        // Display every original, in wire order, sampled from the exact bytes
        // being authorized. Never produce a partial preview or read a different file.
        val previews = if (showReferencePreview) referenceBytes.map { bytes ->
            preview(bytes) ?: return@withContext missingFile(R.string.nm_agnes_image_reference_format)
        } else emptyList()
        val witnessedGate = object : MediaImageGate by permission {
            override suspend fun allow(endpoint: ImageGen.Endpoint, prompt: String, size: String,
                                       sessionId: String?, freshApproval: Boolean): Boolean {
                check(freshApproval)
                record(evidence.copy(stage = ImageStage.OPERATION_APPROVAL, approval = ImageApproval.CHECKING))
                val allowed = if (previews.isNotEmpty()) permission.allowWithReference(endpoint, prompt, size, checkNotNull(sessionId), previews)
                    else permission.allow(endpoint, prompt, size, sessionId, freshApproval)
                record(evidence.copy(
                    stage = if (allowed) ImageStage.BEFORE_SEND else ImageStage.OPERATION_APPROVAL,
                    approval = if (allowed) ImageApproval.GRANTED_ONCE else ImageApproval.NOT_GRANTED,
                ))
                return allowed
            }
        }
        val result = try {
            stage(ImageStage.BEFORE_SEND)
            current()
            MediaOffloadHandler(context, pinned, witnessedGate).editChatReference(prompt, referenceBytes, sessionId, sessionRestricted)
        } catch (e: CancellationException) {
            throw e
        } catch (_: ImageDispatch.AuthorizationChanged) {
            return@withContext changed()
        } catch (_: OwnKeyImagePolicy.NoVerifiedFreeGenerator) {
            return@withContext freeOnly()
        } catch (_: ModelCostGuard.Blocked) {
            return@withContext unverifiedCost()
        } catch (_: Exception) {
            return@withContext unconfirmed()
        }
        owner.ensureActive()
        if (referenceChanged || result.exitCode == 2) {
            return@withContext if (evidence.dispatch == DispatchEvidence.NOT_SENT) missingFile() else unconfirmed()
        }
        if (result.exitCode != 0) {
            val error = runCatching { JSONObject(result.output) }.getOrNull()
            val code = error?.optString("error")
            return@withContext when (code) {
                "automatic_image_edit_unavailable" -> changed()
                "image_cost_unverified" -> unverifiedCost()
                "automatic_image_cost_unverified" -> if (evidence.dispatch == DispatchEvidence.NOT_SENT)
                    block(ImageOutcome.AUTOMATIC_COST_BLOCKED, modelSettings(R.string.nm_auto_reason_unverified_cost)) else unconfirmed()
                "image_authorization_changed", "no_image_model", "no_approved_image_model" -> changed()
                "no_verified_free_image_generator" -> freeOnly()
                "permission_denied" -> block(ImageOutcome.OPERATION_NOT_APPROVED,
                    Result.Blocked(R.string.nm_image_permission_needed, "minis://settings/permissions"))
                else -> {
                    val problem = CustomImageRoute.Problem.entries.firstOrNull { it.code == code } ?: return@withContext unconfirmed()
                    val reason = when (problem) {
                        CustomImageRoute.Problem.AGNES_TIMEOUT, CustomImageRoute.Problem.AGNES_NO_IMAGE,
                        CustomImageRoute.Problem.AGNES_NETWORK, CustomImageRoute.Problem.AGNES_SERVER,
                        CustomImageRoute.Problem.AGNES_NON_JSON, CustomImageRoute.Problem.AGNES_FAILED -> ImageOutcome.EDIT_UNCONFIRMED
                        else -> if (evidence.dispatch == DispatchEvidence.NOT_SENT) ImageOutcome.MANUAL_ROUTE_UNAVAILABLE
                            else ImageOutcome.EDIT_REFUSED
                    }
                    block(reason, mediaSettings(problem.message).copy(retryAfterSeconds =
                        CustomImageRoute.retryAfter(problem, error?.opt("retry_after_seconds"))))
                }
            }
        }
        stage(ImageStage.RESULT)
        if (evidence.dispatch != DispatchEvidence.BOUNDARY_PASSED) return@withContext unconfirmed()
        val saved = ImageToolPresentation.attachSavedPng(ToolExecutionResult(result.output, true), attachments)
        val markdown = ImageToolPresentation.generatedMarkdown(saved.imageFilePath) ?: return@withContext unconfirmed()
        val imageName = ConversationImages.outputName(saved.imageFilePath) ?: return@withContext unconfirmed()
        record(evidence.copy(dispatch = DispatchEvidence.IMAGE_SAVED, outcome = ImageOutcome.SAVED))
        Result.Saved(markdown, imageName)
    }

    private fun failed() = Result.Blocked(R.string.nm_image_request_failed)
    private fun modelSettings(message: Int) = Result.Blocked(message, "minis://settings/models")
    private fun mediaSettings(message: Int) = Result.Blocked(message, "minis://settings/media")

    companion object {
        private fun preview(bytes: ByteArray): Bitmap? {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
            val maxEdge = maxOf(opts.outWidth, opts.outHeight)
            opts.inSampleSize = Integer.highestOneBit(((maxEdge + 511L) / 512L).toInt()).coerceAtLeast(1)
            opts.inJustDecodeBounds = false
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }

        private fun fingerprint(file: File, expectedLength: Int): ByteArray? {
            val hash = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).use { input ->
                var count = 0
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    count += n
                    if (count > expectedLength) return null
                    hash.update(buffer, 0, n)
                }
                if (count != expectedLength) return null
            }
            return hash.digest()
        }

        /** Validate without changing the bytes that will be sent or decoding at full resolution. */
        private fun canDecode(file: File): Boolean {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return false
            options.inJustDecodeBounds = false
            options.inSampleSize = (maxOf(options.outWidth, options.outHeight) / 512).coerceAtLeast(1)
            val bitmap = BitmapFactory.decodeFile(file.path, options) ?: return false
            bitmap.recycle()
            return true
        }
    }
}
