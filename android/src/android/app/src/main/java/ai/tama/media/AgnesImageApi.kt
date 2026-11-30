package ai.tama.media

import ai.tama.net.OwnKeyFailureSignals
import ai.tama.net.singleUseImageBody
import ai.tama.net.singleUseImageClient
import ai.tama.providers.ProviderEndpoints
import io.github.nanomuse.net.LanOnly
import io.github.nanomuse.net.ProviderReach
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

/** One synchronous-result Images request, not chat completions, multipart edits or a polling job. */
internal class AgnesImageApi(http: OkHttpClient, private val timeoutMs: Long = 120_000) {
    private class BeforeStudioPost(val check: () -> Unit)
    private class PreflightRefused(val reason: Exception) : IOException("Agnes preflight refused")

    private val client = http.singleUseImageClient().newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .addNetworkInterceptor { chain ->
            // Check after OkHttp's queue and connection setup, before any POST
            // headers or body reach the service. Interceptors must report an
            // IOException on OkHttp's async worker, even for a local refusal.
            val request = chain.request()
            try { request.tag(BeforeStudioPost::class.java)?.check?.invoke() }
            catch (e: Exception) { throw PreflightRefused(e) }
            chain.proceed(request)
        }.build()

    enum class Problem {
        QUEUE, LIMIT, PAYMENT, AUTHENTICATION, ACCESS_DENIED, MODEL_OPERATION, NETWORK, SERVER, NON_JSON,
        TIMEOUT, NO_IMAGE, REFERENCE_SIZE, REFERENCE_FORMAT, FAILED,
    }
    // No response text, URL, prompt or credential in the exception or UI.
    class Failure(val problem: Problem, val httpStatus: Int? = null, val retryAfterSeconds: Int? = null) : IOException(problem.name)
    private enum class References { DOCUMENTED, STUDIO_TOP, LEGACY_TOP }
    private data class Reply(val status: Int, val json: JSONObject?, val retryAfterSeconds: Int?) {
        fun failure(problem: Problem) = Failure(problem, status, retryAfterSeconds.takeIf {
            problem in setOf(Problem.QUEUE, Problem.LIMIT, Problem.SERVER)
        })
    }
    private data class Image(val value: String, val url: Boolean)
    private data class Error(val message: String, val codes: List<String>)

