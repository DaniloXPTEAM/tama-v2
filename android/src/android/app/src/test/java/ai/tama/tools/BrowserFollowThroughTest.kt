package ai.tama.tools

import ai.tama.tools.BrowserFollowThrough.Kind
import com.openminis.app.browser.BrowserAction
import com.openminis.app.browser.BrowserActionResult
import com.openminis.app.tools.ToolExecutionResult
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BrowserFollowThroughTest {
    private val page = "https://example.test/power"
    private val text = "Placa Solar: 200 W"
    private fun open(tab: Int = 2, url: String = page) = ToolExecutionResult("Title and thumbnail", true,
        pageURL = url, imageFilePath = "preview.jpg", browserTabId = tab)
    private fun read(tab: Int = 2, url: String = page) = ToolExecutionResult("Text: $text", true,
        pageURL = url, browserTabId = tab, browserReadText = text)

    @Test fun navigationNeverCountsAsExtraction() {
        val output = BrowserFollowThrough.modelOutput(BrowserAction.NAVIGATE,
            BrowserActionResult("Title and thumbnail", tabId = 2, imageFilePath = "preview.jpg"))
        assertTrue(output.contains("No page text was extracted"))
        assertTrue(output.contains("get_readable or get_text with tab_id 2"))
        val turn = BrowserFollowThrough.Turn()
        turn.record(BrowserAction.NAVIGATE, open())
        assertEquals(Kind.OPENED_WITHOUT_TEXT, turn.terminal("", "stop")?.kind)
        assertNull(turn.terminal("Abri a página.", "stop"))
    }

    @Test fun aLookupDoesNotPresentUnverifiedModelTextAsWebFindings() {
        val turn = BrowserFollowThrough.Turn()
        val unsupported = "I read the page."
        assertTrue(turn.mayShowModelText(false))
        assertFalse(turn.mayShowModelText(true))
        assertEquals(Kind.NOT_CONSULTED, turn.terminal(unsupported, "stop", readRequested = true)?.kind)
        assertNull(turn.terminal(unsupported, null, readRequested = true))
        assertNull(turn.terminal(unsupported, "stop"))
        turn.record(BrowserAction.NAVIGATE, ToolExecutionResult("HTTP 404", false))
        assertEquals(Kind.NAVIGATION_FAILED, turn.terminal(unsupported, "stop", readRequested = true)?.kind)
        turn.record(BrowserAction.NAVIGATE, open())
        assertEquals(Kind.OPENED_WITHOUT_TEXT, turn.terminal(unsupported, "stop", readRequested = true)?.kind)
        turn.record(BrowserAction.GET_TEXT, read(tab = 7))
        assertFalse(turn.mayShowModelText(true))
        assertEquals(Kind.EXTRACTION_FAILED, turn.terminal(unsupported, "stop", readRequested = true)?.kind)
        turn.record(BrowserAction.GET_TEXT, read())
        assertTrue(turn.mayShowModelText(true))
        assertNull(turn.terminal(text, "stop", readRequested = true))
    }

    @Test fun onlyActualNonblankTextCounts() {
        assertNull(BrowserFollowThrough.readableText(null))
        assertNull(BrowserFollowThrough.readableText(JSONObject().put("title", "200 W").put("length", 7)))
        assertNull(BrowserFollowThrough.readableText(JSONObject().put("text", " \n\t")))
        assertNull(BrowserFollowThrough.readableText(JSONObject().put("text", 200)))
        assertEquals(text, BrowserFollowThrough.readableText(JSONObject().put("text", text)))
        assertEquals(10_000, BrowserFollowThrough.readableText(JSONObject().put("text", "x".repeat(15_000)))?.length)
    }

    @Test fun cleanEmptyFinalShowsSameTabEvidenceWithoutReplacingAnAnswer() {
        val turn = BrowserFollowThrough.Turn()
        turn.record(BrowserAction.NAVIGATE, open())
        turn.record(BrowserAction.GET_READABLE, read(url = "$page#specs"))
        assertEquals(BrowserFollowThrough.Report(Kind.EXTRACTED, text), turn.terminal(" \n", "completed"))
        assertNull(turn.terminal("A potência é 200 W.", "stop"))
        assertNull(turn.terminal("", "length"))
        assertNull(turn.terminal("", null))
        assertNull(turn.terminal("", "tool_calls"))
    }

    @Test fun wrongTabWrongPageAndMetadataDoNotBecomeEvidence() {
        for (receipt in listOf(read(tab = 0), read(url = "$page/other"), open(), read().copy(browserTabId = null))) {
            val turn = BrowserFollowThrough.Turn()
            turn.record(BrowserAction.NAVIGATE, open())
            turn.record(BrowserAction.GET_TEXT, receipt)
            assertEquals(Kind.EXTRACTION_FAILED, turn.terminal("", "end_turn")?.kind)
        }
    }

    @Test fun failedNavigationAndEmptyExtractionRemainDifferentOutcomes() {
        val turn = BrowserFollowThrough.Turn()
        turn.record(BrowserAction.NAVIGATE, ToolExecutionResult("Timed out", false, timedOut = true))
        turn.record(BrowserAction.GET_TEXT, read())
        assertEquals(Kind.NAVIGATION_FAILED, turn.terminal("", "stop")?.kind)
        turn.record(BrowserAction.NAVIGATE, open())
        turn.record(BrowserAction.GET_READABLE, ToolExecutionResult("Empty", false, browserTabId = 2))
        assertEquals(Kind.EXTRACTION_FAILED, turn.terminal("", "stop")?.kind)
    }

    @Test fun newNavigationReplacesPriorEvidenceAndMixedTurnHasNoBrowserOnlyFinal() {
        val turn = BrowserFollowThrough.Turn()
        turn.record(BrowserAction.NAVIGATE, open())
        turn.record(BrowserAction.GET_TEXT, read())
        turn.record(BrowserAction.NAVIGATE, open(url = "$page/new"))
        assertEquals(Kind.OPENED_WITHOUT_TEXT, turn.terminal("", "stop")?.kind)
        turn.otherWork()
        assertNull(turn.terminal("", "stop"))
        assertNull(BrowserFollowThrough.Turn().terminal("", "stop"))
    }

    @Test fun lateFinishForAnotherDocumentDoesNotCompleteNewNavigation() {
        assertTrue(BrowserFollowThrough.sameDocument("HTTPS://EXAMPLE.test:443#title", "https://example.test/"))
        assertFalse(BrowserFollowThrough.sameDocument("https://example.test?doc=old", "https://example.test/?doc=new"))
        val waiting = BrowserFollowThrough.Navigation(page)
        val previous = "$page/previous"
        assertFalse(waiting.started(previous, previous))
        assertFalse(waiting.finished(page, page, page))
        assertTrue(waiting.started(page, previous))
        assertFalse(waiting.finished(previous, page, page))
        assertFalse(waiting.failed(previous, page, page))
        val redirect = "https://example.test/redirected"
        assertTrue(waiting.finished(redirect, page, redirect))
        assertTrue(waiting.failed(redirect, page, redirect))
        assertTrue(waiting.failed(page, previous, previous))
    }

    @Test fun inlineExcerptIsBoundedAndIndentedAsLiteralText() {
        val excerpt = BrowserFollowThrough.excerpt("![not an attachment](minis://workspace/example)\n<script>literal</script>\n" + "x".repeat(3000))
        assertTrue(excerpt.lines().all { it.startsWith("    ") })
        assertTrue(excerpt.endsWith("…"))
        assertTrue(excerpt.length < 2025)
    }
}
