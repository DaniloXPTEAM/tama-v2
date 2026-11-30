// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import ai.tama.diagnostics.DiagnosticReport
import ai.tama.pricing.ModelCostGuard
import ai.tama.router.AutoModelStore
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.BuildConfig
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.data.db.MessageEntity
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.ui.chat.ChatScreen
import com.openminis.app.ui.chat.ChatViewModel
import com.openminis.app.ui.chat.ChatViewModelStore
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.net.ProviderReach
import java.util.UUID
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real chat, synthetic HTTP. The local-only runner installs and checks the guest fence. */
@RunWith(AndroidJUnit4::class)
class ProviderWireInstrumentedTest {
    companion object {
        private const val TITLE = "Provider fixture"
        private const val PRIOR_REPLY = "Resposta anterior de teste."
        private const val WAIT_TO_INTERRUPT = 8

        @BeforeClass @JvmStatic fun checkIsolation() {
            val args = InstrumentationRegistry.getArguments()
            assumeTrue(args.getString("tama_provider_wire") == "true")
            requireIsolatedEmulator()
            assertEquals("true", args.getString("tama_poco_fenced"))
            assertEquals(35, Build.VERSION.SDK_INT)
            assertEquals("ai.tama.assistant.tamav2test", BuildConfig.APPLICATION_ID)
            assertTrue(BuildConfig.TAMA_POCO_EVALUATION)
            assertTrue(BuildConfig.VERSION_NAME.endsWith("-poco-qa-local"))
        }
    }

    @get:Rule val compose = referenceComposeHost()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = context.applicationContext as MinisApp
    private val prompt = LocalOpenAiFixture.PROMPT
    private fun text(id: Int) = context.getString(id)

    @Test fun rejected401() = refusal(401, ProviderReach.Kind.AUTH_REJECTED)
    @Test fun noCredit402() = refusal(402, ProviderReach.Kind.NO_CREDIT)
    @Test fun forbidden403() = refusal(403, ProviderReach.Kind.ACCESS_DENIED, verifyReopen = true)
    @Test fun missing404() = refusal(404, ProviderReach.Kind.PROVIDER_ERROR)

    private fun refusal(code: Int, kind: ProviderReach.Kind, verifyReopen: Boolean = false) =
        withChat("provider-$code", verifyReopen = verifyReopen) { fixture, vm, evidence ->
            // The older Room row is deliberately in this same chat.
            val id = vm.displayedSessionId.value
            val baseline = runBlocking { app.chatRepository.loadMessages(id) }.single { it.role == "assistant" }
            fixture.failPrompt(prompt, code)
            val card = compose.onNodeWithTag("provider-error-card")
            evidence.step("HTTP_${code}_CARD") {
                send()
                compose.waitUntil(30_000) {
                    !vm.isStreaming.value && vm.messages.value.lastOrNull { it.role == "assistant" }?.error != null
                }
                val error = checkNotNull(vm.messages.value.last { it.role == "assistant" }.error)
                val reach = checkNotNull(ProviderReach.classify(error))
                assertEquals(kind, reach.kind)
                assertEquals(code, reach.httpStatus)
                assertEquals(LocalOpenAiFixture.MODEL_ID, reach.modelId)
                assertTrue(reach.originalMessage.isEmpty())
                assertNull(vm.messages.value.single { it.role == "assistant" && it.content == PRIOR_REPLY }.error)
                card.performScrollTo().assertIsDisplayed()
            }
            evidence.step("HTTP_${code}_DETAILS") {
                card.performClick()
                compose.waitUntil(10_000) { compose.onNodeWithText(text(R.string.nm_reach_sheet_title)).isDisplayed() }
                compose.onNodeWithText(code.toString()).assertIsDisplayed()
                compose.onNodeWithText(LocalOpenAiFixture.MODEL_ID).performScrollTo().assertIsDisplayed()
                compose.onNodeWithText(text(R.string.nm_reach_private_omitted)).performScrollTo().assertIsDisplayed()
                assertTrue(compose.onAllNodes(hasText(LocalOpenAiFixture.PRIVATE_ERROR_MARKER, substring = true))
                    .fetchSemanticsNodes().isEmpty())
                compose.onNodeWithContentDescription(text(R.string.standard_sheet_close)).performClick()
            }
            evidence.step("HTTP_${code}_ROOM_AND_COUNT") {
                assertCount(fixture, 1)
                val rows = runBlocking { app.chatRepository.loadMessages(id) }
                assertEquals(baseline, rows.single { it.role == "assistant" })
                assertTrue(rows.any { it.role == "user" && prompt in it.partsJson })
                assertTrue(rows.none { it.errorInfo != null })
            }
        }