    suspend fun request(
        key: String, model: String, prompt: String, size: String, references: List<ByteArray> = emptyList(),
        beforePost: (() -> Unit)? = null,
        beforeRequest: () -> Unit,
    ): ByteArray = withTimeoutOrNull(timeoutMs) {
        require(key.isNotBlank() && AgnesImages.model(model) != null)
        val studio21 = beforePost != null && model == AgnesImages.DEFAULT
        val maxReference = if (studio21) AgnesImages.STUDIO_REFERENCE_BYTES else AgnesImages.MAX_REFERENCE_BYTES
        val images = JSONArray()
        references.forEach { bytes ->
            currentCoroutineContext().ensureActive()
            if (bytes.size > maxReference) throw Failure(Problem.REFERENCE_SIZE)
            val mime = AgnesImages.mimeType(bytes) ?: throw Failure(Problem.REFERENCE_FORMAT)
            images.put("data:$mime;base64,${Base64.getEncoder().encodeToString(bytes)}")
        }
        val actualSize = AgnesImages.requestSize(size)
        suspend fun post(format: References): Reply {
            val json = JSONObject().put("model", model).put("prompt", prompt).put("size", actualSize).put("n", 1)
            if (images.length() > 0) when (format) {
                References.STUDIO_TOP -> json.put("image", images)
                    .put("extra_body", JSONObject().put("response_format", "url"))
                References.DOCUMENTED -> json.put("extra_body", JSONObject().put("response_format", "url").put("image", images))
                References.LEGACY_TOP -> json.put("image", images)
            }
            val contentType = "application/json".toMediaType()
            val body = if (studio21) json.toString().toByteArray(Charsets.UTF_8).toRequestBody(contentType)
                else json.toString().toRequestBody(contentType)
            val preflight = {
                beforeRequest()
                beforePost?.invoke()
                Unit
            }
            val owner = currentCoroutineContext()
            val request = Request.Builder().url("${ProviderEndpoints.AGNES_BASE}/images/generations")
                .header("Authorization", "Bearer $key")
                .post(body.singleUseImageBody()).apply {
                    if (studio21) tag(BeforeStudioPost::class.java, BeforeStudioPost {
                        owner.ensureActive()
                        preflight()
                        owner.ensureActive()
                    })
                }.build()
            return exchange(request, studio21, { if (!studio21) preflight() }) { response ->
                val text = response.body?.string().orEmpty()
                Reply(response.code, runCatching { JSONObject(text) }.getOrNull(),
                    if (studio21) ProviderReach.retryAfterSeconds(response.header("Retry-After")) else null)
            }
        }
        // Studio v4, alternate mode as selected by the owner: the reference
        // is at the root, but response_format remains in extra_body. The
        // documented mode differs only in the image field. Never probe either
        // shape with a second POST after a scoped operation.
        var reply = post(when {
            studio21 -> References.STUDIO_TOP
            beforePost != null -> References.DOCUMENTED
            else -> References.LEGACY_TOP
        })
        var error = errorOf(reply.json)
        // Only a definitive field/schema rejection licenses the alternative
        // body. A timeout, missing picture or ambiguous failure may have billed.
        if (beforePost == null && images.length() > 0 && schemaRefusal(reply.status, error)) {
            reply = post(References.DOCUMENTED)
            error = errorOf(reply.json)
        }
        val image = firstImage(reply.json, studio21)
        refusal(reply, error, image == null, studio21)?.let { throw reply.failure(it) }
        val payload = image ?: throw reply.failure(Problem.NO_IMAGE)
        val bytes = if (payload.url) {
            val url = payload.value.toHttpUrlOrNull()?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() && !LanOnly.isLocal(it.host) }
                ?: throw reply.failure(Problem.NO_IMAGE)
            exchange(Request.Builder().url(url).get().build(), studio21, beforeRequest) { response ->
                if (!response.isSuccessful) throw reply.failure(if (studio21) Problem.NO_IMAGE else Problem.FAILED)
                response.body?.bytes() ?: throw reply.failure(Problem.NO_IMAGE)
            }
        } else {
            val value = payload.value
            val encoded = if (value.startsWith("data:image/", true) && ";base64," in value) value.substringAfter(";base64,") else value
            try { Base64.getDecoder().decode(encoded.filterNot(Char::isWhitespace)) } catch (_: IllegalArgumentException) { throw reply.failure(Problem.NO_IMAGE) }
        }
        bytes.takeIf { it.isNotEmpty() } ?: throw reply.failure(Problem.NO_IMAGE)
    } ?: throw Failure(Problem.TIMEOUT)

    private suspend fun <T : Any> exchange(request: Request, studio21: Boolean, beforeRequest: () -> Unit, read: (Response) -> T): T {
        currentCoroutineContext().ensureActive()
        beforeRequest()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            if (!continuation.isActive) return@suspendCancellableCoroutine
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWith(Result.failure(
                    if (e is PreflightRefused) e.reason else networkFailure(e, studio21),
                ))
                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching { response.use(read) }.recoverCatching {
                        throw if (it is IOException && it !is Failure) networkFailure(it, studio21) else it
                    })
                }
            })
        }
    }

    private fun networkFailure(e: IOException, studio21: Boolean) = Failure(when {
        e is java.io.InterruptedIOException -> Problem.TIMEOUT
        studio21 -> Problem.NETWORK
        else -> Problem.FAILED
    })

    private fun errorOf(json: JSONObject?): Error {
        val nested = json?.optJSONObject("error")
        fun string(obj: JSONObject?, key: String) = (obj?.opt(key) as? String)?.take(1000).orEmpty()
        return Error(string(nested, "message").ifBlank { string(json, "message") },
            listOf(string(nested, "code"), string(nested, "type"), string(json, "code")))
    }

    private fun paymentRequired(status: Int, error: Error, noImage: Boolean): Boolean =
        status == 402 || (noImage && status in 200..499 && status != 429 &&
            (OwnKeyFailureSignals.reportsPaymentRequired(403, error.codes, error.message) ||
                explicitPayment.containsMatchIn(error.message.trim())))

    private fun schemaRefusal(status: Int, error: Error): Boolean = status in setOf(400, 422) &&
        !paymentRequired(status, error, noImage = true) && schema.containsMatchIn(error.message.trim())

    private fun refusal(reply: Reply, error: Error, noImage: Boolean, studio21: Boolean): Problem? {
        val status = reply.status
        val failed = status !in 200..299
        if (status == 401) return Problem.AUTHENTICATION
        if (status == 429) return Problem.LIMIT // periodic limit, not a billing refusal
        if (status == 503 && (!studio21 || queue.containsMatchIn(error.message) || "queue_full" in error.codes)) return Problem.QUEUE
        if (studio21 && status in 500..599) return Problem.SERVER
        val unsuccessful = failed || noImage
        if (paymentRequired(status, error, if (studio21) unsuccessful else noImage)) return Problem.PAYMENT
        if ((noImage || studio21 && failed) && (limit.containsMatchIn(error.message) ||
                studio21 && error.codes.any { it in limitErrors })) return Problem.LIMIT
        if (studio21 && status in setOf(400, 403, 404, 405, 415, 422) &&
            (status in setOf(404, 405, 415) || schemaRefusal(status, error) || incompatible.containsMatchIn(error.message) ||
                error.codes.any { it in operationErrors })) return Problem.MODEL_OPERATION
        if (status == 403) return Problem.ACCESS_DENIED
        if (studio21 && reply.json == null) return Problem.NON_JSON
        return if (failed) Problem.FAILED else null
    }

    private fun firstImage(json: JSONObject?, studio21: Boolean): Image? {
        for (name in listOf("data", "images")) {
            val list = json?.optJSONArray(name) ?: continue
            for (i in 0 until list.length()) {
                val item = list.opt(i)
                if (item is JSONObject && studio21) {
                    // Studio chooses base64 first within the first matching item.
                    val base64 = (item.opt("b64_json") as? String)?.trim()?.takeIf { it.isNotEmpty() }
                    if (base64 != null) return Image(base64, url = false)
                    val url = (item.opt("url") as? String)?.trim()?.takeIf { it.isNotEmpty() }
                    if (url != null) return Image(url, url = true)
                } else {
                    // Keep support for legacy Agnes clients and their Images strings.
                    val value = if (item is JSONObject) {
                        (item.opt("url") as? String)?.takeIf { it.isNotBlank() } ?: (item.opt("b64_json") as? String)
                    } else if (name == "images" && !studio21) item as? String else null
                    if (!value.isNullOrBlank()) return Image(value.trim(), url = value.trim().startsWith("https://", true))
                }
            }
        }
        return null
    }

    private companion object {
        val queue = Regex("(?i)\\b(?:queue (?:is )?full|fila cheia)\\b")
        val incompatible = Regex("""(?i)\b(?:unsupported (?:image )?model|model (?:not found|not supported|does not support)|(?:image (?:editing|generation)|operation) (?:is )?not supported)\b""")
        val limitErrors = setOf("rate_limit_exceeded", "quota_exceeded", "usage_limit_exceeded", "too_many_requests")
        val operationErrors = setOf("model_not_found", "model_not_supported", "invalid_model", "unsupported_model", "unsupported_operation", "invalid_image_size")
        val limit = Regex("(?i)\\b(?:rate limit|too many requests|quota|usage limit|limite de uso)\\b")
        val explicitPayment = Regex("(?i)^(?:insufficient balance|(?:this )?model (?:is paid|requires a paid plan)|saldo insuficiente|cr[eé]ditos? insuficientes?|pagamento (?:necess[aá]rio|obrigat[oó]rio))\\b")
        val schema = Regex("""(?i)^(?:(?:unknown|unexpected|unrecognized|unsupported) (?:top-level )?(?:field|parameter)[: ]+['"`]?image['"`]?\b|(?:field |parameter )?['"`]?image['"`]?(?: field| parameter)? (?:is not (?:allowed|supported)|must be (?:inside|under) extra_body)\b|(?:missing|required)(?: field| parameter)?[: ]+['"`]?extra_body\.image\b)""")
    }
}
