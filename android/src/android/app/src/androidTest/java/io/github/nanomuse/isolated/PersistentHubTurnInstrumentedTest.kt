// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import ai.tama.pricing.ModelCostGuard
import ai.tama.router.AutoModelStore
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.BuildConfig
import com.openminis.app.MainActivity
import com.openminis.app.MinisApp
import com.openminis.app.data.MemoryGlobalPrefs
import com.openminis.app.data.db.MessageEntity
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.service.AgentForegroundService
import com.openminis.app.ui.chat.ChatViewModel
import com.openminis.app.ui.chat.ChatViewModelStore
import io.github.nanomuse.cloud.NanoMuseCloud
import io.github.nanomuse.hub.Hub
import io.github.nanomuse.ui.onboarding.FirstRunSetup
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith

/** Socket, Room and journal proof in two processes on the same disposable API 35 guest. */
@RunWith(AndroidJUnit4::class)
class PersistentHubTurnInstrumentedTest {
    companion object {
        private const val ACCOUNT = "qa-hub-turn-scope"
        private const val OWNER = "qa-hub-owner"
        private const val PEER = "qa-hub-peer"
        private const val SEED_PROMPT = "Escreva uma resposta de controle local."
        private const val SEED_REPLY = "Resposta anterior de controle."
        private const val VETO_PROMPT = "Este texto de teste nao deve chegar ao modelo."
        private const val STOP_PROMPT = "Inicie a resposta de teste que sera parada."
        private const val STOP_PARTIAL = "Trecho do turno interrompido."
        private const val PEER_PROMPT = "Continue a resposta do outro remetente de teste."
        private const val PEER_REPLY = "Resposta completa do outro remetente."

        @BeforeClass @JvmStatic fun checkIsolation() {
            val args = InstrumentationRegistry.getArguments()
            assumeTrue(args.getString("tama_hub_turn_stop") == "true")
            requireIsolatedEmulator()
            assertEquals("true", args.getString("tama_poco_fenced"))
            assertEquals(35, Build.VERSION.SDK_INT)
            assertEquals("ai.tama.assistant.tamav2test", BuildConfig.APPLICATION_ID)
            assertTrue(BuildConfig.TAMA_POCO_EVALUATION)
            assertTrue(BuildConfig.VERSION_NAME.endsWith("-poco-qa-local"))
        }
    }

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MinisApp
    // Only fixture coordinates and expected row ids cross instrumentation calls. Recovery never writes the journal.
    private val marker by lazy { app.getSharedPreferences("tama_ci_hub_turn", Context.MODE_PRIVATE) }
    private val journal get() = app.noBackupFilesDir.resolve("hub-turns.json")

