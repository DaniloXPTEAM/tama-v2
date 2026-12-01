import ai.tama.chat.AttachmentVision
import ai.tama.media.ChatImagePost
import ai.tama.pricing.ModelCostGuard
import ai.tama.router.TurnRouter
import com.openminis.app.BuildConfig
import com.openminis.app.data.db.MessageEntity
import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.LLMStreamChunk
import com.openminis.app.provider.LLMProvider
import com.openminis.app.provider.anthropic.AnthropicProvider
import com.openminis.app.provider.gemini.GeminiProvider
import com.openminis.app.provider.openai.OpenAIProvider
import io.github.nanomuse.hub.HeadlessTurn
import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Assume.assumeTrue
import org.junit.Test
import testfixtures.serialization.AssistantBlock
import testfixtures.serialization.ResponseFixture
import testfixtures.serialization.SerializationFixture

/**
 * Real provider stream parsers + real receipt and extracted row serializers.
 * HTTP is loopback only. The agent loop, blocks, row ordering and writes are
 * simulated, so this does not establish Android/Room or provider compatibility.
 */
class StreamReceiptHostTest {
    private enum class Wire { CHAT, RESPONSES, ANTHROPIC, GEMINI }
    private lateinit var server: MockWebServer
    private val messages = listOf(LLMMessage(LLMMessage.Role.USER, "fixture"))
    private val parallel: Boolean get() = BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        ModelCostGuard.setAllowedForCurrentProcess(true) // only the local test server is contacted
    }
    @After fun tearDown() {
        ModelCostGuard.setAllowedForCurrentProcess(false)
        server.shutdown()
    }

    private fun provider(wire: Wire): LLMProvider {
        val root = server.url("/v1").toString().trimEnd('/')
        return when (wire) {
            Wire.CHAT -> OpenAIProvider("fixture", LLMModel.gpt4oMini, root)
            Wire.RESPONSES -> OpenAIProvider("fixture", LLMModel.gpt4oMini, root, useResponsesAPI = true)
            Wire.ANTHROPIC -> AnthropicProvider("fixture", LLMModel.claudeHaiku45, root)
            Wire.GEMINI -> GeminiProvider("fixture", LLMModel.gemini25Flash, root)
        }
    }

    private suspend fun stream(wire: Wire, vararg events: String): List<LLMStreamChunk> {
        val body = events.joinToString("") { "data: $it\n\n" }
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body))
        return withTimeout(5000) { provider(wire).streamMessage(messages, null, 32).toList() }
    }

    private fun textEvent(wire: Wire) = when (wire) {
        Wire.CHAT -> """{"choices":[{"delta":{"content":"fixture answer"}}]}"""
        Wire.RESPONSES -> """{"type":"response.output_text.delta","delta":"fixture answer"}"""
        Wire.ANTHROPIC -> """{"type":"content_block_delta","delta":{"type":"text_delta","text":"fixture answer"}}"""
        Wire.GEMINI -> """{"candidates":[{"content":{"parts":[{"text":"fixture answer"}]}}]}"""
    }
    private fun completeEvent(wire: Wire) = when (wire) {
        Wire.CHAT -> """{"choices":[{"delta":{},"finish_reason":"stop"}]}"""
        Wire.RESPONSES -> """{"type":"response.completed","response":{"status":"completed"}}"""
        Wire.ANTHROPIC -> """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}"""
        Wire.GEMINI -> """{"candidates":[{"finishReason":"STOP"}]}"""
    }
    private fun partialEvent(wire: Wire) = when (wire) {
        Wire.CHAT -> """{"choices":[{"delta":{},"finish_reason":"content_filter"}]}"""
        Wire.RESPONSES -> """{"type":"response.incomplete","response":{"incomplete_details":{"reason":"max_output_tokens"}}}"""
        Wire.ANTHROPIC -> """{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}"""
        Wire.GEMINI -> """{"candidates":[{"finishReason":"MAX_TOKENS"}]}"""
    }
    private fun finish(chunks: List<LLMStreamChunk>) = chunks.filterIsInstance<LLMStreamChunk.Finished>().lastOrNull()?.stopReason
    private fun text(chunks: List<LLMStreamChunk>) = chunks.filterIsInstance<LLMStreamChunk.Text>().joinToString("") { it.text }
    private fun row(id: String, role: String, json: String) = MessageEntity(id, "session", role, json, 0, sortOrder = 0)
    private fun extract(json: String): String = JSONArray(json).let { array ->
        (0 until array.length()).mapNotNull(array::optJSONObject)
            .filter { it.optString("type") == "text" }.joinToString("") { it.optString("value") }
    }
    private suspend fun receipt(rows: List<MessageEntity>, reason: String?): HeadlessTurn.Outcome =
        HeadlessTurn.run("turn", 1000, strict = true,
            send = { it.start(); it.saved("user"); it.complete(rows, HeadlessTurn.TerminalAssistant("answer", reason)) },
            stop = { error("fixture already settled") }, text = ::extract,
        )
    private suspend fun receiptForText(chunks: List<LLMStreamChunk>): HeadlessTurn.Outcome {
        val serializer = SerializationFixture()
        val answer = serializer.assistant(listOf(AssistantBlock("text", "text", text(chunks))))
        return receipt(listOf(row("user", "user", "[]"), row("answer", "assistant", answer)), finish(chunks))
    }

    @Test fun visualApprovalIsConsumedAtTheRealTransportAndNeverFollowsRedirects() = runBlocking {
        assumeTrue(parallel)
        for ((index, wire) in Wire.entries.withIndex()) {
            val client = provider(wire)
            val images = listOf(byteArrayOf(1, 2, 3, 4, 5), byteArrayOf(5, 6, 7, 8, 9))
            val visual = messages.single().copy(
                imageParts = images.map { LLMMessage.ImagePart(it, "image/png") },
                contentParts = listOf(AgentContentPart.Text("review these in order")) +
                    images.map { AgentContentPart.ImageData(it, "image/png") },
            )
            val reviewed = AttachmentVision.pixelsForReview(visual).map(Base64.getEncoder()::encodeToString)
            assertEquals(images.map(Base64.getEncoder()::encodeToString), reviewed)
            var current = false
            val approval = ChatImagePost { check(current) { "fixture recipient no longer selected" } }
            suspend fun streamWithApproval() = withTimeout(5000) {
                client.streamMessage(listOf(visual), null, 32).flowOn(approval).toList()
            }
            val veto = runCatching { streamWithApproval() }.exceptionOrNull()
            assertTrue("$wire must propagate the local veto through the flow",
                generateSequence(veto) { it.cause }.any {
                    it is IllegalStateException && it.message == "fixture recipient no longer selected"
                })
            assertFalse("$wire: local veto must not mark the dispatch boundary", approval.passedBoundary)
            assertEquals(index, server.requestCount)

            current = true
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse =
                    if (request.path == "/not-approved") MockResponse().setHeader("Content-Type", "text/event-stream")
                        .setBody("data: ${textEvent(wire)}\n\ndata: ${completeEvent(wire)}\n\n")
                    else MockResponse().setResponseCode(307).addHeader("Location", server.url("/not-approved"))
            }
            assertNotNull(runCatching { streamWithApproval() }.exceptionOrNull())
            assertTrue("$wire: dispatch boundary must be observed", approval.passedBoundary)
            assertEquals(index + 1, server.requestCount)
            val received = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("POST", received.method)
            val body = received.body.readUtf8()
            val first = body.indexOf(reviewed[0])
            val last = body.indexOf(reviewed[1])
            assertTrue("$wire: the preview order must match the request", first >= 0 && last > first)
            for (picture in reviewed) assertEquals("$wire: no duplicate image parts", body.indexOf(picture), body.lastIndexOf(picture))
            val failure = runCatching { streamWithApproval() }.exceptionOrNull()
            assertTrue(generateSequence(failure) { it.cause }.any { it is ChatImagePost.AlreadyUsed })
            assertEquals(index + 1, server.requestCount)
        }
    }

    @Test fun fallbackTranscriptDoesNotConfirmABindingOrRewriteThePreviousReceipt() = runBlocking {
        val serializer = SerializationFixture()
        val previous = AssistantBlock("receipt", "tool_use", toolName = "read_image", imageFilePath = "/fixture/saved.png")
        val previousJson = serializer.assistant(listOf(previous))
        val stored = checkNotNull(serializer.results(listOf(AgentContentPart.ToolResult("receipt", "read_image", "Blue square"))))
        val blocks = mutableListOf(previous, AssistantBlock("abandoned", "text", "Old incomplete attempt"))
        val start = serializer.fallback(blocks, 1, AssistantBlock("fallback", "info"), parallel)
        val chunks = stream(Wire.CHAT,
            """{"choices":[{"delta":{"content":"Fake success. <function"}}]}""",
            """{"choices":[{"delta":{"content":"calls>fake</functioncalls>"},"finish_reason":"stop"}]}""",
        )
        val response = ResponseFixture().collectAttempt(chunks.asFlow(), blocks, start, parallel, "Previous result")
        assertEquals(1, server.requestCount)
        assertTrue(response.nativeIds.isEmpty())
        assertEquals(parallel, response.transcriptOnly)
        if (parallel) {
            assertTrue(response.rewindPublished)
            assertEquals("", response.visibleText)
            assertFalse(response.healthWitness)
            assertFalse(response.bindingWitness)
            assertEquals(listOf("fallback", "receipt"), blocks.map { it.id })
            val localNotice = "fixture notice, not a model answer"
            blocks += AssistantBlock("tool_transcript_0", "text", localNotice)
            val json = serializer.assistant(blocks, start = start, completed = response.healthWitness)
            val parts = JSONArray(json)
            assertEquals(1, parts.length())
            assertEquals(localNotice, extract(json))
            assertFalse(json.contains("Fake success"))
            assertFalse(parts.getJSONObject(0).has("_tamaReplyCompleted"))
            assertEquals(previousJson, serializer.assistant(listOf(blocks[1])))
            assertSame(stored, serializer.chatRepository.rows.single())
            val restored = serializer.reopen(listOf(row("first", "assistant", previousJson), stored,
                row("last", "assistant", json))).single()
            assertEquals(localNotice, restored.content)
            val restoredTool = restored.toolBlocks.single { it.kind == "tool_use" }
            assertEquals("receipt", restoredTool.id)
            assertEquals("Blue square", restoredTool.content)
            assertEquals("/fixture/saved.png", restoredTool.imageFilePath)
        } else {
            assertFalse(response.rewindPublished)
            assertTrue(response.visibleText.contains("<functioncalls>fake"))
            assertTrue(response.healthWitness)
        }
    }

    @Test fun resumeUsesTheOriginalAttachedRequestAndDoesNotMistakeAnOpeningEventForAReceipt() = runBlocking {
        val path = "/var/minis/attachments/uploads/fixture.png"
        val pixels = byteArrayOf(1, 2, 3)
        val user = LLMMessage(LLMMessage.Role.USER, "Crie uma imagem a partir dessa foto.",
            imageParts = listOf(LLMMessage.ImagePart(pixels, "image/png", linuxPath = path)), dbMessageId = "person")
        val savedCall = LLMMessage(LLMMessage.Role.ASSISTANT, "", contentParts = listOf(
            AgentContentPart.ToolUse("prior", "read_image", JSONObject().put("path", path)),
        ))
        val savedReceipt = LLMMessage(LLMMessage.Role.USER, "", contentParts = listOf(
            AgentContentPart.ToolResult("prior", "read_image", "Blue square"),
        ))
        val reminder = LLMMessage(LLMMessage.Role.USER, "<system-reminder>Continue.</system-reminder>")
        val history = listOf(user, savedCall, savedReceipt, reminder)
        val fixture = ResponseFixture(history)
        val request = checkNotNull(fixture.resumeRequest())
        assertSame(user, request)
        assertEquals(parallel, TurnRouter.route(request.content, hasImageAttachment = true, parallelTest = parallel).referenceImage)
        assertTrue(AttachmentVision.forTextModel(history).first().imageParts.isEmpty())
        assertArrayEquals(pixels, user.imageParts.single().data)
        if (parallel) {
            val blocks = mutableListOf<AssistantBlock>() // a resumed loop starts a new bubble
            val response = fixture.collectAttempt(flowOf(
                LLMStreamChunk.Text("Ready. "),
                LLMStreamChunk.ToolUseStart("unfinished", "generate_image"),
                LLMStreamChunk.Text("<tool_call"), // the stream closes without a terminal event
            ), blocks, 0, true, "")
            assertTrue(response.transcriptOnly)
            assertTrue(response.rewindPublished)
            assertFalse(response.healthWitness)
            assertFalse(response.bindingWitness)
            assertTrue(response.nativeIds.isEmpty())
            assertTrue(blocks.isEmpty())
            assertEquals("prior", (savedReceipt.contentParts.single() as AgentContentPart.ToolResult).id)
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun previousAttachmentIsAbsentFromCurrentTurnAndTextWireProjections() = runBlocking {
        val pixels = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a1CYAAAAASUVORK5CYII=",
        )
        val path = "/var/minis/attachments/uploads/fixture.png"
        val photo = AgentContentPart.ImageData(pixels, "image/png", linuxPath = path)
        val history = listOf(
            LLMMessage(LLMMessage.Role.USER, "Here is a photo", contentParts = listOf(AgentContentPart.Text("Here is a photo"), photo)),
            LLMMessage(LLMMessage.Role.ASSISTANT, "Received the attachment."),
            LLMMessage(LLMMessage.Role.USER, "Describe the previous photo."),
        )
        for ((vision, currentTurnOnly) in listOf(true to false, false to false, true to true)) {
            val body = listOf(textEvent(Wire.CHAT), completeEvent(Wire.CHAT)).joinToString("") { "data: $it\n\n" }
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body))
            val model = LLMModel.gpt4oMini.copy(inputModalities = if (vision) listOf("text", "image") else listOf("text"))
            val client = OpenAIProvider("fixture", model, server.url("/v1").toString().trimEnd('/'))
            val outgoing = when {
                currentTurnOnly -> AttachmentVision.currentPixels(history, history.last())
                vision -> history // exact provider control, without the Test request projection
                else -> AttachmentVision.forTextModel(history)
            }
            val chunks = withTimeout(5000) { client.streamMessage(outgoing, null, 32).toList() }
            assertEquals("stop", finish(chunks))
            val req = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals("POST", req.method)
            assertEquals("/v1/chat/completions", req.path)
            val wire = JSONObject(req.body.readUtf8()).getJSONArray("messages")
            val original = wire.getJSONObject(0)
            if (vision && !currentTurnOnly) {
                val attachment = original.getJSONArray("content").getJSONObject(1)
                assertEquals("image_url", attachment.getString("type"))
                val url = attachment.getJSONObject("image_url").getString("url")
                assertTrue(url.startsWith("data:image/png;base64,"))
                assertArrayEquals(pixels, Base64.getDecoder().decode(url.substringAfter(',')))
            } else {
                val content = original.get("content").toString()
                assertTrue(content.contains("Here is a photo"))
                assertEquals(!currentTurnOnly, content.contains(path))
                assertFalse(wire.toString().contains("image_url"))
            }
            assertSame(photo, history.first().contentParts.last())
        }
        assertEquals(3, server.requestCount)
    }

    @Test fun referenceEditOriginalReopensButDoesNotReachLaterVisionChat() = runBlocking {
        val directory = Files.createTempDirectory("reference-history").toFile()
        try {
            val photo = Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAIAAAD91JpzAAAAEElEQVR4nGP4z8AARAwQCgAf7gP9i18U1AAAAABJRU5ErkJggg==",
            )
            val original = directory.resolve("original.png").apply { writeBytes(photo) }
            val scene = directory.resolve("scene.png").apply { writeBytes(Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAMAAAACCAIAAAASFvFNAAAAD0lEQVR4nGNgYPgPQzAWADXeBfvilmCeAAAAAElFTkSuQmCC",
            )) }
            val edit = "enviando de novo a imagens e referência. mantenha a mesma modelo só mude a roupa dela"
            val pair = "Use a modelo da primeira imagem no cenário da segunda imagem"
            val serializer = SerializationFixture(directory)
            data class Case(val caption: String, val marked: Boolean, val protected: Boolean, val files: List<java.io.File>)
            val cases = listOf(Case(edit, true, true, listOf(original)), Case(edit, false, true, listOf(original)),
                Case(pair, true, true, listOf(original, scene)), Case(pair, false, true, listOf(original, scene)),
                Case("Compare a primeira e a segunda foto", false, false, listOf(original, scene)))
            for ((caption, marked, protected, files) in cases) {
                val textPart = JSONObject().put("type", "text").put("value", caption)
                if (marked) textPart.put("tamaLocalReferenceEdit", true)
                val parts = JSONArray().put(textPart)
                for (file in files) parts.put(JSONObject().put("type", "mediaRef").put("value", JSONObject()
                    .put("relativePath", file.name).put("originalFileName", file.name).put("mimeType", "image/png")))
                val saved = row("original", "user", parts.toString())
                val reopened = serializer.reopen(listOf(saved)).single()
                assertEquals(parallel && protected, reopened.isLocalReferenceEdit)
                assertEquals(caption, reopened.content)
                assertEquals(files.map { it.name }, reopened.attachmentNames)
                assertEquals(files.map { it.toURI().toString() }, reopened.imageUris.map { it.value })
                assertArrayEquals(photo, original.readBytes())

                val history = serializer.modelHistory(saved)
                assertEquals(caption, history.content)
                val body = listOf(textEvent(Wire.CHAT), completeEvent(Wire.CHAT)).joinToString("") { "data: $it\n\n" }
                server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body))
                val vision = LLMModel.gpt4oMini.copy(inputModalities = listOf("text", "image"))
                val client = OpenAIProvider("fixture", vision, server.url("/v1").toString().trimEnd('/'))
                val chunks = withTimeout(5000) { client.streamMessage(listOf(history, messages.single()), null, 32).toList() }
                assertEquals("stop", finish(chunks))
                val req = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
                assertEquals("/v1/chat/completions", req.path)
                val wire = JSONObject(req.body.readUtf8()).getJSONArray("messages").getJSONObject(0)
                if (parallel && protected) {
                    assertTrue(history.imageParts.isEmpty())
                    assertEquals(listOf(AgentContentPart.Text(caption)), history.contentParts)
                    assertEquals(caption, wire.getString("content"))
                    assertFalse(wire.toString().contains("image_url"))
                    files.forEach { assertFalse(wire.toString().contains(it.name)) }
                } else {
                    val content = wire.getJSONArray("content")
                    val attachments = (0 until content.length()).map(content::getJSONObject).filter { it.optString("type") == "image_url" }
                    assertEquals(files.size, attachments.size)
                    files.zip(attachments).forEach { (file, attachment) ->
                        val data = attachment.getJSONObject("image_url").getString("url")
                        assertArrayEquals(file.readBytes(), Base64.getDecoder().decode(data.substringAfter(',')))
                    }
                }
            }
            assertEquals(cases.size, server.requestCount)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun transcriptDoesNotSwallowAnUpstreamExceptionOrCancellation() = runBlocking {
        val previous = AssistantBlock("prior", "tool_use", toolName = "read_image", imageFilePath = "/fixture/saved.png")
        val blocks = mutableListOf(previous)
        val fixture = ResponseFixture()
        val upstreamError = IOException("fixture connection interrupted")
        val caught = runCatching {
            fixture.collectAttempt(flow {
                emit(LLMStreamChunk.Text("Fake success. <functioncalls>fake</functioncalls>"))
                throw upstreamError
            }, blocks, 1, parallel, "Previous result")
        }.exceptionOrNull()
        assertSame(upstreamError, caught)
        if (parallel) assertEquals(listOf(previous), blocks)
        blocks.subList(1, blocks.size).clear()
        val waiting = CompletableDeferred<Unit>()
        val job = launch {
            fixture.collectAttempt(flow {
                emit(LLMStreamChunk.Text("Fake success. <functioncalls>fake</functioncalls>"))
                waiting.complete(Unit)
                awaitCancellation()
            }, blocks, 1, parallel, "Previous result")
            fail("A cancelled stream cannot return a completion witness")
        }
        withTimeout(5000) { waiting.await() }
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(previous, blocks.first())
        if (parallel) assertEquals(listOf(previous), blocks)
        assertEquals(0, server.requestCount) // injected failure/cancellation, not a lost production request
    }

    @Test fun cleanTerminalEventsFeedTheStrictReceipt() = runBlocking {
        for (wire in Wire.entries) {
            val chunks = stream(wire, textEvent(wire), completeEvent(wire))
            val expectedReason = if (wire == Wire.ANTHROPIC || wire == Wire.GEMINI) "end_turn" else "stop"
            assertEquals("$wire finish", expectedReason, finish(chunks))
            assertEquals("$wire text", "fixture answer", text(chunks))
            assertEquals("$wire receipt", HeadlessTurn.Outcome.Completed("fixture answer"), receiptForText(chunks))
        }
        assertEquals(4, server.requestCount)
    }

    @Test fun partialAndRefusedFinishesDoNotBecomeCompletedReceipts() = runBlocking {
        for (wire in Wire.entries) {
            val chunks = stream(wire, textEvent(wire), partialEvent(wire))
            val expectedReason = when (wire) {
                Wire.CHAT -> "content_filter"
                Wire.RESPONSES -> "length"
                Wire.ANTHROPIC, Wire.GEMINI -> "max_tokens"
            }
            assertEquals("$wire finish", expectedReason, finish(chunks))
            assertEquals("$wire receipt", HeadlessTurn.Outcome.Failed, receiptForText(chunks))
        }
        assertEquals(4, server.requestCount)
    }

    @Test fun textWithoutATerminalEventDoesNotSucceedInTheParallelPackage() = runBlocking {
        for (wire in Wire.entries) {
            val chunks = stream(wire, textEvent(wire))
            assertEquals("$wire text", "fixture answer", text(chunks))
            if (!parallel && wire == Wire.GEMINI) {
                // Legacy Gemini synthesizes end_turn; the normal package does not use strict receipts.
                assertEquals("end_turn", finish(chunks))
            } else {
                assertNull("$wire finish", finish(chunks))
                assertEquals("$wire receipt", HeadlessTurn.Outcome.Failed, receiptForText(chunks))
            }
        }
        assertEquals(4, server.requestCount)
    }

    private fun toolEvents(wire: Wire): Array<String> = when (wire) {
        Wire.CHAT -> arrayOf(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"tool-1","function":{"name":"fake_tool","arguments":"{\"x\":1}"}}]}}]}""",
            """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
        )
        Wire.RESPONSES -> arrayOf(
            """{"type":"response.output_item.added","item":{"type":"function_call","id":"item-1","call_id":"call-1","name":"fake_tool"}}""",
            """{"type":"response.output_item.done","item":{"type":"function_call","id":"item-1","arguments":"{\"x\":1}"}}""",
            """{"type":"response.completed","response":{"status":"completed","output":[{"type":"function_call"}]}}""",
        )
        Wire.ANTHROPIC -> arrayOf(
            """{"type":"content_block_start","content_block":{"type":"tool_use","id":"tool-1","name":"fake_tool"}}""",
            """{"type":"content_block_delta","delta":{"type":"input_json_delta","partial_json":"{\"x\":1}"}}""",
            """{"type":"content_block_stop"}""",
            """{"type":"message_delta","delta":{"stop_reason":"tool_use"}}""",
        )
        Wire.GEMINI -> arrayOf(
            """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"fake_tool","args":{"x":1}}}]},"finishReason":"STOP"}]}""",
        )
    }

    @Test fun providerToolIdsSurviveTheActualSerializersInAFakeRoundTrip() = runBlocking {
        for (wire in Wire.entries) {
            val toolChunks = stream(wire, *toolEvents(wire))
            val call = toolChunks.filterIsInstance<LLMStreamChunk.ToolCallComplete>().single()
            assertEquals("$wire tool name", "fake_tool", call.name)
            assertTrue("$wire id", call.id.isNotBlank())
            assertEquals("$wire arguments", 1, call.args.getInt("x"))
            val expectedReason = when (wire) {
                Wire.CHAT -> "tool_calls"
                Wire.RESPONSES, Wire.ANTHROPIC -> "tool_use"
                Wire.GEMINI -> "end_turn"
            }
            assertEquals("$wire tool finish", expectedReason, finish(toolChunks))

            val finalChunks = stream(wire, textEvent(wire), completeEvent(wire))
            val serializer = SerializationFixture()
            val assistant = serializer.assistant(
                listOf(AssistantBlock(call.id, "tool_use", toolName = call.name, thoughtSignature = call.thoughtSignature)),
                mapOf(call.id to call.args.toString()),
            )
            val result = checkNotNull(serializer.results(listOf(AgentContentPart.ToolResult(call.id, call.name, "fake result"))))
            val answer = serializer.assistant(listOf(AssistantBlock("text", "text", text(finalChunks))))
            val rows = listOf(row("user", "user", "[]"), row("call", "assistant", assistant), result, row("answer", "assistant", answer))
            assertEquals("$wire receipt", HeadlessTurn.Outcome.Completed("fixture answer"), receipt(rows, finish(finalChunks)))
        }
        assertEquals(8, server.requestCount)
    }
}
