// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.scheduled

import android.content.Intent
import com.openminis.app.BuildConfig
import com.openminis.app.MinisApp
import com.openminis.app.debug.HeadlessChatRunner
import com.openminis.app.scheduled.ScheduledAgentRunner
import com.openminis.app.scheduled.ScheduledRepeatMode
import com.openminis.app.scheduled.ScheduledRun
import com.openminis.app.scheduled.ScheduledTargetMode
import com.openminis.app.scheduled.ScheduledTask
import com.openminis.app.scheduled.ScheduledTaskAlarmReceiver
import com.openminis.app.scheduled.ScheduledTaskManager
import com.openminis.app.ui.chat.ChatViewModel.RetryEnd
import io.github.nanomuse.chat.RoutineWakes
import java.util.UUID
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

/** Real receiver/worker/runners; the VM and the stops/terminal writes it reports are scripted. */
class ScheduledRetryOutcomeHostTest {
    private val testApp = BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
    private val app = MinisApp()
    private val manager = ScheduledTaskManager(app)
    private val dao = app.chatRepository.dao
    private val session = app.chatRepository.createSession("fixture-model", null).id.also { app.localSession = it }
    private val dueAt = System.currentTimeMillis() - 1000L
    private val anchor: String
    private val oldHistory = "fixture reply before the anchor"
    private val oldRetryAnswer = "fixture answer from the previous retry"

    init {
        dao.message(session, "user", "earlier turn")
        dao.message(session, "assistant", oldHistory)
        dao.message(session, "user", "selected retry anchor")
        anchor = dao.loadMessages(session).last().id
        dao.message(session, "assistant", oldRetryAnswer)
    }

    @After fun clearRunner() { HeadlessChatRunner.forget(session) }

    @Test fun hiddenAnchorDoesNotBorrowTheLastAnswerInTest() = runBlocking {
        val before = dao.loadMessages(session)
        app.chat.hiddenRetryAnchor = anchor
        val task = task()
        fire(task)
        val run = completion(task)
        assertEquals(listOf(anchor), app.chat.retryAttempts.toList())
        assertTrue(app.chat.retries.isEmpty())
        assertEquals(before, dao.loadMessages(session))
        assertFailedOrLegacy(run, oldRetryAnswer)
        assertFalse(manager.get(task.id)!!.enabled)
    }

    @Test fun aRefusedLocalEditIsNotASuccessInTest() = runBlocking {
        val before = dao.loadMessages(session)
        app.chat.localEditRetryAnchor = anchor
        val task = task()
        fire(task)
        val run = completion(task)
        assertTrue(app.chat.retries.isEmpty())
        assertEquals(before, dao.loadMessages(session))
        assertFailedOrLegacy(run, oldRetryAnswer)
    }

    @Test fun aBusyChatCannotDonateItsAnswerToTheRetryInTest() = runBlocking {
        val before = dao.loadMessages(session)
        val task = task(ScheduledRepeatMode.DAILY)
        app.chat.isStreaming.value = true
        // A wake already pending in the session was not armed by this retry.
        RoutineWakes.arm(app, session, "other turn")
        fire(task)
        try {
            withTimeout(4000L) { app.chat.retryRefused.await() }
        } finally {
            withContext(Dispatchers.Main) {
                dao.message(session, "assistant", "answer from the busy chat")
                app.chat.isStreaming.value = false
            }
        }
        val run = completion(task)
        assertEquals(before, dao.loadMessages(session).dropLast(1))
        assertTrue(app.chat.retries.isEmpty())
        RoutineWakes.claim(session, "other-user-row")
        assertEquals("other turn", RoutineWakes.wakeFor("other-user-row")?.label)
        assertFailedOrLegacy(run, "answer from the busy chat")
        assertTrue(manager.get(task.id)!!.enabled)
        assertTrue(app.alarms.alarms.single().triggerAt > dueAt)
    }

    @Test fun acceptedRetryWithoutATerminalReplyDoesNotBorrowAnOlderTurnInTest() = runBlocking {
        val before = dao.loadMessages(session)
        app.chat.retryEnd = RetryEnd.NO_REPLY
        val task = task()
        fire(task)
        val run = completion(task)
        assertEquals(listOf(anchor), app.chat.retries.toList())
        // The original user row survived the retry: it was not sent as a new prompt.
        assertEquals(before.dropLast(1), dao.loadMessages(session))
        assertFailedOrLegacy(run, oldHistory)
    }

    @Test fun aLengthLimitedReplyDoesNotMakeAnAlarmRetrySuccessfulInTest() = runBlocking {
        app.chat.retryEnd = RetryEnd.LENGTH_LIMIT
        val task = task()
        fire(task)
        val run = completion(task)
        assertEquals(listOf(anchor), app.chat.retries.toList())
        assertFailedOrLegacy(run, "fixture retry reply")
    }

    @Test fun aLaterCompletedTurnDoesNotReplaceTheRetryOwnReplyInTest() = runBlocking {
        app.chat.retryEnd = RetryEnd.OWN_THEN_OTHER
        val task = task()
        fire(task)
        val run = completion(task)
        assertEquals(listOf(anchor), app.chat.retries.toList())
        assertTrue(run.ok)
        assertEquals(if (testApp) "fixture retry reply" else "different reply", run.preview)
    }

