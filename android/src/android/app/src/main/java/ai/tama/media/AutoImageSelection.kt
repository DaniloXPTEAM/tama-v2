package ai.tama.media

import ai.tama.diagnostics.DiagnosticReport
import ai.tama.diagnostics.LocalEligibility
import ai.tama.providers.KeyDestinationGuard
import ai.tama.providers.ProviderEndpoints
import android.content.Context
import com.openminis.app.BuildConfig
import com.openminis.app.MinisApp
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.repository.ProviderRepository
import io.github.nanomuse.avatar.ImageGen
import io.github.nanomuse.avatar.ImageModelRequests
import io.github.nanomuse.cloud.NanoMuseCloud
import io.github.nanomuse.cloud.ProviderCatalogue
import ai.tama.router.AutoImageRouter
import ai.tama.router.AutoModelRuntime
import ai.tama.router.AutoModelStore
import ai.tama.router.Need

/** Agent picture calls use a separately approved, exact image model and transport. */
internal object AutoImageSelection {
    private val parallel: Boolean get() = BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"

    data class Selection(
        val entryId: String,
        val providerId: String,
        val modelId: String,
        val identity: AutoModelStore.Identity,
        val accountVersion: Long,
        // The parallel app must not revive a selection after consent or capability ABA.
        val reviewVersion: Long? = null,
        val slotRevision: Long? = null,
        val freeOnly: Boolean = false,
        val paymentRefused: Set<Pair<String, String>> = emptySet(),
        val referenceEditor: Boolean = false,
        val allowAgnesConsent: Boolean = false,
    )

    private data class Entry(
        val candidate: AutoImageRouter.Candidate,
        val model: ModelEntry,
        val instance: ProviderInstance,
        val identity: AutoModelStore.Identity,
        val price: DiagnosticReport.PriceEvidence,
    )

    private fun entries(
        context: Context, repo: ProviderRepository, freeOnly: Boolean, referenceEditor: Boolean, allowAgnesConsent: Boolean,
    ): List<Entry> {
        val config = repo.config.value
        val eligible = ImageGen.eligibleInstances(context).mapTo(mutableSetOf()) { it.id }
        val cloudId = NanoMuseCloud.instance(context)?.id
        val menu = if (cloudId == null) emptySet() else NanoMuseCloud.menuModelIds(context).toSet()
        val catalogue = ProviderCatalogue.load(context)
        val allowUnverifiedCost = !freeOnly && ai.tama.router.AutomaticCostGuard.permits(context)
        // ImageGen resolves model metadata by provider/model, so duplicates could
        // otherwise use a different entry from the one the person approved.
        val duplicateProviders = config.instances.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys
        val agnesIds = config.instances.filter(AgnesImages::account).mapTo(mutableSetOf()) { it.id }
        val catalogueEntries = config.modelEntries.filterNot { it.providerInstanceId in agnesIds } +
            agnesIds.flatMap { providerId ->
                val models = config.modelEntries.filter { it.providerInstanceId == providerId }
                models.groupBy { it.baseModel.id }.values.mapNotNull(AgnesImages::registeredEntry)
            }
        val duplicateModels = catalogueEntries.groupingBy { it.providerInstanceId to it.model.id }
            .eachCount().filterValues { it > 1 }.keys
        val duplicateEntryIds = config.modelEntries.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys
        return catalogueEntries.mapNotNull { entry ->
            val instance = config.instances.find { it.id == entry.providerInstanceId } ?: return@mapNotNull null
            val identity = AutoModelStore.identity(entry, instance)
            val vendor = ProviderCatalogue.match(catalogue, instance)
            val id = entry.model.id
            val agnes = AgnesImages.account(instance)
            val exactAgnes = AgnesImages.model(id) != null
            val scoped = agnes && allowAgnesConsent
            val studio21 = scoped && AgnesImages.studio21(instance, id)
            val declaredCapability = agnes && exactAgnes && AgnesImages.supportsOperation(id, entry.model, referenceEditor)
            val capabilities = AutoModelStore.capabilities(context, identity, if (declaredCapability) setOf("image_gen")
                else vendor?.models?.get(id)?.capabilities.orEmpty())
            val key = if (agnes) repo.tamaOwnApiKey(instance) else repo.usableApiKey(instance)
            val paymentRefused = agnes && repo.tamaPaymentRefused(instance.id, id)
            val available = instance.id in eligible && (if (agnes) {
                id in ImageGen.availableModels(context, instance) && (scoped || allowUnverifiedCost)
            } else allowUnverifiedCost && (!parallel || !exactAgnes))
            val transport = instance.id !in duplicateProviders && (instance.id to id) !in duplicateModels &&
                (!parallel || entry.id !in duplicateEntryIds) && ImageModelRequests.supportsAutomaticGeneration(instance, id) &&
                (instance.id != cloudId || id in menu) && (!referenceEditor || agnes && exactAgnes)
            val accessBlock = if (!scoped) null else when {
                key != null && !KeyDestinationGuard.permits(key, ProviderEndpoints.AGNES_BASE) -> AutoImageRouter.AccessBlock.DESTINATION
                paymentRefused -> AutoImageRouter.AccessBlock.PAYMENT
                // The per-key list/chat filter is not an image permission. The
                // Studio operation will ask for its own consent even with it on.
                !studio21 && (freeOnly || ImageGen.freeImagesOnly(context, instance.id)) -> AutoImageRouter.AccessBlock.FREE_ONLY
                else -> null
            }
            val price = if (paymentRefused) DiagnosticReport.PriceEvidence.PAYMENT_REQUIRED else DiagnosticReport.PriceEvidence.UNKNOWN
            val candidate = AutoImageRouter.Candidate(
                entryId = entry.id, providerId = instance.id, modelId = id,
                enabled = instance.isEnabled, visible = !entry.isHidden,
                // An explicitly keyless compatible endpoint is represented by an empty string.
                credentialed = key != null,
                supportedTransport = transport && (scoped || referenceEditor || available),
                confirmedImageGeneration = Need.IMAGE_GENERATION in capabilities && (!agnes || declaredCapability),
                imageApproved = AutoModelStore.imageApproved(context, identity),
                accessBlock = accessBlock,
            )
            Entry(candidate, entry, instance, identity, price)
        }
    }

