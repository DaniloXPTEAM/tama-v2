// SPDX-License-Identifier: GPL-3.0-or-later
package com.openminis.app.ui.chat

import ai.tama.chat.PromptProfiles
import ai.tama.chat.PromptSize
import ai.tama.router.Shortcut
import ai.tama.scheduled.TestRoutinePrompt
import ai.tama.scheduled.TestRoutineRetry
import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.FallbackStrategy
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.ThinkingLevel
import com.openminis.app.data.repository.ChatRepository
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.logging.AppLogger
import com.openminis.app.service.SessionActivityTracker
import io.github.nanomuse.chat.RoutineWakes
import io.github.nanomuse.cloud.Provenance
import io.github.nanomuse.feed.FeedFlow
import io.github.nanomuse.hub.HeadlessTurn
import io.github.nanomuse.pet.PetRunBinding
import io.github.nanomuse.pet.PetRunBindings
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** The terminal fake: calls record intent or a local retry cut, never a model or network call. */
@Suppress("UNUSED_PARAMETER")
class ChatViewModel(private val app: MinisApp, private val session: String) {
    val activeEntryId = MutableStateFlow<String?>("fixture-entry")
    val isStreaming = MutableStateFlow(false)
    val isCompacting = MutableStateFlow(false)
    val compactSummary = MutableStateFlow<String?>(null)
    val modelName = MutableStateFlow("fixture-model")
    val thinkingLevel = MutableStateFlow(ThinkingLevel.OFF)
    val prompts = ConcurrentLinkedQueue<String>()
    val promptAttempted = CompletableDeferred<Unit>()
    val promptWaiting = CompletableDeferred<Unit>()
    val queuedPrompts = ConcurrentLinkedQueue<String>()
    @Volatile var promptEnd = PromptEnd.CLEAN
    @Volatile var composerBlocked = false // Legacy fixture signal.
    val sessionLoaded = MutableStateFlow(true)
    val _inputText = MutableStateFlow("")
    val _attachments = MutableStateFlow<List<String>>(emptyList())
    internal val _pastedTexts = MutableStateFlow<List<PastedText>>(emptyList())
    val _editingMessageId = MutableStateFlow<String?>(null)
    val _hasInjectedShareContent = MutableStateFlow(false)
    val _promptQueue = MutableStateFlow<List<QueuedPrompt>>(emptyList())
    var pendingSendText: String? = null
    val activeSessionId get() = session
    private val _isStreaming = isStreaming
    private val _isCompacting = isCompacting
    private var nmHeadlessReceipt: HeadlessTurn.Receipt? = null
    private var nmRoutinePrompt: TestRoutinePrompt? = null
    var onContextCheck: () -> Unit = {}
    enum class PreSendContextAction { PROCEED, ASK_USER }
    @Volatile var contextAction = PreSendContextAction.PROCEED
    private fun checkContextBeforeSend() = contextAction.also { onContextCheck() }
    var promptStops = 0
        private set
    private var promptSetup: CompletableJob? = null
    var capturedFraming: String? = null
        private set
    var capturedInput: PromptProfiles.Input? = null
        private set
    var assistantPromptReply = "fixture new reply"
    fun freshPrompt() = nmCapturePromptInput()
    // @capture-prompt
    var verifiedHookText: String? = null
        private set
    val retries = ConcurrentLinkedQueue<String>()
    val retryAttempts = ConcurrentLinkedQueue<String>()
    val retryRefused = CompletableDeferred<Unit>()
    val retryWaiting = CompletableDeferred<Unit>()
    @Volatile var hiddenRetryAnchor: String? = null
    @Volatile var localEditRetryAnchor: String? = null
    @Volatile var retryEnd = RetryEnd.CLEAN
    var beforeRoutineSetup: () -> Unit = {}
    var timeoutStops = 0
        private set
    private var pendingRetry: HeadlessTurn.Receipt? = null
    @Volatile private var streamJob: Job? = null