    @Test fun ordinary429RetriesOnceAfterWait() = withChat("provider-429-retry") { fixture, vm, evidence ->
        val instance = app.providerRepository.config.value.instances.single()
        val other = LLMModel("selection-after-dispatch", "Other fixture model", "fixture")
        app.providerRepository.addEntry(ModelEntry(instance.id, other, isCustom = true))
        val otherEntry = app.providerRepository.visibleEntries(instance.id).single { it.model.id == other.id }
        val finish = CountDownLatch(1)
        val firstChunk = LocalOpenAiFixture.REPLY.take(10)
        fixture.failPrompt(prompt, 429, retryAfterSeconds = 3)
        fixture.chatScript = { post ->
            if (LocalOpenAiFixture.matchesPrompt(post, prompt)) LocalOpenAiFixture.ChatReply.PacedText(
                listOf(firstChunk, LocalOpenAiFixture.REPLY.drop(firstChunk.length)), finish,
            ) else null
        }
        evidence.step("RATE_LIMIT_ONE_BOUNDED_RETRY") {
            send()
            try {
                compose.waitUntil(30_000) { compose.onNodeWithText(firstChunk).isDisplayed() }
                assertCount(fixture, 2)
                // A later binding change must not re-label the in-flight reply.
                compose.runOnIdle { vm.selectEntry(otherEntry.id) }
                assertEquals(otherEntry.id, vm.activeEntryId.value)
            } finally { finish.countDown() }
            compose.waitUntil(30_000) {
                !vm.isStreaming.value && vm.messages.value.any { it.content == LocalOpenAiFixture.REPLY }
            }
            compose.onNodeWithText(LocalOpenAiFixture.REPLY).assertIsDisplayed()
            assertCount(fixture, 2)
            val attempts = synchronized(fixture.promptRequestNanos) { fixture.promptRequestNanos.toList() }
            assertEquals(2, attempts.size)
            assertTrue(attempts[1] - attempts[0] >= 2_900_000_000L)
            val reply = checkNotNull(assertRoomOutcome(vm, answered = true))
            assertEquals(LocalOpenAiFixture.MODEL_ID, reply.modelId)
            assertEquals(instance.id, reply.providerInstanceId)
        }
    }

    @Test fun stopDuring429WaitDoesNotReplay() = withChat("provider-429-stop") { fixture, vm, evidence ->
        evidence.step("RATE_LIMIT_STOP_BEFORE_REDISPATCH") {
            startRateWait(fixture, vm)
            compose.onNodeWithContentDescription("Stop").assertIsDisplayed().performClick()
            compose.waitUntil(12_000) { !vm.isStreaming.value && vm.autoRetryCountdown.value == 0 }
            // Cross the original deadline. It is only a POST count, not a refund or
            // proof that the server cancelled work it had already received.
            SystemClock.sleep(WAIT_TO_INTERRUPT * 1_000L + 500)
            assertCount(fixture, 1)
            assertFalse(vm.messages.value.any { it.content == LocalOpenAiFixture.REPLY })
            assertRoomOutcome(vm, answered = false)
        }
    }

    @Test fun costVetoStopsUnknownCostBeforeFirstPost() = withChat("provider-cost", allowFixture = false) { fixture, vm, evidence ->
        evidence.step("COST_VETO_ZERO_POSTS") {
            send()
            awaitCostVeto(vm)
            assertCount(fixture, 0)
            assertRoomOutcome(vm, answered = false)
        }
    }

    @Test fun costRevokedDuring429WaitDoesNotReplay() = withChat("provider-cost-retry") { fixture, vm, evidence ->
        evidence.step("COST_VETO_BEFORE_REDISPATCH") {
            startRateWait(fixture, vm)
            compose.runOnIdle {
                ModelCostGuard.setAllowedForCurrentProcess(false)
                ModelCostGuard.setAllowedForCurrentProcess(true) // a new grant cannot revive this turn.
            }
            awaitCostVeto(vm)
            assertCount(fixture, 1)
            assertRoomOutcome(vm, answered = false)
        }
    }

    private fun startRateWait(fixture: LocalOpenAiFixture, vm: ChatViewModel) {
        fixture.failPrompt(prompt, 429, retryAfterSeconds = WAIT_TO_INTERRUPT)
        send()
        compose.waitUntil(25_000) { vm.isStreaming.value && vm.autoRetryCountdown.value in 2..WAIT_TO_INTERRUPT }
        assertCount(fixture, 1)
    }

    private fun awaitCostVeto(vm: ChatViewModel) {
        compose.waitUntil(25_000) {
            !vm.isStreaming.value && vm.autoRetryCountdown.value == 0 &&
                vm.nmDiagnosticFailure.value?.kind == DiagnosticReport.FailureKind.MODEL_COST_UNVERIFIED
        }
        assertEquals(text(R.string.nm_model_cost_blocked), vm.messages.value.last { it.role == "assistant" }.error)
        compose.onNodeWithText(text(R.string.nm_model_cost_blocked)).performScrollTo().assertIsDisplayed()
        assertFalse(compose.onNodeWithTag("provider-error-card").isDisplayed())
    }

    private fun assertRoomOutcome(vm: ChatViewModel, answered: Boolean): MessageEntity? {
        val rows = runBlocking { app.chatRepository.loadMessages(vm.displayedSessionId.value) }
        val assistants = rows.filter { it.role == "assistant" }
        assertEquals(if (answered) 2 else 1, assistants.size)
        assertTrue(PRIOR_REPLY in assistants.first().partsJson)
        assertTrue(rows.none { it.errorInfo != null })
        assertEquals(1, rows.count { it.role == "user" && prompt in it.partsJson })
        return if (answered) assistants.last().also { assertTrue(LocalOpenAiFixture.REPLY in it.partsJson) } else null
    }