    @Test fun aStoppedRetryDoesNotReportTheReplacementTurnInTest() = runBlocking {
        app.chat.retryEnd = RetryEnd.WAIT_FOR_STOP
        val task = task()
        fire(task)
        try {
            withTimeout(4000L) { app.chat.retryWaiting.await() }
            assertTrue(manager.get(task.id)!!.runHistory.isEmpty())
        } finally {
            withContext(Dispatchers.Main) { app.chat.stopRetryAndFinishDifferentTurn() }
        }
        val run = completion(task)
        assertFailedOrLegacy(run, "different reply", stopped = true)
        assertEquals(listOf(anchor), app.chat.retries.toList())
    }

    @Test fun manualRunNowDoesNotSwitchToTheAlarmRetryPath() = runBlocking {
        app.chat.hiddenRetryAnchor = anchor
        val task = task()
        manager.store().upsert(task)
        assertEquals(session, ScheduledAgentRunner.run(app, task, waitForCompletion = false))
        val run = completion(task, fromAlarm = false)
        assertTrue(run.ok)
        assertEquals(oldRetryAnswer, run.preview) // contrast, not proof of manual retry success
        assertTrue(app.chat.retries.isEmpty())
        assertNull(run.scheduledForMs)
        assertTrue(manager.get(task.id)!!.enabled)
    }

    @Test fun aChangedStoredAnchorIsNotRewoundAfterAdmission() = runBlocking {
        assumeTrue(testApp)
        val edited = dao.loadMessages(session).map { row ->
            if (row.id == anchor) row.copy(partsJson = """[{"type":"text","value":"edited"}]""") else row
        }
        app.chat.beforeRoutineSetup = { dao.messages[session] = edited }
        val task = task()
        fire(task)
        val run = completion(task)
        assertEquals(listOf(anchor), app.chat.retryAttempts.toList())
        assertTrue(app.chat.retries.isEmpty())
        assertEquals(edited, dao.loadMessages(session))
        assertFailedOrLegacy(run, oldRetryAnswer)
    }

    @Test fun timeoutOnlyStopsTheReplayChild() = runBlocking {
        assumeTrue(testApp)
        app.chat.retryEnd = RetryEnd.WAIT_FOR_STOP
        assertVerifiedTimeout()
        assertEquals(1, app.chat.timeoutStops)
        assertFalse(app.chat.isStreaming.value)
    }

    @Test fun lateTimeoutDoesNotStopAReplacementJob() = runBlocking {
        assumeTrue(testApp)
        app.chat.retryEnd = RetryEnd.REPLACED_BEFORE_TIMEOUT
        try {
            assertVerifiedTimeout()
            assertEquals(0, app.chat.timeoutStops)
            assertTrue(app.chat.isStreaming.value)
        } finally {
            withContext(Dispatchers.Main) { app.chat.stopRetryAndFinishDifferentTurn() }
        }
    }

    private suspend fun assertVerifiedTimeout() {
        val cost = checkNotNull(TestRoutineCostHandoff.capture(fromAlarm = true))
        val reply = withTimeout(4000L) {
            HeadlessChatRunner.retry(
                app, session, anchor, wait = true, timeoutMs = 75L,
                beforeDispatch = cost::requireCurrent, verifyAlarmRetry = true,
            )
        }
        assertEquals("Timeout", reply.status)
        assertTrue(reply.timedOut)
        assertNull(reply.responseText)
        assertEquals(listOf(anchor), app.chat.retries.toList())
    }

    private fun task(repeat: ScheduledRepeatMode = ScheduledRepeatMode.ONCE) = ScheduledTask(
        id = UUID.randomUUID().toString(), label = "Fixture retry", timeOfDayHour = 8,
        timeOfDayMinute = 0, prompt = "must not be sent", createdAt = 1L,
        repeatMode = repeat, targetMode = ScheduledTargetMode.RerunMessage(session, anchor),
    )

    private fun fire(task: ScheduledTask) {
        val store = manager.store()
        store.upsert(task)
        val intent = Intent(app, ScheduledTaskAlarmReceiver::class.java).apply {
            action = ScheduledTaskManager.ACTION_FIRE
            putExtra(ScheduledTaskManager.EXTRA_TASK_ID, task.id)
            putExtra(ScheduledTaskManager.EXTRA_TRIGGER_AT_MS, dueAt)
            if (testApp) {
                data = RoutineAlarmIdentity.testData(task.id)
                putExtra(ScheduledTaskManager.EXTRA_ARM_ID, store.deliveryFence().arm(task.id, dueAt))
            }
        }
        val receiver = ScheduledTaskAlarmReceiver()
        receiver.onReceive(app, intent)
        assertTrue("the receiver must release the broadcast before terminal chat results", receiver.awaitFinish())
    }

    private suspend fun completion(task: ScheduledTask, fromAlarm: Boolean = true): ScheduledRun {
        val notification = withTimeout(4000L) { app.notifications.posted.receive() }
        val run = manager.get(task.id)!!.runHistory.single()
        assertEquals(run.preview, notification.preview)
        assertEquals(session, run.sessionId)
        assertEquals(dueAt.takeIf { fromAlarm }, run.scheduledForMs)
        assertTrue(app.chat.prompts.isEmpty())
        assertEquals(!(fromAlarm && testApp), task.id in app.feedNoticeChecks)
        return run
    }

    private fun assertFailedOrLegacy(run: ScheduledRun, legacyPreview: String, stopped: Boolean = false) {
        if (testApp) {
            assertFalse("the occurrence incorrectly succeeded with ${run.preview}", run.ok)
            assertEquals(if (stopped) MinisApp.STOPPED else MinisApp.TASK_FAILED, run.preview)
        } else {
            assertTrue(run.ok)
            assertEquals(legacyPreview, run.preview)
        }
    }
}