    // Controlled-loop cases run the real text drain with fake provider/Room and UI rows.
    private val TAG = "routine-fixture"
    private val TAG_STREAM = TAG
    private val context get() = app
    private val sessionId get() = session
    private val realSessionId get() = session
    private val chatRepository get() = app.chatRepository
    private val viewModelScope = CoroutineScope(SupervisorJob() + Dispatchers.Main + Provenance.Session(session))
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    private val _canResume = MutableStateFlow(false)
    private val currentProvider: LLMProvider? = Unit
    private val agentHistory = mutableListOf<LLMMessage>()
    private val nmTrackedLocalRuns = PetRunBindings<Job>()
    private var controlled: ControlledChat? = null
    val referenceHandoffs = ConcurrentLinkedQueue<String>()
    val acceptedTurnId get() = nmHeadlessReceipt?.turnId

    internal fun controlLoop(beforeFirstBubble: suspend () -> Unit): ControlledChat = ControlledChat(beforeFirstBubble).also { controlled ->
        check(this.controlled == null)
        this.controlled = controlled
        _messages.value = chatRepository.dao.loadMessages(session).map { row ->
            ChatMessage(row.id, row.role, JSONArray(row.partsJson).getJSONObject(0).getString("value"), row.errorInfo)
        }
        viewModelScope.launch {
            var nmPulledWhileStreaming = false // No external sync in this fixture.
            // @idle-observer
        }
    }

    internal suspend fun dispose() {
        promptSetup?.cancelAndJoin()
        viewModelScope.coroutineContext[Job]?.cancelAndJoin()
    }

    fun enqueueText(text: String, referenceEdit: String? = null) {
        check(isStreaming.value)
        val queued = QueuedPrompt(UUID.randomUUID().toString(), text, referenceEdit)
        _promptQueue.value += queued
        _messages.value += ChatMessage("queued_msg_${queued.id}", "user", text, isQueued = true, queuedPromptId = queued.id)
    }

    // @launch-stream
    // @drain-queue
    // @publishing

    private fun nmContinueShortcutQueue() { referenceHandoffs.add(_promptQueue.value.first().text) }
    private fun reloadSessionFromDb(): Unit = error("Unexpected sync in the fixture")
    private fun ensureSession() = session
    private fun buildFallbackProviders(provider: LLMProvider) = emptyList<LLMProvider>()
    private fun nmExplicitImageRequest(text: String) = false
    private fun nmRunImageShortcut(sid: String, shortcut: Shortcut.Image, done: suspend (FakeImageReply) -> Unit): Unit =
        error("The fixture handles only text")
    private suspend fun nmAppendAssistantLine(sid: String, text: String): Unit = error("Unexpected image reply")
    private fun visionPlaceholderFor(path: String?): String? = error("Unexpected image path")
    private fun prepareUserAttachments(attachments: List<InputAttachment>, sid: String): TextAttachments {
        check(attachments.isEmpty()); return TextAttachments()
    }
    private fun buildPastedParts(text: String, sid: String): FakePaste? {
        check("[Pasted#" !in text); return null
    }
    private fun buildUserPartsJson(text: String, imageRefs: List<String>, xml: String?, bodyPartsJson: List<String>?): String {
        check(imageRefs.isEmpty() && xml == null && bodyPartsJson == null)
        return JSONArray().put(JSONObject().put("type", "text").put("value", text)).toString()
    }
    private fun logTurnFailure(key: String?, message: String, e: Exception) = Unit
    private fun setInlineError(e: Exception): Unit = error("Unexpected fixture failure: $e")
    private suspend fun nmAfterTurn(routine: TestRoutinePrompt? = null, terminal: String? = null) {
        if (routine != null) verifiedHookText = terminal
    }

