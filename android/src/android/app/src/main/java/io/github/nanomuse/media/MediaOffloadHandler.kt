package io.github.nanomuse.media

import ai.tama.media.*

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.openminis.app.logging.AppLogger
import com.openminis.app.sandbox.NativeOffloadHandler
import com.openminis.app.sandbox.NativeOffloadRequest
import com.openminis.app.sandbox.NativeOffloadResult
import com.openminis.app.sandbox.PRootKernel
import io.github.nanomuse.sandbox.SandboxPaths
import io.github.nanomuse.avatar.ImageGen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * `nanomuse-media` — the agent's way to the image and video models, from the sandbox shell:
 *
 *     nanomuse-media status
 *     nanomuse-media image --prompt "<text>" [--from <picture>] [--size 1024x1024] [--name out.png]
 *     nanomuse-media video --prompt "<text>" [--from <picture>] [--seconds 4-15] [--ratio 16:9] [--name out.mp4]
 *
 * Files land in the session's `/var/minis/attachments/`, and the JSON reply carries a `markdown`
 * line (`![…](minis://attachments/…)`) that renders inline when the agent puts it in its answer.
 * Without the needed model it exits 3 with a plain reason and the settings link, so the agent can
 * tell the user instead of guessing. Registered in `MinisApp` next to `minis-model-use`.
 */
