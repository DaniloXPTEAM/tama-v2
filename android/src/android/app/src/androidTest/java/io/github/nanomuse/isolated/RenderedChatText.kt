package io.github.nanomuse.isolated

import ai.tama.ui.chat.TestChatViewport
import ai.tama.ui.chat.TestChatViewportKey
import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextPainter
import com.openminis.app.ui.chat.ChatViewModel
import com.openminis.app.ui.chat.ChatViewModelStore
import com.openminis.app.ui.chat.FlatChatItem
import com.openminis.app.ui.chat.buildFlatChatItems
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals

// Attachment chips also have an IndexForKey on their horizontal LazyRow.
internal val chatTranscriptMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.IndexForKey) and
    SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

internal fun chatViewport(compose: ComposeTestRule): TestChatViewport? {
    val list = compose.onNode(chatTranscriptMatcher, useUnmergedTree = true).fetchSemanticsNode()
    return compose.runOnIdle { list.config.getOrNull(TestChatViewportKey) }
}

/** Measure the active UI without moving the transcript or exporting any text or screen. */
internal fun observeChatViewport(compose: ComposeTestRule, evidence: ReferenceEmulatorEvidence, stage: String) {
    val list = compose.onNode(chatTranscriptMatcher, useUnmergedTree = true).fetchSemanticsNode()
    val facts = compose.runOnIdle {
        val root = generateSequence(list) { it.parent }.last()
        buildList {
            add("ROOT_${root.boundsInRoot.height.roundToInt()}")
            add("LIST_${list.boundsInRoot.height.roundToInt()}")
            list.config.getOrNull(TestChatViewportKey)?.let {
                add("HEADER_${it.headerPx}")
                add("FOOTER_${it.footerPx}")
                add("IME_${it.imePx}")
                add(if (it.toolsShown) "TOOLS_ON" else "TOOLS_OFF")
            }
        }
    }
    facts.forEach { evidence.observe("${stage}_$it") }
}

internal fun chatReplyKey(vm: ChatViewModel, messageId: String, reply: String): String =
    buildFlatChatItems(vm.uiMessages.value, showSteps = false).single { item ->
        when (item) {
            is FlatChatItem.AssistantMarkdownBlock -> item.messageId == messageId && item.rawText == reply
            is FlatChatItem.AssistantLegacyContent -> item.messageId == messageId && item.content == reply
            else -> false
        }
    }.key

