package ai.tama.media

import com.openminis.app.data.model.LLMStreamChunk
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ImageRawToolFilterTest {
    private fun filtered(vararg chunks: String): String {
        val filter = ImageRawToolFilter()
        val text = chunks.joinToString("") { filter.push(it) } + filter.finish()
        return if (filter.suppressed) "[quarantined]" else text
    }

    @Test fun textMarkersSplitAcrossChunksDoNotLeak() {
        assertEquals("[quarantined]", filtered("Oi <to", "ol_call>{secret</", "tool_call> final"))
        assertEquals("[quarantined]", filtered("<function=", "generate_image>{secret}</func", "tion> fim"))
        assertEquals("[quarantined]", filtered("antes <tool_call>{secret"))
        assertEquals("texto normal < 3", filtered("texto normal < 3"))
        assertEquals("texto <to", filtered("texto <to"))
        assertEquals("[quarantined]", filtered("texto <tool"))
        assertEquals("[quarantined]", filtered("<TOOL_CALL>secret</TOOL_CALL><function=x>secret</function>"))
    }

    @Test fun `Poco transcripts cannot show a fake JSON result or an image link`() {
        val prefix = "Vou tentar.\n"
        val fake = """{"ok":true,"path":"/var/minis/attachments/gato.png","markdown":"![gato](minis://attachments/gato.png)"}"""
        val payloads = listOf(
            "<functioncalls><invoke name=\"nanomuse-media.image\">gato</invoke></functioncalls><functionresult>$fake</function_result>",
            "<shellexecute><argparam>path</argkey><argvalue>nanomuse-media status</argvalue></tool_call>",
            "<function_result>$fake</functionresult>",
            "<TOOL_CALL>fictício</TOOL_CALL>$fake",
        )
        for (payload in payloads) {
            val text = "$prefix$payload\nAqui está: ![gato](minis://attachments/gato.png)"
            for (i in text.indices) assertEquals("split $i", "[quarantined]", filtered(text.take(i), text.drop(i)))
            assertEquals("[quarantined]", filtered(*text.map(Char::toString).toTypedArray()))
        }
        assertEquals("[quarantined]", filtered(prefix, "</function_re"))
        assertEquals("```json\n{\"ok\":true}\n```", filtered("```json\n{\"ok\":true}\n```"))
    }

    @Test fun `a partial marker is reported before the terminal event and rewinds its prefix`() = runBlocking {
        val end = LLMStreamChunk.Finished("stop")
        val text = StringBuilder()
        var quarantined = false
        val events = ImageToolStream.filter(flowOf(LLMStreamChunk.Text("Imagem pronta. <shell"), end)) {
            quarantined = true
            text.setLength(0)
        }
        events.collect { event ->
            if (event is LLMStreamChunk.Text) text.append(event.text)
            if (event === end) assertTrue(quarantined)
        }
        assertTrue(text.isEmpty())
    }

    @Test fun `mixed text cannot convert to tools or discard the real structured call`() = runBlocking {
        val start = LLMStreamChunk.ToolUseStart("call-1", "generate_image")
        val call = LLMStreamChunk.ToolCallComplete("call-1", "generate_image", org.json.JSONObject().put("prompt", "cat"))
        val end = LLMStreamChunk.Finished("tool_calls")
        var signals = 0
        val result = ImageToolStream.filter(flowOf(LLMStreamChunk.Text("<tool_"),
            LLMStreamChunk.Text("call>fake</tool_call>"), start, call, LLMStreamChunk.Text("fake link"), end)) { signals++ }.toList()
        assertEquals(1, signals)
        assertEquals(listOf(start, call, end), result)
        assertSame(call, result[1])
    }

    @Test fun `a separate clean response can carry text again`() = runBlocking {
        var signals = 0
        val end = LLMStreamChunk.Finished("stop")
        val visible = LLMStreamChunk.Text("Oi. 1 < 2.")
        val result = ImageToolStream.filter(flowOf(visible, end)) { signals++ }.toList()
        assertEquals(0, signals)
        assertEquals(listOf(visible, end), result)
    }
}
