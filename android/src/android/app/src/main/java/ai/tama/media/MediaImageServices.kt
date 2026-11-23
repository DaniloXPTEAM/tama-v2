package ai.tama.media

import io.github.nanomuse.media.*

import ai.tama.diagnostics.LocalEligibility
import android.content.Context
import android.graphics.Bitmap
import com.openminis.app.MinisApp
import io.github.nanomuse.avatar.ImageGen
import ai.tama.router.AutoModelStore
import java.io.OutputStream

/** Keeps the Android services at the edge of the testable image dispatch gate. */
internal interface MediaImageServices {
    fun automatic(): Boolean
    fun automaticCostAllowed(): Boolean
    /** Process-local revision of automatic mode and its separate cost setting. */
    fun automaticPolicyRevision(): Long
    /** Process-local revision of the image slot, including changes away and back. */
    fun imageChoiceRevision(): Long
    /** Changes for any account while the route is being resolved, not only the selected one. */
    fun accountRevision(): Long
    /** The dispatcher must check this independently from route and image approval. */
    fun freeImagesOnly(endpoint: ImageGen.Endpoint? = null): Boolean = false
    suspend fun observeCliImageScope(sessionId: String?): () -> CliImageScope.State =
        { CliImageScope.State.UNRESTRICTED }
    suspend fun observeReferenceScope(sessionId: String): () -> CliImageScope.State = observeCliImageScope(sessionId)
    fun hasDeclaredFreeImage(): Boolean = false
    fun declaredFree(endpoint: ImageGen.Endpoint): Boolean = false
    fun chooseDeclaredFree(excluded: Set<Pair<String, String>>): AutoImageSelection.Selection? = null
    fun modelCostAllowed(): Boolean
    /** Revocation witness spanning a single attempt; it is not a permission. */
    fun observeModelCost(): () -> Boolean
    fun observeCostSetting(): () -> Boolean {
        val allowed = modelCostAllowed()
        val granted = observeModelCost()
        return { if (allowed) granted() else !modelCostAllowed() }
    }
    fun chooseReferenceEditor(freeOnly: Boolean, onEvaluation: (LocalEligibility) -> Unit): AutoImageSelection.Selection? = null
    fun choose(): AutoImageSelection.Selection?
    fun mayChooseAgnes() = false
    fun chooseScopedGeneration(freeOnly: Boolean) = if (freeOnly) chooseDeclaredFree(emptySet()) else choose()
    fun revalidate(selection: AutoImageSelection.Selection): ImageGen.Endpoint?
    fun manualEndpoint(): ImageGen.Endpoint?
    fun scopedManualEndpoint(): ImageGen.Endpoint? = manualEndpoint()
    fun agentEndpoint(): ImageGen.Endpoint?
    fun hasConfiguredImage(): Boolean = manualEndpoint() != null
    fun selectionProblem(): CustomImageRoute.Problem? = null
    fun referenceProblem(endpoint: ImageGen.Endpoint): CustomImageRoute.Problem? = null
    fun referenceAccountFreeOnly(endpoint: ImageGen.Endpoint) = freeImagesOnly(endpoint)
    fun automaticSelectionProblem(): CustomImageRoute.Problem? = null
    /** Called at the transport boundary and, for URL results, before download. */
    suspend fun generate(
        endpoint: ImageGen.Endpoint, prompt: String, size: String, allowFormatRetry: Boolean,
        beforeRequest: (() -> Unit)? = null,
    ): MediaPicture
    suspend fun edit(
        endpoint: ImageGen.Endpoint, reference: Bitmap, prompt: String,
        beforeRequest: (() -> Unit)? = null,
    ): MediaPicture
    suspend fun editAgnes(
        endpoint: ImageGen.Endpoint, references: List<ByteArray>, prompt: String, size: String, beforeRequest: (() -> Unit)?,
    ): MediaPicture = throw ImageDispatch.AuthorizationChanged()
    /** Only the native person-facing lanes may carry one exact consent to Agnes. */
    suspend fun scopedAgnes(
        endpoint: ImageGen.Endpoint, references: List<ByteArray>, prompt: String, size: String,
        consent: AgnesImageConsent, beforeRequest: (() -> Unit)?,
    ): MediaPicture = if (references.isEmpty()) generate(endpoint, prompt, size, false, beforeRequest)
        else editAgnes(endpoint, references, prompt, size, beforeRequest)
}