/** Collects only status labels. Never puts a fixture's reply on the screen or exports a screenshot. */
internal class RenderedChatText(
    private val compose: ComposeTestRule,
    private val automation: UiAutomation,
    private val evidence: ReferenceEmulatorEvidence,
) {
    fun verify(label: String, sessionId: String, vm: ChatViewModel, messageId: String, reply: String) {
        val rowKey = evidence.step("${label}_UI_SESSION") {
            compose.waitUntil(10_000) { vm.uiMessages.value.any { it.id == messageId && it.content == reply } }
            assertEquals(sessionId, vm.displayedSessionId.value)
            assertEquals(sessionId, ChatViewModelStore.activeSessionId)
            chatReplyKey(vm, messageId, reply)
        }
        val list = compose.onNode(chatTranscriptMatcher, useUnmergedTree = true)
        evidence.step("${label}_CHAT_ROW") {
            compose.waitUntil(10_000) {
                val index = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
                index(rowKey) >= 0
            }
        }
        val matches = compose.onAllNodesWithText(reply, useUnmergedTree = true).filter(hasAnyAncestor(chatTranscriptMatcher))
        fun geometry(): List<PlacedText> {
            val nodes = matches.fetchSemanticsNodes()
            return compose.runOnIdle {
                nodes.mapNotNull { node ->
                    val layouts = mutableListOf<TextLayoutResult>()
                    node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                    val layout = layouts.firstOrNull { it.layoutInput.text.text == reply } ?: return@mapNotNull null
                    val screen = node.positionOnScreen
                    if (screen == Offset.Unspecified) return@mapNotNull null
                    val clip = node.boundsInRoot.translate(screen - node.positionInRoot)
                    PlacedText(layout, screen, clip)
                }
            }
        }
        // Do not scroll to the reply from instrumentation. Requiring its real
        // layout, visible bounds and ink in the screen makes offscreen state fail.
        evidence.step("${label}_CHAT_VIEWPORT") {
            try {
                compose.waitUntil(8_000) { geometry().any { it.inViewport() } }
            } catch (failure: ComposeTimeoutException) {
                val expectedIndex = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey](rowKey)
                val facts = compose.runOnIdle {
                    val listState = vm.listState
                    val info = listState.layoutInfo
                    buildList {
                        add(if (info.visibleItemsInfo.any { it.key == rowKey }) "ROW_MEASURED" else "ROW_OFFSCREEN")
                        add("HEIGHT_${info.viewportSize.height}")
                        add("AT_${listState.firstVisibleItemIndex}_OFFSET_${listState.firstVisibleItemScrollOffset}")
                        add("REPLY_INDEX_${expectedIndex.coerceAtLeast(0)}")
                        add("ITEMS_${info.visibleItemsInfo.size}_OF_${info.totalItemsCount}")
                        info.visibleItemsInfo.take(3).forEach { add("ROW_${it.index}_HEIGHT_${it.size}") }
                    }
                }
                facts.forEach { evidence.observe("${label}_$it") }
                observeChatViewport(compose, evidence, "REPLY")
                evidence.observe(if (geometry().isEmpty()) "${label}_NO_TEXT_LAYOUT" else "${label}_TEXT_CLIPPED")
                throw failure
            }
        }
        evidence.step("${label}_CHAT_PIXELS") {
            // One screenshot attempt per settled layout. A short reply rendered
            // with a different line split, blank background, or clipped is not a pass.
            compose.waitUntil(5_000) {
                val placed = geometry().firstOrNull { it.inViewport() } ?: return@waitUntil false
                val screenshot = automation.takeScreenshot() ?: return@waitUntil false
                try { placed.hasDrawnGlyphs(screenshot) } finally { screenshot.recycle() }
            }
        }
    }

    private data class PlacedText(val layout: TextLayoutResult, val origin: Offset, val clip: Rect) {
        private fun line(index: Int) = Rect(
            minOf(layout.getLineLeft(index), layout.getLineRight(index)), layout.getLineTop(index),
            maxOf(layout.getLineLeft(index), layout.getLineRight(index)), layout.getLineBottom(index),
        )

        fun inViewport(): Boolean = origin.x.isFinite() && origin.y.isFinite() && !clip.isEmpty &&
            layout.lineCount > 0 && !layout.hasVisualOverflow && (0 until layout.lineCount).all { index ->
                val bounds = line(index).translate(origin)
                !bounds.isEmpty && bounds.left >= clip.left - 2 && bounds.top >= clip.top - 2 &&
                    bounds.right <= clip.right + 2 && bounds.bottom <= clip.bottom + 2
            }

        fun hasDrawnGlyphs(screenshot: Bitmap): Boolean {
            val width = layout.size.width
            val height = layout.size.height
            if (width !in 1..screenshot.width || height !in 1..screenshot.height) return false
            val x = origin.x.roundToInt()
            val y = origin.y.roundToInt()
            if (x < 0 || y < 0 || x + width > screenshot.width || y + height > screenshot.height) return false
            // Render a mask off-screen from the live node's layout. Matching
            // contrast on glyphs vs. spaces rejects a uniform/occluding surface,
            // not just a screenshot that happens to have dark pixels somewhere.
            val mask = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                TextPainter.paint(Canvas(mask.asImageBitmap()), layout)
                return (0 until layout.lineCount).all { index ->
                    val bounds = line(index)
                    var ink = 0L
                    var paper = 0L
                    var inkCount = 0
                    var paperCount = 0
                    for (dy in ceil(bounds.top).toInt().coerceAtLeast(0) until floor(bounds.bottom).toInt().coerceAtMost(height)) {
                        for (dx in ceil(bounds.left).toInt().coerceAtLeast(0) until floor(bounds.right).toInt().coerceAtMost(width)) {
                            val alpha = Color.alpha(mask.getPixel(dx, dy))
                            val pixel = screenshot.getPixel(x + dx, y + dy)
                            val luminance = (3 * Color.red(pixel) + 6 * Color.green(pixel) + Color.blue(pixel)) / 10
                            if (alpha >= 224) { ink += luminance; inkCount++ }
                            else if (alpha == 0) { paper += luminance; paperCount++ }
                        }
                    }
                    inkCount >= 8 && paperCount >= 8 && abs(ink / inkCount - paper / paperCount) >= 36
                }
            } finally {
                mask.recycle()
            }
        }
    }
}