    private fun startControlledStream(routinePrompt: TestRoutinePrompt?, headless: HeadlessTurn.Receipt?) {
        val setup = checkNotNull(promptSetup)
        val scope = CoroutineScope(viewModelScope.coroutineContext + setup)
        val provider = Unit
        val activeFallbackStrategy = FallbackStrategy.FIXTURE
        val fallbackProviders = emptyList<LLMProvider>()
        val nmPromptInput = checkNotNull(capturedInput)
        val petChatGeneration: Long? = null
        val parallelHeadless = headless != null && ai.tama.scheduled.TestRoutineWrites.enabled
        val currentAttachments = emptyList<InputAttachment>()
        val pasted: FakePaste? = null
        val trimmed = "fixture text"
        nmLaunchStream(scope, routinePrompt) {
            val trackedSessionId = session
            val trackedTurnId = checkNotNull(nmTrackedLocalRuns.begin(coroutineContext[Job]!!, { true }) {
                PetRunBinding(session, SessionActivityTracker.setActive(session))
            }).turnId
            try {
                // @settle-and-drain
            } catch (stop: CancellationException) {
                headless?.requestStop()
            } finally {
                // @finish-tracked
            }
            nmFinishNormalStream(coroutineContext[Job])
        }
        setup.invokeOnCompletion { cause -> headless?.jobEnded(cause is CancellationException) }
        setup.complete()
    }

    private suspend fun runAgentLoop(
        provider: LLMProvider, promptInput: PromptProfiles.Input, fallbackProviders: List<LLMProvider>,
        fallbackStrategy: FallbackStrategy, explicitImageRequest: Boolean, allowQueuedInterruption: Boolean = true,
        onTerminalFailure: () -> Unit, onTerminalAssistantSaved: (String?, String?) -> Unit = { _, _ -> },
    ): Boolean {
        val script = checkNotNull(controlled)
        val user = agentHistory.last()
        if (agentHistory.size == 1) script.beforeFirstBubble()
        val bubble = ChatMessage(UUID.randomUUID().toString(), "assistant", "")
        _messages.value += bubble
        val run = Provenance.fields(coroutineContext, null, agentHistory).run
        script.requests.send(ControlledChat.Request(checkNotNull(user.dbMessageId), user.content, run, promptInput))
        val reply = script.replies.receive()
        coroutineContext.ensureActive()
        if (reply.failure) {
            _messages.value = _messages.value.map { if (it.id == bubble.id) it.copy(error = "scripted failure") else it }
            onTerminalFailure()
        } else reply.text?.let { text ->
            val row = chatRepository.dao.message(session, "assistant", text)
            _messages.value = _messages.value.map { if (it.id == bubble.id) it.copy(content = text) else it }
            onTerminalAssistantSaved(row.id, "stop")
        }
        return false
    }

    enum class RetryEnd { CLEAN, NO_REPLY, LENGTH_LIMIT, OWN_THEN_OTHER, WAIT_FOR_STOP, REPLACED_BEFORE_TIMEOUT }

    enum class PromptEnd {
        CLEAN, NO_REPLY, PARTIAL, OWN_THEN_OTHER, WAIT_BEFORE_ROW, WAIT_AFTER_ROW, REPLACED_BEFORE_TIMEOUT,
    }

    // Extracted from the real VM before running the host suite.
    // @verified-admission

    private fun nmEnqueuePrompt(text: String, generation: Long?) { queuedPrompts.add(text) }