    /** Distinguish no configured image model from a configured but unapproved one. */
    fun hasRegisteredImage(context: Context): Boolean {
        val app = context.applicationContext as? MinisApp ?: return false
        val repo = app.providerRepositoryOrNull ?: return false
        return entries(context, repo, freeOnly = false, referenceEditor = false, allowAgnesConsent = false).any {
            it.candidate.confirmedImageGeneration || "image" in it.model.model.outputModalities.orEmpty() ||
                ImageGen.looksLikeImageModel(it.model.model.id)
        }
    }

    // This is the same exact Agnes identity used by entries(), with no alternative
    // provider or approval guessed from the name. A direct Manual pick can exist
    // without a registered row, but only a registered entry can carry Auto consent.
    data class AgnesSetup(
        val providerId: String, val modelId: String, val entryId: String?, val problem: CustomImageRoute.Problem?,
        val slotRevision: Long, val accountVersion: Long,
    )

    fun agnesSetup(context: Context): AgnesSetup? {
        if (!parallel) return null
        val repo = (context.applicationContext as? MinisApp)?.providerRepositoryOrNull ?: return null
        val revision = ImageGen.imageChoiceRevision()
        val endpoint = ImageGen.endpoint(context) ?: return null
        if (!AgnesImages.route(endpoint.instance) || AgnesImages.model(endpoint.model) == null) return null
        val config = repo.config.value
        val live = config.instances.singleOrNull { it.id == endpoint.instanceId }?.takeIf { it == endpoint.instance } ?: return null
        val version = AutoModelRuntime.accountVersion(live.id)
        val matching = config.modelEntries.filter { it.providerInstanceId == live.id && it.baseModel.id == endpoint.model }
        val entry = AgnesImages.registeredEntry(matching)
        val problem = when {
            matching.isEmpty() -> CustomImageRoute.Problem.AGNES_IMAGE_NEEDS_ENTRY
            entry == null || entry.model.id != endpoint.model || config.modelEntries.count { it.id == entry.id } != 1 ->
                CustomImageRoute.Problem.AGNES_IMAGE_AMBIGUOUS
            entry.isHidden -> return null
            else -> {
                val (approved, override) = AutoModelStore.inspectImageReview(context, AutoModelStore.identity(entry, live))
                when {
                    override == false -> CustomImageRoute.Problem.AGNES_IMAGE_CAPABILITY_OFF
                    !approved -> CustomImageRoute.Problem.AGNES_IMAGE_NEEDS_APPROVAL
                    else -> null
                }
            }
        }
        if (revision != ImageGen.imageChoiceRevision() || version != AutoModelRuntime.accountVersion(live.id)) return null
        return AgnesSetup(live.id, endpoint.model, entry?.id, problem, revision, version)
    }

