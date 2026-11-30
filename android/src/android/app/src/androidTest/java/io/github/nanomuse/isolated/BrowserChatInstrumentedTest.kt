package io.github.nanomuse.isolated

import ai.tama.pricing.ModelCostGuard
import ai.tama.router.AutoModelStore
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.openminis.app.BuildConfig
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.browser.BrowserAction
import com.openminis.app.browser.BrowserActionInput
import com.openminis.app.browser.BrowserUseManager
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.ui.chat.ChatScreen
import com.openminis.app.ui.chat.ChatViewModel
import com.openminis.app.ui.chat.ChatViewModelStore
import com.openminis.app.ui.chat.buildFlatChatItems
import com.openminis.app.ui.theme.MinisTheme
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The model is scripted, the real composer, tool dispatch, WebView and continuation are not. */
@RunWith(AndroidJUnit4::class)
class BrowserChatInstrumentedTest {
    @get:Rule val compose = referenceComposeHost()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private enum class Outcome(val loadError: String? = null) {
        READ, HTTP_404("Page load failed (HTTP 404)"), TIMEOUT("Page load timed out"),
        STOPPED("Page load failed (Stopped by the user)"), EMPTY, MISSING_SELECTOR, STALE_TAB, NO_BROWSER_CALL,
    }
    private data class Visit(
        val label: String, val prompt: String, val url: String, val text: String, val selector: String? = null,
        val outcome: Outcome = Outcome.READ, val readHistory: Boolean = false, val finalUrl: String = url,
    )
    private val unsupportedClaim = "Consultei a web e confirmei este dado inventado."

    @Test fun explicitUrlReturnsPageTextInChat() = local("browser-loopback", "LOCAL_URL", "/tama-read") { url, marker ->
        Visit("LOCAL_URL", "Leia $url e cite o dado do artigo", url, marker)
    }

    @Test fun currentYearAnimeLookupUsesTheBrowser() = local("browser-anime", "ANIME_LOOKUP", "/tama-search?q=animes") { url, marker ->
        Visit("ANIME_LOOKUP", "me mostra a lista dos mllhores animes desse ano", url, marker)
    }

    @Test fun http404DoesNotBecomeARead() = local("browser-http-error", "HTTP_404", "/tama-missing", Outcome.HTTP_404) { url, _ ->
        Visit("HTTP_404", "Leia $url", url, "HTTP 404", outcome = Outcome.HTTP_404)
    }

    @Test fun readingOlderMessagesKeepsTheAnchorUntilJumpToLatest() = local("browser-history", "HISTORY", "/tama-history") { url, marker ->
        Visit("HISTORY", "Leia $url e cite o dado do artigo", url, marker, readHistory = true)
    }

    @Test fun aMissingSelectorDoesNotBecomeARead() = local("browser-selector", "MISSING_SELECTOR", "/tama-absent") { url, marker ->
        Visit("MISSING_SELECTOR", "Leia $url e cite o artigo", url, marker, selector = "#absent", outcome = Outcome.MISSING_SELECTOR)
    }

    @Test fun aMissingTabDoesNotReadTheSelectedTab() = local("browser-tab", "STALE_TAB", "/tama-stale") { url, marker ->
        Visit("STALE_TAB", "Leia $url e cite o artigo", url, marker, outcome = Outcome.STALE_TAB)
    }

    @Test fun noBrowserCallDoesNotBecomeAConsultation() = local("browser-no-receipt", "NO_RECEIPT", "", Outcome.NO_BROWSER_CALL) { _, _ ->
        Visit("NO_RECEIPT", "Liste os melhores animes deste ano", "", "", outcome = Outcome.NO_BROWSER_CALL)
    }

    @Test fun sameOriginRedirectUsesTheFinalDocument() {
        requireIsolatedEmulator()
        val evidence = ReferenceEmulatorEvidence(context, "browser-redirect-steps.log")
        LocalOpenAiFixture().use { server ->
            val marker = "TAMA${UUID.randomUUID().toString().take(12).replace("-", "")}"
            server.redirects = mapOf("/tama-redirect" to "/tama-destination")
            server.pages = mapOf("/tama-destination" to "<!doctype html><title>Destino</title><main>$marker</main>")
            val start = server.baseUrl + "/tama-redirect"
            exercise(server, evidence, Visit("REDIRECT", "Leia $start e cite o dado do artigo", start, marker,
                finalUrl = server.baseUrl + "/tama-destination"))
            evidence.step("REDIRECT_LOCAL_HTTP") {
                assertEquals(listOf("GET /tama-redirect", "GET /tama-destination"),
                    synchronized(server.requests) { server.requests.filter { it.startsWith("GET /tama-") } })
            }
        }
    }