    // @send-prefix
        // The real write and inference are replaced with fake rows and scripted exits.
        val owner = Job()
        streamJob = owner
        promptSetup = owner
        // @accept-prompt
        routinePrompt?.ownSetup(owner)
        finishPrompt(trimmed, routinePrompt)
    }

    fun nmSendAutomatedMessage(text: String) {
        promptAttempted.complete(Unit)
        if (isStreaming.value) {
            queuedPrompts.add(text)
            return
        }
        if (isCompacting.value || composerBlocked) return
        nmHeadlessReceipt = null
        nmRoutinePrompt = null
        finishPrompt(text)
    }

    private fun finishPrompt(text: String, routinePrompt: TestRoutinePrompt? = null) {
        val dao = app.chatRepository.dao
        prompts.add(text)
        val headless = nmHeadlessReceipt
        val activeSessionId = session
        val context = app
        if (promptEnd != PromptEnd.WAIT_BEFORE_ROW) {
            val persistedUser = dao.message(session, "user", text)
            // @save-mark
            capturedFraming = routineFraming
            capturedInput = nmCapturePromptInput(routineFraming)
            if (controlled != null) {
                _messages.value += ChatMessage(persistedUser.id, "user", text)
                agentHistory.add(LLMMessage(LLMMessage.Role.USER, text, dbMessageId = persistedUser.id))
                startControlledStream(routinePrompt, headless)
                return
            }
        }
        when (promptEnd) {
            PromptEnd.NO_REPLY -> finishPromptJob()
            PromptEnd.WAIT_BEFORE_ROW -> {
                isStreaming.value = true
                promptWaiting.complete(Unit)
            }
            PromptEnd.WAIT_AFTER_ROW, PromptEnd.REPLACED_BEFORE_TIMEOUT -> {
                if (headless != null) {
                    val child = Job(promptSetup)
                    routinePrompt?.ownStream(child)
                    streamJob = if (promptEnd == PromptEnd.REPLACED_BEFORE_TIMEOUT) Job() else child
                }
                isStreaming.value = true
                promptWaiting.complete(Unit)
            }
            else -> {
                val reply = dao.message(session, "assistant", assistantPromptReply)
                if (promptEnd == PromptEnd.OWN_THEN_OTHER) finishDifferentPrompt()
                val reason = if (promptEnd == PromptEnd.PARTIAL) "length" else "stop"
                val terminal = HeadlessTurn.TerminalAssistant(reply.id, reason)
                if (routinePrompt != null) verifiedHookText = routinePrompt.finish(dao.loadMessages(session), terminal)
                else {
                    nmHeadlessReceipt?.complete(dao.loadMessages(session), terminal)
                    FeedFlow.afterTurn(context, session, assistantPromptReply)
                }
                finishPromptJob()
            }
        }
    }

    private fun finishPromptJob() {
        promptSetup?.cancel()
        nmHeadlessReceipt?.jobEnded(false)
        isStreaming.value = false
    }

    fun replacementStillActive() = streamJob?.isActive == true

    fun finishDifferentPrompt() {
        val dao = app.chatRepository.dao
        dao.message(session, "user", "person after alarm")
        RoutineWakes.claim(session, dao.loadMessages(session).last().id)
        dao.message(session, "assistant", "answer to other prompt")
        isStreaming.value = false
    }

    fun stopPromptAndFinishDifferentTurn() {
        cancelStream()
        finishDifferentPrompt()
    }

    fun cancelStream() {
        // @stop-prefix
        promptStops++
        if (controlled != null) {
            val owner = checkNotNull(streamJob)
            val stoppedBinding = nmTrackedLocalRuns.stop(owner) { owner.cancel() }
            val stoppedImageShortcut = false
            val stoppedImageCall = false
            _isStreaming.value = false
            // @stop-publish
        } else {
            streamJob?.cancel()
            finishPromptJob()
        }
    }
    fun retryFromMessage(messageId: String) = retry(messageId, null)
    internal fun nmRetryRoutine(routine: TestRoutineRetry) = retry(routine.anchor.id, routine)

    private fun retry(messageId: String, routine: TestRoutineRetry?) {
        retryAttempts.add(messageId)
        val dao = app.chatRepository.dao
        val rows = dao.loadMessages(session)
        val anchor = rows.indexOfFirst { it.id == messageId }
        if (isStreaming.value || anchor < 0 || messageId == hiddenRetryAnchor || messageId == localEditRetryAnchor) {
            retryRefused.complete(Unit)
            return
        }
        val receipt = routine?.receipt
        receipt?.start()
        if (routine == null) {
            dao.messages[session] = rows.take(anchor + 1)
        } else {
            beforeRoutineSetup()
            val live = dao.loadMessages(session)
            val cutoff = routine.rewindCutoff(session, live)
            if (cutoff == null) {
                routine.receipt.jobEnded(false)
                return
            }
            dao.messages[session] = live.filter { it.sortOrder < cutoff }
            check(routine.bindAfterRewind(dao.loadMessages(session)))
        }
        retries.add(messageId)
        when (retryEnd) {
            RetryEnd.NO_REPLY -> receipt?.jobEnded(false)
            RetryEnd.WAIT_FOR_STOP, RetryEnd.REPLACED_BEFORE_TIMEOUT -> {
                isStreaming.value = true
                pendingRetry = receipt
                val setup = Job()
                routine?.ownSetup(setup)
                streamJob = if (retryEnd == RetryEnd.REPLACED_BEFORE_TIMEOUT) Job() else Job(setup)
                retryWaiting.complete(Unit)
            }
            else -> {
                dao.message(session, "assistant", "fixture retry reply")
                val replyId = dao.loadMessages(session).last().id
                if (retryEnd == RetryEnd.OWN_THEN_OTHER) {
                    dao.message(session, "user", "different prompt")
                    dao.message(session, "assistant", "different reply")
                }
                val reason = if (retryEnd == RetryEnd.LENGTH_LIMIT) "length" else "stop"
                receipt?.complete(dao.loadMessages(session), HeadlessTurn.TerminalAssistant(replyId, reason))
            }
        }
    }

    // Simulate local Stop winning before the cancelled owner's terminal reply.
    // A different turn finishes before the waiting runner gets back to Main.
    fun stopRetryAndFinishDifferentTurn() {
        pendingRetry?.requestStop()
        val dao = app.chatRepository.dao
        dao.message(session, "user", "different prompt")
        dao.message(session, "assistant", "different reply")
        isStreaming.value = false
        pendingRetry?.jobEnded(true)
        pendingRetry = null
        streamJob?.cancel()
    }

    internal fun nmCancelRoutineRetry(retry: TestRoutineRetry) {
        if (retry.owns(streamJob) && retry.receipt === pendingRetry) {
            HeadlessTurn.stop(pendingRetry, retry.receipt.turnId) {
                timeoutStops++
                pendingRetry?.jobEnded(true)
                pendingRetry = null
                streamJob?.cancel()
                isStreaming.value = false
            }
        }
    }

    fun setThinkingLevel(level: ThinkingLevel): Unit = error("Unexpected thinking change")
    fun assistantMessageIdForToolBlock(id: String): String? = error("Unexpected tool rerun")
    fun rerunFromToolBlock(assistant: String, block: String): Boolean = error("Unexpected tool rerun")
    fun compactBefore(id: String, includesBoundary: Boolean): Unit = error("Unexpected compact")
    fun runCompactNow(): Unit = error("Unexpected compact")
    fun revertCompact(): Unit = error("Unexpected compact")
    fun selectEntry(id: String): Unit = error("Unexpected model selection")

    companion object {
        fun factory(
            sessionId: String, chatRepository: ChatRepository, providerRepository: ProviderRepository,
            appContext: Context, memoryRepository: Unit, skillRepository: Unit, mcpRepository: Unit,
        ): () -> ChatViewModel = {
            val app = appContext as MinisApp
            app.chatFor(sessionId).also { app.onAttachChat(it); app.vmCreated.complete(Unit) }
        }
    }
}

object ChatViewModelStore { fun ownerFor(session: String): Any = session }
class InputAttachment
private typealias LLMProvider = Unit
private data class FakeImageReply(val success: Boolean, val text: String)
private data class FakePaste(val consumedIds: Set<String>, val partsJson: List<String>, val modelText: String)
private data class TextAttachments(
    val imageParts: List<LLMMessage.ImagePart> = emptyList(), val imageUploadPaths: List<String> = emptyList(),
    val mediaRefPartsJson: List<String> = emptyList(), val attachedFilesXml: String? = null,
)
@Suppress("UNUSED_PARAMETER")
fun ChatViewModel.addAttachment(attachment: InputAttachment): Unit = error("Unexpected attachment")