internal fun interface MediaPicture {
    val aspectRatio: String? get() = null
    fun writeTo(output: OutputStream): Boolean
}

internal class AndroidMediaImageServices(private val context: Context) : MediaImageServices {
    override fun automatic() = AutoModelStore.enabled(context)
    override fun automaticCostAllowed() = ai.tama.router.AutomaticCostGuard.permits(context)
    override fun automaticPolicyRevision() = AutoModelStore.automaticPolicyRevision()
    override fun imageChoiceRevision() = ImageGen.imageChoiceRevision()
    override fun accountRevision() = ai.tama.router.AutoModelRuntime.accountRevision()
    override fun freeImagesOnly(endpoint: ImageGen.Endpoint?) =
        ImageGen.freeImagesOnly(context) || if (endpoint == null) ImageGen.noFreeImageAvailable(context)
        else ImageGen.freeImagesOnly(context, endpoint.instanceId)
    override suspend fun observeCliImageScope(sessionId: String?) = observeScope(sessionId, localReference = false)
    override suspend fun observeReferenceScope(sessionId: String) = observeScope(sessionId, localReference = true)

    private suspend fun observeScope(sessionId: String?, localReference: Boolean): () -> CliImageScope.State {
        val changed = CliImageScope.State.CHANGED
        val app = context.applicationContext as? MinisApp ?: return { changed }
        val providers = app.providerRepositoryOrNull ?: return { changed }
        val chat = app.chatRepositoryOrNull ?: return { changed }
        val (binding, current) = chat.nmObserveBinding(sessionId ?: return { changed }) ?: return { changed }
        val accounts = CliImageScope.chatAccounts(binding, providers.config.value)
        return {
            val config = providers.config.value
            when {
                !current() || accounts != CliImageScope.chatAccounts(binding, config) ||
                    accounts.any { id -> config.instances.none { it.id == id } } -> changed
                // A local reference edit needs no chat route. The active and
                // image-account free-only guards are checked separately.
                accounts.isEmpty() && !localReference -> changed
                config.instances.any { it.id in accounts && providers.tamaFreeChatOnly(it) } -> CliImageScope.State.FREE_ONLY
                else -> CliImageScope.State.UNRESTRICTED
            }
        }
    }
    override fun chooseDeclaredFree(excluded: Set<Pair<String, String>>) = AutoImageSelection.choose(context, freeOnly = true, excluded = excluded)
    override fun modelCostAllowed() = ai.tama.pricing.ModelCostGuard.permits()
    override fun observeModelCost(): () -> Boolean {
        val observation = ai.tama.pricing.ModelCostGuard.observe()
        return observation::isCurrent
    }
    override fun observeCostSetting(): () -> Boolean = ai.tama.pricing.ModelCostGuard.observeState()::isCurrent
    override fun choose() = AutoImageSelection.choose(context)
    override fun mayChooseAgnes(): Boolean {
        val saved = ImageGen.savedChoice(context)
        return if (saved == null) ImageGen.agnesAccounts(context).isNotEmpty()
        else (context.applicationContext as? MinisApp)?.providerRepositoryOrNull?.instance(saved.instanceId)?.let(AgnesImages::account) == true
    }
    override fun chooseScopedGeneration(freeOnly: Boolean) = AutoImageSelection.choose(context, freeOnly, allowAgnesConsent = true)
    override fun chooseReferenceEditor(freeOnly: Boolean, onEvaluation: (LocalEligibility) -> Unit) =
        AutoImageSelection.choose(context, freeOnly, referenceEditor = true, onEvaluation = onEvaluation)
    override fun revalidate(selection: AutoImageSelection.Selection) = AutoImageSelection.endpointIfStillAllowed(context, selection)
    // ProviderInstance is mutable. Snapshot it so a route changed during a
    // permission dialog cannot compare equal merely because both endpoints
    // reference the same object.
    override fun manualEndpoint() = MediaModels.imageEndpoint(context)?.let { it.copy(instance = it.instance.copy()) }
    override fun scopedManualEndpoint(): ImageGen.Endpoint? = manualEndpoint()?.takeUnless { endpoint ->
        // An explicit 2.0 pin still works. Do not substitute 2.0 for a missing
        // Studio 2.1 default in a native operation.
        AgnesImages.route(endpoint.instance) && endpoint.model == AgnesImages.FLASH_20 && ImageGen.savedChoice(context) == null
    }
    override fun agentEndpoint() = MediaModels.agentImageEndpoint(context)
    override fun hasConfiguredImage() = manualEndpoint() != null || AutoImageSelection.hasRegisteredImage(context)
    override fun selectionProblem() = ImageGen.selectionProblem(context)
    override fun referenceAccountFreeOnly(endpoint: ImageGen.Endpoint) = ImageGen.freeImagesOnly(context, endpoint.instanceId)
    override fun referenceProblem(endpoint: ImageGen.Endpoint): CustomImageRoute.Problem? {
        val repo = (context.applicationContext as? MinisApp)?.providerRepositoryOrNull ?: return CustomImageRoute.Problem.AGNES_UNAVAILABLE
        val entries = repo.entriesFor(endpoint.instanceId).filter { it.baseModel.id == endpoint.model }
        val entry = AgnesImages.registeredEntry(entries)
        return when {
            !AgnesImages.route(endpoint.instance) -> CustomImageRoute.Problem.AGNES_UNAVAILABLE
            AgnesImages.studio21(endpoint.instance, endpoint.model) && entry == null ->
                CustomImageRoute.Problem.AGNES_IMAGE_NEEDS_ENTRY
            !AgnesImages.supportsOperation(endpoint.model, entry?.model, true) -> CustomImageRoute.Problem.AGNES_IMAGE_CAPABILITY_OFF
            entry != null && AutoModelStore.inspectImageReview(context, AutoModelStore.identity(entry, endpoint.instance)).second == false ->
                CustomImageRoute.Problem.AGNES_IMAGE_CAPABILITY_OFF
            !ImageGen.agnesEndpointCurrent(context, endpoint, hasReference = true) -> CustomImageRoute.Problem.AGNES_UNAVAILABLE
            else -> null
        }
    }
    override fun automaticSelectionProblem() = AutoImageSelection.agnesSetup(context)?.problem

