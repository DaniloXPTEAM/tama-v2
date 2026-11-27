package io.github.nanomuse.hub

import ai.tama.tools.BrowserFollowThrough
import com.openminis.app.browser.BrowserAction
import com.openminis.app.browser.BrowserActionResult
import com.openminis.app.tools.ToolExecutionResult
import com.openminis.app.data.db.MessageEntity
import com.openminis.app.data.model.AgentContentPart
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import testfixtures.serialization.AssistantBlock
import testfixtures.serialization.SerializationFixture

/** Actual block and JSON serialization methods with fake blocks, route metadata and persistence. */
class SerializationFixtureHostTest {
    private fun row(id: String, role: String, json: String) = MessageEntity(id, "session", role, json, 0L, sortOrder = 0)
    private fun text(json: String): String = JSONArray(json).let { parts ->
        (0 until parts.length()).mapNotNull(parts::optJSONObject)
            .filter { it.optString("type") == "text" }.joinToString("") { it.optString("value") }
    }

    @Test fun realSerializersProduceMatchingToolRowsAndAFinalTextRow() = runBlocking {
        val serializer = SerializationFixture()
        val blocks = listOf(
            AssistantBlock("text", "text", content = "checking "),
            AssistantBlock("t1", "tool_use", toolName = "fake_tool", thoughtSignature = "signature"),
            AssistantBlock("t2", "tool_use", toolName = "another_tool"),
            AssistantBlock("thinking", "thinking", content = "not persisted as a part"),
        )
        val call = row("call", "assistant", serializer.assistant(
            blocks, mapOf("t1" to "{\"q\":\"value\"}", "t2" to "{}"), "a".repeat(64),
        ))
        val result = checkNotNull(serializer.results(listOf(
            AgentContentPart.ToolResult("t1", "fake_tool", "first result"),
            AgentContentPart.ToolResult("t2", "another_tool", "failed result", isError = true),
        )))
        val answer = row("answer", "assistant", serializer.assistant(listOf(AssistantBlock("answer", "text", "final answer"))))
        val rows = listOf(row("user", "user", "[{\"type\":\"text\",\"value\":\"question\"}]"), call, result, answer)
        val outcome = HeadlessTurn.run("turn", 1000, strict = true,
            send = { it.start(); it.saved("user"); it.complete(rows, HeadlessTurn.TerminalAssistant("answer", "stop")) },
            stop = { error("this turn settled") }, text = ::text,
        )
        assertEquals(HeadlessTurn.Outcome.Completed("final answer"), outcome)
        assertEquals("assistant", call.role)
        assertEquals("user", result.role)
        assertEquals("signature", JSONArray(call.partsJson).getJSONObject(1).getJSONObject("value").getString("thoughtSignature"))
    }

    @Test fun browserEvidenceAndVisionErrorSurviveTheActualRowSerializers() = runBlocking {
        val serializer = SerializationFixture()
        val datum = "Placa Solar: 200 W"
        val output = BrowserFollowThrough.modelOutput(BrowserAction.GET_READABLE,
            BrowserActionResult("Text: $datum", tabId = 2, readableText = datum))
        val calls = row("calls", "assistant", serializer.assistant(listOf(
            AssistantBlock("web-1", "tool_use", toolName = "browser_use"),
            AssistantBlock("vision-1", "tool_use", toolName = "read_image"),
        ), mapOf("web-1" to """{"action":"get_readable","tab_id":2}""")))
        val receipt = checkNotNull(serializer.results(listOf(
            AgentContentPart.ToolResult("web-1", "browser_use", output),
            AgentContentPart.ToolResult("vision-1", "read_image", "Image description unavailable", isError = true),
        )))
        // Simulate reload from JSON, not from live object identity or the screenshot.
        val requestParts = JSONArray(calls.partsJson)
        val returns = JSONArray(receipt.partsJson)
        for (index in 0 until requestParts.length()) {
            val call = requestParts.getJSONObject(index).getJSONObject("value")
            val result = returns.getJSONObject(index).getJSONObject("value")
            assertEquals(call.getString("toolUseId"), result.getString("toolUseId"))
            assertEquals(call.getString("name"), result.getString("name"))
        }
        val web = returns.getJSONObject(0).getJSONObject("value")
        val vision = returns.getJSONObject(1).getJSONObject("value")
        assertEquals(2, JSONObject(requestParts.getJSONObject(0).getJSONObject("value").getString("input")).getInt("tab_id"))
        assertEquals(output, web.getString("output"))
        assertTrue(web.getBoolean("success"))
        assertFalse(vision.getBoolean("success"))
        assertEquals("Image description unavailable", vision.getString("output"))

        val turn = BrowserFollowThrough.Turn()
        turn.record(BrowserAction.GET_READABLE, ToolExecutionResult(output, true,
            pageURL = "https://fixture.invalid/article", browserTabId = 2, browserReadText = datum))
        assertEquals(datum, turn.terminal("", "stop")?.detail)
        turn.otherWork()
        assertNull(turn.terminal("", "stop")) // A local web excerpt cannot be a final response to both calls.
    }