    private fun send() {
        compose.onNode(hasSetTextAction()).performTextInput(prompt)
        compose.onNodeWithContentDescription("Send").assertIsDisplayed().performClick()
    }

    private fun assertCount(fixture: LocalOpenAiFixture, count: Int) {
        val chats = synchronized(fixture.posts) {
            fixture.posts.filter { LocalOpenAiFixture.matchesPrompt(it, prompt) }
        }
        assertEquals(count, chats.size)
        assertTrue(chats.all { it.optString("model") == LocalOpenAiFixture.MODEL_ID })
        // The fixture already has a title. Fail on an unexpected POST rather than
        // ignoring a replay whose prompt, mode or route changed during recovery.
        assertEquals(count, synchronized(fixture.requests) { fixture.requests.count { it.startsWith("POST ") } })
        assertTrue(fixture.errors.isEmpty())
    }

    private fun withChat(
        name: String,
        allowFixture: Boolean = true,
        verifyReopen: Boolean = false,
        exercise: (LocalOpenAiFixture, ChatViewModel, ReferenceEmulatorEvidence) -> Unit,
    ): Unit = LocalOpenAiFixture().use { fixture ->
        val evidence = ReferenceEmulatorEvidence(context, "$name-steps.log")
        compose.waitUntil(45_000) { app.subsystemsReady() && app.providerRepositoryOrNull?.configLoaded?.value == true }
        val providers = app.providerRepository
        val chats = app.chatRepository
        assertTrue(providers.config.value.instances.isEmpty())
        assertFalse(AutoModelStore.enabled(context))
        assertFalse(ModelCostGuard.permits())
        val endpoint = ProviderInstance(UUID.randomUUID().toString(), "Loopback fixture", ProviderType.openAI,
            ProviderCredential.apiKey, customBaseURL = fixture.baseUrl + "/v1")
        var sid: String? = null
        var mounted by mutableStateOf(false)
        try {
            assertTrue(providers.addApiKeyInstanceChecked(endpoint, ""))
            val model = LLMModel(LocalOpenAiFixture.MODEL_ID, LocalOpenAiFixture.MODEL_NAME, "fixture")
            providers.addEntry(ModelEntry(endpoint.id, model, isCustom = true))
            val entry = providers.visibleEntries(endpoint.id).single { it.model.id == model.id }
            val id = runBlocking {
                val chat = chats.createSession(model.id, title = TITLE, memoryEnabled = false)
                sid = chat.id
                chats.updateSessionBinding(chat.id, """{"type":"entry","entryId":"${entry.id}"}""", model.id)
                fun parts(value: String) = JSONArray().put(JSONObject().put("type", "text").put("value", value)).toString()
                chats.appendMessage(chat.id, "user", parts("Mensagem anterior de teste."))
                chats.appendMessage(chat.id, "assistant", parts(PRIOR_REPLY))
                chat.id
            }
            fun mountedViewModel(): ChatViewModel {
                compose.waitUntil(15_000) { ChatViewModelStore.activeSessionId == id }
                return compose.runOnIdle {
                    ViewModelProvider(ChatViewModelStore.ownerFor(id),
                        ChatViewModel.factory(id, chats, providers, context.applicationContext, null, null))[ChatViewModel::class.java]
                }.also { vm ->
                    compose.waitUntil(15_000) {
                        vm.activeEntryId.value == entry.id && vm.displayedSessionId.value == id &&
                            vm.sessionTitle.value == TITLE && vm.messages.value.any { it.content == PRIOR_REPLY }
                    }
                }
            }
            mounted = true
            compose.setContent { MinisTheme { if (mounted) ChatScreen(id, chats, providers, onBack = { mounted = false }) } }
            val vm = mountedViewModel()
            val active = providers.config.value.instances.single()
            assertEquals(fixture.baseUrl + "/v1", active.customBaseURL)
            assertEquals("", providers.usableApiKey(active))
            ModelCostGuard.setAllowedForCurrentProcess(allowFixture)
            exercise(fixture, vm, evidence)
            if (verifyReopen) evidence.step("REOPENED_PRIOR_REPLY_CLEAN") {
                ModelCostGuard.setAllowedForCurrentProcess(false)
                compose.runOnIdle { mounted = false }
                compose.runOnIdle { ChatViewModelStore.release(id); mounted = true }
                val reopened = mountedViewModel()
                assertTrue(reopened !== vm)
                compose.waitUntil(15_000) { reopened.messages.value.any { it.role == "user" && it.content == prompt } }
                assertNull(reopened.messages.value.single { it.role == "assistant" && it.content == PRIOR_REPLY }.error)
                assertFalse(compose.onNodeWithTag("provider-error-card").isDisplayed())
                assertCount(fixture, 1)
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
}
