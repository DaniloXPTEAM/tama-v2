package ai.tama.media

import ai.tama.pricing.DocumentedFreeChat
import android.content.Context
import com.openminis.app.R

/** Known image destinations and locally authored failure labels. This is not an authorization. */
internal object CustomImageRoute {
    fun agnes(base: String?): Boolean = ai.tama.providers.ProviderEndpoints.isAgnesBase(base)
    fun nvidia(base: String?): Boolean = base?.trimEnd('/') == DocumentedFreeChat.NVIDIA_BASE

    enum class Problem(val code: String, val message: Int) {
        CHAT_ONLY("image_chat_only", R.string.nm_image_chat_only),
        UNCONFIRMED("image_route_unconfirmed", R.string.nm_image_route_unconfirmed),
        NEEDS_KEY("image_key_missing", R.string.nm_image_key_missing),
        NVIDIA_NATIVE("image_nvidia_native", R.string.nm_image_nvidia_native),
        ENDPOINT_REJECTED("image_endpoint_rejected", R.string.nm_image_endpoint_rejected),
        AGNES_UNAVAILABLE("agnes_image_unavailable", R.string.nm_agnes_image_unavailable),
        AGNES_IMAGE_NEEDS_ENTRY("agnes_auto_image_needs_entry", R.string.nm_agnes_auto_image_needs_entry),
        AGNES_IMAGE_AMBIGUOUS("agnes_auto_image_ambiguous", R.string.nm_auto_reason_duplicate),
        AGNES_IMAGE_CAPABILITY_OFF("agnes_auto_image_capability_off", R.string.nm_agnes_auto_image_capability_off),
        AGNES_IMAGE_NEEDS_APPROVAL("agnes_auto_image_needs_approval", R.string.nm_agnes_review_image_help),
        AGNES_QUEUE("agnes_image_queue", R.string.nm_agnes_image_queue),
        AGNES_LIMIT("agnes_image_limit", R.string.nm_agnes_image_limit),
        AGNES_PAYMENT("agnes_image_payment", R.string.nm_agnes_image_payment),
        AGNES_AUTHENTICATION("agnes_image_authentication", R.string.nm_agnes_image_authentication),
        AGNES_ACCESS_DENIED("agnes_image_access_denied", R.string.nm_agnes_image_access_denied),
        AGNES_MODEL_OPERATION("agnes_image_model_operation", R.string.nm_agnes_image_model_operation),
        AGNES_NETWORK("agnes_image_network", R.string.nm_agnes_image_network),
        AGNES_SERVER("agnes_image_server", R.string.nm_agnes_image_server),
        AGNES_NON_JSON("agnes_image_non_json", R.string.nm_agnes_image_non_json),
        AGNES_TIMEOUT("agnes_image_timeout", R.string.nm_agnes_image_timeout),
        AGNES_NO_IMAGE("agnes_image_missing", R.string.nm_agnes_image_missing),
        AGNES_REFERENCE_SIZE("agnes_image_reference_size", R.string.nm_agnes_image_reference_size),
        AGNES_REFERENCE_FORMAT("agnes_image_reference_format", R.string.nm_agnes_image_reference_format),
        AGNES_FAILED("agnes_image_failed", R.string.nm_image_detail_failed),
    }

    fun problem(error: AgnesImageApi.Failure): Problem = when (error.problem) {
        AgnesImageApi.Problem.QUEUE -> Problem.AGNES_QUEUE
        AgnesImageApi.Problem.LIMIT -> Problem.AGNES_LIMIT
        AgnesImageApi.Problem.PAYMENT -> Problem.AGNES_PAYMENT
        AgnesImageApi.Problem.AUTHENTICATION -> Problem.AGNES_AUTHENTICATION
        AgnesImageApi.Problem.ACCESS_DENIED -> Problem.AGNES_ACCESS_DENIED
        AgnesImageApi.Problem.MODEL_OPERATION -> Problem.AGNES_MODEL_OPERATION
        AgnesImageApi.Problem.NETWORK -> Problem.AGNES_NETWORK
        AgnesImageApi.Problem.SERVER -> Problem.AGNES_SERVER
        AgnesImageApi.Problem.NON_JSON -> Problem.AGNES_NON_JSON
        AgnesImageApi.Problem.TIMEOUT -> Problem.AGNES_TIMEOUT
        AgnesImageApi.Problem.NO_IMAGE -> Problem.AGNES_NO_IMAGE
        AgnesImageApi.Problem.REFERENCE_SIZE -> Problem.AGNES_REFERENCE_SIZE
        AgnesImageApi.Problem.REFERENCE_FORMAT -> Problem.AGNES_REFERENCE_FORMAT
        AgnesImageApi.Problem.FAILED -> Problem.AGNES_FAILED
    }

    // Only these outcomes can communicate a wait; never copy a raw header or
    // schedule another submission. The value must come from the local client.
    fun retryAfter(problem: Problem?, value: Any?): Int? = (value as? Int)?.takeIf {
        it > 0 && problem in setOf(Problem.AGNES_LIMIT, Problem.AGNES_QUEUE, Problem.AGNES_SERVER)
    }

    fun withRetryHint(context: Context, message: String, seconds: Int?): String =
        message + (seconds?.takeIf { it > 0 }?.let { " " + context.getString(R.string.nm_agnes_image_retry_after, it) } ?: "")

    class Rejected : Exception()

    fun missingModel(selected: String?, outputs: Map<String, Set<String>?>): Problem =
        if (selected != null && outputs[selected] == setOf("text") ||
            selected == null && outputs.isNotEmpty() && outputs.values.all { it == setOf("text") }) Problem.CHAT_ONLY
        else Problem.UNCONFIRMED
}
