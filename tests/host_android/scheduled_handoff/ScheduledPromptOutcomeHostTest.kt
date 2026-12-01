// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.scheduled

import ai.tama.chat.PromptProfiles
import ai.tama.pricing.ModelCostGuard
import ai.tama.router.Profile
import android.content.Intent
import android.net.Uri
import com.openminis.app.BuildConfig
import com.openminis.app.MinisApp
import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.Model
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.debug.HeadlessChatRunner
import com.openminis.app.scheduled.ScheduledAgentRunner
import com.openminis.app.scheduled.ScheduledRepeatMode
import com.openminis.app.scheduled.ScheduledRun
import com.openminis.app.scheduled.ScheduledTargetMode
import com.openminis.app.scheduled.ScheduledTask
import com.openminis.app.scheduled.ScheduledTaskAlarmReceiver
import com.openminis.app.scheduled.ScheduledTaskManager
import com.openminis.app.ui.chat.ChatViewModel.PreSendContextAction
import com.openminis.app.ui.chat.ChatViewModel.PromptEnd
import com.openminis.app.ui.chat.ControlledChat
import com.openminis.app.ui.chat.PastedText
import com.openminis.app.ui.chat.QueuedPrompt
import com.openminis.app.service.SessionActivityTracker
import io.github.nanomuse.chat.RoutineWakes
import io.github.nanomuse.chat.SessionAddenda
import io.github.nanomuse.cloud.ClientEvents
import io.github.nanomuse.cloud.Provenance
import io.github.nanomuse.feed.FeedFlow
import io.github.nanomuse.feed.FeedStore
import io.github.nanomuse.hub.HeadlessTurn
import io.github.nanomuse.ui.feedback.TurnFeedback
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ScheduledPromptOutcomeHostTest {
    private val testApp = BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
    private val app = MinisApp()
    private val manager = ScheduledTaskManager(app)
    private val dao = app.chatRepository.dao
    private val session = app.chatRepository.createSession("fixture-model", null).id.also { app.localSession = it }
    private val dueAt = System.currentTimeMillis() - 1000L
    private val oldReply = "reply from previous turn"
    private val otherReply = "answer to other prompt"

    init {
        dao.message(session, "user", "earlier question")
        dao.message(session, "assistant", oldReply)
    }

    @After fun cleanup() = runBlocking {
        withTimeout(4000L) { app.disposeChats() }
        ModelCostGuard.setAllowedForCurrentProcess(false)
        for (id in app.chatRepository.sessions.keys) {
            HeadlessChatRunner.forget(id)
            RoutineWakes.disarm(id)
            SessionAddenda.onTurnFinished(id)
        }
        TurnFeedback.reset()
        ClientEvents.ends.clear()
        SessionActivityTracker.excerpts.clear()
    }

    @Test fun newSessionAlarmCreatesItsOwnChatAndNotificationTarget() = runBlocking {
        val oldRows = dao.loadMessages(session)
        val config = app.providerRepository.config
        config.value = config.value.copy(modelEntries = config.value.modelEntries +
            ModelEntry("other-entry", "fixture-provider", Model("other-model")))
        val binding = """{"type":"entry","entryId":"other-entry"}"""
        val task = task().copy(targetMode = ScheduledTargetMode.NewSession, modelBinding = binding)
        app.chat.isStreaming.value = true // The visible chat is busy; it is not the target.
        app.chat._inputText.value = "existing chat draft"
        fire(task)
        val created = awaitNewSession()
        val run = completion(task, expectedSession = created)
        val newChat = app.chatFor(created)
        assertTrue(run.ok)
        assertEquals(newChat.assistantPromptReply, run.preview)
        assertEquals("scheduled", dao.sources[created])
        assertEquals(task.label, app.chatRepository.sessions.getValue(created).title)
        assertEquals("other-model", app.chatRepository.sessions.getValue(created).modelId)
        assertEquals(binding, app.chatRepository.bindings[created])
        assertEquals(listOf(task.prompt), newChat.prompts.toList())
        val rows = dao.loadMessages(created)
        assertEquals(listOf("user", "assistant"), rows.map { it.role })
        assertTrue(rows.all { it.sessionId == created })
        assertEquals(task.label, RoutineWakes.wakeFor(rows.first().id)?.label)
        if (testApp) assertEquals(dueAt, RoutineWakes.wakeFor(rows.first().id)?.at)
        assertFalse(manager.get(task.id)!!.enabled)
        assertEquals(oldRows, dao.loadMessages(session))
        assertTrue(app.chat.isStreaming.value)
        assertEquals("existing chat draft", app.chat._inputText.value)
        assertTrue(app.chat.prompts.isEmpty())
    }

    @Test fun newSessionAlarmRechecksCostAfterLoadingTheNewChatOnlyInTest() = runBlocking {
        val task = task(ScheduledRepeatMode.DAILY).copy(targetMode = ScheduledTargetMode.NewSession)
        app.onAttachChat = { chat ->
            chat.sessionLoaded.value = false
            chat.activeEntryId.value = null
        }
        fire(task)
        val created = awaitNewSession()
        val chat = app.chatFor(created)
        try {
            withTimeout(4000L) {
                val awaited = if (testApp) chat.sessionLoaded else chat.activeEntryId
                awaited.subscriptionCount.first { it > 0 }
            }
            assertTrue(manager.get(task.id)!!.runHistory.isEmpty())
            assertTrue(dao.loadMessages(created).isEmpty())
            assertTrue(chat.prompts.isEmpty())
            ModelCostGuard.setAllowedForCurrentProcess(true)
        } finally {
            chat.sessionLoaded.value = true
            chat.activeEntryId.value = "fixture-entry"
        }
        val run = completion(task, expectedSession = created)
        if (testApp) {
            assertFalse(run.ok)
            assertEquals(MinisApp.BLOCKED_COST, run.preview)
            assertTrue(dao.loadMessages(created).isEmpty())
            assertTrue(chat.prompts.isEmpty())
            assertTrue(RoutineWakes.wakes.value.isEmpty())
        } else {
            assertTrue(run.ok)
            assertEquals(chat.assistantPromptReply, run.preview)
        }
        assertTrue(manager.get(task.id)!!.enabled)
        assertTrue(app.alarms.alarms.single().triggerAt > dueAt)
        assertEquals(2, dao.loadMessages(session).size)
    }

    @Test fun completedAlarmDoesNotOwnTheBatchThatDrainsBehindItInTest() = runBlocking {
        assumeTrue(testApp)
        val (task, loop) = controlledTask()
        val alarm = withTimeout(4000L) { loop.requests.receive() }
        assertEquals(Provenance.RUN_SCHEDULE, alarm.run)
        assertTrue(PromptProfiles.build(Profile.LEAN, alarm.input).prompt.contains(task.label))
        withContext(Dispatchers.Main) {
            app.chat.enqueueText("first local follow-up")
            app.chat.enqueueText("second local follow-up")
        }
        loop.replies.send(ControlledChat.Reply("only the alarm answer"))
        val batch = withTimeout(4000L) { loop.requests.receive() }
        val run = completion(task)
        assertTrue(run.ok)
        assertEquals("only the alarm answer", run.preview)
        assertTrue(app.chat.isStreaming.value) // The local batch is still waiting for its reply.
        assertEquals("first local follow-up\n\nsecond local follow-up", batch.text)
        assertEquals(Provenance.RUN_PERSON, batch.run)
        assertFalse(PromptProfiles.build(Profile.FULL, batch.input).prompt.contains(task.label))
        assertEquals(task.label, RoutineWakes.wakeFor(alarm.userId)?.label)
        assertNull(RoutineWakes.wakeFor(batch.userId))
        assertEquals(listOf(alarm.userId, batch.userId), dao.loadMessages(session).filter { it.role == "user" }.drop(1).map { it.id })

        assertFalse(HeadlessChatRunner.cancel(app, session, "old-hub-turn"))
        assertFalse(HeadlessChatRunner.cancel(app, session, requireNotNull(app.chat.acceptedTurnId)))
        assertTrue(app.chat.isStreaming.value)
        loop.replies.send(ControlledChat.Reply("only the local answer"))
        withTimeout(4000L) { loop.idle.receive() }
        assertEquals(listOf(session to "only the local answer"), SessionActivityTracker.excerpts.toList())
        assertEquals(listOf("only the alarm answer"), app.verifiedFeedReplies.toList())
        assertEquals(listOf(run), manager.get(task.id)!!.runHistory)
        assertTrue(app.chat._promptQueue.value.isEmpty())
    }

    @Test fun theStreamIdleObserverReportsTheDrainedTurnFailureInTest() = runBlocking {
        assumeTrue(testApp)
        val (task, loop) = controlledTask()
        withTimeout(4000L) { loop.requests.receive() }
        withContext(Dispatchers.Main) { app.chat.enqueueText("local follow-up with a scripted error") }
        loop.replies.send(ControlledChat.Reply("alarm succeeded"))
        withTimeout(4000L) { loop.requests.receive() }
        assertTrue(completion(task).ok)
        val ref = "controlled-queue-ref"
        Provenance.noteOwnTurn(session, ref)
        loop.replies.send(ControlledChat.Reply(failure = true))
        withTimeout(4000L) { loop.idle.receive() }
        assertEquals(listOf(ClientEvents.End(session, "error", Provenance.TurnRef(ref, own = true))), ClientEvents.ends.toList())
        assertTrue(SessionActivityTracker.excerpts.isEmpty())
    }

    @Test fun stoppingTheLocalDrainDoesNotPublishTheCompletedAlarmAsItsReplyInTest() = runBlocking {
        assumeTrue(testApp)
        val (task, loop) = controlledTask()
        withTimeout(4000L) { loop.requests.receive() }
        withContext(Dispatchers.Main) { app.chat.enqueueText("local follow-up") }
        loop.replies.send(ControlledChat.Reply("alarm succeeded"))
        withTimeout(4000L) { loop.requests.receive() }
        val run = completion(task)
        val ref = "controlled-queue-stop"
        Provenance.noteOwnTurn(session, ref)
        assertTrue(HeadlessChatRunner.cancel(app, session)) // Explicit session Stop, not a stale persistent stop.
        withTimeout(4000L) { loop.idle.receive() }
        assertEquals(listOf(ClientEvents.End(session, "aborted", Provenance.TurnRef(ref, own = true))), ClientEvents.ends.toList())
        assertEquals(session, TurnFeedback.asking(session)?.sessionId)
        assertTrue(SessionActivityTracker.excerpts.isEmpty())
        assertTrue(run.ok)
        assertEquals(listOf(run), manager.get(task.id)!!.runHistory)
    }

    @Test fun anEmptyAlarmReplyBubbleDoesNotPublishEarlierTextOnStopInTest() = runBlocking {
        assumeTrue(testApp)
        Provenance.arm(session, Provenance.RUN_HUB)
        val (task, loop) = controlledTask()
        val alarm = withTimeout(4000L) { loop.requests.receive() }
        assertFalse(HeadlessChatRunner.cancel(app, session, "separate-hub-turn"))
        assertTrue(HeadlessChatRunner.cancel(app, session))
        val run = completion(task)
        withTimeout(4000L) { loop.idle.receive() }
        assertFailureOrLegacy(run, oldReply, stopped = true)
        assertEquals(task.label, RoutineWakes.wakeFor(alarm.userId)?.label)
        assertTrue(SessionActivityTracker.excerpts.isEmpty())
        assertTrue(ClientEvents.ends.isEmpty())
        assertEquals(Provenance.RUN_HUB, Provenance.runOf(session))
    }

    @Test fun stopAfterFailedReceiptBeforeQueueSaveDoesNotAbortAnEarlierRunInTest() = runBlocking {
        assumeTrue(testApp)
        Provenance.arm(session, Provenance.RUN_HUB)
        Provenance.noteOwnTurn(session, "reference-from-before-the-alarm")
        val inQueueWrite = CompletableDeferred<Unit>()
        app.chatRepository.beforeAppend = {
            inQueueWrite.complete(Unit)
            kotlinx.coroutines.awaitCancellation() // No queued row has been saved.
        }
        val (task, loop) = controlledTask()
        withTimeout(4000L) { loop.requests.receive() }
        withContext(Dispatchers.Main) { app.chat.enqueueText("unsaved queued turn") }
        loop.replies.send(ControlledChat.Reply(failure = true))
        withTimeout(4000L) { inQueueWrite.await() }
        assertFailureOrLegacy(completion(task), oldReply)
        assertTrue(HeadlessChatRunner.cancel(app, session))
        withTimeout(4000L) { loop.idle.receive() }
        assertTrue(ClientEvents.ends.isEmpty())
        assertTrue(SessionActivityTracker.excerpts.isEmpty())
        assertEquals(Provenance.RUN_HUB, Provenance.runOf(session))
        assertEquals(listOf("user", "assistant", "user"), dao.loadMessages(session).map { it.role })
    }

    @Test fun aBatchWithoutItsOwnRefCannotReportStopForTheAlarmInTest() = runBlocking {
        assumeTrue(testApp)
        val aboutToOpenBubble = CompletableDeferred<Unit>()
        val showBubble = CompletableDeferred<Unit>()
        val (task, loop) = controlledTask {
            aboutToOpenBubble.complete(Unit)
            showBubble.await()
        }
        try {
            withTimeout(4000L) { aboutToOpenBubble.await() }
            // In the UI this queued user bubble will come before the alarm's answer.
            withContext(Dispatchers.Main) { app.chat.enqueueText("queued before alarm's first delta") }
        } finally {
            showBubble.complete(Unit)
        }
        withTimeout(4000L) { loop.requests.receive() }
        Provenance.noteOwnTurn(session, "alarm-ref")
        loop.replies.send(ControlledChat.Reply("finished alarm answer"))
        withTimeout(4000L) { loop.requests.receive() }
        val run = completion(task)
        assertTrue(HeadlessChatRunner.cancel(app, session))
        withTimeout(4000L) { loop.idle.receive() }
        assertTrue("the alarm text is not a queued reply", SessionActivityTracker.excerpts.isEmpty())
        assertTrue("the saved queued row has not obtained a different ref", ClientEvents.ends.isEmpty())
        assertNull(TurnFeedback.asking(session))
        assertTrue(run.ok)
        assertEquals("finished alarm answer", run.preview)
    }

    @Test fun aQueuedReferenceEditDoesNotBecomeAnAlarmBatchInTest() = runBlocking {
        assumeTrue(testApp)
        Provenance.arm(session, Provenance.RUN_HUB)
        val (task, loop) = controlledTask()
        withTimeout(4000L) { loop.requests.receive() }
        withContext(Dispatchers.Main) { app.chat.enqueueText("edit fixture", referenceEdit = "fixture-ref") }
        loop.replies.send(ControlledChat.Reply("alarm before reference edit"))
        val run = completion(task)
        withTimeout(4000L) { loop.idle.receive() }
        assertTrue(run.ok)
        assertEquals(listOf("edit fixture"), app.chat.referenceHandoffs.toList())
        assertEquals("edit fixture", app.chat._promptQueue.value.single().text)
        assertTrue(loop.requests.tryReceive().isFailure) // The edit was handed off, not sent to the text loop.
        assertEquals(listOf("user", "assistant", "user", "assistant"), dao.loadMessages(session).map { it.role })
        assertEquals(listOf(session to "alarm before reference edit"), SessionActivityTracker.excerpts.toList())
        assertEquals(Provenance.RUN_HUB, Provenance.runOf(session))
        assertTrue(ClientEvents.ends.isEmpty())
    }

    private suspend fun controlledTask(beforeFirstBubble: suspend () -> Unit = {}): Pair<ScheduledTask, ControlledChat> {
        val loop = withContext(Dispatchers.Main) { app.chat.controlLoop(beforeFirstBubble) }
        withTimeout(4000L) { loop.idle.receive() } // Observe initial idle; later idle is a real transition.
        return task().also { fire(it) } to loop
    }

    @Test fun busyChatIsNotAQueueOrAnAnswerForTheAlarmInTest() = runBlocking {
        val task = task(repeat = ScheduledRepeatMode.DAILY)
        app.chat.isStreaming.value = true
        fire(task)
        if (!testApp) {
            // Normal waits for the existing stream it queued behind.
            try {
                withTimeout(4000L) { app.chat.promptAttempted.await() }
            } finally {
                withContext(Dispatchers.Main) { app.chat.finishDifferentPrompt() }
            }
        }
        val run = completion(task)
        assertFailureOrLegacy(run, otherReply)
        if (testApp) {
            assertEquals(2, dao.loadMessages(session).size)
            withContext(Dispatchers.Main) { app.chat.finishDifferentPrompt() }
        }
        assertEquals(if (testApp) emptyList() else listOf(task.prompt), app.chat.queuedPrompts.toList())
        assertTrue(manager.get(task.id)!!.enabled)
        assertTrue(app.alarms.alarms.single().triggerAt > dueAt)
        if (testApp) assertNull(RoutineWakes.wakeFor(dao.loadMessages(session).last { it.role == "user" }.id))
    }

    @Test fun refusalDoesNotLeaveAnAlarmWakeInTheComposerInTest() = runBlocking {
        app.chat.isCompacting.value = true
        val task = task()
        fire(task)
        val run = completion(task)
        assertFailureOrLegacy(run, oldReply)
        withContext(Dispatchers.Main) { app.chat.finishDifferentPrompt() }
        assertEquals(if (testApp) null else task.label, RoutineWakes.wakeFor(dao.loadMessages(session).last { it.role == "user" }.id)?.label)
        assertFalse(manager.get(task.id)!!.enabled)
    }

    @Test fun acceptedPromptWithoutATerminalWriteDoesNotReuseHistoryInTest() = runBlocking {
        app.chat.promptEnd = PromptEnd.NO_REPLY
        val task = task()
        fire(task)
        val run = completion(task)
        assertFailureOrLegacy(run, oldReply)
        val saved = dao.loadMessages(session).last()
        assertEquals("user", saved.role)
        assertEquals(task.label, RoutineWakes.wakeFor(saved.id)?.label)
    }

    @Test fun partialReplyIsNotTerminalForAnAlarmInTest() = runBlocking {
        app.chat.promptEnd = PromptEnd.PARTIAL
        val task = task()
        fire(task)
        assertFailureOrLegacy(completion(task), "fixture new reply")
    }

    @Test fun theAlarmOwnReplySurvivesANewerTurnInTest() = runBlocking {
        app.chat.promptEnd = PromptEnd.OWN_THEN_OTHER
        val task = task()
        fire(task)
        val run = completion(task)
        assertTrue(run.ok)
        assertEquals(if (testApp) "fixture new reply" else otherReply, run.preview)
        val users = dao.loadMessages(session).filter { it.role == "user" }
        assertEquals(task.label, RoutineWakes.wakeFor(users[1].id)?.label)
        assertNull(RoutineWakes.wakeFor(users[2].id))
        if (testApp) {
            assertEquals(dueAt, RoutineWakes.wakeFor(users[1].id)?.at)
            assertEquals("fixture new reply", app.chat.verifiedHookText)
            assertEquals("fixture new reply", app.verifiedFeedReplies.single())
        }
    }

    @Test fun stopBeforeTheUserRowDoesNotStealAnotherWakeInTest() = runBlocking {
        RoutineWakes.arm(app, session, "existing manual wake")
        app.chat.promptEnd = PromptEnd.WAIT_BEFORE_ROW
        val task = task()
        fire(task)
        try {
            withTimeout(4000L) { app.chat.promptWaiting.await() }
            assertTrue(manager.get(task.id)!!.runHistory.isEmpty())
        } finally {
            withContext(Dispatchers.Main) { app.chat.stopPromptAndFinishDifferentTurn() }
        }
        assertFailureOrLegacy(completion(task), otherReply, stopped = true)
        val next = dao.loadMessages(session).last { it.role == "user" }
        assertEquals(if (testApp) "existing manual wake" else task.label, RoutineWakes.wakeFor(next.id)?.label)
        if (testApp) assertTrue(SessionAddenda.forPrompt(session)?.contains("existing manual wake") == true)
        assertEquals(Provenance.RUN_SCHEDULE, Provenance.runOf(session))
    }

    @Test fun stopAfterPersistenceKeepsOnlyTheRealAlarmRowMarkedInTest() = runBlocking {
        app.chat.promptEnd = PromptEnd.WAIT_AFTER_ROW
        val task = task()
        fire(task)
        try {
            withTimeout(4000L) { app.chat.promptWaiting.await() }
        } finally {
            withContext(Dispatchers.Main) { app.chat.stopPromptAndFinishDifferentTurn() }
        }
        assertFailureOrLegacy(completion(task), otherReply, stopped = true)
        val users = dao.loadMessages(session).filter { it.role == "user" }
        assertEquals(task.label, RoutineWakes.wakeFor(users[1].id)?.label)
        assertNull(RoutineWakes.wakeFor(users[2].id))
    }

    @Test fun refusalDoesNotPostAStaleFeedNotificationInTest() = runBlocking {
        app.chat.isCompacting.value = true
        val task = task()
        seedPreviousFeed(task)
        fire(task)
        val run = completion(task, notice = if (testApp) MinisApp.TASK_FAILED else "previous post")
        assertFailureOrLegacy(run, oldReply)
        assertEquals(!testApp, task.id in app.feedNoticeChecks)
        if (testApp) assertTrue("the old notice was not consumed", FeedFlow.notifyIfFeed(app, task))
        assertTrue(app.verifiedFeedReplies.isEmpty())
    }

    @Test fun feedNoticeComesFromTheOwnCompletedReply() = runBlocking {
        val task = task()
        seedPreviousFeed(task)
        val current = feedReply("this occurrence")
        app.chat.assistantPromptReply = current
        fire(task)
        val run = completion(task, notice = "this occurrence")
        assertTrue(run.ok)
        assertEquals(current, run.preview)
        assertEquals(listOf("previous post", "this occurrence"), FeedStore.posts.value.map { it.title })
        assertEquals(!testApp, task.id in app.feedNoticeChecks)
        if (testApp) {
            assertEquals(current, app.verifiedFeedReplies.single())
            assertTrue(FeedFlow.notifyIfFeed(app, task)) // The scoped completion did not touch the old slot.
            assertEquals("previous post", withTimeout(1000L) { app.notifications.posted.receive() }.preview)
        }
    }

    @Test fun feedReplyWithoutNewPostsFallsBackToThisRunsPreviewInTest() = runBlocking {
        assumeTrue(testApp)
        val task = task()
        seedPreviousFeed(task)
        app.chat.assistantPromptReply = feedReply("previous post") // real duplicate-title/body checks
        fire(task)
        val run = completion(task)
        assertTrue(run.ok)
        assertEquals(app.chat.assistantPromptReply, run.preview)
        assertFalse(task.id in app.feedNoticeChecks)
        assertEquals(listOf("previous post"), FeedStore.posts.value.map { it.title })
    }

    @Test fun partialTextCannotWriteOrAnnounceFeedPostsInTest() = runBlocking {
        assumeTrue(testApp)
        val task = task()
        app.feedSession = session
        app.feedTaskId = task.id
        app.chat.assistantPromptReply = feedReply("partial post")
        app.chat.promptEnd = PromptEnd.PARTIAL
        fire(task)
        assertFailureOrLegacy(completion(task), "unused")
        assertTrue(app.verifiedFeedReplies.isEmpty())
        assertTrue(FeedStore.posts.value.isEmpty())
    }

    private fun feedReply(title: String) = "```nanomuse-feed\n{\"title\":\"$title\",\"body\":\"fixture for $title\"}\n```"

    private fun seedPreviousFeed(task: ScheduledTask) {
        app.feedSession = session
        app.feedTaskId = task.id
        FeedFlow.afterTurn(app, session, feedReply("previous post"))
        assertEquals(listOf("previous post"), FeedStore.posts.value.map { it.title })
    }

    @Test fun manualRunNowStillUsesItsPreviousAdmissionAndCompletionPath() = runBlocking {
        app.chat.isCompacting.value = true
        val task = task()
        manager.store().upsert(task)
        assertEquals(session, ScheduledAgentRunner.run(app, task, waitForCompletion = false))
        val run = completion(task, scheduledForMs = null)
        assertTrue(run.ok) // legacy control; not an endorsement of its result attribution
        assertEquals(oldReply, run.preview)
        assertTrue(manager.get(task.id)!!.enabled)
    }

    @Test fun theAlarmDoesNotConsumeDraftsEditsOrParkedPromptsInTest() = runBlocking {
        assumeTrue(testApp)
        val before = dao.loadMessages(session)
        val chat = app.chat
        val cases = listOf<Pair<() -> Unit, () -> Unit>>(
            { chat._inputText.value = "unsent draft" } to { assertEquals("unsent draft", chat._inputText.value); chat._inputText.value = "" },
            { chat._editingMessageId.value = before.first().id } to {
                assertEquals(before.first().id, chat._editingMessageId.value); chat._editingMessageId.value = null
            },
            { chat._attachments.value = listOf("attachment"); chat._pastedTexts.value = listOf(PastedText("paste")) } to {
                assertEquals(listOf("attachment"), chat._attachments.value)
                assertEquals(listOf(PastedText("paste")), chat._pastedTexts.value)
                chat._attachments.value = emptyList(); chat._pastedTexts.value = emptyList()
            },
            { chat.pendingSendText = "parked local send" } to { assertEquals("parked local send", chat.pendingSendText); chat.pendingSendText = null },
            { chat._promptQueue.value = listOf(QueuedPrompt("edit", "queued edit", referenceEdit = "fixture")) } to {
                assertEquals("queued edit", chat._promptQueue.value.single().text)
                chat._promptQueue.value = emptyList()
            },
            { chat.contextAction = PreSendContextAction.ASK_USER } to { assertNull(chat.pendingSendText) },
        )
        for ((setup, verify) in cases) {
            withContext(Dispatchers.Main) { setup() }
            val task = task()
            fire(task)
            assertFailureOrLegacy(completion(task), oldReply)
            withContext(Dispatchers.Main) { verify() }
            assertEquals(before, dao.loadMessages(session))
            assertNull(SessionAddenda.forPrompt(session))
            assertTrue(chat.prompts.isEmpty())
            assertTrue(chat.queuedPrompts.isEmpty())
        }
    }

    @Test fun aDraftThatAppearsDuringTheContextCheckIsNotConsumedInTest() = runBlocking {
        assumeTrue(testApp)
        app.chat.onContextCheck = { app.chat._inputText.value = "typed during check" }
        val task = task()
        fire(task)
        assertFailureOrLegacy(completion(task), oldReply)
        assertEquals("typed during check", app.chat._inputText.value)
        assertTrue(app.chat.prompts.isEmpty())
        assertEquals(2, dao.loadMessages(session).size)
    }

    @Test fun theCostWitnessIsRecheckedAfterTheTranscriptLoadsInTest() = runBlocking {
        assumeTrue(testApp)
        app.chat.sessionLoaded.value = false
        val task = task(ScheduledRepeatMode.DAILY)
        fire(task)
        try {
            withTimeout(4000L) { app.chat.sessionLoaded.subscriptionCount.first { it > 0 } }
            assertTrue(manager.get(task.id)!!.runHistory.isEmpty())
            ModelCostGuard.setAllowedForCurrentProcess(true)
        } finally {
            app.chat.sessionLoaded.value = true
        }
        val run = completion(task)
        assertFalse(run.ok)
        assertEquals(MinisApp.BLOCKED_COST, run.preview)
        assertTrue(app.chat.prompts.isEmpty())
        assertTrue(RoutineWakes.wakes.value.isEmpty())
        assertTrue(manager.get(task.id)!!.enabled)
    }

    @Test fun aLegacyAlarmWithNoTimeStillNeedsItsOwnReply() = runBlocking {
        app.chat.promptEnd = PromptEnd.PARTIAL
        val task = task()
        fire(task, at = null)
        val run = completion(task, scheduledForMs = null)
        assertFailureOrLegacy(run, "fixture new reply")
        assertFalse(manager.get(task.id)!!.enabled)
        assertEquals(task.label, RoutineWakes.wakeFor(dao.loadMessages(session).last { it.role == "user" }.id)?.label)
    }

    @Test fun timeoutStopsOnlyTheAcceptedSetupOrStreamInTest() = runBlocking {
        assumeTrue(testApp)
        for (stage in listOf(PromptEnd.WAIT_BEFORE_ROW, PromptEnd.WAIT_AFTER_ROW)) {
            app.chat.promptEnd = stage
            val res = verifiedPrompt(timeoutMs = 120L)
            assertTrue(res.timedOut)
            assertNull(res.responseText)
            assertFalse(app.chat.isStreaming.value)
        }
        assertEquals(2, app.chat.promptStops)
        assertEquals(1, RoutineWakes.wakes.value.size)
        assertNull(SessionAddenda.forPrompt(session))
    }

    @Test fun timeoutOfAnAlarmCannotStopAReplacementJobInTest() = runBlocking {
        assumeTrue(testApp)
        app.chat.promptEnd = PromptEnd.REPLACED_BEFORE_TIMEOUT
        val res = verifiedPrompt(timeoutMs = 120L)
        assertTrue(res.timedOut)
        assertNull(res.responseText)
        assertEquals(0, app.chat.promptStops)
        assertTrue(app.chat.replacementStillActive())
    }

    @Test fun cancellationWhileWaitingForReadinessDoesNotSendOrMarkAnythingInTest() = runBlocking {
        assumeTrue(testApp)
        app.chat.sessionLoaded.value = false
        val waiting = async { verifiedPrompt() }
        try {
            withTimeout(4000L) { app.chat.sessionLoaded.subscriptionCount.first { it > 0 } }
            waiting.cancelAndJoin()
        } finally {
            app.chat.sessionLoaded.value = true
            waiting.cancelAndJoin()
        }
        assertTrue(app.chat.prompts.isEmpty())
        assertEquals(0, app.chat.promptStops)
        assertTrue(RoutineWakes.wakes.value.isEmpty())
    }

    @Test fun cancellationOfAnAcceptedWaitStopsItsOwnPromptInTest() = runBlocking {
        assumeTrue(testApp)
        app.chat.promptEnd = PromptEnd.WAIT_AFTER_ROW
        val waiting = async { verifiedPrompt() }
        try {
            withTimeout(4000L) { app.chat.promptWaiting.await() }
        } finally {
            waiting.cancelAndJoin()
        }
        assertEquals(1, app.chat.promptStops)
        assertFalse(app.chat.isStreaming.value)
        assertEquals(1, RoutineWakes.wakes.value.size)
        assertNull(app.chat.verifiedHookText)
    }

    @Test fun framingIsCapturedForOnlyTheSavedAlarmAcrossPromptProfilesInTest() = runBlocking {
        assumeTrue(testApp)
        RoutineWakes.arm(app, session, "another pending routine")
        SessionAddenda.add(session, "fixture-session-note", "ordinary session context", turns = 2)
        val task = task()
        fire(task)
        assertTrue(completion(task).ok)
        val snapshot = requireNotNull(app.chat.capturedInput)
        assertTrue(app.chat.capturedFraming?.contains(task.label) == true)
        for (profile in Profile.entries) {
            val alarmPrompt = PromptProfiles.build(profile, snapshot).prompt
            assertTrue(alarmPrompt.contains(task.label))
            assertFalse(alarmPrompt.contains("another pending routine"))
            assertEquals(profile != Profile.LEAN, alarmPrompt.contains("ordinary session context"))
            assertFalse(PromptProfiles.build(profile, app.chat.freshPrompt()).prompt.contains(task.label))
        }
        assertTrue(SessionAddenda.forPrompt(session)?.contains("another pending routine") == true)
        RoutineWakes.claim(session, "legacy-turn")
        assertEquals("another pending routine", RoutineWakes.wakeFor("legacy-turn")?.label)
    }

    @Test fun provenanceOnlyNamesTheOwningJobAndSavedUserAnchorInTest() {
        assumeTrue(testApp)
        val receipt = HeadlessTurn.Receipt("fixture turn", strict = true)
        val alarm = TestRoutinePrompt(session, RoutineWakes.wake("owned fixture", dueAt), receipt)
        app.goalSession = session
        val previous = dao.loadMessages(session).first()
        val draftContext = Provenance.Session("__new__fixture").also { it.turns = { 4 } }
        val scoped = draftContext + alarm.provenance(app, draftContext)
        val unscoped = Provenance.Session(session) + EmptyCoroutineContext
        fun input(id: String) = LLMMessage(role = LLMMessage.Role.USER, content = "fixture", dbMessageId = id)
        fun run(context: kotlin.coroutines.CoroutineContext, vararg messages: LLMMessage) =
            Provenance.fields(context, null, messages.toList()).run
        val toolResult = LLMMessage(role = LLMMessage.Role.USER, content = "", contentParts = listOf(
            AgentContentPart.ToolResult("tool-1", "fixture_tool", "fixture result", false),
        ))
        Provenance.arm(session, Provenance.RUN_HUB) // belongs to someone else
        receipt.start()
        assertEquals(Provenance.RUN_HUB, run(scoped, input(previous.id)))
        val row = dao.message(session, "user", "alarm")
        receipt.saved(row.id)
        alarm.markSaved(app, row)
        assertEquals(Provenance.RUN_GOAL, run(scoped, input(row.id), toolResult))
        assertEquals(4, Provenance.fields(scoped, null, listOf(input(row.id))).turn)
        assertEquals(Provenance.RUN_HUB, run(unscoped, input(row.id)))
        assertEquals(Provenance.RUN_HUB, run(scoped, input(row.id), input("another anchor")))
        receipt.jobEnded(true)
        assertEquals(Provenance.RUN_HUB, run(scoped, input(row.id)))
        assertEquals(Provenance.RUN_HUB, Provenance.runOf(session))
    }

    @Test fun hubPersistentCallsDoNotAcquireAnAlarmWake() = runBlocking {
        val res = HeadlessChatRunner.prompt(app, session, "other device prompt", wait = true, timeoutMs = 1000L, persistentTurn = "hub-fixture")
        assertEquals("Completed", res.status)
        assertEquals("fixture new reply", res.responseText)
        assertTrue(RoutineWakes.wakes.value.isEmpty())
        assertNull(app.chat.capturedFraming)
    }

    @Test fun collidingRoutineIdsKeepOwnNoticesAndReplaceOnlyTheirOwnSlotInTest() = runBlocking {
        assumeTrue(testApp)
        val first = task().copy(id = "f52a029b-1767-41fb-9e95-bebf7c438c74")
        val otherSession = app.chatRepository.createSession("fixture-model", null).id
        val second = task().copy(id = "f8c88b64-198b-4a20-8442-939d21f76f82",
            targetMode = ScheduledTargetMode.AppendToSession(otherSession))
        val code = first.id.hashCode() and Int.MAX_VALUE
        assertEquals(code, second.id.hashCode() and Int.MAX_VALUE)
        fire(first)
        assertTrue(completion(first).ok)
        fire(second)
        assertTrue(completion(second, expectedSession = otherSession).ok)
        val active = app.notifications.active
        assertEquals(2, active.size)
        val firstKey = "tama-routine:${first.id}" to code
        val secondKey = "tama-routine:${second.id}" to code
        val firstNotice = active.getValue(firstKey)
        val secondNotice = active.getValue(secondKey)
        assertEquals(Uri.parse("minis://session/$session"), firstNotice.contentIntent?.intent?.data)
        assertEquals(Uri.parse("minis://session/$otherSession"), secondNotice.contentIntent?.intent?.data)

        assertEquals(session, ScheduledAgentRunner.run(app, first))
        val rerun = withTimeout(4000L) { app.notifications.posted.receive() }
        assertEquals(2, active.size)
        assertTrue(active[firstKey] === rerun && rerun !== firstNotice)
        assertTrue(active[secondKey] === secondNotice)
        val beforeDenied = manager.get(first.id)!!.runHistory
        assertEquals(listOf(null, dueAt), beforeDenied.map { it.scheduledForMs })
        assertEquals(otherSession, manager.get(second.id)!!.runHistory.single().sessionId)

        app.notifications.denyPosting = true
        assertEquals(session, ScheduledAgentRunner.run(app, first))
        assertTrue(app.notifications.posted.tryReceive().isFailure)
        assertTrue(active[firstKey] === rerun && active[secondKey] === secondNotice)
        val history = manager.get(first.id)!!.runHistory
        assertEquals(3, history.size)
        assertEquals(beforeDenied, history.drop(1))
        assertEquals(session, history.first().sessionId)
        assertTrue(history.first().ok)
    }

    @Test fun normalRoutineUsesLegacyNoticeSlot() = runBlocking {
        assumeTrue(!testApp)
        val task = task()
        fire(task)
        assertTrue(completion(task).ok)
        assertEquals(setOf(null to (task.id.hashCode() and Int.MAX_VALUE)), app.notifications.active.keys)
    }

    private suspend fun verifiedPrompt(timeoutMs: Long = 4000L) = HeadlessChatRunner.prompt(
        app, session, "direct fixture alarm", wait = true, timeoutMs = timeoutMs,
        beforeDispatch = { check(Thread.currentThread().name == "routine-fixture-main") },
        alarmWake = RoutineWakes.wake("timeout fixture", dueAt),
    )

    private fun task(repeat: ScheduledRepeatMode = ScheduledRepeatMode.ONCE) = ScheduledTask(
        id = UUID.randomUUID().toString(), label = "Synthetic alarm", timeOfDayHour = 8,
        timeOfDayMinute = 0, prompt = "new routine prompt", createdAt = 1L,
        repeatMode = repeat, targetMode = ScheduledTargetMode.AppendToSession(session),
    )

    private fun fire(task: ScheduledTask, at: Long? = dueAt) {
        val store = manager.store()
        store.upsert(task)
        val intent = Intent(app, ScheduledTaskAlarmReceiver::class.java).apply {
            action = ScheduledTaskManager.ACTION_FIRE
            putExtra(ScheduledTaskManager.EXTRA_TASK_ID, task.id)
            if (at != null) {
                putExtra(ScheduledTaskManager.EXTRA_TRIGGER_AT_MS, at)
                if (testApp) {
                    data = RoutineAlarmIdentity.testData(task.id)
                    putExtra(ScheduledTaskManager.EXTRA_ARM_ID, store.deliveryFence().arm(task.id, at))
                }
            }
        }
        val receiver = ScheduledTaskAlarmReceiver()
        receiver.onReceive(app, intent)
        assertTrue("the receiver must release the broadcast before a reply", receiver.awaitFinish())
    }

    private suspend fun awaitNewSession(): String {
        withTimeout(4000L) { app.vmCreated.await() }
        return app.chatRepository.sessions.keys.single { it != session }
    }

    private suspend fun completion(
        task: ScheduledTask, scheduledForMs: Long? = dueAt, notice: String? = null,
        expectedSession: String = session,
    ): ScheduledRun {
        val notification = withTimeout(4000L) { app.notifications.posted.receive() }
        val run = manager.get(task.id)!!.runHistory.single()
        assertEquals(notice ?: run.preview, notification.preview)
        assertEquals(expectedSession, run.sessionId)
        if (notice == null) assertEquals(Uri.parse("minis://session/$expectedSession"), notification.contentIntent?.intent?.data)
        assertEquals(scheduledForMs, run.scheduledForMs)
        assertTrue(app.chatFor(expectedSession).retryAttempts.isEmpty())
        return run
    }

    private fun assertFailureOrLegacy(run: ScheduledRun, legacyPreview: String, stopped: Boolean = false) {
        if (testApp) {
            assertFalse("the occurrence incorrectly succeeded with ${run.preview}", run.ok)
            assertEquals(if (stopped) MinisApp.STOPPED else MinisApp.TASK_FAILED, run.preview)
        } else {
            assertTrue(run.ok)
            assertEquals(legacyPreview, run.preview)
        }
    }
}