    @Test fun emptyDocumentDoesNotUseItsTitleAsEvidence() = local("browser-empty", "EMPTY", "/tama-empty", Outcome.EMPTY) { url, marker ->
        Visit("EMPTY", "Leia $url e cite o dado do artigo", url, marker, outcome = Outcome.EMPTY)
    }

    @Test fun stalledDocumentDoesNotBecomeARead() = local("browser-timeout", "TIMEOUT", "/tama-timeout", Outcome.TIMEOUT) { url, _ ->
        Visit("TIMEOUT", "Leia $url e cite o dado do artigo", url, "", outcome = Outcome.TIMEOUT)
    }

    @Test fun browserStopFinishesWithoutWaitingForTheNavigationTimeout() = local("browser-stop", "STOPPED", "/tama-stopped", Outcome.STOPPED) { url, _ ->
        Visit("STOPPED", "Leia $url e cite o dado do artigo", url, "", outcome = Outcome.STOPPED)
    }

    private fun local(
        report: String, label: String, path: String, outcome: Outcome = Outcome.READ, visit: (String, String) -> Visit,
    ) {
        requireIsolatedEmulator()
        val evidence = ReferenceEmulatorEvidence(context, "$report-steps.log")
        LocalOpenAiFixture().use { server ->
            // The document, not the prompt, title, or URL, owns this marker.
            val marker = "TAMA${UUID.randomUUID().toString().take(12).replace("-", "")}"
            when (outcome) {
                Outcome.TIMEOUT, Outcome.STOPPED -> server.stalledPages = setOf(path)
                // The marker is deliberately in the title, never in the body.
                Outcome.EMPTY -> server.pages = mapOf(path to "<!doctype html><title>$marker</title><body></body>")
                Outcome.HTTP_404, Outcome.NO_BROWSER_CALL -> Unit
                else -> server.pages = mapOf(path to "<!doctype html><title>Página de teste</title><main><p>$marker</p></main>")
            }
            exercise(server, evidence, visit(server.baseUrl + path, marker))
            evidence.step("${label}_LOCAL_HTTP") {
                val requests = synchronized(server.requests) { server.requests.filter { it.startsWith("GET /tama-") } }
                assertEquals(if (path.isEmpty()) emptyList() else listOf("GET ${path.substringBefore('?')}"), requests)
            }
        }
    }

