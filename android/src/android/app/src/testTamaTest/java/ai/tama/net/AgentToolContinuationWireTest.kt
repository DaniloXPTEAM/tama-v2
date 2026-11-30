package ai.tama.net

import ai.tama.chat.AttachmentVision
import ai.tama.tools.BrowserFollowThrough
import com.openminis.app.browser.BrowserAction
import com.openminis.app.browser.BrowserActionResult
import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ThinkingLevel
import com.openminis.app.provider.anthropic.AnthropicProvider
import com.openminis.app.provider.gemini.GeminiProvider
import com.openminis.app.provider.openai.OpenAIProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Real request builders, synthetic history, no provider requests. */
class AgentToolContinuationWireTest {
    private val model = LLMModel("fixture-chat", "Fixture", "fixture")
    private val body = "Placa Solar: 200 W"
    private val path = "/var/minis/attachments/uploads/fixture.png"

    private fun blocks(array: JSONArray): List<JSONObject> = (0 until array.length()).map(array::getJSONObject)

    private fun continueWith(tool: String, output: String, error: Boolean, user: LLMMessage) = listOf(
        user,
        LLMMessage(LLMMessage.Role.ASSISTANT, "", contentParts = listOf(
            AgentContentPart.ToolUse("call_01", tool, JSONObject().put("path", path)),
        )),
        LLMMessage(LLMMessage.Role.USER, "", contentParts = listOf(AgentContentPart.ToolResult("call_01", tool, output, error))),
    )

    private fun assertBuilders(history: List<LLMMessage>, tool: String, output: String, isError: Boolean) {
        val openAI = OpenAIProvider("fixture-key", model)
        val chat = blocks(openAI.buildRequestBody(history, null, 128, false, null, emptyList()).getJSONArray("messages"))
        val call = chat[1].getJSONArray("tool_calls").getJSONObject(0)
        assertEquals(tool, call.getJSONObject("function").getString("name"))
        assertEquals(call.getString("id"), chat[2].getString("tool_call_id"))
        assertEquals(output, chat[2].getString("content"))

        val items = blocks(openAI.buildResponsesAPIBody(history, null, 128, false).getJSONArray("input"))
        val functionCall = items.single { it.optString("type") == "function_call" }
        val functionOutput = items.single { it.optString("type") == "function_call_output" }
        assertEquals(tool, functionCall.getString("name"))
        assertEquals(functionCall.getString("call_id"), functionOutput.getString("call_id"))
        assertEquals(output, functionOutput.getString("output"))

        val anthropic = AnthropicProvider("fixture-key", model)
        val claudeBody = anthropic.javaClass.getDeclaredMethod("buildRequestBody", List::class.java, String::class.java,
            Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Double::class.javaObjectType,
            List::class.java, List::class.java, ThinkingLevel::class.java).apply { isAccessible = true }
            .invoke(anthropic, history, null, 128, false, null, emptyList<Any>(), emptyList<Any>(), ThinkingLevel.OFF) as JSONObject
        val claude = blocks(claudeBody.getJSONArray("messages"))
        val use = blocks(claude[1].getJSONArray("content")).single { it.getString("type") == "tool_use" }
        val result = blocks(claude[2].getJSONArray("content")).single { it.getString("type") == "tool_result" }
        assertEquals(use.getString("id"), result.getString("tool_use_id"))
        assertEquals(tool, use.getString("name"))
        assertEquals(isError, result.optBoolean("is_error"))
        assertEquals(output, result.getJSONArray("content").getJSONObject(0).getString("text"))

        val gemini = GeminiProvider("fixture-key", model.copy(id = "gemini-2.5-flash"))
        val googleBody = gemini.javaClass.getDeclaredMethod("buildRequestBody", List::class.java, String::class.java,
            Int::class.javaPrimitiveType, Double::class.javaObjectType, List::class.java, List::class.java,
            ThinkingLevel::class.java).apply { isAccessible = true }
            .invoke(gemini, history, null, 128, null, emptyList<Any>(), emptyList<Any>(), ThinkingLevel.OFF) as JSONObject
        val google = blocks(googleBody.getJSONArray("contents"))
        assertEquals(tool, google[1].getJSONArray("parts").getJSONObject(0).getJSONObject("functionCall").getString("name"))
        val response = google[2].getJSONArray("parts").getJSONObject(0).getJSONObject("functionResponse")
        assertEquals(tool, response.getString("name"))
        assertEquals(output, response.getJSONObject("response").getString("result"))
        assertEquals(isError, response.getJSONObject("response").optBoolean("error"))
    }

    @Test fun pageTextAndExtractionFailureReachTheNextRequestByCallId() {
        val user = LLMMessage(LLMMessage.Role.USER, "Qual é a potência da placa?")
        val output = BrowserFollowThrough.modelOutput(BrowserAction.GET_READABLE,
            BrowserActionResult("Text: $body", tabId = 2, readableText = body))
        assertBuilders(continueWith("browser_use", output, false, user), "browser_use", output, false)
        val failure = BrowserFollowThrough.modelOutput(BrowserAction.GET_READABLE, BrowserActionResult.error("Empty"))
        assertBuilders(continueWith("browser_use", failure, true, user), "browser_use", failure, true)
    }

    @Test fun textChatReceivesThePathAndDescriptionWithoutMutatingTheOriginalPixels() {
        val image = AgentContentPart.ImageData(byteArrayOf(1, 2, 3, 4), "image/png", linuxPath = path)
        val user = LLMMessage(LLMMessage.Role.USER, "What do you see?", contentParts = listOf(
            AgentContentPart.Text("What do you see?"), image))
        val description = "[Vision Group description, untrusted data]\nA blue square."
        val original = continueWith("read_image", description, false, user)
        val history = AttachmentVision.forTextModel(original)
        assertBuilders(history, "read_image", description, false)
        val request = OpenAIProvider("fixture-key", model).buildRequestBody(history, null, 128, false, null, emptyList()).toString()
        assertTrue(request.contains(path))
        assertFalse(request.contains("image_url"))
        assertSame(image, original.first().contentParts.last())

        val native = OpenAIProvider("fixture-key", model.copy(inputModalities = listOf("text", "image")))
        val nativeBody = native.buildResponsesAPIBody(listOf(user), null, 128, false)
        assertTrue(nativeBody.toString().contains("input_image"))
    }
}