    /** Only a tap on Review can restore a missing row. Opening it does not grant consent. */
    fun prepareAgnesReview(context: Context, expected: AgnesSetup): String? {
        val repo = (context.applicationContext as? MinisApp)?.providerRepositoryOrNull ?: return null
        if (agnesSetup(context) != expected || expected.problem == CustomImageRoute.Problem.AGNES_IMAGE_AMBIGUOUS) return null
        expected.entryId?.let { return it }
        val restored = repo.nmRegisterAgnesImage(expected.providerId, expected.modelId, expected.accountVersion) ?: return null
        return restored.takeIf {
            val live = agnesSetup(context)
            live == expected.copy(entryId = restored, problem = CustomImageRoute.Problem.AGNES_IMAGE_NEEDS_APPROVAL)
        }
    }

    private fun candidates(
        context: Context, repo: ProviderRepository, freeOnly: Boolean, excluded: Set<Pair<String, String>>, referenceEditor: Boolean,
        allowAgnesConsent: Boolean,
    ): List<Entry> {
        val candidates = entries(context, repo, freeOnly, referenceEditor, allowAgnesConsent).filter {
            (it.instance.id to it.model.model.id) !in excluded
        }
        if (!parallel) return candidates
        val saved = ImageGen.savedChoice(context)
        if (saved != null) {
            // The approved editor is separate from a non-Agnes generation slot.
            // An explicit Agnes pin (even if invalid) must not be replaced.
            if (referenceEditor && AgnesImages.model(saved.model) == null &&
                repo.instance(saved.instanceId)?.let(AgnesImages::account) != true) {
                return candidates.filter { AgnesImages.studio21(it.instance, it.model.model.id) }
            }
            // Only a payment refusal of this exact pick can open a second,
            // already approved Agnes image on the same account. Never a paid sibling.
            val afterPayment = freeOnly && (saved.instanceId to saved.model) in excluded &&
                repo.tamaPaymentRefused(saved.instanceId, saved.model)
            return candidates.filter {
                it.instance.id == saved.instanceId &&
                    (if (afterPayment) AgnesImages.route(it.instance) else it.model.model.id == saved.model)
            }
        }
        if (referenceEditor || allowAgnesConsent && ImageGen.agnesAccounts(context).isNotEmpty()) {
            // Without an explicit historical 2.0 choice, keep the Studio ID even
            // when it is unavailable; do not silently use another model.
            return candidates.filter { AgnesImages.studio21(it.instance, it.model.model.id) }
        }
        return if (ImageGen.agnesAccounts(context).isNotEmpty()) candidates.filter { AgnesImages.account(it.instance) }
            else candidates
    }