    @Test fun stopsOnlyTheOwnedTurnBeforeOrAfterDispatch() = withFixtures { fixture, hub ->
        val evidence = ReferenceEmulatorEvidence(app, "hub-turn-write-steps.log")
        assertFalse(marker.contains("writer_pid"))
        val trial = Trial(uuid(), uuid(), uuid())
        val seed = Turn(trial.conversation, uuid(), SEED_PROMPT, newConversation = true)
        val finishOwner = CountDownLatch(1)
        val finishPeer = CountDownLatch(1)
        fixture.textChunks = listOf(SEED_REPLY)
        fixture.chatScript = { post ->
            when {
                LocalOpenAiFixture.matchesPrompt(post, STOP_PROMPT) ->
                    LocalOpenAiFixture.ChatReply.PacedText(listOf(STOP_PARTIAL), finishOwner, sendTerminal = false)
                LocalOpenAiFixture.matchesPrompt(post, PEER_PROMPT) ->
                    LocalOpenAiFixture.ChatReply.PacedText(listOf(PEER_REPLY), finishPeer)
                else -> null
            }
        }
        // Give the real Hub service a foreground app, not a background-start exemption.
        FirstRunSetup.markDone(app)
        FirstRunSetup.markHandsGuideSeen(app)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { check(!it.isFinishing) }
            try {
                ModelCostGuard.setAllowedForCurrentProcess(true)
                val ownerSession = evidence.step("HUB_TURN_SEEDED_HISTORY") {
                    hub.submit("seed", seed)
                    val session = hub.thinkingSession("seed")
                    assertState("completed", hub.body("seed"), SEED_REPLY)
                    val vm = chatVm(session)
                    await("seed stream settled") { !vm.isStreaming.value }
                    assertExchange(rows(session), SEED_PROMPT, SEED_REPLY)
                    assertPosts(fixture, SEED_PROMPT)
                    session
                }
                val prior = rows(ownerSession)
                evidence.step("HUB_TURN_PREPARE_VETO") {
                    val priorSessions = sessions()
                    withMainParked {
                        hub.submit("veto", trial.veto)
                        // thinking is emitted after HubTasks registration, not just journal acceptance.
                        assertEquals(ownerSession, hub.thinkingSession("veto"))
                        assertState("accepted", storedTurn(readJournal(), trial.veto))
                        assertTrue(hub.requestStop("veto-stop", trial.veto))
                        // The executor still cannot reach Main. Read the committed file, not its cached status.
                        assertState("cancelled", storedTurn(readJournal(), trial.veto))
                    }
                    assertState("cancelled", hub.body("veto"))
                    assertState("cancelled", hub.status("veto-status", trial.veto))
                    assertEquals(prior, rows(ownerSession))
                    assertEquals(priorSessions, sessions())
                    assertPosts(fixture, SEED_PROMPT)
                }

                val peerSession = evidence.step("HUB_TURN_IN_FLIGHT_SCOPE") {
                    hub.submit("owner-flight", trial.sent)
                    assertEquals(ownerSession, hub.thinkingSession("owner-flight"))
                    val ownerVm = awaitPartial(ownerSession, STOP_PARTIAL)
                    // Both callers use the same conversation and turn UUIDs, but have distinct sessions.
                    hub.submit("peer-flight", trial.peer)
                    val session = hub.thinkingSession("peer-flight")
                    assertNotEquals(ownerSession, session)
                    val peerVm = awaitPartial(session, PEER_REPLY)
                    val stranger = trial.sent.copy(sender = "qa-hub-stranger")
                    assertFalse(hub.requestStop("stranger-stop", stranger))
                    assertState("unknown", hub.status("stranger-status", stranger))
                    assertFalse(hub.requestStop("stale-stop", trial.veto))
                    assertState("accepted", hub.status("owner-flight-status", trial.sent))
                    assertState("accepted", hub.status("peer-flight-status", trial.peer))
                    assertTrue(ownerVm.isStreaming.value)
                    assertTrue(peerVm.isStreaming.value)
                    assertPosts(fixture, SEED_PROMPT, STOP_PROMPT, PEER_PROMPT)
                    session
                }
                evidence.step("HUB_TURN_IN_FLIGHT_STOP") {
                    assertTrue(hub.requestStop("owner-stop", trial.sent))
                    // Stop ACK is not the result of the original task. Wait for that separate frame.
                    assertState("cancelled", hub.body("owner-flight"))
                    assertState("cancelled", hub.status("owner-final", trial.sent))
                    assertState("accepted", hub.status("peer-still-live", trial.peer))
                    awaitPartial(peerSession, PEER_REPLY)
                    assertEquals(1L, finishOwner.count) // No upstream terminal was released to cause Stop.
                    finishPeer.countDown()
                    assertState("completed", hub.body("peer-flight"), PEER_REPLY)
                    assertExchange(rows(peerSession), PEER_PROMPT, PEER_REPLY)
                    val stopped = rows(ownerSession)
                    assertEquals(prior, stopped.take(prior.size))
                    val committed = assertStoppedHistory(stopped)
                    assertPosts(fixture, SEED_PROMPT, STOP_PROMPT, PEER_PROMPT)
                    assertTrue(marker.edit().putInt("writer_pid", Process.myPid())
                        .putString("conversation", trial.conversation).putString("veto", trial.veto.id)
                        .putString("sent", trial.sent.id).putString("owner_rows", rowIds(committed))
                        .putString("peer_rows", rowIds(rows(peerSession))).commit())
                }
            } finally {
                finishOwner.countDown()
                finishPeer.countDown()
            }
        }
    }

    @Test fun reopensJournalAndDoesNotReplayTerminalTurns() = withFixtures { fixture, hub ->
        val evidence = ReferenceEmulatorEvidence(app, "hub-turn-reopen-steps.log")
        evidence.step("HUB_TURN_DISTINCT_PROCESS") {
            val writer = marker.getInt("writer_pid", -1)
            assertTrue(writer > 0)
            assertNotEquals(writer, Process.myPid())
            assertFalse(ModelCostGuard.permits())
        }
        val trial = Trial(saved("conversation"), saved("veto"), saved("sent"))
        val snapshot = journal.readText()
        val opened = JSONObject(snapshot)
        val ownerSession = journalRoom(opened, trial.sent).getString("session")
        val peerSession = journalRoom(opened, trial.peer).getString("session")
        val ownRows = rows(ownerSession)
        val otherRows = rows(peerSession)
        evidence.step("HUB_TURN_REOPENED_JOURNAL") {
            assertNotEquals(ownerSession, peerSession)
            assertEquals(saved("owner_rows"), rowIds(assertStoppedHistory(ownRows)))
            assertEquals(saved("peer_rows"), rowIds(otherRows))
            assertExchange(otherRows, PEER_PROMPT, PEER_REPLY)
            assertState("cancelled", storedTurn(opened, trial.veto))
            assertState("cancelled", hub.status("reopen-veto", trial.veto))
            assertState("cancelled", hub.status("reopen-owner", trial.sent))
            assertState("completed", hub.status("reopen-peer", trial.peer), PEER_REPLY)
            assertFalse(hub.requestStop("reopen-stop", trial.sent))
        }
        evidence.step("HUB_TURN_DEDUP_ZERO_POSTS") {
            // Use a working, permitted loopback route so a cost veto cannot pass as deduplication.
            ModelCostGuard.setAllowedForCurrentProcess(true)
            val priorSessions = sessions()
            for ((index, turn) in listOf(trial.veto, trial.sent, trial.peer).withIndex()) {
                val callId = "duplicate-$index" // Same durable turn, different transport id.
                hub.submit(callId, turn)
                assertEquals(storedTurn(opened, turn).toString(), hub.body(callId).toString())
                assertFalse(hub.hasEvents(callId))
            }
            assertEquals(priorSessions, sessions())
            assertEquals(ownRows, rows(ownerSession))
            assertEquals(otherRows, rows(peerSession))
            assertEquals(snapshot, journal.readText())
            assertPosts(fixture)
        }
    }

    private fun withFixtures(exercise: (LocalOpenAiFixture, LocalRoutineHubFixture) -> Unit) {
        await("app and providers ready", 45_000) {
            app.subsystemsReady() && app.providerRepositoryOrNull?.configLoaded?.value == true
        }
        val prefs = app.getSharedPreferences("nanomuse", Context.MODE_PRIVATE)
        val providers = app.providerRepository
        assertNull(NanoMuseCloud.account(app))
        assertFalse(prefs.contains("cloud.account_id"))
        assertFalse(NanoMuseCloud.isSignedIn(app))
        assertFalse(Hub.connected.value)
        assertTrue(providers.config.value.instances.isEmpty())
        assertFalse(AutoModelStore.enabled(app))
        assertFalse(ModelCostGuard.permits())
        LocalOpenAiFixture().use { fixture ->
            val endpoint = ProviderInstance(uuid(), "Hub turn loopback fixture", ProviderType.openAI,
                ProviderCredential.apiKey, customBaseURL = fixture.baseUrl + "/v1")
            val memoryEnabled = MemoryGlobalPrefs.isGlobalEnabled(app)
            try {
                MemoryGlobalPrefs.setGlobalEnabled(app, false)
                assertTrue(providers.addApiKeyInstanceChecked(endpoint, ""))
                val model = LLMModel(LocalOpenAiFixture.MODEL_ID, LocalOpenAiFixture.MODEL_NAME, "fixture")
                providers.addEntry(ModelEntry(endpoint.id, model, isCustom = true))
                val active = providers.config.value.instances.single()
                assertEquals(endpoint.customBaseURL, active.customBaseURL)
                assertEquals("", providers.usableApiKey(active))
                assertEquals(model.id, providers.allVisibleEntries().single().model.id)
                // Supply only the local owner namespace. No account instance, key, sign-in or production Hub connection.
                assertTrue(prefs.edit().putString("cloud.hint", ACCOUNT).putString("cloud.account_id", ACCOUNT).commit())
                assertEquals(ACCOUNT, NanoMuseCloud.account(app)?.accountId)
                assertFalse(NanoMuseCloud.isSignedIn(app))
                LocalRoutineHubFixture(app).use { hub -> exercise(fixture, hub) }
            } finally {
                ModelCostGuard.setAllowedForCurrentProcess(false)
                val scopeCleared = prefs.edit().remove("cloud.hint").remove("cloud.account_id").commit()
                MemoryGlobalPrefs.setGlobalEnabled(app, memoryEnabled)
                AgentForegroundService.stopService(app)
                providers.removeInstance(endpoint.id)
                assertTrue(scopeCleared)
            }
        }
    }

    // A short, bounded Main hold gates the real HeadlessChatRunner without any app test hook.
    // No fixed sleep decides the order: the socket ACK and disk read must finish while it is held.
    private fun withMainParked(exercise: () -> Unit) {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val park = FutureTask<Boolean> {
            entered.countDown()
            release.await(4, TimeUnit.SECONDS)
        }
        val handler = Handler(Looper.getMainLooper())
        assertTrue(handler.post(park))
        try {
            assertTrue("Main did not reach the gate", entered.await(8, TimeUnit.SECONDS))
            exercise()
        } finally {
            release.countDown()
            handler.removeCallbacks(park)
        }
        assertTrue("Stop did not win within the bounded hold", park.get(4, TimeUnit.SECONDS))
    }

    private data class Turn(val conversation: String, val id: String, val prompt: String,
        val sender: String = OWNER, val newConversation: Boolean = false) {
        fun selector(): JSONObject = JSONObject().put("conversation", conversation).put("turn_id", id)
    }

    private class Trial(val conversation: String, vetoId: String, sentId: String) {
        val veto = Turn(conversation, vetoId, VETO_PROMPT)
        val sent = Turn(conversation, sentId, STOP_PROMPT)
        val peer = Turn(conversation, sentId, PEER_PROMPT, sender = PEER, newConversation = true)
    }

    private fun LocalRoutineHubFixture.submit(label: String, turn: Turn) = call(label, "task", turn.selector()
        .put("text", turn.prompt).put("new_conversation", turn.newConversation).put("stream", true), sender = turn.sender)

    private fun LocalRoutineHubFixture.body(label: String): JSONObject = result(label).let {
        assertTrue("Hub call $label was refused: ${it.optString("error")}", it.getBoolean("ok"))
        it.getJSONObject("body")
    }

    private fun LocalRoutineHubFixture.status(label: String, turn: Turn): JSONObject {
        call(label, "task.status", turn.selector(), sender = turn.sender)
        return body(label)
    }

    private fun LocalRoutineHubFixture.requestStop(label: String, turn: Turn): Boolean {
        call(label, "stop", turn.selector(), sender = turn.sender)
        return stopped(label)
    }

    private fun assertState(state: String, body: JSONObject, answer: String? = null) {
        assertEquals(state, body.getString("state"))
        if (answer == null) assertFalse(body.has("text")) else assertEquals(answer, body.getString("text"))
    }

    private fun assertExchange(rows: List<MessageEntity>, prompt: String, reply: String) {
        assertEquals(listOf("user", "assistant"), rows.map { it.role })
        assertEquals(listOf(prompt, reply), rows.map(::text))
        assertNull(rows[1].errorInfo)
    }

    private fun assertStoppedHistory(rows: List<MessageEntity>): List<MessageEntity> {
        assertTrue(rows.size in 3..4)
        assertExchange(rows.take(2), SEED_PROMPT, SEED_REPLY)
        assertEquals("user", rows[2].role)
        assertEquals(STOP_PROMPT, text(rows[2]))
        // The Hub does not require a saved assistant row after Stop. If the VM
        // kept a partial, it must belong to this turn, not a synthetic success.
        rows.getOrNull(3)?.let { partial ->
            assertEquals("assistant", partial.role)
            assertTrue(text(partial).startsWith(STOP_PARTIAL))
        }
        return rows.take(3)
    }

    private fun assertPosts(fixture: LocalOpenAiFixture, vararg prompts: String) {
        val posts = synchronized(fixture.posts) { fixture.posts.toList() }
        assertEquals(prompts.size, synchronized(fixture.requests) { fixture.requests.count { it.startsWith("POST ") } })
        assertEquals(prompts.size, posts.size)
        for ((post, prompt) in posts.zip(prompts)) {
            assertEquals(LocalOpenAiFixture.MODEL_ID, post.getString("model"))
            assertTrue(LocalOpenAiFixture.matchesPrompt(post, prompt))
        }
        assertTrue(fixture.errors.isEmpty())
    }

    private fun chatVm(session: String): ChatViewModel = query {
        withContext(Dispatchers.Main) {
            val factory = ChatViewModel.factory(session, app.chatRepository, app.providerRepository, app,
                app.memoryRepository, app.skillRepository, app.mcpRepository)
            ViewModelProvider(ChatViewModelStore.ownerFor(session), factory)[ChatViewModel::class.java]
        }
    }

    private fun awaitPartial(session: String, partial: String): ChatViewModel {
        val vm = chatVm(session)
        await("streaming loopback partial") {
            vm.isStreaming.value && vm.streamingById.value.values.any { it.content == partial }
        }
        return vm
    }

    private fun uuid() = UUID.randomUUID().toString()
    private fun saved(name: String) = checkNotNull(marker.getString(name, null))
    // Reading the base file doesn't take the endpoint lock or invoke AtomicFile recovery.
    private fun readJournal() = JSONObject(journal.readText())
    private fun journalRoom(snapshot: JSONObject, turn: Turn): JSONObject =
        snapshot.getJSONObject(JSONArray(listOf(ACCOUNT, turn.sender, turn.conversation)).toString())
    private fun storedTurn(snapshot: JSONObject, turn: Turn): JSONObject =
        journalRoom(snapshot, turn).getJSONObject("turns").getJSONObject(turn.id)
    private fun rows(session: String) = query { app.chatRepository.dao.loadMessages(session) }
    private fun sessions() = query { app.chatRepository.dao.listSessions().map { it.id }.toSet() }
    private fun rowIds(rows: List<MessageEntity>) = rows.joinToString(",") { it.id }

    private fun text(row: MessageEntity) = JSONArray(row.partsJson).let { parts ->
        (0 until parts.length()).map(parts::getJSONObject).filter { it.optString("type") == "text" }
            .joinToString("") { it.getString("value") }
    }

    private fun <T> query(block: suspend () -> T): T = runBlocking { withTimeout(12_000) { block() } }

    private fun await(what: String, timeoutMs: Long = 8_000, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        do {
            if (condition()) return
            SystemClock.sleep(50)
        } while (SystemClock.elapsedRealtime() < deadline)
        throw AssertionError("Timed out waiting for $what")
    }
}
