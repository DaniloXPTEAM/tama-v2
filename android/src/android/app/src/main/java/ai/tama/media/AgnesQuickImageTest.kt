package ai.tama.media

import ai.tama.pricing.ModelCostGuard
import ai.tama.providers.KeyDestinationGuard
import ai.tama.router.AutoModelStore
import android.content.Context
import android.graphics.Bitmap
import com.openminis.app.R
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.repository.ProviderRepository
import io.github.nanomuse.avatar.ImageGen
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Explicit Quick Test of a saved image entry, independent of the chat and image-slot choices. */
internal object AgnesQuickImageTest {
    const val SESSION_PREFIX = "tama-quick-image:"
    private const val PROMPT = "A friendly cute mascot logo for an app called TAMA AI, minimalist, centered, soft colors"
    private const val SIZE = "1024x1024"

    sealed interface Result {
        data class Picture(val bytes: ByteArray) : Result
        data class Blocked(val message: Int, val retryAfterSeconds: Int? = null) : Result
    }

    suspend fun run(context: Context, repo: ProviderRepository, entry: ModelEntry, sessionId: String?): Result {
        if (sessionId?.startsWith(SESSION_PREFIX) != true) return Result.Blocked(R.string.nm_image_permission_needed)
        val modelId = entry.model.id
        val instance = repo.config.value.instances.singleOrNull { it.id == entry.providerInstanceId }?.copy()
            ?: return Result.Blocked(R.string.nm_agnes_image_unavailable)
        fun registered(): ModelEntry? = AgnesImages.registeredEntry(repo.entriesFor(instance.id).filter { it.baseModel.id == modelId })
        val saved = registered()?.takeIf { it == entry && !it.isHidden }
            ?: return Result.Blocked(R.string.nm_agnes_auto_image_needs_entry)
        val identity = AutoModelStore.identity(saved, instance)
        if (!AgnesImages.supportsOperation(modelId, saved.model, false) ||
            AutoModelStore.inspectImageReview(context, identity).second == false)
            return Result.Blocked(R.string.nm_image_capability_missing)
        if (!instance.isEnabled || !AgnesImages.route(instance)) return Result.Blocked(R.string.nm_agnes_image_unavailable)
        val studio21 = AgnesImages.studio21(instance, modelId)
        fun freeOnly() = !studio21 && (ImageGen.freeImagesOnly(context, instance.id) || ImageGen.freeImagesOnly(context))
        if (freeOnly()) return Result.Blocked(R.string.nm_image_free_only_action)
        val key = repo.tamaOwnApiKey(instance) ?: return Result.Blocked(R.string.nm_image_key_missing)
        if (!KeyDestinationGuard.permits(key, ImageGen.baseUrlOf(instance))) return Result.Blocked(R.string.nm_key_destination_blocked)
        if (repo.tamaPaymentRefused(instance.id, modelId)) return Result.Blocked(R.string.nm_agnes_image_payment)
        val endpoint = ImageGen.Endpoint(instance, key, modelId)
        val owner = currentCoroutineContext()
        val account = repo.nmOAuthKeySnapshot(instance.id)
        val review = AutoModelStore.review(context, identity)
        val costSetting = ModelCostGuard.observeState()
        val gate = AndroidMediaImageGate(context, actionTitle = R.string.quicktest_title)
        var atPost = false
        return gate.observe(endpoint, sessionId).use { permission ->
            if (!permission.isCurrent()) return@use Result.Blocked(R.string.nm_image_permission_needed)
            try {
                val consent = AgnesImageConsent.request(gate, endpoint, PROMPT, SIZE, sessionId, AgnesImageConsent.Operation.QUICK_TEST) {
                    owner.ensureActive()
                    if (freeOnly()) throw OwnKeyImagePolicy.NoVerifiedFreeGenerator()
                    if (!permission.isCurrent() || !costSetting.isCurrent() || registered() != saved ||
                        !repo.nmOAuthKeyStillCurrent(account) || !ImageGen.agnesEndpointCurrent(context, endpoint, false) ||
                        AutoModelStore.review(context, identity) != review) throw ImageDispatch.AuthorizationChanged()
                } ?: return@use Result.Blocked(R.string.nm_image_permission_needed)
                val bitmap = ImageGen.scopedAgnes(context, endpoint, PROMPT, SIZE, emptyList(), consent) { atPost = true }
                try {
                    val bytes = ByteArrayOutputStream()
                    if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)) Result.Picture(bytes.toByteArray())
                    else Result.Blocked(R.string.nm_image_request_failed)
                } finally {
                    bitmap.recycle()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AgnesImageApi.Failure) {
                Result.Blocked(CustomImageRoute.problem(e).message, e.retryAfterSeconds)
            } catch (_: OwnKeyImagePolicy.NoVerifiedFreeGenerator) {
                Result.Blocked(if (atPost) R.string.nm_image_request_failed else R.string.nm_image_free_only_action)
            } catch (_: ImageDispatch.AuthorizationChanged) {
                Result.Blocked(if (atPost) R.string.nm_image_request_failed else R.string.nm_auto_image_changed)
            } catch (_: Exception) {
                Result.Blocked(R.string.nm_image_request_failed)
            }
        }
    }
}