class MediaOffloadHandler internal constructor(
    private val context: Context,
    private val images: MediaImageServices,
    private val imageGate: MediaImageGate = AndroidMediaImageGate(context),
    // nanoMuse: keep the video route testable without a billable provider.
    private val videos: MediaVideoServices = AndroidMediaVideoServices(context),
) : NativeOffloadHandler {
    constructor(context: Context) : this(context, AndroidMediaImageServices(context))

    override fun handle(request: NativeOffloadRequest): NativeOffloadResult {
        val args = Args(request.argv.drop(1))
        return when (args.positional.firstOrNull()) {
            null, "help", "--help", "-h" -> NativeOffloadResult(0, HELP)
            "status" -> ok(status())
            // NativeOffloadServer calls the synchronous handler on a worker thread.
            "image" -> runBlocking { image(args, request.sessionId, request.executionPeer) }
            "video" -> video(args, request.sessionId, request.executionPeer)
            else -> NativeOffloadResult(2, "nanomuse-media: unknown subcommand '${args.positional.first()}'\n$HELP")
        }
    }

    private fun status(): JSONObject {
        val automatic = images.automatic()
        val image = images.agentEndpoint()
        val video = videos.endpoint()
        return JSONObject()
            .put("image_model", image?.let {
                val model = if (automatic) safeAttribution(it.model, it.apiKey) else it.model
                val provider = if (automatic) safeAttribution(it.label, it.apiKey) else it.label
                JSONObject().put("model", model).put("provider", provider)
            } ?: JSONObject.NULL)
            .put("image_automatic_unavailable", automatic && image == null)
            .put("video_model", video?.let { JSONObject().put("model", it.model).put("provider", it.label) } ?: JSONObject.NULL)
            .put("settings", MediaModels.DEEP_LINK)
    }

    private class ImageReferenceUnavailable(val path: String) : Exception()
    private enum class ImageOrigin { CLI, NATIVE, USER_SHORTCUT, CHAT_REFERENCE }

    private suspend fun image(
        args: Args, sessionId: String?, peer: ai.tama.sandbox.OffloadPeerLease?,
    ): NativeOffloadResult = image(
        promptValue = args.get("prompt"), referencePaths = args.all("from"), requestedSize = args.get("size"),
        requestedName = args.get("name"), sessionId = sessionId, origin = ImageOrigin.CLI, peer = peer,
    )

    /** [personShortcut] is set by the standalone composer route, never by an agent tool argument. */
    internal suspend fun generateImage(
        prompt: String, size: String?, sessionId: String?, freeOnly: Boolean = false, chatFreeOnly: Boolean = false,
        personShortcut: Boolean = false,
    ): NativeOffloadResult = image(
        promptValue = prompt, referencePaths = emptyList(), requestedSize = size,
        requestedName = null, sessionId = sessionId,
        origin = if (personShortcut) ImageOrigin.USER_SHORTCUT else ImageOrigin.NATIVE, peer = null,
        freeOnly = freeOnly, chatFreeOnly = chatFreeOnly,
    )

    /** Only the local Test composer uses this entry. It cannot be selected by argv or tool JSON. */
    internal suspend fun editChatReference(prompt: String, references: List<ByteArray>, sessionId: String, freeOnly: Boolean): NativeOffloadResult {
        check(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        check(ai.tama.net.NativeOffloadSession.valid(true, sessionId))
        require(references.size in 1..ReferenceEditAttachment.MAX_COUNT)
        return image(prompt, emptyList(), null, null, sessionId, ImageOrigin.CHAT_REFERENCE,
            peer = null, freeOnly = freeOnly, chatReferences = references.toList())
    }

    private suspend fun image(
        promptValue: String?, referencePaths: List<String>, requestedSize: String?, requestedName: String?,
        sessionId: String?, origin: ImageOrigin, peer: ai.tama.sandbox.OffloadPeerLease?, freeOnly: Boolean = false,
        chatReferences: List<ByteArray>? = null, chatFreeOnly: Boolean = false,
    ): NativeOffloadResult {
        // nanoMuse: a CLI worker can outlive its shell; a native tool can start
        // after its own coroutine was cancelled. Check both lifetimes, even when
        // the attempt itself registers after Stop already scanned the tracker.
        val attempt = if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
            val worker = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
            ImageAttemptTracker.begin(sessionId, worker, peer, cancelJobOnStop = origin == ImageOrigin.CLI)
        } else null
        try {
            attempt?.requireActive()
            return imageAttempt(promptValue, referencePaths, requestedSize, requestedName, sessionId, origin, attempt, freeOnly, chatReferences, chatFreeOnly)
        } catch (_: ImageAttemptTracker.Stopped) {
            return if (attempt?.mayHaveSubmitted() == true) failed(
                "image", context.getString(com.openminis.app.R.string.nm_image_request_failed), noRetry = true,
            ) else automaticImageError("image_authorization_changed", com.openminis.app.R.string.nm_auto_image_changed)
        } finally {
            attempt?.close()
        }
    }

    private suspend fun imageAttempt(
        promptValue: String?, referencePaths: List<String>, requestedSize: String?, requestedName: String?,
        sessionId: String?, origin: ImageOrigin, attempt: ImageAttemptTracker.Attempt?, freeOnly: Boolean,
        chatReferences: List<ByteArray>?, chatFreeOnly: Boolean,
    ): NativeOffloadResult {
        val prompt = promptValue?.trim().orEmpty()
        if (prompt.isEmpty() || prompt.length > 4_000) {
            return NativeOffloadResult(2, "nanomuse-media image: --prompt is required and may not exceed 4000 characters\n")
        }
        if (requestedSize != null && !ImageDispatch.validSize(requestedSize)) {
            return NativeOffloadResult(2, "nanomuse-media image: size must be WIDTHxHEIGHT, each from 128 to 4096\n")
        }
        val parallel = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        // nanoMuse: revoking and re-enabling a setting does not revive an older attempt.
        val policyRevision = if (parallel) images.automaticPolicyRevision() else null
        val choiceRevision = if (parallel) images.imageChoiceRevision() else null
        val accountRevision = if (parallel) images.accountRevision() else null
        val scopedLane = parallel && origin == ImageOrigin.CHAT_REFERENCE
        val personImage = scopedLane || parallel && origin == ImageOrigin.USER_SHORTCUT
        val native = origin == ImageOrigin.NATIVE || origin == ImageOrigin.USER_SHORTCUT
        val scopedNative = parallel && native && images.mayChooseAgnes()
        val costSettingCurrent = if (scopedNative && !personImage) images.observeCostSetting() else { { true } }
        val costObservation = if (parallel) images.observeModelCost() else null
        fun costStillCurrent(): Boolean = if (!parallel) images.modelCostAllowed() else try {
            images.modelCostAllowed() && costObservation?.invoke() == true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        val automatic = images.automatic()
        // nanoMuse: the host socket has already bound a CLI request to its managed chat.
        val verifiedFreeAtStart = parallel && (freeOnly || CliImageScope.freeDuringTurn(sessionId))
        fun requiresVerifiedFree() = verifiedFreeAtStart || CliImageScope.freeDuringTurn(sessionId)
        val sessionScope = if (parallel && !verifiedFreeAtStart && !chatFreeOnly && !native) try {
            images.observeCliImageScope(sessionId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            { CliImageScope.State.CHANGED }
        } else null
        fun requiresFreeImage(endpoint: ImageGen.Endpoint? = null, independentConsent: Boolean = false): Boolean {
            if (!parallel) return false
            val scope = sessionScope?.invoke()
            // nanoMuse: a separate human operation can use its own consent. A tool
            // inside a managed free-only turn must still prove that it is free.
            val free = (requiresVerifiedFree() && !(personImage && independentConsent)) ||
                (!independentConsent && (chatFreeOnly || images.freeImagesOnly(endpoint) || scope == CliImageScope.State.FREE_ONLY))
            if (scope == CliImageScope.State.CHANGED && !free) throw ImageDispatch.AuthorizationChanged()
            return free
        }
        val size = requestedSize ?: "1024x1024"
        val manualEndpoint = if (scopedNative) images::scopedManualEndpoint else images::manualEndpoint
        val paymentRefused = mutableSetOf<Pair<String, String>>()
        // Once a preflight has passed, conservatively assume submission might have
        // happened. The same callback can later be invoked for a result download.
        val possiblySubmitted = java.util.concurrent.atomic.AtomicBoolean(false)
        // nanoMuse: this witness spans the dialog and transport, including a
        // one-time approval, and is always released when dispatch finishes.
        var permissionObservation: MediaPermissionObservation? = null
        fun routePolicyCurrent() = images.automaticPolicyRevision() == policyRevision &&
            images.imageChoiceRevision() == choiceRevision && images.accountRevision() == accountRevision
        fun permissionStillCurrent(): Boolean = if (!parallel) true else try {
            permissionObservation?.isCurrent() == true && routePolicyCurrent()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        while (true) {
            var sentEndpoint: ImageGen.Endpoint? = null
            var selection: AutoImageSelection.Selection? = null
            val fallback = paymentRefused.isNotEmpty()
            var consent: AgnesImageConsent? = null
            fun usesConsent(endpoint: ImageGen.Endpoint) = !fallback && (scopedLane || scopedNative) &&
                AgnesImages.route(endpoint.instance) && AgnesImages.model(endpoint.model) != null
            fun studio21(endpoint: ImageGen.Endpoint) = usesConsent(endpoint) && AgnesImages.studio21(endpoint.instance, endpoint.model)
            fun sizeFor(endpoint: ImageGen.Endpoint) = when {
                studio21(endpoint) -> AgnesImages.studioSize(requestedSize, prompt)
                parallel && AgnesImages.route(endpoint.instance) && requestedSize == null -> AgnesImages.sizeFromPrompt(prompt) ?: size
                else -> size
            }
            fun costStillAllowed(endpoint: ImageGen.Endpoint) = usesConsent(endpoint) || images.declaredFree(endpoint) || costStillCurrent()
            fun automaticCostStillAllowed(endpoint: ImageGen.Endpoint) =
                usesConsent(endpoint) || images.declaredFree(endpoint) || images.automaticCostAllowed()
            fun requireImageScope(endpoint: ImageGen.Endpoint) {
                val independentConsent = usesConsent(endpoint) && (personImage || studio21(endpoint))
                if (!OwnKeyImagePolicy.mayRequest(fallback || requiresFreeImage(endpoint, independentConsent), images.declaredFree(endpoint)))
                    throw OwnKeyImagePolicy.NoVerifiedFreeGenerator()
                if (sessionScope?.invoke() == CliImageScope.State.CHANGED) throw ImageDispatch.AuthorizationChanged()
            }
            val outcome = try {
                // Resolve a potential Studio route before an inherited cost
                // veto; its exact destination/model are checked below. Other
                // routes keep the original preflight and per-endpoint checks.
                attempt?.requireActive()
                val restricted = requiresFreeImage() || fallback
                val hasDeclaredFree = parallel && images.hasDeclaredFreeImage()
                val chooseScoped = scopedNative && (personImage || !requiresVerifiedFree()) && !fallback
                if (restricted && !hasDeclaredFree && !chooseScoped && !scopedLane) {
                    if (fallback) return imageRouteError(CustomImageRoute.Problem.AGNES_PAYMENT)
                    val problem = images.selectionProblem()
                    return when (problem) {
                        CustomImageRoute.Problem.AGNES_PAYMENT, CustomImageRoute.Problem.NEEDS_KEY,
                        CustomImageRoute.Problem.AGNES_UNAVAILABLE,
                        CustomImageRoute.Problem.AGNES_IMAGE_AMBIGUOUS -> imageRouteError(problem)
                        else -> noFreeImage()
                    }
                }
                if (parallel && !fallback && (!automatic || origin != ImageOrigin.CHAT_REFERENCE)) images.selectionProblem()?.let { return imageRouteError(it) }
                if (!scopedLane && !scopedNative && !costStillCurrent() && !hasDeclaredFree) return modelCostError("image")
                if (!scopedLane && !scopedNative && automatic && !images.automaticCostAllowed() && !hasDeclaredFree) return automaticImageError(
                    "automatic_image_cost_unverified", com.openminis.app.R.string.nm_auto_reason_unverified_cost)
                ImageDispatch.run(
                    automatic = automatic,
                    hasReference = chatReferences != null || referencePaths.isNotEmpty(),
                    automaticNow = images::automatic,
                    select = {
                        when {
                            fallback -> images.chooseDeclaredFree(paymentRefused)
                            scopedLane -> images.choose() // pinned by the reference editor
                            chooseScoped -> {
                                val chosen = images.chooseScopedGeneration(freeOnly = restricted)
                                // An explicitly requested Agnes route is never replaced by a cheaper one.
                                if (!personImage && restricted && hasDeclaredFree && chosen?.modelId != AgnesImages.DEFAULT)
                                    images.chooseDeclaredFree(paymentRefused) else chosen
                            }
                            restricted || !costStillCurrent() -> images.chooseDeclaredFree(paymentRefused)
                            else -> images.choose()
                        }.also { selection = it }
                    },
                    revalidate = images::revalidate,
                    manualEndpoint = manualEndpoint,
                    referenceEditor = if (origin == ImageOrigin.CHAT_REFERENCE) { endpoint: ImageGen.Endpoint ->
                        AgnesImages.route(endpoint.instance) && AgnesImages.model(endpoint.model) != null && endpoint.apiKey.isNotBlank()
                    } else null,
                    // The legacy CLI can be invoked by scripts or automated turns, so
                    // a remembered native-tool grant is not sufficient for this call.
                    authorize = authorize@{ endpoint ->
                        requireImageScope(endpoint)
                        attempt?.requireActive()
                        if (parallel) {
                            permissionObservation = try {
                                imageGate.observe(endpoint, sessionId)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                throw ImageDispatch.AuthorizationChanged()
                            }
                            if (!permissionStillCurrent()) {
                                if (!usesConsent(endpoint) || !routePolicyCurrent()) throw ImageDispatch.AuthorizationChanged()
                                return@authorize false
                            }
                            if (!costStillAllowed(endpoint)) throw ai.tama.pricing.ModelCostGuard.Blocked()
                        }
                        if (automatic && !automaticCostStillAllowed(endpoint)) throw ImageDispatch.AuthorizationChanged()
                        if (usesConsent(endpoint)) {
                            consent = AgnesImageConsent.request(imageGate, endpoint, prompt, sizeFor(endpoint), sessionId,
                                if (scopedLane) AgnesImageConsent.Operation.EDIT else AgnesImageConsent.Operation.GENERATE) {
                                attempt?.requireActive()
                                requireImageScope(endpoint)
                                if (!costSettingCurrent() || !permissionStillCurrent()) throw ImageDispatch.AuthorizationChanged()
                            }
                            consent != null
                        } else imageGate.allow(endpoint, prompt, size, sessionId, freshApproval = !native || fallback)
                    },
                    send = { endpoint ->
                        // nanoMuse: do not even read the reference after a session or
                        // settings revocation which happened as the dialog closed.
                        attempt?.requireActive()
                        requireImageScope(endpoint)
                        if (!permissionStillCurrent()) throw ImageDispatch.AuthorizationChanged()
                        if (!costStillAllowed(endpoint)) throw ai.tama.pricing.ModelCostGuard.Blocked()
                        // The local composer hands over exactly the stored bytes. CLI paths
                        // still require Manual; DashScope can substitute an edit model.
                        val agnes = parallel && AgnesImages.route(endpoint.instance)
                        val sendSize = sizeFor(endpoint)
                        val references = when {
                            chatReferences != null -> chatReferences
                            agnes -> referencePaths.map { path -> loadAgnesReference(path, sessionId) }
                            else -> emptyList()
                        }
                        val reference = if (agnes) null else referencePaths.lastOrNull()?.let { path ->
                            loadPicture(path, sessionId) ?: throw ImageReferenceUnavailable(path)
                        }
                        if (!costStillAllowed(endpoint)) throw ai.tama.pricing.ModelCostGuard.Blocked()
                        if (automatic != images.automatic() || (automatic && !automaticCostStillAllowed(endpoint)))
                            throw ImageDispatch.AuthorizationChanged()
                        sentEndpoint = endpoint
                        // nanoMuse: re-read mode, approval, route and credential at the
                        // actual transport edge, not just before request preparation.
                        val requireCurrentImage = {
                            requireImageScope(endpoint)
                            attempt?.requireActive()
                            if (!costStillAllowed(endpoint)) throw ai.tama.pricing.ModelCostGuard.Blocked()
                            val unchanged = try {
                                if (automatic != images.automatic() || (automatic && !automaticCostStillAllowed(endpoint))) false
                                else {
                                    val current = if (automatic) selection?.let(images::revalidate) else manualEndpoint()
                                    current == endpoint && automatic == images.automatic()
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                false
                            }
                            if (!unchanged || !permissionStillCurrent()) throw ImageDispatch.AuthorizationChanged()
                            if (!costStillAllowed(endpoint)) throw ai.tama.pricing.ModelCostGuard.Blocked()
                            attempt?.requireActive()
                        }
                        val beforeRequest: (() -> Unit)? = if (parallel) ({
                            requireCurrentImage()
                            attempt?.markPossibleSubmission()
                            possiblySubmitted.set(true)
                        }) else null
                        val picture = when {
                            usesConsent(endpoint) -> images.scopedAgnes(endpoint, references, prompt, sendSize,
                                consent ?: throw ImageDispatch.AuthorizationChanged(), beforeRequest)
                            references.isNotEmpty() -> images.editAgnes(endpoint, references, prompt, sendSize, beforeRequest)
                            reference != null -> images.edit(endpoint, reference, prompt, beforeRequest)
                            else -> images.generate(endpoint, prompt, sendSize, allowFormatRetry = false, beforeRequest = beforeRequest)
                        }
                        // nanoMuse: a base64 result may finish without another download preflight.
                        if (parallel) requireCurrentImage()
                        picture
                    },
                )
            } catch (_: ImageAttemptTracker.Stopped) {
                return if (attempt?.mayHaveSubmitted() == true) failed(
                    "image", context.getString(com.openminis.app.R.string.nm_image_request_failed), noRetry = true,
                ) else automaticImageError("image_authorization_changed", com.openminis.app.R.string.nm_auto_image_changed)
            } catch (e: ImageReferenceUnavailable) {
                // nanoMuse: a tool argument can contain private text, even when it is not a credential.
                return NativeOffloadResult(2, if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                    "nanomuse-media: cannot read the picture\n" else "nanomuse-media: cannot read picture '${e.path}'\n")
            } catch (_: OwnKeyImagePolicy.NoVerifiedFreeGenerator) {
                if (possiblySubmitted.get()) return failed(
                    "image", context.getString(com.openminis.app.R.string.nm_image_request_failed), noRetry = true,
                )
                return noFreeImage()
            } catch (_: ai.tama.pricing.ModelCostGuard.Blocked) {
                // nanoMuse: a cost revocation at a later download cannot undo a POST.
                if (possiblySubmitted.get()) return failed(
                    "image", context.getString(com.openminis.app.R.string.nm_image_request_failed), noRetry = true,
                )
                return modelCostError("image")
            } catch (_: MediaModelChangeGuard.Blocked) {
                return if (possiblySubmitted.get()) failed(
                    "image", context.getString(com.openminis.app.R.string.nm_image_request_failed), noRetry = true,
                ) else mediaModelChangeError()
            } catch (_: ImageDispatch.AuthorizationChanged) {
                // A follow-up download can be refused after the image POST. Do not
                // claim that no image was sent when a submission may have happened.
                if (possiblySubmitted.get()) return failed(
                    "image", context.getString(com.openminis.app.R.string.nm_image_request_failed), noRetry = true,
                )
                return if (!scopedLane && !scopedNative && automatic && !images.automaticCostAllowed()) automaticImageError(
                    "automatic_image_cost_unverified", com.openminis.app.R.string.nm_auto_reason_unverified_cost)
                else automaticImageError("image_authorization_changed", com.openminis.app.R.string.nm_auto_image_changed)
            } catch (e: AgnesImageApi.Failure) {
                val endpoint = sentEndpoint
                // Only an explicit payment refusal advances automatic selection.
                // Never repeat the pair, use a paid alternate or reuse its approval.
                if (e.problem == AgnesImageApi.Problem.PAYMENT && consent == null && origin != ImageOrigin.CHAT_REFERENCE && automatic && images.automatic() &&
                    endpoint != null && AgnesImages.route(endpoint.instance) && permissionStillCurrent() &&
                    paymentRefused.add(endpoint.instanceId to endpoint.model)) continue
                return imageRouteError(CustomImageRoute.problem(e), e.retryAfterSeconds)
            } catch (_: CustomImageRoute.Rejected) {
                return imageRouteError(CustomImageRoute.Problem.ENDPOINT_REJECTED)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A failed image request may still have been charged. Do not automatically try another.
                val secrets = listOfNotNull(sentEndpoint?.apiKey)
                // nanoMuse: CLI output also becomes a tool result. Key redaction alone
                // cannot remove an arbitrary prompt echoed by a provider.
                val safe = if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                    context.getString(com.openminis.app.R.string.nm_image_detail_failed)
                else io.github.nanomuse.net.ProviderReach.redactedText(e.message ?: "failed", secrets, 500)
                AppLogger.warning(TAG, "image request failed")
                return failed("image", safe, noRetry = true)
            } finally {
                // nanoMuse: no per-session observation survives success, refusal or cancellation.
                permissionObservation?.close()
                permissionObservation = null
            }
            val sent = when (outcome) {
                is ImageDispatch.Outcome.Sent -> outcome
                is ImageDispatch.Outcome.Blocked -> return when (outcome.reason) {
                    ImageDispatch.Block.AUTO_EDIT_UNAVAILABLE -> automaticImageError(
                        "automatic_image_edit_unavailable", com.openminis.app.R.string.nm_auto_image_edit_blocked)
                    ImageDispatch.Block.NO_APPROVED_IMAGE -> {
                        if (fallback) imageRouteError(CustomImageRoute.Problem.AGNES_PAYMENT)
                        else if (!scopedLane && !scopedNative && !images.automaticCostAllowed() && !images.hasDeclaredFreeImage()) automaticImageError(
                            "automatic_image_cost_unverified", com.openminis.app.R.string.nm_auto_reason_unverified_cost)
                        else {
                            // nanoMuse: a saved Manual pick need not be missing altogether.
                            // Report its specific Auto blocker using only local settings.
                            val problem = if (parallel) images.automaticSelectionProblem() else null
                            if (problem != null) imageRouteError(problem)
                            else if (!images.hasConfiguredImage()) missing("image") else automaticImageError(
                                "no_approved_image_model", com.openminis.app.R.string.nm_auto_image_missing)
                        }
                    }
                    ImageDispatch.Block.AUTHORIZATION_CHANGED -> if (!scopedLane && !scopedNative && automatic && !images.automaticCostAllowed()) automaticImageError(
                        "automatic_image_cost_unverified", com.openminis.app.R.string.nm_auto_reason_unverified_cost)
                    else automaticImageError("image_authorization_changed", com.openminis.app.R.string.nm_auto_image_changed)
                    ImageDispatch.Block.NO_MANUAL_IMAGE -> missing("image")
                    ImageDispatch.Block.PERMISSION_DENIED -> NativeOffloadResult(
                        126, JSONObject().put("ok", false).put("error", "permission_denied")
                            .put("message", context.getString(com.openminis.app.R.string.nm_image_permission_denied))
                            .put("settings", "minis://settings/permissions")
                            .put("tell_user", "Permission was denied or expired. Explain this and do not retry.")
                            .toString(2) + "\n",
                    )
                }
            }
            val ep = sent.endpoint
            val picture = sent.picture
            // nanoMuse: a registered Stop after the response also prevents the local save
            // when observed here; this check is not atomic with the file write.
            try {
                attempt?.requireActive()
            } catch (_: ImageAttemptTracker.Stopped) {
                return failed("image", context.getString(com.openminis.app.R.string.nm_image_request_failed), noRetry = true)
            }
            val name = fileName(requestedName, "png")
            val file = save(sessionId, name) { out ->
                check(picture.writeTo(out))
                // nanoMuse: if Stop won during PNG encoding, save removes only this new file.
                if (origin == ImageOrigin.CHAT_REFERENCE) attempt?.requireActive()
            } ?: return failed("image", "cannot write to /var/minis/attachments without replacing an existing file", noRetry = true)
            val model = if (automatic) safeAttribution(ep.model, ep.apiKey) else ep.model
            val provider = if (automatic) safeAttribution(ep.label, ep.apiKey) else ep.label
            if (automatic && origin != ImageOrigin.CHAT_REFERENCE) AutoImageNotices.published(sessionId, model, provider)
            val result = JSONObject()
                .put("ok", true)
                .put("path", "/var/minis/attachments/$name")
                .put("markdown", "![${prompt.take(60).replace("]", "")}](minis://attachments/$name)")
                .put("model", model).put("provider", provider)
                .put("bytes", file.length())
            if (automatic) result.put("tell_user", context.getString(com.openminis.app.R.string.nm_auto_image_used, model, provider))
            picture.aspectRatio?.let { ratio -> result.put("aspect_ratio", ratio) }
            return ok(result)
        }
    }

    private fun safeAttribution(value: String, apiKey: String): String =
        io.github.nanomuse.net.ProviderReach.redactedText(value, listOf(apiKey), 128)

    private fun imageRouteError(problem: CustomImageRoute.Problem, retryAfterSeconds: Int? = null): NativeOffloadResult {
        val retry = CustomImageRoute.retryAfter(problem, retryAfterSeconds)
        val receipt = JSONObject().put("ok", false).put("error", problem.code)
        if (retry == null) {
            receipt.put("message", context.getString(problem.message))
        } else {
            receipt.put("message", CustomImageRoute.withRetryHint(context, context.getString(problem.message), retry))
            receipt.put("retry_after_seconds", retry)
        }
        return NativeOffloadResult(
            if (problem == CustomImageRoute.Problem.ENDPOINT_REJECTED ||
                (problem.code.startsWith("agnes_image_") && problem != CustomImageRoute.Problem.AGNES_UNAVAILABLE)) 1 else 3,
            receipt.put("settings", MediaModels.DEEP_LINK)
                .put("tell_user", ImageFailureInstruction.forCode(problem.code)).toString(2) + "\n",
        )
    }

    private fun noFreeImage(): NativeOffloadResult = automaticImageError(
        "no_verified_free_image_generator", com.openminis.app.R.string.nm_free_image_unavailable,
    )

    private fun automaticImageError(code: String, message: Int): NativeOffloadResult = NativeOffloadResult(
        3, JSONObject().put("ok", false).put("error", code).put("message", context.getString(message))
            .put("settings", "minis://settings/models")
            .put("tell_user", "Explain the message in the user's language, link [Models](minis://settings/models), and do not retry.")
            .toString(2) + "\n",
    )

    // nanoMuse: no endpoint, model id or prompt is included in a local cost refusal.
    private fun modelCostError(kind: String): NativeOffloadResult = NativeOffloadResult(
        3, JSONObject().put("ok", false).put("error", "${kind}_cost_unverified")
            .put("message", context.getString(com.openminis.app.R.string.nm_model_cost_blocked))
            .put("settings", "minis://settings/models")
            .put("tell_user", "Explain the message and do not retry this request.")
            .toString(2) + "\n",
    )

    // nanoMuse: the request was refused before the media submission, not retried on a sibling.
    private fun mediaModelChangeError(): NativeOffloadResult = NativeOffloadResult(
        3, JSONObject().put("ok", false).put("error", "media_model_change_blocked")
            .put("message", context.getString(com.openminis.app.R.string.nm_media_model_change_blocked))
            .put("settings", "minis://settings/media")
            .put("tell_user", "Explain the message and do not retry without a new user request.")
            .toString(2) + "\n",
    )

    private fun requireVideoRoute() = AutomaticVideoGuard.requireAllowed(
        parallelTest = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test",
        automatic = images::automatic,
    )

    private fun automaticVideoError(): NativeOffloadResult = NativeOffloadResult(
        3, JSONObject().put("ok", false).put("error", "automatic_video_unavailable")
            .put("message", context.getString(com.openminis.app.R.string.nm_auto_video_blocked))
            .put("settings", "minis://settings/models")
            .put("tell_user", "Explain the message and do not retry this request.")
            .toString(2) + "\n",
    )

    private class VideoAuthorizationChanged : Exception()

    private fun videoAuthorizationError(): NativeOffloadResult = NativeOffloadResult(
        3, JSONObject().put("ok", false).put("error", "video_authorization_changed")
            .put("message", context.getString(com.openminis.app.R.string.nm_video_authorization_changed))
            .put("tell_user", "Explain the message and do not retry this request automatically.")
            .toString(2) + "\n",
    )

    private fun videoFailure(): NativeOffloadResult = failed(
        "video", context.getString(com.openminis.app.R.string.nm_video_request_failed), noRetry = true,
    )

    private fun video(
        args: Args, sessionId: String?, peer: ai.tama.sandbox.OffloadPeerLease?,
    ): NativeOffloadResult {
        val prompt = args.get("prompt")?.trim().orEmpty()
        if (prompt.isEmpty()) return NativeOffloadResult(2, "nanomuse-media video: --prompt is required\n")
        val parallel = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        // nanoMuse: an offload worker can register after its shell has stopped.
        val attempt = if (parallel) VideoAttemptTracker.begin(sessionId, peer) else null
        val costObservation = ai.tama.pricing.ModelCostGuard.observe()
        try {
            attempt?.requireActive()
            val policyRevision = if (parallel) images.automaticPolicyRevision() else null
            val accountRevision = if (parallel) images.accountRevision() else null
            // nanoMuse: automatic video lacks exact-model approval. Block before
            // resolving the endpoint or its key, then recheck every network step.
            requireVideoRoute()
            attempt?.requireActive()
            if (!ai.tama.pricing.ModelCostGuard.permits() || !costObservation.isCurrent())
                throw ai.tama.pricing.ModelCostGuard.Blocked()
            val choiceRevision = if (parallel) videos.choiceRevision() else null
            val selected = videos.endpoint() ?: return missing("video")
            val ep = if (parallel) selected.copy(instance = selected.instance.copy()) else selected
            val accountVersion = if (parallel) ai.tama.router.AutoModelRuntime.accountVersion(ep.instanceId) else null
            val seconds = args.get("seconds")?.toIntOrNull()?.coerceIn(4, 15) ?: 4
            val ratio = args.get("ratio")?.takeIf { it in RATIOS } ?: "1:1"
            fun requireCurrentVideo() {
                requireVideoRoute()
                if (!parallel) return
                attempt!!.requireActive()
                if (!costObservation.isCurrent()) throw ai.tama.pricing.ModelCostGuard.Blocked()
                val sameRoute = try {
                    images.automaticPolicyRevision() == policyRevision && images.accountRevision() == accountRevision &&
                        videos.choiceRevision() == choiceRevision && videos.endpoint() == ep &&
                        videos.choiceRevision() == choiceRevision && images.accountRevision() == accountRevision &&
                        accountVersion == ai.tama.router.AutoModelRuntime.accountVersion(ep.instanceId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
                if (!sameRoute) throw VideoAuthorizationChanged()
                // Recheck after route resolution too; neither check is atomic with I/O.
                requireVideoRoute()
                if (images.automaticPolicyRevision() != policyRevision || images.accountRevision() != accountRevision ||
                    videos.choiceRevision() != choiceRevision) throw VideoAuthorizationChanged()
                if (!costObservation.isCurrent()) throw ai.tama.pricing.ModelCostGuard.Blocked()
                attempt.requireActive()
            }
            // nanoMuse: check again before reading a private reference, not only before the POST.
            requireCurrentVideo()
            val from = args.get("from")?.let { path ->
                loadPicture(path, sessionId) ?: return NativeOffloadResult(2,
                    if (parallel) "nanomuse-media: cannot read the picture\n"
                    else "nanomuse-media: cannot read picture '$path'\n")
            }
            requireCurrentVideo()
            val bytes = runBlocking {
                suspend fun submit(before: () -> Unit) = videos.generate(ep, from, prompt, seconds, ratio, beforeRequest = before,
                    onPossibleTaskSubmission = { attempt?.markPossibleSubmission() })
                if (!parallel || from == null) submit(::requireCurrentVideo)
                else {
                    // nanoMuse: a shell request with --from is an upload, not just a text-to-video prompt.
                    val sid = sessionId ?: throw ImageUploadApproval.Blocked()
                    val host = runCatching { java.net.URI(ep.host).host }.getOrNull() ?: ep.label
                    val target = safeAttribution("${ep.model} ($host)", ep.apiKey)
                    ImageUploadApproval.request(sid, context.getString(com.openminis.app.R.string.nm_image_upload_once, target), listOf(from)) {
                        requireCurrentVideo()
                        true
                    }.use { approval -> submit(approval::requireCurrent) }
                }
            }
            if (parallel) requireCurrentVideo()
            val name = fileName(args.get("name"), "mp4")
            val file = save(sessionId, name) { out -> out.write(bytes) }
                ?: return if (parallel) videoFailure() else failed("video", "cannot write to /var/minis/attachments")
            return ok(JSONObject()
                .put("ok", true)
                .put("path", "/var/minis/attachments/$name")
                .put("markdown", "[${prompt.take(60).replace("]", "")} (video, ${seconds}s)](minis://attachments/$name)")
                .put("model", if (parallel) safeAttribution(ep.model, ep.apiKey) else ep.model)
                .put("provider", if (parallel) safeAttribution(ep.label, ep.apiKey) else ep.label)
                .put("seconds", seconds)
                .put("bytes", file.length()))
        } catch (_: AutomaticVideoGuard.Blocked) {
            return if (attempt?.mayHaveSubmitted() == true) videoFailure() else automaticVideoError()
        } catch (_: ai.tama.pricing.ModelCostGuard.Blocked) {
            return if (attempt?.mayHaveSubmitted() == true) videoFailure() else modelCostError("video")
        } catch (_: ImageUploadApproval.Blocked) {
            return if (attempt?.mayHaveSubmitted() == true) videoFailure()
                else failed("video", context.getString(com.openminis.app.R.string.nm_image_permission_needed), noRetry = true)
        } catch (_: VideoAuthorizationChanged) {
            return if (attempt?.mayHaveSubmitted() == true) videoFailure() else videoAuthorizationError()
        } catch (_: VideoAttemptTracker.Stopped) {
            return if (attempt?.mayHaveSubmitted() == true) videoFailure() else videoAuthorizationError()
        } catch (_: MediaModelChangeGuard.Blocked) {
            return if (attempt?.mayHaveSubmitted() == true) videoFailure() else mediaModelChangeError()
        } catch (e: Exception) {
            if (parallel && e is CancellationException) throw e
            // nanoMuse: the parallel build never logs or returns provider-echoed text.
            if (parallel) {
                AppLogger.warning(TAG, "video request failed")
                return videoFailure()
            }
            AppLogger.warning(TAG, "video failed: ${e.message}")
            return failed("video", e.message ?: "failed")
        } finally {
            // nanoMuse: never retain a completed or cancelled attempt in the session map.
            attempt?.close()
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────

    private fun missing(kind: String): NativeOffloadResult = NativeOffloadResult(
        3,
        JSONObject()
            .put("ok", false)
            .put("error", "no_${kind}_model")
            .put("message", if (kind == "image") context.getString(com.openminis.app.R.string.nm_image_provider_missing) else
                "No video model is configured. TAMA AI uses the user's own providers for this (Muse has it built in). " +
                    "Alibaba Cloud Model Studio's wan2.2-i2v-flash or MiniMax/MiniMax-H3 works (activated in their console).")
            .put("settings", MediaModels.DEEP_LINK)
            .put("tell_user", "Give this message and the link [Image & video models](${MediaModels.DEEP_LINK}); do not invent a result or retry.")
            .toString(2) + "\n",
    )

    private fun failed(kind: String, message: String, noRetry: Boolean = false): NativeOffloadResult = NativeOffloadResult(
        1,
        JSONObject().put("ok", false).put("error", "${kind}_failed").put("message", message)
            .put("tell_user", if (noRetry)
                "Tell the user the request may have been charged. Do not retry or try another $kind model without a new user request."
            else "Tell the user what went wrong in their language; the settings are at ${MediaModels.DEEP_LINK}.")
            .toString(2) + "\n",
    )

    private fun ok(body: JSONObject): NativeOffloadResult = NativeOffloadResult(0, body.toString(2) + "\n")

    private fun fileName(requested: String?, ext: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val base = requested?.substringAfterLast('/')?.substringBeforeLast('.')?.replace(Regex("[^A-Za-z0-9._-]"), "_")?.takeIf { it.isNotBlank() }
            ?: "nanomuse-$stamp-${UUID.randomUUID()}"
        return "$base.$ext"
    }

    private fun attachmentsDir(sessionId: String?): File? =
        if (sessionId != null) File(context.filesDir, "minis-sessions/$sessionId/attachments")
        else PRootKernel.resolveHostPath("/var/minis/attachments")

    private fun save(sessionId: String?, name: String, write: (java.io.OutputStream) -> Unit): File? {
        val dir = attachmentsDir(sessionId) ?: return null
        if (!dir.isDirectory && !dir.mkdirs()) return null
        val file = File(dir, name)
        return runCatching {
            // Never truncate an existing attachment, even when a caller supplied its name.
            if (!file.createNewFile()) return null
            try {
                file.outputStream().use(write)
                file
            } catch (e: Exception) {
                file.delete() // remove only the incomplete file this call just created
                throw e
            }
        }.getOrNull()
    }

    /**
     * A picture the agent points at: a sandbox path or an attachment link, inside the sandbox
     * only (a host path such as the app's own private files is not the agent's to read).
     */
    private fun loadPicture(path: String, sessionId: String?): Bitmap? {
        val file = pictureFile(path, sessionId) ?: return null
        return runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()
    }

    private fun loadAgnesReference(path: String, sessionId: String?): ByteArray {
        val file = pictureFile(path, sessionId) ?: throw ImageReferenceUnavailable(path)
        if (file.length() > AgnesImages.MAX_REFERENCE_BYTES) throw AgnesImageApi.Failure(AgnesImageApi.Problem.REFERENCE_SIZE)
        val bytes = file.inputStream().use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > AgnesImages.MAX_REFERENCE_BYTES) throw AgnesImageApi.Failure(AgnesImageApi.Problem.REFERENCE_SIZE)
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
        return bytes
    }

    private fun pictureFile(path: String, sessionId: String?): File? {
        val linux = when {
            path.startsWith("minis://attachments/") -> "/var/minis/attachments/" + path.removePrefix("minis://attachments/")
            path.startsWith("minis://") -> path.removePrefix("minis://")
            else -> path
        }
        val file = when {
            linux.startsWith("/var/minis/attachments/") && sessionId != null ->
                File(context.filesDir, "minis-sessions/$sessionId/attachments/" + SandboxPaths.normalise(linux.removePrefix("/var/minis/attachments")).removePrefix("/"))
                    .takeIf { SandboxPaths.inside(context, it) }
            else -> SandboxPaths.host(context, linux, sessionId)
        } ?: return null
        return file.takeIf { it.isFile }
    }

    /** `--flag value` and `--flag=value`; the first bare word is the subcommand. */
    internal class Args(argv: List<String>) {
        val positional = mutableListOf<String>()
        private val values = mutableMapOf<String, MutableList<String>>()
        private fun put(name: String, value: String) { values.getOrPut(name) { mutableListOf() }.add(value) }
        init {
            var i = 0
            while (i < argv.size) {
                val a = argv[i]
                when {
                    a.startsWith("--") && a.contains('=') -> put(a.substring(2, a.indexOf('=')), a.substringAfter('='))
                    a.startsWith("--") -> {
                        val next = argv.getOrNull(i + 1)
                        if (next != null && !next.startsWith("--")) { put(a.substring(2), next); i++ } else put(a.substring(2), "true")
                    }
                    else -> positional += a
                }
                i++
            }
        }
        fun get(name: String): String? = values[name]?.lastOrNull()
        fun all(name: String): List<String> = values[name].orEmpty()
    }

    companion object {
        private const val TAG = "nanomuse-media"
        private val RATIOS = setOf("16:9", "9:16", "1:1", "4:3", "3:4", "21:9")
        const val HELP = """nanomuse-media — pictures and short clips through the user's image and video models

Usage:
  nanomuse-media status
  nanomuse-media image --prompt "<text>" [--from <picture>] [--size 1024x1024] [--name out.png]
  nanomuse-media video --prompt "<text>" [--from <picture>] [--seconds 4-15] [--ratio 16:9] [--name out.mp4]

Files are written to /var/minis/attachments/ and the JSON reply carries a `markdown`
line to put in the answer so the file shows inline. `--from` takes a sandbox path or a
minis://attachments/... link (image: edit that picture; video: start from it).
For a manual Agnes edit, repeat --from for multiple PNG, JPEG or WebP references.
Video takes 1-5 minutes and is billed per second; keep --seconds low.
Exit 3 means the needed model is not configured — tell the user and link minis://settings/media.
"""
    }
}