    @Test fun leadingFallbackNoticeDoesNotShiftThePersistedTurnOrCopyAbandonedCalls() = runBlocking {
        val serializer = SerializationFixture()
        val previous = AssistantBlock("prior", "tool_use", toolName = "read_image", imageFilePath = "/fixture/real.png")
        val previousJson = serializer.assistant(listOf(previous))
        val previousResult = checkNotNull(serializer.results(listOf(AgentContentPart.ToolResult("prior", "read_image", "Blue square"))))
        val blocks = mutableListOf(previous, AssistantBlock("partial", "tool_use", toolName = "generate_image"))
        val first = serializer.fallback(blocks, 1, AssistantBlock("fallback_1", "info"), parallelTest = true)
        assertEquals(2, first)
        blocks += AssistantBlock("also-partial", "tool_use", toolName = "generate_image")
        val next = serializer.fallback(blocks, first, AssistantBlock("fallback_2", "info"), parallelTest = true)
        assertEquals(listOf("fallback_2", "prior"), blocks.map { it.id })

        val call = AssistantBlock("new", "tool_use", toolName = "generate_image", imageFilePath = "/fixture/new.png")
        // Monolithic providers insert their own text before the first tool; rewind it, not the receipt.
        blocks += call
        blocks.add(next, AssistantBlock("preamble", "text", "Ready. ![](minis://attachments/fake.png)"))
        val text = StringBuilder("Ready.")
        val pending = StringBuilder("queued text")
        serializer.rewindText(blocks, next, text, pending)
        assertEquals("", text.toString())
        assertEquals("", pending.toString())
        serializer.dropUnfinishedCalls(blocks, next, listOf(Triple("new", "generate_image", JSONObject())))
        assertEquals(listOf("fallback_2", "prior", "new"), blocks.map { it.id })
        val json = JSONArray(serializer.assistant(blocks, start = next))
        assertEquals(1, json.length())
        val saved = json.getJSONObject(0).getJSONObject("value")
        assertEquals("new", saved.getString("toolUseId"))
        assertEquals("/fixture/new.png", saved.getString("imageFilePath"))
        assertEquals(previousJson, serializer.assistant(listOf(blocks[1])))
        assertSame(previousResult, serializer.chatRepository.rows.single())
        val reopened = serializer.reopen(listOf(row("previous", "assistant", previousJson), previousResult)).single()
        val restored = reopened.toolBlocks.single()
        assertEquals("prior", restored.id)
        assertEquals("/fixture/real.png", restored.imageFilePath)
        assertEquals("Blue square", restored.content)
        assertEquals(testfixtures.serialization.ToolBlockStatus.SUCCESS, restored.toolStatus)
    }

    @Test fun transcriptRewindNeverRemovesBlocksThatShareATurnNumberAcrossLifetimes() {
        val serializer = SerializationFixture()
        val saved = AssistantBlock("text_0_1", "text", "Previous turn's real result")
        val blocks = mutableListOf(saved, AssistantBlock("text_0_2", "text", "Transcript prefix"),
            AssistantBlock("streaming", "tool_use", toolName = "generate_image"))
        serializer.rewindText(blocks, 1, StringBuilder("Transcript prefix"), StringBuilder())
        serializer.dropUnfinishedCalls(blocks, 1, emptyList())
        assertEquals(listOf(saved), blocks)
        assertEquals("[]", serializer.assistant(blocks, start = 1))
    }

    @Test fun normalFallbackNoticeKeepsItsHistoricalBlockBehavior() {
        val serializer = SerializationFixture()
        val prior = AssistantBlock("prior", "text", "Already here")
        val partial = AssistantBlock("partial", "text", "In progress")
        val blocks = mutableListOf(prior, partial)
        val notice = AssistantBlock("fallback", "info")
        assertEquals(1, serializer.fallback(blocks, 1, notice, parallelTest = false))
        assertEquals(listOf(notice, prior, partial), blocks)
    }

    @Test fun escapedIdentifiersStillMatchAcrossTheActualSerializers() = runBlocking {
        val serializer = SerializationFixture()
        val id = "id\"\\\n雪"
        val name = "fake\"_tool"
        val call = row("call", "assistant", serializer.assistant(listOf(AssistantBlock(id, "tool_use", toolName = name))))
        val result = checkNotNull(serializer.results(listOf(AgentContentPart.ToolResult(id, name, "line\nvalue"))))
        val answer = row("answer", "assistant", serializer.assistant(listOf(AssistantBlock("text", "text", "done"))))
        val rows = listOf(row("user", "user", "[]"), call, result, answer)
        val outcome = HeadlessTurn.run("turn", 1000, strict = true,
            send = { it.start(); it.saved("user"); it.complete(rows, HeadlessTurn.TerminalAssistant("answer", "end_turn")) },
            stop = { error("this turn settled") }, text = ::text,
        )
        assertEquals(HeadlessTurn.Outcome.Completed("done"), outcome)
    }

    @Test fun aDifferentResultNameCannotBeCrossedEvenWhenBothSerializersAcceptIt() = runBlocking {
        val serializer = SerializationFixture()
        val call = row("call", "assistant", serializer.assistant(listOf(AssistantBlock("t1", "tool_use", toolName = "first"))))
        val result = checkNotNull(serializer.results(listOf(AgentContentPart.ToolResult("t1", "second", "fake"))))
        val answer = row("answer", "assistant", serializer.assistant(listOf(AssistantBlock("text", "text", "do not borrow"))))
        val rows = listOf(row("user", "user", "[]"), call, result, answer)
        val outcome = HeadlessTurn.run("turn", 1000, strict = true,
            send = { it.start(); it.saved("user"); it.complete(rows, HeadlessTurn.TerminalAssistant("answer", "completed")) },
            stop = { error("this turn settled") }, text = ::text,
        )
        assertEquals(HeadlessTurn.Outcome.Failed, outcome)
    }
}
