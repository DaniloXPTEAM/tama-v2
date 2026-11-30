package ai.tama.media

import com.openminis.app.data.model.LLMStreamChunk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking

fun main() = runBlocking {
    fun filtered(vararg chunks: String): String {
        val f = ImageRawToolFilter()
        val text = chunks.joinToString("") { f.push(it) } + f.finish()
        return if (f.suppressed) "[removed]" else text
    }
    check(filtered("Oi <to", "ol_call>{private</", "tool_call> final") == "[removed]")
    check(filtered("<function=", "generate_image>{secret}</func", "tion>", " fim") == "[removed]")
    check(filtered("antes <tool_call>{private") == "[removed]")
    check(filtered("texto normal < 3") == "texto normal < 3")
    check(filtered("texto <to") == "texto <to")
    check(filtered("texto <tool") == "[removed]")
    check(filtered("<TOOL_CALL>secret</TOOL_CALL><function=x>secret</function>") == "[removed]")
    val fake = """<functioncalls><invoke name="nanomuse-media.image">cat</invoke></functioncalls><functionresult>{"ok":true}</function_result> ![fake](minis://attachments/fake.png)"""
    check(filtered(*fake.map(Char::toString).toTypedArray()) == "[removed]")
    check(filtered("antes <shell", "execute><argparam>path</argkey>nanomuse-media status</tool_call>") == "[removed]")
    val raw: List<LLMStreamChunk> = listOf(LLMStreamChunk.Text("Olá <tool_"),
        LLMStreamChunk.Text("call>private</tool_call>"), LLMStreamChunk.ToolUseStart("id", "native"),
        LLMStreamChunk.Finished("stop"))
    var signals = 0
    val events = ImageToolStream.filter(flowOf(*raw.toTypedArray())) { signals++ }.toList()
    check(signals == 1)
    check(events.filterIsInstance<LLMStreamChunk.Text>().joinToString("") { it.text } == "Olá ")
    check(events.filterIsInstance<LLMStreamChunk.ToolUseStart>().single() == LLMStreamChunk.ToolUseStart("id", "native"))
    check(events.filterIsInstance<LLMStreamChunk.Finished>().single().stopReason == "stop")
    println("PASSOU: blocos de ferramenta em texto filtrados entre chunks; eventos nativos preservados")
}