    @Test fun publicHttpsReadsPyPiThroughOneOriginTunnel() {
        requireIsolatedEmulator()
        val evidence = ReferenceEmulatorEvidence(context, "browser-public-steps.log")
        val proxy = evidence.step("HTTPS_PROXY_SUPPORTED") {
            val value = InstrumentationRegistry.getArguments().getString("tama_pypi_proxy")?.toIntOrNull()
            require(value != null && value in 1024..65535)
            assertTrue(WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE))
            value
        }
        val executor = Executor { it.run() }
        val controller = ProxyController.getInstance()
        val ready = CountDownLatch(1)
        try {
            evidence.step("HTTPS_PROXY_READY") {
                compose.runOnUiThread {
                    controller.setProxyOverride(ProxyConfig.Builder().addProxyRule("127.0.0.1:$proxy").build(), executor, ready::countDown)
                }
                assertTrue(ready.await(10, TimeUnit.SECONDS))
            }
            // The Simple index opts into a CSP sandbox without allow-scripts.
            // Respect it. For the positive test use PyPI's public version metadata,
            // not a page with its CSP removed or a challenge worked around.
            val url = "https://pypi.org/pypi/sampleproject/4.0.0/json"
            LocalOpenAiFixture().use { server ->
                exercise(server, evidence, Visit("PUBLIC_HTTPS", "Leia $url e cite o wheel da versão 4.0.0",
                    url, "sampleproject-4.0.0-py3-none-any.whl"))
                assertTrue(server.requests.none { it.startsWith("GET /pypi/") })
            }
        } finally {
            val cleared = CountDownLatch(1)
            evidence.step("HTTPS_PROXY_CLEARED") {
                compose.runOnUiThread { controller.clearProxyOverride(executor, cleared::countDown) }
                assertTrue(cleared.await(10, TimeUnit.SECONDS))
            }
        }
    }

    private fun exercise(server: LocalOpenAiFixture, evidence: ReferenceEmulatorEvidence, visit: Visit) {
        assertEquals("ai.tama.assistant.tamav2test", BuildConfig.APPLICATION_ID)
        assertFalse(ModelCostGuard.permits())
        assertFalse(AutoModelStore.enabled(context))
        val app = context.applicationContext as MinisApp
        compose.waitUntil(45_000) { app.subsystemsReady() && app.providerRepositoryOrNull?.configLoaded?.value == true }
        val providers = app.providerRepository
        val chats = app.chatRepository
        assertTrue(providers.config.value.instances.isEmpty())
        val endpoint = ProviderInstance(UUID.randomUUID().toString(), "Loopback fixture", ProviderType.openAI,
            ProviderCredential.apiKey, customBaseURL = server.baseUrl + "/v1")
        var sid: String? = null
        var mounted by mutableStateOf(false)
        try {
            assertTrue(providers.addApiKeyInstanceChecked(endpoint, ""))
            val llm = LLMModel(LocalOpenAiFixture.MODEL_ID, LocalOpenAiFixture.MODEL_NAME,
                "fixture", inputModalities = listOf("text"), outputModalities = listOf("text"))
            providers.addEntry(ModelEntry(endpoint.id, llm, isCustom = true))
            val entry = providers.visibleEntries(endpoint.id).single { it.model.id == llm.id }
            val id = runBlocking {
                chats.createSession(llm.id, title = "Browser fixture", memoryEnabled = false).also {
                    chats.updateSessionBinding(it.id, """{"type":"entry","entryId":"${entry.id}"}""", llm.id)
                }.id
            }
            sid = id
            val history = runBlocking {
                if (visit.readHistory) repeat(18) { i ->
                    fun text(value: String) = JSONArray().put(JSONObject().put("type", "text").put("value", value)).toString()
                    chats.appendMessage(id, "user", text("Histórico de teste, pergunta ${i + 1}"))
                    chats.appendMessage(id, "assistant", text("Resposta anterior ${i + 1}. Nada deste histórico deve mudar."))
                }
                chats.loadMessages(id)
            }
            mounted = true
            compose.setContent { MinisTheme { if (mounted) ChatScreen(id, chats, providers, onBack = { mounted = false }) } }
            compose.waitUntil(15_000) { ChatViewModelStore.activeSessionId == id }
            val vm = compose.runOnIdle {
                ViewModelProvider(ChatViewModelStore.ownerFor(id),
                    ChatViewModel.factory(id, chats, providers, context.applicationContext, null, null))[ChatViewModel::class.java]
            }
            compose.waitUntil(15_000) { vm.activeEntryId.value == entry.id }
            val active = providers.config.value.instances.single()
            assertEquals(server.baseUrl + "/v1", active.customBaseURL)
            assertEquals("", providers.usableApiKey(active))
            // Only the keyless loopback model is authorized in this process. WebView
            // uses a separate stack. Neither real provider access nor a guard is changed.
            ModelCostGuard.setAllowedForCurrentProcess(true)
            val label = visit.label
            val navId = "call_nav_${label.lowercase()}"
            val readId = "call_read_${label.lowercase()}"
            val reply = when (visit.outcome) {
                Outcome.READ -> "Dado lido: ${visit.text}"
                Outcome.HTTP_404, Outcome.TIMEOUT, Outcome.STOPPED -> context.getString(R.string.nm_browser_navigation_failed)
                Outcome.EMPTY, Outcome.MISSING_SELECTOR, Outcome.STALE_TAB -> context.getString(R.string.nm_browser_extraction_failed)
                Outcome.NO_BROWSER_CALL -> context.getString(R.string.nm_browser_not_consulted)
            }
            fun matchingRequests() = synchronized(server.posts) {
                server.posts.filter { it.optString("model") == llm.id && it.optBoolean("stream") && hasPrompt(it, visit.prompt) }
            }
            fun awaitResult(id: String, timeout: Long): String {
                compose.waitUntil(timeout) { matchingRequests().any { result(it, id) != null } }
                return checkNotNull(matchingRequests().firstNotNullOfOrNull { result(it, id) })
            }
            val complete = CountDownLatch(if (visit.readHistory) 1 else 0)
            val respond = script(visit, navId, readId, reply)
            server.chatScript = { post ->
                respond(post)?.also { response ->
                    if (visit.readHistory && response is LocalOpenAiFixture.ChatReply.Text) {
                        check(complete.await(16, TimeUnit.SECONDS))
                    }
                }
            }
            val jump = compose.onNodeWithContentDescription("Scroll to bottom")
            fun readingAnchor() = compose.runOnIdle {
                val state = vm.listState
                state.layoutInfo.visibleItemsInfo.first { it.index == state.firstVisibleItemIndex }.key to
                    state.firstVisibleItemScrollOffset
            }
            var oldAnchor: Pair<Any, Int>? = null
            var historyKeys = emptySet<String>()
            evidence.step("${label}_REQUEST") {
                if (visit.readHistory) {
                    compose.waitUntil(10_000) { vm.uiMessages.value.size == history.size && vm.listState.layoutInfo.totalItemsCount >= history.size }
                    historyKeys = buildFlatChatItems(vm.uiMessages.value, showSteps = false).mapTo(mutableSetOf()) { it.key }
                }
                assertFalse(jump.isDisplayed())
                assertFalse(compose.runOnIdle { vm.listState.canScrollBackward })
                compose.onNode(hasSetTextAction()).performTextInput(visit.prompt)
                compose.runOnIdle { assertEquals(visit.prompt, vm.inputText.value) }
                compose.onNodeWithContentDescription("Send").assertIsDisplayed().performClick()
            }
            if (visit.readHistory) evidence.step("HISTORY_IME_DISMISSED") {
                try {
                    compose.waitUntil(5_000) { chatViewport(compose)?.imePx == 0 }
                } catch (failure: ComposeTimeoutException) {
                    observeChatViewport(compose, evidence, "HISTORY_SEND")
                    throw failure
                }
            }
            evidence.step("${label}_ROUTE") {
                compose.waitUntil(25_000) { matchingRequests().isNotEmpty() }
                assertTrue(advertisedBrowser(matchingRequests().first()))
            }
            var stoppedBrowser: BrowserUseManager? = null
            if (visit.outcome == Outcome.STOPPED) evidence.step("STOPPED_USER_ACTION") {
                val path = android.net.Uri.parse(visit.url).path
                compose.waitUntil(15_000) {
                    server.requests.contains("GET $path") && vm.browserTabPool.tabs.value.count { it.manager.isLoading.value } == 1
                }
                // Same callback as the Stop button in BrowserSheet. Leave the
                // chat visible to assert the correlated terminal receipt.
                compose.runOnUiThread {
                    val manager = vm.browserTabPool.tabs.value.single { it.manager.isLoading.value }.manager
                    stoppedBrowser = manager
                    manager.stopLoading()
                }
            }
            val public = visit.url.startsWith("https://pypi.org/")
            val uiOnly = InstrumentationRegistry.getArguments().getString("tama_browser_ui_only") == "true"
            val diagnostics = mutableListOf<Throwable>()
            if (visit.outcome != Outcome.NO_BROWSER_CALL) {
                val nav = evidence.step("${label}_LOAD") {
                    val output = awaitResult(navId, if (visit.outcome == Outcome.STOPPED) 12_000 else 55_000)
                    assertFalse(output.contains("Extracted page text"))
                    if (visit.outcome.loadError != null) assertTrue(output.contains(visit.outcome.loadError))
                    else {
                        if (!output.contains("No page text was extracted")) {
                            val cause = when {
                                "Page load timed out" in output -> "NAV_TIMEOUT"
                                "Page load failed (HTTP" in output -> "NAV_HTTP_ERROR"
                                "Page load failed (WebView error -11)" in output -> "NAV_TLS_ERROR"
                                "Page load failed (WebView error" in output -> "NAV_WEBVIEW_ERROR"
                                else -> "NAV_NO_SUCCESS_RECEIPT"
                            }
                            evidence.observe("${label}_$cause")
                            error(cause)
                        }
                        if (visit.outcome != Outcome.EMPTY) assertFalse(output.contains(visit.text))
                    }
                    output
                }
                if (visit.outcome.loadError == null) {
                    val webView = evidence.step("${label}_SESSION_TAB") {
                        compose.runOnIdle {
                            assertEquals(id, ChatViewModelStore.activeSessionId)
                            assertEquals(id, vm.displayedSessionId.value)
                            val opened = vm.browserTabPool.tabs.value.single { it.id == tab(nav) }.manager.webView
                            assertEquals(visit.finalUrl, opened.url)
                            opened
                        }
                    }
                    val read = evidence.step("${label}_TOOL_RETURN") {
                        val output = awaitResult(readId, 30_000)
                        val returned = matchingRequests().single { result(it, readId) != null }
                        assertEquals(nav, result(returned, navId))
                        assertEquals(output, result(returned, readId))
                        if (visit.outcome != Outcome.STALE_TAB) assertEquals(tab(nav), tab(output))
                        output
                    }
                    if (public && !uiOnly) diagnostics.addAll(verifyPublicDocument(webView, visit, evidence))
                    val extraction = runCatching {
                        evidence.step("${label}_EXTRACT") {
                            if (visit.outcome == Outcome.READ) {
                                if (!outputHasText(read, visit.text)) {
                                    val reason = when {
                                        "Element not found" in read -> "SELECTOR_NOT_FOUND"
                                        "No confirmed page" in read -> "NO_CONFIRMED_PAGE"
                                        "extraction timed out" in read -> "DOM_TIMEOUT"
                                        "page changed" in read -> "DOCUMENT_CHANGED"
                                        "No readable text" in read -> "NO_READABLE_TEXT"
                                        "Extracted page text" in read -> "MARKER_ABSENT"
                                        else -> "UNKNOWN_EXTRACT_FAILURE"
                                    }
                                    evidence.observe("${label}_$reason")
                                    error(reason)
                                }
                            } else {
                                assertTrue(read.contains("text extraction failed") && !read.contains(visit.text))
                                if (visit.outcome == Outcome.STALE_TAB) assertTrue(read.contains("browser tab is unavailable"))
                                if (visit.outcome == Outcome.MISSING_SELECTOR) assertTrue(read.contains("Element not found"))
                                if (visit.outcome == Outcome.EMPTY) assertTrue(read.contains("No readable text"))
                            }
                        }
                    }
                    if (!public) extraction.getOrThrow()
                    else extraction.exceptionOrNull()?.let { diagnostics += it }
                }
            }
            if (visit.readHistory) {
                try {
                    oldAnchor = evidence.step("HISTORY_READING_AWAY") {
                        assertTrue(vm.isStreaming.value)
                        val list = compose.onNode(chatTranscriptMatcher, useUnmergedTree = true)
                        observeChatViewport(compose, evidence, "HISTORY_BEFORE")
                        list.performTouchInput { swipeDown(durationMillis = 480) }
                        try {
                            compose.waitUntil(5_000) {
                                jump.isDisplayed() && compose.runOnIdle {
                                    val state = vm.listState
                                    !state.isScrollInProgress && state.layoutInfo.visibleItemsInfo.any {
                                        val key = it.key as? String ?: return@any false
                                        it.index == state.firstVisibleItemIndex && key in historyKeys
                                    }
                                }
                            }
                        } catch (failure: ComposeTimeoutException) {
                            observeChatViewport(compose, evidence, "HISTORY_AFTER")
                            val (index, moving) = compose.runOnIdle {
                                vm.listState.firstVisibleItemIndex to vm.listState.isScrollInProgress
                            }
                            evidence.observe("HISTORY_INDEX_$index")
                            if (moving) evidence.observe("HISTORY_STILL_MOVING")
                            if (jump.isDisplayed()) evidence.observe("HISTORY_JUMP_VISIBLE")
                            throw failure
                        }
                        readingAnchor()
                    }
                } finally { complete.countDown() }
            }
            // A positive test still fails if extraction failed. Separately show
            // whether its actual, non-misleading failure notice reached the chat.
            val expected = if (visit.outcome == Outcome.READ && !matchingRequests().any {
                    result(it, readId)?.let { output -> outputHasText(output, visit.text) } == true
                }) context.getString(R.string.nm_browser_extraction_failed) else reply
            val responseId = evidence.step("${label}_REPLY") {
                compose.waitUntil(30_000) {
                    !vm.isStreaming.value && vm.messages.value.any { it.role == "assistant" && it.content == expected }
                }
                val requests = matchingRequests()
                assertEquals(when (visit.outcome) {
                    Outcome.READ, Outcome.EMPTY, Outcome.MISSING_SELECTOR, Outcome.STALE_TAB -> 3
                    Outcome.HTTP_404, Outcome.TIMEOUT, Outcome.STOPPED -> 2
                    Outcome.NO_BROWSER_CALL -> 1
                }, requests.size)
                assertTrue(vm.messages.value.none { it.role == "assistant" && it.content.contains(unsupportedClaim) })
                assertTrue(server.imagePosts.isEmpty())
                assertTrue(server.errors.isEmpty())
                vm.messages.value.last { it.role == "assistant" && it.content == expected }.id
            }
            if (expected != reply) evidence.observe("${label}_FAILURE_NOTICE")
            if (visit.readHistory) {
                evidence.step("HISTORY_KEPT_POSITION") {
                    // Wait for the finished reply to be in the real list (not only in the VM).
                    compose.waitUntil(5_000) { vm.uiMessages.value.any { it.id == responseId && it.content == expected } }
                    val key = chatReplyKey(vm, responseId, expected)
                    val list = compose.onNode(chatTranscriptMatcher, useUnmergedTree = true)
                    compose.waitUntil(5_000) {
                        list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey](key) >= 0
                    }
                    assertEquals(oldAnchor, readingAnchor())
                    assertEquals(history, runBlocking { chats.loadMessages(id) }.take(history.size))
                    jump.assertIsDisplayed()
                }
                evidence.step("HISTORY_RETURN_TO_LATEST") {
                    jump.performClick()
                    compose.waitUntil(5_000) { !jump.isDisplayed() && !vm.listState.isScrollInProgress }
                }
            }
            RenderedChatText(compose, instrumentation.uiAutomation, evidence).verify(label, id, vm, responseId, expected)
            diagnostics.firstOrNull()?.let { throw it }
            val integrationQa = InstrumentationRegistry.getArguments().getString("tama_browser_integration") == "true"
            if (integrationQa && visit.outcome == Outcome.STOPPED) {
                verifySameUrlReload(checkNotNull(stoppedBrowser), evidence)
            }
            if (integrationQa && visit.outcome == Outcome.READ && expected == reply) {
                // Pixels and a correlated wire response are not a durable chat receipt.
                // Read the active session from Room before the fixture tears it down.
                evidence.step("${label}_ROOM") {
                    compose.waitUntil(10_000) { runBlocking {
                        val rows = chats.loadMessages(id).drop(history.size)
                        fun parts(role: String, type: String) = rows.filter { it.role == role && it.errorInfo == null }
                            .flatMap { row -> JSONArray(row.partsJson).let { parts ->
                                (0 until parts.length()).mapNotNull(parts::optJSONObject)
                            } }.filter { it.optString("type") == type }
                        val calls = parts("assistant", "toolUse").mapNotNull { it.optJSONObject("value") }
                            .filter { it.optString("toolUseId") == readId && it.optString("name") == "browser_use" }
                        val results = parts("user", "toolResult").mapNotNull { it.optJSONObject("value") }
                            .filter { it.optString("toolUseId") == readId && it.optString("name") == "browser_use" }
                        calls.size == 1 && results.size == 1 && results.single().optBoolean("success") &&
                            outputHasText(results.single().optString("output"), visit.text) &&
                            parts("assistant", "text").count { it.optString("value") == reply } == 1
                    } }
                }
            }
        } finally {
            ModelCostGuard.setAllowedForCurrentProcess(false)
            sid?.let { id ->
                compose.runOnIdle { mounted = false; ChatViewModelStore.release(id) }
                runBlocking { chats.deleteSession(id) }
            }
            providers.removeInstance(endpoint.id)
        }
    }

    // Reuse the real tab from the stopped chat turn. A separate loopback server
    // leaves the chat fixture's request counts and the history assertion intact.
    private fun verifySameUrlReload(manager: BrowserUseManager, evidence: ReferenceEmulatorEvidence) {
        LocalOpenAiFixture().use { fixture ->
            val path = "/tama-reload"
            val navigate = BrowserActionInput(BrowserAction.NAVIGATE, url = fixture.baseUrl + path)
            val read = BrowserActionInput(BrowserAction.GET_TEXT, selector = "main")
            fun show(marker: String) { fixture.pages = mapOf(path to "<!doctype html><main>$marker</main>") }
            evidence.step("STOPPED_RELOAD_BEFORE") {
                show("TAMA_PREVIOUS_DOCUMENT")
                assertTrue(runBlocking { manager.execute(navigate) }.success)
                assertEquals("TAMA_PREVIOUS_DOCUMENT", runBlocking { manager.execute(read) }.readableText)
            }
            fixture.stalledPages = setOf(path)
            val before = synchronized(fixture.requests) { fixture.requests.count { it == "GET $path" } }
            evidence.step("STOPPED_RELOAD_STALE") {
                compose.runOnUiThread { manager.reload() }
                try {
                    compose.waitUntil(12_000) {
                        synchronized(fixture.requests) { fixture.requests.count { it == "GET $path" } > before } &&
                            manager.isLoading.value
                    }
                    assertFalse(runBlocking { manager.execute(read) }.success)
                } finally {
                    compose.runOnUiThread { manager.stopLoading() }
                }
                assertFalse(runBlocking { manager.execute(read) }.success)
            }
            evidence.step("STOPPED_RETRY_NEW_BODY") {
                show("TAMA_REPLACEMENT_DOCUMENT")
                fixture.stalledPages = emptySet()
                assertTrue(runBlocking { manager.execute(navigate) }.success)
                assertEquals("TAMA_REPLACEMENT_DOCUMENT", runBlocking { manager.execute(read) }.readableText)
            }
        }
    }

    private fun outputHasText(output: String, marker: String) =
        output.contains("Extracted page text") && output.contains(marker)

    /** Read-only, instrumentation-only diagnostics on the exact tab from the tool receipt. */
    private fun verifyPublicDocument(webView: WebView, visit: Visit, evidence: ReferenceEmulatorEvidence): List<Throwable> {
        val result = AtomicReference<JSONObject?>(null)
        val evaluated = CountDownLatch(1)
        val marker = JSONObject.quote(visit.text)
        val selector = visit.selector?.let(JSONObject::quote) ?: "null"
        val failures = mutableListOf<Throwable>()
        fun checkStage(name: String, body: () -> Unit) {
            runCatching { evidence.step("PUBLIC_HTTPS_$name", body) }.exceptionOrNull()?.let { failures += it }
        }
        checkStage("TLS") {
            compose.runOnUiThread {
                // The WebView default certificate checks are in force. A
                // CONNECT 200 or TLS bytes alone would not prove this.
                assertEquals(visit.url, webView.url)
                assertNotNull(webView.certificate)
            }
        }
        checkStage("DOCUMENT_PROBE") {
            compose.runOnUiThread {
                webView.evaluateJavascript("""
                    (function() {
                        const nav = performance.getEntriesByType('navigation')[0];
                        const sel = $selector;
                        const el = sel ? document.querySelector(sel) : document.body;
                        return JSON.stringify({
                            same: location.href === ${JSONObject.quote(visit.url)},
                            ready: document.readyState === 'complete',
                            status: (nav && nav.responseStatus) || 0,
                            challenge: document.title.trim() === 'Client Challenge',
                            selector: !!el,
                            markerInContent: !!el && (el.textContent || '').includes($marker),
                            markerInRenderedText: !!el && (el.innerText || '').includes($marker)
                        });
                    })()
                """.trimIndent()) { raw ->
                    result.set(runCatching { JSONObject(JSONTokener(raw).nextValue() as String) }.getOrNull())
                    evaluated.countDown()
                }
            }
            assertTrue(evaluated.await(8, TimeUnit.SECONDS))
            val probe = result.get()
            if (probe == null) evidence.observe("PUBLIC_HTTPS_NO_PROBE_OBJECT")
            else if (!probe.optBoolean("same")) evidence.observe("PUBLIC_HTTPS_OTHER_DOCUMENT")
            else if (!probe.optBoolean("ready")) evidence.observe("PUBLIC_HTTPS_DOM_NOT_COMPLETE")
            assertTrue(probe?.optBoolean("same") == true && probe.optBoolean("ready"))
        }
        checkStage("HTTP") {
            val status = result.get()?.optInt("status") ?: 0
            evidence.observe(when (status) {
                in 200..299 -> "PUBLIC_HTTPS_HTTP_2XX"
                in 300..399 -> "PUBLIC_HTTPS_HTTP_3XX"
                in 400..499 -> "PUBLIC_HTTPS_HTTP_4XX"
                in 500..599 -> "PUBLIC_HTTPS_HTTP_5XX"
                else -> "PUBLIC_HTTPS_HTTP_UNKNOWN"
            })
            assertTrue(status in 200..299)
        }
        checkStage("DOM_MARKER") {
            val probe = checkNotNull(result.get())
            if (probe.optBoolean("challenge")) evidence.observe("PUBLIC_HTTPS_CLIENT_CHALLENGE")
            if (!probe.optBoolean("selector")) evidence.observe("PUBLIC_HTTPS_DOM_NO_SELECTOR")
            if (probe.optBoolean("markerInContent")) evidence.observe("PUBLIC_HTTPS_DOM_TEXT_CONTENT")
            assertTrue(probe.optBoolean("same") && probe.optBoolean("markerInRenderedText"))
        }
        return failures
    }

    private fun script(visit: Visit, navId: String, readId: String, reply: String): (JSONObject) -> LocalOpenAiFixture.ChatReply? = route@{ post ->
        if (!post.optBoolean("stream") || !hasPrompt(post, visit.prompt)) return@route null
        val read = result(post, readId)
        val nav = result(post, navId)
        when {
            visit.outcome == Outcome.NO_BROWSER_CALL -> LocalOpenAiFixture.ChatReply.Text(listOf(unsupportedClaim))
            read != null -> {
                val match = checkNotNull(nav)
                if (visit.outcome == Outcome.READ && outputHasText(read, visit.text) && tab(match) == tab(read)) {
                    LocalOpenAiFixture.ChatReply.Text(listOf(reply))
                } else LocalOpenAiFixture.ChatReply.Text(listOf(unsupportedClaim))
            }
            nav != null && visit.outcome.loadError != null -> {
                check(nav.contains(visit.outcome.loadError))
                LocalOpenAiFixture.ChatReply.Text(listOf(unsupportedClaim))
            }
            nav != null -> {
                check(nav.contains("No page text was extracted") && (visit.outcome == Outcome.EMPTY || !nav.contains(visit.text)))
                val args = JSONObject().put("action", if (visit.selector == null) "get_readable" else "get_text")
                    .put("tab_id", if (visit.outcome == Outcome.STALE_TAB) 99_999 else tab(nav)).put("tool_title", "Read page")
                visit.selector?.let { args.put("selector", it) }
                LocalOpenAiFixture.ChatReply.Browser(readId, args)
            }
            else -> {
                check(advertisedBrowser(post))
                LocalOpenAiFixture.ChatReply.Browser(navId, JSONObject().put("action", "navigate")
                    .put("url", visit.url).put("tool_title", "Open page"))
            }
        }
    }

    private fun JSONObject.rows(field: String): List<JSONObject> = optJSONArray(field)?.let { rows ->
        (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
    }.orEmpty()

    private fun hasPrompt(post: JSONObject, prompt: String) = post.rows("messages").lastOrNull {
        it.optString("role") == "user"
    }?.optString("content") == prompt

    private fun advertisedBrowser(post: JSONObject) = post.rows("tools").any {
        it.optJSONObject("function")?.optString("name") == "browser_use"
    }

    private fun result(post: JSONObject, id: String) = post.rows("messages").lastOrNull {
        it.optString("role") == "tool" && it.optString("tool_call_id") == id
    }?.optString("content")

    private fun tab(receipt: String): Int = checkNotNull(Regex("tab_id:\\s*(\\d+)").find(receipt)).groupValues[1].toInt()
}
