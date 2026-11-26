package io.github.nanomuse.isolated

import ai.tama.pricing.ModelCostGuard
import ai.tama.router.AutoModelStore
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.openminis.app.BuildConfig
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.ui.chat.ChatScreen
import com.openminis.app.ui.chat.ChatViewModel
import com.openminis.app.ui.chat.ChatViewModelStore
import com.openminis.app.ui.chat.FlatChatItem
import com.openminis.app.ui.chat.buildFlatChatItems
import com.openminis.app.ui.theme.MinisTheme
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The model is scripted, the real composer, tool dispatch, WebView and continuation are not. */
@RunWith(AndroidJUnit4::class)
class BrowserChatInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private enum class Outcome { READ, HTTP_404, MISSING_SELECTOR, STALE_TAB, NO_BROWSER_CALL }
    private data class Visit(
        val label: String, val prompt: String, val url: String, val text: String, val selector: String? = null,
        val outcome: Outcome = Outcome.READ,
    )
    private val unsupportedClaim = "Consultei a web e confirmei este dado inventado."

    @Test fun urlAndSearchUseTheInternalBrowserAndReadActualLoopbackPages() {
        requireIsolatedEmulator()
        val evidence = ReferenceEmulatorEvidence(context, "browser-loopback-steps.log")
        LocalOpenAiFixture().use { server ->
            // The markers are intentionally absent from the prompt, title and URL.
            val article = "Edição de teste ${UUID.randomUUID()}"
            val anime = "Série fictícia ${UUID.randomUUID()}"
            server.pages = mapOf(
                "/tama-read" to "<title>Página de teste</title><main><h1>Artigo</h1><p>$article</p></main>",
                "/tama-search?q=animes" to "<title>Busca local</title><main><h1>Animes</h1><p>$anime</p></main>",
                "/tama-absent" to "<title>Página sem seletor</title><main><p>$article</p></main>",
                "/tama-stale" to "<title>Página da aba selecionada</title><main><p>$article</p></main>",
            )
            exercise(server, evidence, listOf(
                Visit("LOCAL_URL", "Leia ${server.baseUrl}/tama-read e cite o dado do artigo", "${server.baseUrl}/tama-read", article),
                Visit("ANIME_LOOKUP", "me mostra a lista dos mllhores animes desse ano", "${server.baseUrl}/tama-search?q=animes", anime),
                Visit("HTTP_404", "Leia ${server.baseUrl}/tama-missing", "${server.baseUrl}/tama-missing", "HTTP 404",
                    outcome = Outcome.HTTP_404),
                Visit("MISSING_SELECTOR", "Leia ${server.baseUrl}/tama-absent e cite o artigo", "${server.baseUrl}/tama-absent",
                    article, selector = "#absent", outcome = Outcome.MISSING_SELECTOR),
                Visit("STALE_TAB", "Leia ${server.baseUrl}/tama-stale e cite o artigo", "${server.baseUrl}/tama-stale",
                    article, outcome = Outcome.STALE_TAB),
                Visit("NO_RECEIPT", "Liste os melhores animes deste ano", "", "", outcome = Outcome.NO_BROWSER_CALL),
            ))
            evidence.step("LOCAL_HTTP_REQUESTS") {
                val expected = listOf("GET /tama-read", "GET /tama-search", "GET /tama-missing", "GET /tama-absent")
                val requests = synchronized(server.requests) { server.requests.filter { it.startsWith("GET /tama-") } }
                assertEquals(expected, requests)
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
            // Use the public, read-only package index. Do not attempt to
            // bypass a sign-in or an anti-bot page on the project website.
            val url = "https://pypi.org/simple/sampleproject/"
            LocalOpenAiFixture().use { server ->
                exercise(server, evidence, listOf(Visit("PUBLIC_HTTPS", "Leia $url e cite o nome do arquivo wheel da versão 4.0.0",
                    url, "sampleproject-4.0.0-py3-none-any.whl", selector = "a[href*='-4.0.0-'][href*='.whl']")))
                assertTrue(server.requests.none { it.startsWith("GET /simple/") })
            }
        } finally {
            val cleared = CountDownLatch(1)
            compose.runOnUiThread { controller.clearProxyOverride(executor, cleared::countDown) }
            assertTrue(cleared.await(10, TimeUnit.SECONDS))
        }
    }

    private fun exercise(server: LocalOpenAiFixture, evidence: ReferenceEmulatorEvidence, visits: List<Visit>) {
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
            var lastSubmit = 0L
            for (visit in visits) {
                val navId = "call_nav_${visit.label.lowercase()}"
                val readId = "call_read_${visit.label.lowercase()}"
                val reply = when (visit.outcome) {
                    Outcome.READ -> "Dado lido: ${visit.text}"
                    Outcome.HTTP_404 -> context.getString(R.string.nm_browser_navigation_failed)
                    Outcome.MISSING_SELECTOR, Outcome.STALE_TAB -> context.getString(R.string.nm_browser_extraction_failed)
                    Outcome.NO_BROWSER_CALL -> context.getString(R.string.nm_browser_not_consulted)
                }
                fun replyCount() = vm.messages.value.count { it.role == "assistant" && it.content == reply }
                val beforeReplies = replyCount()
                fun matchingRequests() = synchronized(server.posts) {
                    server.posts.filter { it.optString("model") == llm.id && it.optBoolean("stream") && hasPrompt(it, visit.prompt) }
                }
                fun awaitResult(id: String, timeout: Long): String {
                    compose.waitUntil(timeout) { matchingRequests().any { result(it, id) != null } }
                    return checkNotNull(matchingRequests().firstNotNullOfOrNull { result(it, id) })
                }
                server.chatScript = script(visit, navId, readId, reply)
                evidence.step("${visit.label}_REQUEST") {
                    compose.waitUntil(4_000) { SystemClock.elapsedRealtime() - lastSubmit >= 350 }
                    compose.onNode(hasSetTextAction()).performTextInput(visit.prompt)
                    compose.runOnIdle { assertEquals(visit.prompt, vm.inputText.value) }
                    compose.onNodeWithContentDescription("Send").assertIsDisplayed().performClick()
                    lastSubmit = SystemClock.elapsedRealtime()
                }
                evidence.step("${visit.label}_ROUTE") {
                    compose.waitUntil(25_000) { matchingRequests().isNotEmpty() }
                    assertTrue(advertisedBrowser(matchingRequests().first()))
                }
                if (visit.outcome != Outcome.NO_BROWSER_CALL) {
                    val nav = evidence.step("${visit.label}_LOAD") {
                        val output = awaitResult(navId, 55_000)
                        assertFalse(output.contains("Extracted page text"))
                        if (visit.outcome == Outcome.HTTP_404) assertTrue(output.contains("Page load failed (HTTP 404)"))
                        else {
                            if (!output.contains("No page text was extracted")) {
                                val cause = when {
                                    "Page load timed out" in output -> "NAV_TIMEOUT"
                                    "Page load failed (HTTP" in output -> "NAV_HTTP_ERROR"
                                    "Page load failed (WebView error -11)" in output -> "NAV_TLS_ERROR"
                                    "Page load failed (WebView error" in output -> "NAV_WEBVIEW_ERROR"
                                    else -> "NAV_NO_SUCCESS_RECEIPT"
                                }
                                evidence.step("${visit.label}_$cause") { error(cause) }
                            }
                            assertFalse(output.contains(visit.text))
                        }
                        output
                    }
                    if (visit.outcome != Outcome.HTTP_404) {
                        val read = evidence.step("${visit.label}_EXTRACT") {
                            val output = awaitResult(readId, 30_000)
                            if (visit.outcome == Outcome.READ) {
                                assertTrue(output.contains("Extracted page text"))
                                evidence.step("${visit.label}_TEXT_MARKER") { assertTrue(output.contains(visit.text)) }
                            } else {
                                assertTrue(output.contains("text extraction failed") && !output.contains(visit.text))
                                if (visit.outcome == Outcome.STALE_TAB) assertTrue(output.contains("browser tab is unavailable"))
                            }
                            output
                        }
                        evidence.step("${visit.label}_RECEIPT") {
                            val returned = matchingRequests().single { result(it, readId) != null }
                            assertEquals(nav, result(returned, navId))
                            assertEquals(read, result(returned, readId))
                            if (visit.outcome != Outcome.STALE_TAB) assertEquals(tab(nav), tab(read))
                            assertTrue(server.errors.isEmpty())
                        }
                    }
                }
                val responseId = evidence.step("${visit.label}_REPLY") {
                    compose.waitUntil(30_000) { !vm.isStreaming.value && replyCount() > beforeReplies }
                    val requests = matchingRequests()
                    assertEquals(when (visit.outcome) {
                        Outcome.READ, Outcome.MISSING_SELECTOR, Outcome.STALE_TAB -> 3
                        Outcome.HTTP_404 -> 2
                        Outcome.NO_BROWSER_CALL -> 1
                    }, requests.size)
                    if (visit.outcome != Outcome.READ) {
                        assertTrue(vm.messages.value.none { it.role == "assistant" && it.content.contains(unsupportedClaim) })
                    }
                    assertTrue(server.imagePosts.isEmpty())
                    assertTrue(server.errors.isEmpty())
                    vm.messages.value.last { it.role == "assistant" && it.content == reply }.id
                }
                evidence.step("${visit.label}_CHAT") {
                    val answers = compose.onAllNodesWithText(reply, substring = true, useUnmergedTree = true)
                    fun visible() = answers.fetchSemanticsNodes().indices.any { answers[it].isDisplayed() }
                    if (!visible()) {
                        // The previous run got the reply in the VM but did not
                        // find it on screen. Locate the real lazily rendered row,
                        // rather than trusting the DB or the raw list index.
                        val row = buildFlatChatItems(vm.messages.value, showSteps = false).last { item ->
                            when (item) {
                                is FlatChatItem.AssistantMarkdownBlock -> item.messageId == responseId && item.rawText == reply
                                is FlatChatItem.AssistantLegacyContent -> item.messageId == responseId && item.content == reply
                                else -> false
                            }
                        }
                        val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.IndexForKey))
                        compose.waitUntil(10_000) {
                            val indexForKey = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
                            indexForKey(row.key) >= 0
                        }
                        list.performScrollToKey(row.key)
                    }
                    compose.waitUntil(8_000) { visible() }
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

    private fun script(visit: Visit, navId: String, readId: String, reply: String): (JSONObject) -> LocalOpenAiFixture.ChatReply? = route@{ post ->
        if (!post.optBoolean("stream") || !hasPrompt(post, visit.prompt)) return@route null
        val read = result(post, readId)
        val nav = result(post, navId)
        when {
            visit.outcome == Outcome.NO_BROWSER_CALL -> LocalOpenAiFixture.ChatReply.Text(listOf(unsupportedClaim))
            read != null -> {
                val match = checkNotNull(nav)
                if (visit.outcome == Outcome.READ) {
                    check(tab(match) == tab(read) && read.contains("Extracted page text") && read.contains(visit.text))
                    LocalOpenAiFixture.ChatReply.Text(listOf(reply))
                } else LocalOpenAiFixture.ChatReply.Text(listOf(unsupportedClaim))
            }
            nav != null && visit.outcome == Outcome.HTTP_404 -> {
                check(nav.contains("Page load failed (HTTP 404)"))
                LocalOpenAiFixture.ChatReply.Text(listOf(unsupportedClaim))
            }
            nav != null -> {
                check(nav.contains("No page text was extracted") && !nav.contains(visit.text))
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
