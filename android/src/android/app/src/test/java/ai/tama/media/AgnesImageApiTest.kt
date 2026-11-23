package ai.tama.media

import ai.tama.providers.ProviderEndpoints
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AgnesImageApiTest {
    private val key = "fixture-agnes-key"
    private val prompt = "crie uma imagem de um gato astronauta"

    private fun client(server: MockWebServer, timeoutMs: Long = 120_000): AgnesImageApi {
        // Rewrite only after checking the production URL, preserving paths and headers.
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertTrue(request.url.isHttps)
            if (request.method == "POST") assertEquals("${ProviderEndpoints.AGNES_BASE}/images/generations", request.url.toString())
            else assertEquals("https://cdn.example.test/picture.png", request.url.toString())
            chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
        }.build()
        return AgnesImageApi(http, timeoutMs)
    }

    // Android's JVM test compilation does not expose java.desktop. Make a
    // standard one-channel PNG with the actual dimensions instead of using AWT.
    private fun png(w: Int = 32, h: Int = 32): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { png ->
            fun chunk(name: String, data: ByteArray) {
                val type = name.toByteArray(Charsets.US_ASCII)
                val crc = CRC32().apply { update(type); update(data) }
                png.writeInt(data.size)
                png.write(type)
                png.write(data)
                png.writeInt(crc.value.toInt())
            }
            png.writeLong(0x89504E470D0A1A0AuL.toLong())
            val header = ByteArrayOutputStream().also { out ->
                DataOutputStream(out).use { ihdr ->
                    ihdr.writeInt(w)
                    ihdr.writeInt(h)
                    ihdr.write(byteArrayOf(8, 0, 0, 0, 0))
                }
            }.toByteArray()
            val pixels = ByteArrayOutputStream().also { out ->
                DeflaterOutputStream(out).use { it.write(ByteArray((w + 1) * h)) }
            }.toByteArray()
            chunk("IHDR", header)
            chunk("IDAT", pixels)
            chunk("IEND", byteArrayOf())
        }
    }.toByteArray()

    private fun ratio(bytes: ByteArray): String = DataInputStream(ByteArrayInputStream(bytes)).use { png ->
        assertEquals(0x89504E470D0A1A0AuL.toLong(), png.readLong())
        assertEquals(13, png.readInt())
        assertEquals(0x49484452, png.readInt()) // IHDR
        AgnesImages.aspectRatio(png.readInt(), png.readInt())
    }

    private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
    private fun image(bytes: ByteArray = png()) = MockResponse().setBody("""{"data":[{"b64_json":"${b64(bytes)}"}]}""")
    private fun next(s: MockWebServer) = requireNotNull(s.takeRequest(4, TimeUnit.SECONDS))

    @Test fun `dedicated IDs are not chat models in Test even in a legacy entry without metadata`() {
        val testApp = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        for (id in listOf("agnes-image-2.1-flash", "agnes-image-2.0-flash")) {
            assertEquals(testApp, AgnesImages.imageOnlyInTest(id))
        }
        assertFalse(AgnesImages.imageOnlyInTest("agnes-2.5-flash"))
        assertFalse(AgnesImages.imageOnlyInTest("nvidia/laguna-xs-2.1"))
        assertFalse(AgnesImages.imageOnlyInTest(null))
    }

    @Test fun `sizes use nearest supported ratios while the first returned image is untouched`() = runBlocking {
        val samples = listOf("1024x1024" to "1024x1024", "768x1024" to "768x1024", "1024x768" to "1024x768",
            "576x1024" to "576x1024", "1024x576" to "1024x576", "1344x576" to "1024x576")
        val aspects = listOf("1:1", "3:4", "4:3", "9:16", "16:9", "16:9")
        MockWebServer().use { server ->
            val api = client(server)
            for ((i, sample) in samples.withIndex()) {
                val (asked, sent) = sample
                val (w, h) = sent.split('x').map(String::toInt)
                val actual = png(w, h)
                server.enqueue(image(actual))
                val model = AgnesImages.models[i % 2].id
                val bytes = api.request(key, model, prompt, asked) {}
                val request = next(server)
                val body = JSONObject(request.body.readUtf8())
                assertEquals(setOf("model", "prompt", "size", "n"), body.keys().asSequence().toSet())
                assertEquals(model, body.getString("model"))
                assertEquals(prompt, body.getString("prompt"))
                assertEquals(sent, body.getString("size"))
                assertEquals(1, body.getInt("n"))
                assertEquals("Bearer $key", request.getHeader("Authorization"))
                assertFalse(body.toString().contains(key))
                assertArrayEquals(actual, bytes)
                assertEquals(aspects[i], ratio(bytes))
            }
            assertEquals(samples.size, server.requestCount)
            assertEquals("1024x576", AgnesImages.sizeFromPrompt("crie uma imagem de um gato em 21:9"))
        }
        Unit
    }

    @Test fun `Studio alternate and historical documented bodies use exact IDs and one POST`() = runBlocking {
        val reference = png()
        val caption = "Mantenha a pessoa e o cenário.\nMude apenas a roupa, em 9:16."
        for (model in listOf(AgnesImages.FLASH_20, AgnesImages.DEFAULT)) {
            val studio = model == AgnesImages.DEFAULT
            assertTrue(AgnesImages.supportsOperation(model, AgnesImages.model(model)?.metadata(), true))
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setResponseCode(422).setBody("""{"error":{"message":"unknown field: image"}}"""))
                server.enqueue(image()) // A forbidden format replay could appear to succeed.
                var posts = 0
                val error = runCatching {
                    client(server).request(key, model, caption, "576x1024", listOf(reference), beforePost = { posts++ }) {}
                }.exceptionOrNull() as AgnesImageApi.Failure
                assertEquals(if (studio) AgnesImageApi.Problem.MODEL_OPERATION else AgnesImageApi.Problem.FAILED, error.problem)
                assertEquals(422, error.httpStatus)
                val request = next(server)
                val body = JSONObject(request.body.readUtf8())
                assertEquals("POST", request.method)
                assertEquals("/v1/images/generations", request.path)
                assertEquals("Bearer $key", request.getHeader("Authorization"))
                if (studio) assertEquals("application/json", request.getHeader("Content-Type"))
                val expectedFields = setOf("model", "prompt", "size", "n", "extra_body") + if (studio) setOf("image") else emptySet()
                assertEquals(expectedFields, body.keys().asSequence().toSet())
                assertEquals(model, body.getString("model"))
                assertEquals(caption, body.getString("prompt"))
                assertEquals("576x1024", body.getString("size"))
                assertEquals(1, body.getInt("n"))
                val extra = body.getJSONObject("extra_body")
                assertEquals("url", extra.getString("response_format"))
                assertEquals(studio, !extra.has("image"))
                val refs = (if (studio) body else extra).getJSONArray("image")
                assertEquals(1, refs.length())
                assertEquals("data:image/png;base64,${b64(reference)}", refs.getString(0))
                assertEquals(1, posts)
                assertEquals(1, server.requestCount)
            }
        }
        Unit
    }

    @Test fun `Studio generation selects base64 from the first image item without fetching its URL`() = runBlocking {
        MockWebServer().use { server ->
            val expected = png(48, 64)
            server.enqueue(MockResponse().setBody("""{"data":[{}],"images":[{"url":"https://cdn.example.test/picture.png","b64_json":"data:image/png;base64,${b64(expected)}"}]}"""))
            val api = client(server)
            val size = AgnesImages.studioSize(null, "$prompt, 768 × 1024")
            assertEquals("768x1024", size)
            assertEquals("1024x1024", AgnesImages.studioSize("2048x2048", prompt))
            val bytes = api.request(key, AgnesImages.DEFAULT, prompt, size, beforePost = {}) {}
            assertArrayEquals(expected, bytes)
            assertEquals("3:4", ratio(bytes))
            val body = JSONObject(next(server).body.readUtf8())
            assertEquals(setOf("model", "prompt", "size", "n"), body.keys().asSequence().toSet())
            assertEquals(AgnesImages.DEFAULT, body.getString("model"))
            assertEquals(prompt, body.getString("prompt"))
            assertEquals(size, body.getString("size"))
            assertEquals(1, body.getInt("n"))
            assertEquals(1, server.requestCount)
        }
        Unit
    }

    @Test fun `URL result has one unauthenticated GET and reports the delivered ratio`() = runBlocking {
        MockWebServer().use { server ->
            val picture = png(64, 48) // Return something other than the requested square.
            server.enqueue(MockResponse().setBody("""{"data":[{"url":"https://cdn.example.test/picture.png"},{"b64_json":"ignored"}]}"""))
            server.enqueue(MockResponse().setBody(Buffer().write(picture)))
            var checks = 0
            val bytes = client(server).request(key, AgnesImages.DEFAULT, prompt, "1024x1024", beforePost = {}) { checks++ }
            assertArrayEquals(picture, bytes)
            assertEquals("4:3", ratio(bytes))
            assertEquals("POST", next(server).method)
            val download = next(server)
            assertEquals("GET", download.method)
            assertEquals("/picture.png", download.path)
            assertNull(download.getHeader("Authorization"))
            assertEquals(2, checks)
            assertEquals(2, server.requestCount)
        }
        Unit
    }

    @Test fun `images array accepts raw PNG base64 and data URLs`() = runBlocking {
        MockWebServer().use { server ->
            val expected = png()
            val api = client(server)
            for (value in listOf(b64(expected), "data:image/png;base64,${b64(expected)}")) {
                server.enqueue(MockResponse().setBody("""{"images":["$value","not used"]}"""))
                assertArrayEquals(expected, api.request(key, AgnesImages.DEFAULT, prompt, "1024x1024") {})
            }
            assertEquals(2, server.requestCount)
        }
        Unit
    }

    @Test fun `multiple references are sent as original PNG JPEG and WebP data urls in order`() = runBlocking {
        val samples = listOf("image/png" to png(), "image/jpeg" to byteArrayOf(-1, -40, -1, 42),
            "image/webp" to "RIFF0000WEBP".toByteArray())
        MockWebServer().use { server ->
            server.enqueue(image())
            client(server).request(key, AgnesImages.DEFAULT, "Edit", "1024x1024", samples.map { it.second }) {}
            val body = JSONObject(next(server).body.readUtf8())
            val images = body.getJSONArray("image")
            assertEquals(samples.size, images.length())
            for ((i, sample) in samples.withIndex()) assertEquals("data:${sample.first};base64,${b64(sample.second)}", images.getString(i))
            assertFalse(body.has("extra_body"))
            assertEquals(1, server.requestCount)
        }
        Unit
    }

    @Test fun `only explicit top-level field rejection permits the documented reserve edit`() = runBlocking {
        MockWebServer().use { server ->
            val reference = png()
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Unknown field: image"}}"""))
            server.enqueue(image())
            var checks = 0
            client(server).request(key, AgnesImages.DEFAULT, "Edit", "1024x1024", listOf(reference)) { checks++ }
            val first = JSONObject(next(server).body.readUtf8())
            val second = JSONObject(next(server).body.readUtf8())
            assertEquals("data:image/png;base64,${b64(reference)}", first.getJSONArray("image").getString(0))
            assertFalse(second.has("image"))
            assertEquals(first.getString("model"), second.getString("model"))
            assertEquals(first.getString("size"), second.getString("size"))
            assertEquals("url", second.getJSONObject("extra_body").getString("response_format"))
            assertEquals(first.getJSONArray("image").toString(), second.getJSONObject("extra_body").getJSONArray("image").toString())
            assertEquals(2, checks)
            assertEquals(2, server.requestCount)
        }
        Unit
    }

    @Test fun `post errors distinguish queue limit explicit payment empty picture and generic denial without replay`() = runBlocking {
        val cases = listOf(
            Triple(503, """{"message":"busy"}""", AgnesImageApi.Problem.QUEUE),
            Triple(403, """{"error":{"message":"usage limit reached"}}""", AgnesImageApi.Problem.LIMIT),
            // Historical CLI also must not record an exhausted interval as payment.
            Triple(429, """{"error":{"message":"Insufficient credits","code":"insufficient_quota"}}""", AgnesImageApi.Problem.LIMIT),
            Triple(400, """{"message":"Insufficient credits"}""", AgnesImageApi.Problem.PAYMENT),
            Triple(402, "{}", AgnesImageApi.Problem.PAYMENT),
            Triple(200, """{"message":"Saldo insuficiente"}""", AgnesImageApi.Problem.PAYMENT),
            Triple(401, """{"error":{"message":"Invalid API key"}}""", AgnesImageApi.Problem.AUTHENTICATION),
            Triple(403, """{"message":"Access denied"}""", AgnesImageApi.Problem.ACCESS_DENIED),
            Triple(200, """{"data":[],"images":[]}""", AgnesImageApi.Problem.NO_IMAGE),
        )
        MockWebServer().use { server ->
            val api = client(server, 4_000)
            for ((status, reply, expected) in cases) {
                server.enqueue(MockResponse().setResponseCode(status).setHeader("Retry-After", "0").setBody(reply))
                val error = runCatching { api.request(key, AgnesImages.DEFAULT, "Edit", "1024x1024", listOf(png())) {} }.exceptionOrNull()
                assertEquals(expected, (error as? AgnesImageApi.Failure)?.problem)
                assertEquals("POST", next(server).method)
            }
            assertEquals(cases.size, server.requestCount)
        }
        Unit
    }

    @Test fun `Studio failures separate status from billing and an advertised wait never replays`() = runBlocking {
        data class Case(val status: Int, val json: String, val problem: AgnesImageApi.Problem, val header: String = "0", val wait: Int? = null)
        val secret = "fixture-private-prompt"
        val cases = listOf(
            Case(429, """{"error":{"message":"Insufficient credits: $secret"}}""", AgnesImageApi.Problem.LIMIT, "83", 83),
            Case(429, "{}", AgnesImageApi.Problem.LIMIT, "not a date: $secret"),
            Case(403, """{"error":{"code":"quota_exceeded"}}""", AgnesImageApi.Problem.LIMIT, "23", 23),
            Case(402, "{}", AgnesImageApi.Problem.PAYMENT, "60"),
            Case(503, """{"error":{"message":"busy"}}""", AgnesImageApi.Problem.SERVER, "0", 0),
            Case(503, """{"error":{"message":"Queue is full"}}""", AgnesImageApi.Problem.QUEUE, "4", 4),
            Case(500, "<html>$secret</html>", AgnesImageApi.Problem.SERVER, "6", 6),
            Case(401, "<html>$secret</html>", AgnesImageApi.Problem.AUTHENTICATION),
            Case(403, "{}", AgnesImageApi.Problem.ACCESS_DENIED),
            Case(404, """{"error":{"code":"model_not_found"}}""", AgnesImageApi.Problem.MODEL_OPERATION),
            Case(200, "<html>$secret</html>", AgnesImageApi.Problem.NON_JSON),
            Case(200, """{"data":[],"images":[]}""", AgnesImageApi.Problem.NO_IMAGE),
        )
        MockWebServer().use { server ->
            val api = client(server, 4_000)
            for ((index, case) in cases.withIndex()) {
                server.enqueue(MockResponse().setResponseCode(case.status).setHeader("Retry-After", case.header).setBody(case.json))
                val error = runCatching {
                    api.request(key, AgnesImages.DEFAULT, "Edit", "576x1024", listOf(png()), beforePost = {}) {}
                }.exceptionOrNull() as AgnesImageApi.Failure
                assertEquals(case.problem, error.problem)
                assertEquals(case.status, error.httpStatus)
                assertEquals(case.wait, error.retryAfterSeconds)
                assertFalse(error.toString().contains(secret))
                assertFalse(error.toString().contains(key))
                assertEquals("POST", next(server).method)
                assertEquals(index + 1, server.requestCount)
            }
        }
        Unit
    }

    @Test fun `Studio network failure is not a server or payment refusal and does not replay`() = runBlocking {
        var attempts = 0
        val http = OkHttpClient.Builder().addInterceptor {
            attempts++
            throw java.net.SocketException("fixture sensitive network details")
        }.build()
        val error = runCatching {
            AgnesImageApi(http).request(key, AgnesImages.DEFAULT, prompt, "1024x1024", beforePost = {}) {}
        }.exceptionOrNull() as AgnesImageApi.Failure
        assertEquals(AgnesImageApi.Problem.NETWORK, error.problem)
        assertNull(error.httpStatus)
        assertEquals(1, attempts)
        assertEquals("NETWORK", error.message)
    }

    @Test fun `oversize and unsupported references fail before transport`() = runBlocking {
        MockWebServer().use { server ->
            val api = client(server)
            suspend fun failure(bytes: ByteArray) = runCatching {
                api.request(key, AgnesImages.DEFAULT, "Edit", "1024x1024", listOf(bytes)) { error("unexpected dispatch") }
            }.exceptionOrNull() as AgnesImageApi.Failure
            assertEquals(AgnesImageApi.Problem.REFERENCE_SIZE, failure(ByteArray(AgnesImages.MAX_REFERENCE_BYTES + 1)).problem)
            assertEquals(AgnesImageApi.Problem.REFERENCE_FORMAT, failure("GIF89a".toByteArray()).problem)
            assertEquals(0, server.requestCount)
        }
        Unit
    }

    @Test fun `timeout and cancellation do not replay ambiguous edits`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val short = client(server, 800)
            val failure = runCatching { short.request(key, AgnesImages.DEFAULT, "Edit", "1024x1024", listOf(png())) {} }.exceptionOrNull()
            assertEquals(AgnesImageApi.Problem.TIMEOUT, (failure as? AgnesImageApi.Failure)?.problem)
            next(server)
            assertEquals(1, server.requestCount)
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val call = async(kotlinx.coroutines.Dispatchers.Default) { client(server).request(key, AgnesImages.DEFAULT, prompt, "1024x1024") {} }
            next(server)
            call.cancelAndJoin()
            assertTrue(call.isCancelled)
            assertEquals(2, server.requestCount)
        }
        Unit
    }

    @Test fun `Studio rechecks revocation after enqueue but before posting the reference`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(image())
            var allowed = true
            var posts = 0
            val refusal = IllegalStateException("fixture revocation")
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                assertEquals("${ProviderEndpoints.AGNES_BASE}/images/generations", request.url.toString())
                allowed = false // Model an approval revoked while this call was waiting for transport.
                chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
            }.build()
            val error = runCatching {
                AgnesImageApi(http).request(key, AgnesImages.DEFAULT, "Edit", "576x1024", listOf(png()), beforePost = { posts++ }) {
                    if (!allowed) throw refusal
                }
            }.exceptionOrNull()
            assertTrue(error === refusal || (error is IllegalStateException && error.cause === refusal))
            assertEquals(0, posts)
            assertEquals(0, server.requestCount)
        }
        Unit
    }

    @Test fun `revocation is checked before reserve edit and before a download`() = runBlocking {
        for (reply in listOf(
            MockResponse().setResponseCode(400).setBody("""{"message":"Unknown parameter image"}"""),
            MockResponse().setBody("""{"data":[{"url":"https://cdn.example.test/picture.png"}]}"""),
        )) {
            MockWebServer().use { server ->
                server.enqueue(reply)
                var attempts = 0
                val changed = IllegalStateException("fixture revocation")
                val failure = runCatching { client(server).request(key, AgnesImages.DEFAULT, "Edit", "1024x1024", listOf(png())) {
                    if (++attempts == 2) throw changed
                } }.exceptionOrNull()
                // With JVM assertions on, coroutine stack recovery may copy the exception.
                assertTrue(failure === changed || (failure is IllegalStateException && failure.cause === changed))
                assertEquals(2, attempts)
                assertEquals(1, server.requestCount)
            }
        }
        Unit
    }
}