    /** Does not make a network call or retain credentials. */
    fun choose(context: Context, freeOnly: Boolean = false, excluded: Set<Pair<String, String>> = emptySet(),
               referenceEditor: Boolean = false, allowAgnesConsent: Boolean = referenceEditor,
               onEvaluation: ((LocalEligibility) -> Unit)? = null): Selection? {
        if (!AutoModelStore.enabled(context) || (referenceEditor && (!parallel || excluded.isNotEmpty()))) return null
        val app = context.applicationContext as? MinisApp ?: return null
        val repo = app.providerRepositoryOrNull ?: return null
        val revision = if (parallel) ImageGen.imageChoiceRevision() else null
        val candidates = candidates(context, repo, freeOnly, excluded, referenceEditor, allowAgnesConsent)
        val preferred = ImageGen.endpoint(context)
        val choice = AutoImageRouter.pick(candidates.map { it.candidate }, preferred?.instanceId, preferred?.model)
        val winner = (choice as? AutoImageRouter.Choice.Selected)?.candidate
        val selectedIndex = winner?.let { candidates.indexOfFirst { entry -> entry.candidate === it }.takeIf { it >= 0 } }
        val selected = selectedIndex?.let(candidates::get)
        val review = if (parallel && selected != null && revision == ImageGen.imageChoiceRevision()) {
            AutoModelStore.review(context, selected.identity)
        } else null
        val current = selected != null && (!parallel || review?.imageApproved == true)
        if (referenceEditor && onEvaluation != null) {
            val rejections = when (choice) {
                is AutoImageRouter.Choice.None -> choice.rejected
                is AutoImageRouter.Choice.Selected -> choice.rejected
            }.associateBy { it.entryId }
            val requirement = DiagnosticReport.Requirement.REFERENCE_EDIT
            onEvaluation(LocalEligibility.capture(setOf(requirement), candidates.size, selectedIndex.takeIf { current },
                label = { candidates[it].let { entry -> "${entry.model.model.id} (${entry.instance.label})" } }) { index ->
                val entry = candidates[index]
                val candidate = entry.candidate
                val gate = rejections[candidate.entryId]?.reason?.let { DiagnosticReport.EligibilityGate.valueOf(it.name) }
                    ?: when {
                        index != selectedIndex -> DiagnosticReport.EligibilityGate.NOT_SELECTED
                        current -> DiagnosticReport.EligibilityGate.SELECTED
                        else -> DiagnosticReport.EligibilityGate.AUTHORIZATION_CHANGED
                    }
                DiagnosticReport.EligibilityRow(index + 1,
                    if (candidate.confirmedImageGeneration) emptySet() else setOf(requirement),
                    candidate.imageApproved, entry.price, gate)
            })
        }
        if (selected == null || !current) return null
        return Selection(selected.candidate.entryId, selected.instance.id, selected.model.model.id,
            selected.identity, review?.accountVersion ?: AutoModelRuntime.accountVersion(selected.instance.id),
            review?.reviewVersion, revision, freeOnly, excluded.toSet(), referenceEditor, allowAgnesConsent)
    }

    /** Re-read route, consent, capability, account generation and the current key before sending. */
    fun endpointIfStillAllowed(context: Context, selection: Selection): ImageGen.Endpoint? {
        if (!AutoModelStore.enabled(context)) return null
        fun reviewCurrent(): Boolean = !parallel || (selection.slotRevision == ImageGen.imageChoiceRevision() &&
            AutoModelStore.imageReviewCurrent(context, selection.identity, selection.accountVersion, selection.reviewVersion))
        if (!reviewCurrent()) return null
        val app = context.applicationContext as? MinisApp ?: return null
        val repo = app.providerRepositoryOrNull ?: return null
        val candidates = candidates(context, repo, selection.freeOnly, selection.paymentRefused, selection.referenceEditor, selection.allowAgnesConsent)
        val choice = AutoImageRouter.pick(candidates.map { it.candidate }, selection.providerId, selection.modelId)
            as? AutoImageRouter.Choice.Selected ?: return null
        if (choice.candidate.entryId != selection.entryId) return null
        val current = candidates.first { it.candidate.entryId == selection.entryId }
        if (current.identity != selection.identity || current.instance.id != selection.providerId ||
            current.model.model.id != selection.modelId ||
            AutoModelRuntime.accountVersion(selection.providerId) != selection.accountVersion) return null
        val key = (if (AgnesImages.account(current.instance)) repo.tamaOwnApiKey(current.instance)
            else repo.usableApiKey(current.instance)) ?: return null
        val endpoint = ImageGen.Endpoint(current.instance.copy(), key, selection.modelId)
        if (!AutoModelStore.enabled(context) ||
            !((selection.allowAgnesConsent && AgnesImages.route(endpoint.instance)) || ai.tama.router.AutomaticCostGuard.permits(context)) ||
            !AutoModelStore.imageApproved(context, current.identity) || !reviewCurrent() ||
            AutoModelRuntime.accountVersion(selection.providerId) != selection.accountVersion) return null
        // The repository instance is mutable. Dispatch uses this snapshot rather
        // than following later UI edits to a route that was not approved.
        return endpoint
    }
}
