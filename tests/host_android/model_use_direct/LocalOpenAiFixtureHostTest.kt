// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import java.net.Proxy
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercise the Android fixture itself on TCP loopback, without an Android app. */
class LocalOpenAiFixtureHostTest {
    @Test fun refusalQueueCountsOnlyTheCurrentStreamedPrompt() = LocalOpenAiFixture().use { fixture ->
        val prompt = LocalOpenAiFixture.PROMPT
        val model = LocalOpenAiFixture.MODEL_ID
        val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .retryOnConnectionFailure(false).followRedirects(false).callTimeout(5, TimeUnit.SECONDS).build()
        fun user(text: String) = JSONObject().put("role", "user").put("content", text)
        fun post(vararg messages: JSONObject, stream: Boolean = true): Pair<Int, String?> {
            val body = JSONObject().put("model", model).put("stream", stream).put("messages", JSONArray(messages.toList()))
            val request = Request.Builder().url("${fixture.baseUrl}/v1/chat/completions")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            return http.newCall(request).execute().use {
                it.body?.string()
                it.code to it.header("Retry-After")
            }
        }
        fixture.failPrompt(prompt, 401, 429, retryAfterSeconds = 7)
        val assistant = JSONObject().put("role", "assistant").put("content", "Previous answer")
        assertEquals(200, post(user(prompt), assistant, user("Current turn")).first)
        assertEquals(200, post(user("Make a title for this conversation: $prompt")).first)
        assertEquals(200, post(user(prompt), stream = false).first)
        assertTrue(fixture.promptRequestNanos.isEmpty())

        val first = post(user("Older question"), assistant, user(prompt))
        assertEquals(401, first.first)
        assertNull(first.second)
        assertEquals(429 to "7", post(user(prompt)))
        assertEquals(200, post(user(prompt)).first)
        assertEquals(3, fixture.promptRequestNanos.size)
        assertTrue(fixture.errors.isEmpty())
    }
}
