// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.net

import ai.tama.pricing.ModelCostGuard
import com.openminis.app.BuildConfig
import com.openminis.app.data.model.LLMError
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.LLMModel
import com.openminis.app.provider.openai.OpenAIProvider
import io.github.nanomuse.net.ProviderReach
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.nio.channels.SocketChannel
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Real OpenAIProvider and HTTP bytes, no ChatViewModel, credentials, redirects or remote network. */
class OpenAIRejectionWireTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val server = MockWebServer()
    private val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
        .connectTimeout(2, TimeUnit.SECONDS).readTimeout(2, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS)
        .build()
    private val prompt = LLMMessage(LLMMessage.Role.USER, "synthetic wire prompt")

    @Before fun start() {
        server.start(loopback, 0)
        ModelCostGuard.setAllowedForCurrentProcess(true)
    }

    @After fun stop() {
        ModelCostGuard.setAllowedForCurrentProcess(false)
        server.shutdown()
    }

    private fun provider(
        model: String,
        base: String = "http://127.0.0.1:${server.port}/v1",
        client: OkHttpClient = http,
    ) = OpenAIProvider(apiKey = "", model = LLMModel(model, model, "fixture"), basePath = base, httpClient = client)

    private suspend fun reject(provider: OpenAIProvider): Throwable = try {
        provider.sendMessage(listOf(prompt), systemPrompt = null, maxTokens = 256)
        throw AssertionError("The fixture should not return an answer")
    } catch (e: Exception) { e }

    private fun reply(code: Int, message: String) = MockResponse().setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(JSONObject().put("error", JSONObject().put("message", message)
            .put("metadata", JSONObject().put("debug", "synthetic metadata"))).toString())

    private fun takePost(model: String) {
        val post = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", post.method)
        assertEquals("/v1/chat/completions", post.path)
        val body = JSONObject(post.body.readUtf8())
        assertEquals(model, body.getString("model"))
        assertTrue(body.getBoolean("stream"))
        val messages = body.getJSONArray("messages")
        val last = messages.getJSONObject(messages.length() - 1)
        assertEquals("user", last.getString("role"))
        assertEquals(prompt.content, last.getString("content"))
    }

    @Test fun httpErrorsFollowTheActualRequestModelAndStatus() = runBlocking {
        data class Case(val status: Int, val message: String, val kind: ProviderReach.Kind)
        val cases = listOf(
            Case(401, "Authentication rejected", ProviderReach.Kind.AUTH_REJECTED),
            Case(402, "Insufficient credits for this request", ProviderReach.Kind.NO_CREDIT),
            Case(402, "Request rejected", ProviderReach.Kind.PROVIDER_ERROR),
            Case(403, "Access refused", ProviderReach.Kind.ACCESS_DENIED),
            Case(404, "Requested endpoint not found", ProviderReach.Kind.PROVIDER_ERROR),
        )
        val diagnostics = cases.mapIndexed { index, case ->
            val model = "fixture-model-$index"
            server.enqueue(reply(case.status, case.message))
            val error = reject(provider(model)) as LLMError
            assertEquals(case.status == 401, error is LLMError.InvalidApiKey)
            takePost(model)
            checkNotNull(error.nmProviderReach) to case
        }
        // Read each saved diagnostic again after the other requests have failed.
        for ((index, pair) in diagnostics.withIndex()) {
            val (reach, case) = pair
            assertEquals(case.status, reach.httpStatus)
            assertEquals(case.kind, reach.kind)
            assertEquals("fixture-model-$index", reach.modelId)
            assertEquals("127.0.0.1", reach.host)
            assertEquals(case.message, reach.originalMessage)
        }
        assertEquals(cases.size, server.requestCount)
    }

    @Test fun onlyAnOrdinary429WithBoundedWaitIsEligibleForOneAgentRetry() = runBlocking {
        suspend fun failure(message: String, retryAfter: String): ProviderReach.Reach {
            server.enqueue(reply(429, message).setHeader("Retry-After", retryAfter))
            val error = reject(provider("rate-fixture")) as LLMError.RateLimited
            takePost("rate-fixture")
            val reach = checkNotNull(error.nmProviderReach)
            assertEquals(429, reach.httpStatus)
            assertEquals("rate-fixture", reach.modelId)
            return reach
        }
        val ordinary = failure("Rate limit reached", "3")
        assertEquals(ProviderReach.Kind.RATE_LIMITED, ordinary.kind)
        assertEquals(3, ProviderRecovery.rateDelay(ordinary, alreadyRetried = false))
        assertNull(ProviderRecovery.rateDelay(ordinary, alreadyRetried = true))
        val quota = failure("Exceeded your current quota", "3")
        assertEquals(ProviderReach.Kind.QUOTA, quota.kind)
        assertNull(ProviderRecovery.rateDelay(quota, alreadyRetried = false))
        val tooLong = failure("Rate limit reached", "61")
        assertEquals(61, tooLong.retryAfterS)
        assertNull(ProviderRecovery.rateDelay(tooLong, alreadyRetried = false))
        assertNull(ProviderRecovery.rateDelay(failure("Rate limit reached", "invalid"), alreadyRetried = false))
        assertEquals(4, server.requestCount)
    }

    @Test fun postedRequestWithoutResponseHeadersTimesOutWithoutHttpStatus() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val error = reject(provider("timeout-fixture"))
        assertTrue(causes(error).any { it is SocketTimeoutException })
        assertNoHttp(error)
        takePost("timeout-fixture")
        assertEquals(1, server.requestCount)
    }

    @Test fun unavailableLoopbackTransportIsNotAnHttp404() = runBlocking {
        // Reserve a port without creating a TCP listener; no close/rebind race.
        SocketChannel.open().use { reserved ->
            reserved.bind(InetSocketAddress(loopback, 0))
            val port = (reserved.localAddress as InetSocketAddress).port
            val error = reject(provider("offline-fixture", "http://127.0.0.1:$port/v1"))
            assertTrue(causes(error).any { it is ConnectException })
            assertNoHttp(error)
        }
    }

    @Test fun testCostVetoPrecedesThePost() = runBlocking {
        assumeTrue(BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        ModelCostGuard.setAllowedForCurrentProcess(false)
        server.enqueue(reply(404, "The guard should keep this fixture unread"))
        assertTrue(ModelCostGuard.causedByBlock(reject(provider("cost-fixture"))))
        assertEquals(0, server.requestCount)
    }

    @Test fun laterOptInCannotReplayThePreviouslyAuthorizedRequest() = runBlocking {
        assumeTrue(BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val original = checkNotNull(ModelCostGuard.captureChatReplayConsent())
        val client = provider("revoked-replay-fixture")
        server.enqueue(reply(429, "Rate limit reached").setHeader("Retry-After", "3"))
        val first = withContext(original) { reject(client) } as LLMError.RateLimited
        assertEquals(3, ProviderRecovery.rateDelay(first.nmProviderReach, alreadyRetried = false))
        takePost("revoked-replay-fixture")

        // Inject a setting change after request construction. A current process
        // flag alone would allow the POST; only the original consent blocks it.
        client.beforeDirectRequest = {
            ModelCostGuard.setAllowedForCurrentProcess(false)
            ModelCostGuard.setAllowedForCurrentProcess(true)
        }
        server.enqueue(reply(403, "A stale retry must not consume this response"))
        val replayError = withContext(original) { reject(client) }
        assertTrue(ModelCostGuard.causedByBlock(replayError))
        assertTrue(ModelCostGuard.permits())
        assertEquals(1, server.requestCount)

        // A separate turn can explicitly start under the new grant.
        client.beforeDirectRequest = null
        val fresh = checkNotNull(ModelCostGuard.captureChatReplayConsent())
        val separate = withContext(fresh) { reject(client) } as LLMError
        assertEquals(403, separate.nmProviderReach?.httpStatus)
        takePost("revoked-replay-fixture")
        assertEquals(2, server.requestCount)
    }

    @Test fun theClientCannotReplayBeforeTheGuardedChatLoopDecides() = runBlocking {
        val client = provider("one-shot-fixture", client = http.newBuilder().retryOnConnectionFailure(true).build())
        val consent = ModelCostGuard.captureChatReplayConsent()
        server.enqueue(reply(503, "Temporary outage").setHeader("Retry-After", "0"))
        server.enqueue(reply(403, "Follow-up response"))
        // OkHttp otherwise treats Retry-After: 0 on 503 as a follow-up of the same POST.
        val error = if (consent == null) reject(client) else withContext(consent) { reject(client) }
        if (BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
            val reached = causes(error).filterIsInstance<LLMError>().first { it.nmProviderReach?.httpStatus != null }
            assertEquals(503, reached.nmProviderReach?.httpStatus)
            assertEquals(1, server.requestCount)
        } else {
            assertTrue(BuildConfig.APPLICATION_ID == "ai.tama.assistant")
            assertEquals(2, server.requestCount) // unchanged legacy follow-up
        }
        takePost("one-shot-fixture")
    }

    private fun causes(error: Throwable) = generateSequence(error) { it.cause }

    private fun assertNoHttp(error: Throwable) {
        assertTrue(causes(error).any { it is IOException })
        assertTrue(causes(error).filterIsInstance<LLMError>().all { it.nmProviderReach?.httpStatus == null })
    }
}
