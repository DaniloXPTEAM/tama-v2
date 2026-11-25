package io.github.nanomuse.isolated

import ai.tama.pricing.ModelCostGuard
import ai.tama.router.AutoModelStore
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.openminis.app.BuildConfig
import com.openminis.app.MinisApp
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.ui.chat.ChatScreen
import com.openminis.app.ui.chat.ChatViewModel
import com.openminis.app.ui.chat.ChatViewModelStore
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

    private data class Visit(val label: String, val prompt: String, val url: String, val text: String, val selector: String? = null,
                             val missing: Boolean = false)

    @Test fun urlAndSearchUseTheInternalBrowserAndReadActualLoopbackPages() {
        requireIsolatedEmulator()
        val evidence = ReferenceEmulatorEvidence(context, "browser-loopback-steps.log")
        LocalOpenAiFixture().use { server ->
            // The markers are intentionally absent from the prompt, title and URL.
            val article = "Edição de teste ${UUID.randomUUID()}"
            val hours = "Horário ${UUID.randomUUID()}"
            server.pages = mapOf(
                "/tama-read" to "<title>Página de teste</title><main><h1>Artigo</h1><p>$article</p></main>",
                "/tama-search?q=biblioteca" to "<title>Busca local</title><main><h1>Biblioteca</h1><p>$hours</p></main>",
            )
            exercise(server, evidence, listOf(
                Visit("URL_READ", "Leia ${server.baseUrl}/tama-read e cite o dado do artigo", "${server.baseUrl}/tama-read", article),
                Visit("SEARCH_READ", "Pesquise o horário da biblioteca do teste", "${server.baseUrl}/tama-search?q=biblioteca", hours),
                Visit("HTTP_ERROR_NOT_READ", "Leia ${server.baseUrl}/tama-missing", "${server.baseUrl}/tama-missing",
                    "HTTP 404", missing = true),
            ))
            assertEquals(1, server.requests.count { it == "GET /tama-read" })
            assertEquals(1, server.requests.count { it == "GET /tama-search" })
            assertEquals(1, server.requests.count { it == "GET /tama-missing" })
        }
    }

    @Test fun publicHttpsReadsPyPiThroughOneOriginTunnel() {
        requireIsolatedEmulator()
        val proxy = InstrumentationRegistry.getArguments().getString("tama_pypi_proxy")?.toIntOrNull()
        require(proxy != null && proxy in 1024..65535)
        assertTrue(WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE))
        val evidence = ReferenceEmulatorEvidence(context, "browser-public-steps.log")
        val executor = Executor { it.run() }
        val controller = ProxyController.getInstance()
        val ready = CountDownLatch(1)
        compose.runOnUiThread {
            controller.setProxyOverride(ProxyConfig.Builder().addProxyRule("127.0.0.1:$proxy").build(), executor, ready::countDown)
        }
        try {
            assertTrue("WebView proxy configuration timed out", ready.await(10, TimeUnit.SECONDS))
            // Use the public, read-only package index. Do not attempt to
            // bypass a sign-in or an anti-bot page on the project website.
            val url = "https://pypi.org/simple/sampleproject/"
            LocalOpenAiFixture().use { server ->
                exercise(server, evidence, listOf(Visit("PUBLIC_HTTPS_READ", "Leia $url e cite o nome do arquivo wheel da versão 4.0.0",
                    url, "sampleproject-4.0.0-py3-none-any.whl", selector = "body")))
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
            for (visit in visits) evidence.step(visit.label) {
                val navId = "call_nav_${visit.label.lowercase()}"
                val readId = "call_read_${visit.label.lowercase()}"
                val reply = if (visit.missing) "A página retornou HTTP 404. Não li o conteúdo." else "Dado lido: ${visit.text}"
                fun matchingRequests() = synchronized(server.posts) {
                    server.posts.filter { it.optString("model") == llm.id && it.optBoolean("stream") && hasPrompt(it, visit.prompt) }
                }
                server.chatScript = script(visit, navId, readId, reply)
                compose.waitUntil(4_000) { SystemClock.elapsedRealtime() - lastSubmit >= 350 }
                compose.onNode(hasSetTextAction()).performTextInput(visit.prompt)
                compose.runOnIdle { assertEquals(visit.prompt, vm.inputText.value) }
                compose.onNodeWithContentDescription("Send").assertIsDisplayed().performClick()
                lastSubmit = SystemClock.elapsedRealtime()
                compose.waitUntil(80_000) { !vm.isStreaming.value && vm.messages.value.any { it.role == "assistant" && it.content == reply } }
                val requests = matchingRequests()
                assertEquals(if (visit.missing) 2 else 3, requests.size)
                assertTrue(advertisedBrowser(requests.first()))
                val nav = checkNotNull(result(requests[1], navId))
                assertFalse(nav.contains(visit.text) && !visit.missing)
                if (visit.missing) {
                    assertTrue(nav.contains("Page load failed (HTTP 404)"))
                    assertFalse(nav.contains("Extracted page text"))
                } else {
                    assertTrue(nav.contains("No page text was extracted"))
                    val read = checkNotNull(result(requests.last(), readId))
                    assertTrue(read.contains("Extracted page text") && read.contains(visit.text))
                    assertEquals(tab(nav), tab(read))
                }
                compose.onNodeWithText(reply).assertIsDisplayed()
                assertTrue(server.imagePosts.isEmpty())
                assertTrue(server.errors.isEmpty())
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
            read != null -> {
                val match = checkNotNull(nav)
                check(tab(match) == tab(read) && read.contains("Extracted page text") && read.contains(visit.text))
                LocalOpenAiFixture.ChatReply.Text(listOf(reply))
            }
            nav != null && visit.missing -> {
                check(nav.contains("Page load failed (HTTP 404)"))
                LocalOpenAiFixture.ChatReply.Text(listOf(reply))
            }
            nav != null -> {
                check(nav.contains("No page text was extracted") && !nav.contains(visit.text))
                val args = JSONObject().put("action", if (visit.selector == null) "get_readable" else "get_text")
                    .put("tab_id", tab(nav)).put("tool_title", "Read page")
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
