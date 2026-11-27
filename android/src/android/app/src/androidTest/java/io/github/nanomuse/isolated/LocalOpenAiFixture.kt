package io.github.nanomuse.isolated

import ai.tama.media.AgnesImageApi
import ai.tama.providers.ProviderEndpoints
import java.io.ByteArrayOutputStream
import java.net.Proxy
import java.util.Base64
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/** Minimal loopback-only OpenAI Chat Completions fixture. No account or real credential is used. */
internal class LocalOpenAiFixture : AutoCloseable {
    companion object {
        const val MODEL_ID = "tama-local-fixture"
        const val MODEL_NAME = "TAMA local fixture"
        const val PROMPT = "Ola TAMA, este e um teste local."
        const val FULL_PROMPT = "Pesquise e faça login no site do teste local."
        const val REPLY = "Ola! Resposta do teste local."
    }

    private val server = ServerSocket().apply {
        bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
    }
    val baseUrl: String = "http://127.0.0.1:${server.localPort}"
    val posts: MutableList<JSONObject> = Collections.synchronizedList(mutableListOf())
    data class ImagePost(val body: JSONObject, val authorization: String?)
    val imagePosts: MutableList<ImagePost> = Collections.synchronizedList(mutableListOf())
    @Volatile private var imageReply = "200 OK" to "{}"
    fun replyImage(bytes: ByteArray) {
        imageReply = "200 OK" to JSONObject().put("data", JSONArray().put(JSONObject().put(
            "b64_json", Base64.getEncoder().encodeToString(bytes),
        ))).toString()
    }
    fun replyImageEmpty() { imageReply = "200 OK" to "{}" }
    fun replyImagePaymentRequired() { imageReply = "402 Payment Required" to "{}" }
    fun agnesClient(): AgnesImageApi = AgnesImageApi(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).addInterceptor { chain ->
        val request = chain.request()
        check(request.method == "POST" && request.url.toString() == "${ProviderEndpoints.AGNES_BASE}/images/generations")
        chain.proceed(request.newBuilder().url((baseUrl + request.url.encodedPath).toHttpUrl()).build())
    }.build(), 8_000)
    val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val errors: MutableList<String> = Collections.synchronizedList(mutableListOf())
    // nanoMuse: fail only the exact test prompt, not concurrent model-list or title requests.
    private val promptFailures = mutableListOf<Int>()
    @Volatile private var targetPrompt = PROMPT
    val promptRequestNanos: MutableList<Long> = Collections.synchronizedList(mutableListOf())
    fun failNextPrompt(vararg statuses: Int) = failPrompt(PROMPT, *statuses)
    fun failPrompt(text: String, vararg statuses: Int) = synchronized(promptFailures) {
        require(text.isNotBlank() && statuses.all { it == 400 || it == 413 || it == 429 })
        targetPrompt = text
        promptFailures.clear()
        promptFailures.addAll(statuses.toList())
        promptRequestNanos.clear()
    }
    @Volatile var failModelList = false
    @Volatile var textChunks: List<String> = listOf(REPLY)
    @Volatile var pages: Map<String, String> = emptyMap()
    @Volatile var redirects: Map<String, String> = emptyMap()
    @Volatile var stalledPages: Set<String> = emptySet()
    @Volatile var scriptSandboxPages: Set<String> = emptySet()
    @Volatile var chatScript: ((JSONObject) -> ChatReply?)? = null

    sealed interface ChatReply {
        data class Text(val chunks: List<String>) : ChatReply
        data class PacedText(val chunks: List<String>, val finish: CountDownLatch) : ChatReply
        data class Browser(val id: String, val arguments: JSONObject) : ChatReply
    }

    private fun stream(reply: ChatReply): String {
        fun event(delta: JSONObject, reason: String? = null): String {
            val choice = JSONObject().put("index", 0).put("delta", delta)
            if (reason != null) choice.put("finish_reason", reason)
            val frame = JSONObject().put("id", "fixture-reply").put("object", "chat.completion.chunk")
                .put("choices", JSONArray().put(choice))
            return "data: $frame\n\n"
        }
        val (deltas, reason) = when (reply) {
            is ChatReply.Text, is ChatReply.PacedText -> {
                val chunks = if (reply is ChatReply.PacedText) reply.chunks else (reply as ChatReply.Text).chunks
                chunks.joinToString("") { event(JSONObject().put("role", "assistant").put("content", it)) } to "stop"
            }
            is ChatReply.Browser -> {
                val function = JSONObject().put("name", "browser_use").put("arguments", reply.arguments.toString())
                val use = JSONObject().put("index", 0).put("id", reply.id).put("type", "function").put("function", function)
                event(JSONObject().put("role", "assistant").put("tool_calls", JSONArray().put(use))) to "tool_calls"
            }
        }
        return deltas + event(JSONObject(), reason) + "data: [DONE]\n\n"
    }
    @Volatile private var running = true
    private val acceptThread = thread(name = "tama-fixture-accept", isDaemon = true) {
        while (running) {
            try {
                val client = server.accept()
                thread(name = "tama-fixture-client", isDaemon = true) { handle(client) }
            } catch (e: SocketException) {
                if (running) errors.add("accept: ${e.message}")
                break
            } catch (e: Exception) {
                errors.add("accept: ${e.message}")
            }
        }
    }

    private fun readLine(input: InputStream): String? {
        val line = ByteArrayOutputStream()
        while (line.size() < 16_384) {
            val b = input.read()
            if (b == -1) return if (line.size() == 0) null else line.toString("UTF-8")
            if (b == '\n'.code) return line.toString("UTF-8").trimEnd('\r')
            line.write(b)
        }
        throw IllegalArgumentException("HTTP header is too long")
    }

    private fun handle(client: Socket) {
        try {
            client.use { socket ->
                socket.soTimeout = 20_000
                val input = socket.getInputStream().buffered()
                val request = readLine(input)?.split(' ') ?: return
                var length = 0
                var authorization: String? = null
                while (true) {
                    val header = readLine(input) ?: break
                    if (header.isEmpty()) break
                    if (header.startsWith("Authorization:", ignoreCase = true)) authorization = header.substringAfter(':').trim()
                    if (header.startsWith("Content-Length:", ignoreCase = true)) {
                        length = header.substringAfter(':').trim().toInt()
                    }
                    require(!header.startsWith("Transfer-Encoding: chunked", ignoreCase = true)) {
                        "The fixture does not accept chunked request bodies"
                    }
                }
                require(length in 0..2_000_000)
                val body = ByteArray(length)
                var offset = 0
                while (offset < length) {
                    val read = input.read(body, offset, length - offset)
                    require(read > 0) { "Incomplete request body" }
                    offset += read
                }
                val target = request.getOrNull(1)
                val path = target?.substringBefore('?')
                val page = target?.let(pages::get)
                requests.add("${request.firstOrNull()} $path")
                var extraHeaders = "" // nanoMuse: controlled Retry-After for the rate-limit fixture.
                val redirect = path?.let(redirects::get)
                var finish: CountDownLatch? = null
                if (request.firstOrNull() == "GET" && path in stalledPages) {
                    // Accept the request but never produce a document. Bound the
                    // wait even if a client neglects to close the connection.
                    socket.soTimeout = 45_000
                    try { input.read() } catch (_: SocketTimeoutException) { } catch (_: SocketException) { }
                    return
                }
                val (status, contentType, payload) = when {
                    request.firstOrNull() == "GET" && redirect != null -> {
                        require(redirect.startsWith("/tama-") && redirect.none { it == '\r' || it == '\n' })
                        extraHeaders = "Location: $redirect\r\n"
                        Triple("302 Found", "text/plain", "")
                    }
                    request.firstOrNull() == "GET" && page != null -> {
                        if (target in scriptSandboxPages) extraHeaders = "Content-Security-Policy: default-src 'none'; sandbox allow-top-navigation\r\n"
                        Triple("200 OK", "text/html", page)
                    }
                    request.firstOrNull() == "GET" && path == "/v1/models" && failModelList -> Triple(
                        "503 Service Unavailable", "application/json", "{\"error\":\"temporary fixture outage\"}",
                    )
                    request.firstOrNull() == "GET" && path == "/v1/models" -> Triple(
                        "200 OK", "application/json",
                        JSONObject().put("object", "list").put("data", JSONArray().put(
                            JSONObject().put("id", MODEL_ID).put("object", "model").put("name", MODEL_NAME)
                                .put("context_length", 32768),
                        )).toString(),
                    )
                    request.firstOrNull() == "POST" && path == "/v1/images/generations" -> {
                        imagePosts.add(ImagePost(JSONObject(String(body, Charsets.UTF_8)), authorization))
                        val (status, payload) = imageReply
                        Triple(status, "application/json", payload)
                    }
                    request.firstOrNull() == "POST" && path == "/v1/chat/completions" -> {
                        val post = JSONObject(String(body, Charsets.UTF_8))
                        posts.add(post)
                        // nanoMuse: the chat's actual user message is distinct from title generation.
                        val messages = post.optJSONArray("messages") ?: JSONArray()
                        val isPrompt = (0 until messages.length()).any {
                            val message = messages.optJSONObject(it)
                            message?.optString("role") == "user" && message.optString("content") == targetPrompt
                        }
                        if (isPrompt) promptRequestNanos.add(System.nanoTime())
                        val failure = if (isPrompt) synchronized(promptFailures) {
                            if (promptFailures.isEmpty()) null else promptFailures.removeAt(0)
                        } else null
                        when (failure) {
                            400 -> Triple("400 Bad Request", "application/json",
                                """{"error":{"message":"max_completion_tokens must be less than or equal to 128"}}""")
                            413 -> Triple("413 Payload Too Large", "application/json",
                                """{"error":{"message":"Request too large"}}""")
                            429 -> {
                                extraHeaders = "Retry-After: 3\r\n"
                                Triple("429 Too Many Requests", "application/json",
                                    """{"error":{"message":"Rate limit reached"}}""")
                            }
                            else -> {
                                val reply = chatScript?.invoke(post) ?: ChatReply.Text(textChunks)
                                if (reply is ChatReply.PacedText) finish = reply.finish
                                Triple("200 OK", "text/event-stream", stream(reply))
                            }
                        }
                    }
                    else -> Triple("404 Not Found", "application/json", "{\"error\":\"fixture route not found\"}")
                }
                val bytes = payload.toByteArray(Charsets.UTF_8)
                socket.getOutputStream().use { output ->
                    output.write("HTTP/1.1 $status\r\nContent-Type: $contentType; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n${extraHeaders}Connection: close\r\n\r\n".toByteArray(Charsets.US_ASCII)) // nanoMuse: fixture header
                    finish?.let { gate ->
                        val first = payload.indexOf("\n\n").let { check(it >= 0); it + 2 }
                        val offsetInBytes = payload.substring(0, first).toByteArray(Charsets.UTF_8).size
                        output.write(bytes, 0, offsetInBytes)
                        output.flush()
                        check(gate.await(30, TimeUnit.SECONDS)) { "fixture stream was not released" }
                        output.write(bytes, offsetInBytes, bytes.size - offsetInBytes)
                    } ?: output.write(bytes)
                    output.flush()
                }
            }
        } catch (e: Exception) {
            errors.add("request: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    override fun close() {
        running = false
        server.close()
        acceptThread.join(2_000)
    }
}