    override suspend fun generate(
        endpoint: ImageGen.Endpoint, prompt: String, size: String, allowFormatRetry: Boolean,
        beforeRequest: (() -> Unit)?,
    ): MediaPicture = picture(ImageGen.generate(context, endpoint, prompt, size, allowFormatRetry, beforeRequest),
        AgnesImages.route(endpoint.instance))

    override suspend fun edit(
        endpoint: ImageGen.Endpoint, reference: Bitmap, prompt: String, beforeRequest: (() -> Unit)?,
    ): MediaPicture = picture(ImageGen.edit(context, endpoint, reference, prompt,
        allowFormatRetry = com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test",
        beforeRequest = beforeRequest))

    override suspend fun editAgnes(
        endpoint: ImageGen.Endpoint, references: List<ByteArray>, prompt: String, size: String, beforeRequest: (() -> Unit)?,
    ): MediaPicture = picture(ImageGen.editAgnes(context, endpoint, prompt, size, references, beforeRequest), true)

    override suspend fun scopedAgnes(
        endpoint: ImageGen.Endpoint, references: List<ByteArray>, prompt: String, size: String,
        consent: AgnesImageConsent, beforeRequest: (() -> Unit)?,
    ): MediaPicture = picture(ImageGen.scopedAgnes(context, endpoint, prompt, size, references, consent, beforeRequest), true)

    private fun picture(bitmap: Bitmap, agnes: Boolean = false) = object : MediaPicture {
        override val aspectRatio = if (agnes) AgnesImages.aspectRatio(bitmap.width, bitmap.height) else null
        override fun writeTo(output: OutputStream) = bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
    }
}
