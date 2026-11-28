// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.scheduled

import ai.tama.pricing.ModelCostGuard
import ai.tama.router.AutoModelStore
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
import io.github.nanomuse.chat.RoutineWakes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ScheduledCostHandoffHostTest {
    private val testApp = BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
    private val app = MinisApp()
    private val manager = ScheduledTaskManager(app)
    private val dao = app.chatRepository.dao
    private val session = app.chatRepository.createSession("fixture-model", null).id.also { app.localSession = it }
    private val dueAt = System.currentTimeMillis() - 1000L

    @After fun cleanup() {
        ModelCostGuard.setAllowedForCurrentProcess(false)
        for (id in app.chatRepository.sessions.keys) HeadlessChatRunner.forget(id)
    }

    @Test fun revokeAndReenableDuringSessionLookupDoesNotReviveAnAlarmInTest() = runBlocking {
        ModelCostGuard.setAllowedForCurrentProcess(true)
        val original = task(repeat = ScheduledRepeatMode.DAILY)
        val gate = pauseSessionLookup()
        val intent = alarm(original, dueAt)
        val receiver = receive(intent)
        try {
            await(gate.entered)
            ModelCostGuard.setAllowedForCurrentProcess(false)
            ModelCostGuard.setAllowedForCurrentProcess(true)
        } finally {
            gate.release.complete(Unit)
        }
        finished(receiver)
        val run = result(original)
        assertEquals(dueAt, run.scheduledForMs)
        assertTrue(manager.get(original.id)!!.enabled)
        assertTrue(app.alarms.alarms.single().triggerAt > dueAt)
        assertPromptOutcome(run)
        assertEquals(!testApp, app.vmCreated.isCompleted)
        if (testApp) {
            finished(receive(intent))
            assertEquals(listOf(run), manager.get(original.id)!!.runHistory)
        }
    }

    @Test fun aNewOptInDuringSessionLookupDoesNotAuthorizeTheOldAlarmInTest() = runBlocking {
        ModelCostGuard.setAllowedForCurrentProcess(false)
        val original = task()
        val gate = pauseSessionLookup()
        val receiver = receive(alarm(original, dueAt))
        try {
            await(gate.entered)
            ModelCostGuard.setAllowedForCurrentProcess(true)
        } finally {
            gate.release.complete(Unit)
        }
        finished(receiver)
        assertPromptOutcome(result(original))
        assertFalse(manager.get(original.id)!!.enabled)
    }

    @Test fun automaticCostChangeDuringProviderReadinessBlocksPromptInTest() = runBlocking {
        AutoModelStore.setEnabled(app, true)
        AutoModelStore.setAllowUnverifiedAutomaticCost(app, true)
        app.chat.activeEntryId.value = null
        val original = task()
        val receiver = receive(alarm(original, dueAt))
        try {
            await(app.vmCreated)
            finished(receiver) // The broadcast is released while the chat is still waiting for its model.
            AutoModelStore.setAllowUnverifiedAutomaticCost(app, false)
            AutoModelStore.setAllowUnverifiedAutomaticCost(app, true)
        } finally {
            app.chat.activeEntryId.value = "fixture-entry"
        }
        val run = result(original)
        assertEquals(dueAt, run.scheduledForMs)
        assertPromptOutcome(run)
    }

    @Test fun costChangeDuringRetryReadinessDoesNotRewindTheChatInTest() = runBlocking {
        ModelCostGuard.setAllowedForCurrentProcess(true)
        val original = retryTask()
        val before = dao.loadMessages(session)
        app.chat.activeEntryId.value = null
        val receiver = receive(alarm(original, dueAt))
        try {
            await(app.vmCreated)
            finished(receiver)
            ModelCostGuard.setAllowedForCurrentProcess(false)
        } finally {
            app.chat.activeEntryId.value = "fixture-entry"
        }
        val run = result(original)
        assertEquals(dueAt, run.scheduledForMs)
        assertTrue(app.chat.prompts.isEmpty())
        assertTrue(RoutineWakes.wakes.value.isEmpty())
        if (testApp) {
            assertTrue(app.chat.retries.isEmpty())
            assertEquals(before, dao.loadMessages(session))
            assertBlocked(run)
        } else {
            assertEquals(before.first().id, app.chat.retries.single())
            assertEquals("fixture retry reply", run.preview)
            assertTrue(run.ok)
        }
    }

    @Test fun legacyAlarmWithoutTimeStillChecksModeChangesInTest() = runBlocking {
        val original = task()
        val gate = pauseSessionLookup()
        val receiver = receive(alarm(original, null))
        try {
            await(gate.entered)
            AutoModelStore.setEnabled(app, true)
        } finally {
            gate.release.complete(Unit)
        }
        finished(receiver)
        val run = result(original)
        assertNull(run.scheduledForMs)
        assertFalse(manager.get(original.id)!!.enabled)
        assertPromptOutcome(run)
    }

    @Test fun stableSettingsWithNoOptInStillReachTheExistingChatPath() = runBlocking {
        ModelCostGuard.setAllowedForCurrentProcess(false)
        val original = task(ScheduledTargetMode.NewSession)
        finished(receive(alarm(original, dueAt)))
        val run = result(original)
        assertTrue(run.ok)
        assertEquals(dueAt, run.scheduledForMs)
        assertEquals("fixture new reply", run.preview)
        val created = requireNotNull(run.sessionId)
        assertTrue(created != session)
        assertEquals(original.prompt, app.chatFor(created).prompts.single())
        assertTrue(app.chat.prompts.isEmpty())
        assertWake(original, created)
        assertEquals("scheduled", dao.sources[created])
        assertEquals(if (testApp) false else true, ModelCostGuard.permits())
    }

    @Test fun aStableAlarmRetryStillTargetsItsSelectedUserRow() = runBlocking {
        val original = retryTask()
        val anchor = (original.targetMode as ScheduledTargetMode.RerunMessage).messageId
        finished(receive(alarm(original, dueAt)))
        val run = result(original)
        assertTrue(run.ok)
        assertEquals(anchor, app.chat.retries.single())
        assertEquals("fixture retry reply", run.preview)
        assertEquals(dueAt, run.scheduledForMs)
    }

    @Test fun runNowStillReturnsWithoutWaitingAndUsesTheExistingManualPath() = runBlocking {
        val original = manager.create(task())
        app.chat.activeEntryId.value = null
        try {
            assertEquals(session, withTimeout(3000L) {
                ScheduledAgentRunner.run(app, original, waitForCompletion = false)
            })
            await(app.vmCreated)
            AutoModelStore.setEnabled(app, true)
        } finally {
            app.chat.activeEntryId.value = "fixture-entry"
        }
        val run = result(original)
        assertTrue(run.ok)
        assertNull(run.scheduledForMs)
        assertEquals(original.prompt, app.chat.prompts.single())
        assertTrue(manager.get(original.id)!!.enabled)
    }

    private fun assertPromptOutcome(run: ScheduledRun) {
        assertTrue(app.chat.retries.isEmpty())
        if (testApp) {
            assertTrue(app.chat.prompts.isEmpty())
            assertTrue(RoutineWakes.wakes.value.isEmpty())
            assertBlocked(run)
        } else {
            assertEquals("fixture prompt", app.chat.prompts.single())
            assertEquals("Fixture", RoutineWakes.wakeFor(dao.loadMessages(session).single { it.role == "user" }.id)?.label)
            assertEquals("fixture new reply", run.preview)
            assertTrue(run.ok)
        }
    }

    private fun assertWake(task: ScheduledTask, id: String) {
        val user = dao.loadMessages(id).single { it.role == "user" }
        assertEquals(task.label, RoutineWakes.wakeFor(user.id)?.label)
    }

    private fun assertBlocked(run: ScheduledRun) {
        assertEquals(MinisApp.BLOCKED_COST, run.preview)
        assertFalse(run.ok)
    }

    /** Observe the attempt only after markFired, by draining the fake notification. */
    private suspend fun result(task: ScheduledTask): ScheduledRun {
        val notification = withTimeout(4000L) { app.notifications.posted.receive() }
        val run = manager.get(task.id)!!.runHistory.single()
        assertEquals(run.preview, notification.preview)
        return run
    }

    private class LookupGate {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
    }

    private fun pauseSessionLookup() = LookupGate().also { gate ->
        app.chatRepository.beforeLookup = {
            gate.entered.complete(Unit)
            gate.release.await()
        }
    }

    private suspend fun await(signal: CompletableDeferred<Unit>) = withTimeout(3000L) { signal.await() }
    private fun finished(receiver: ScheduledTaskAlarmReceiver) {
        assertTrue("receiver should finish without waiting on the chat", receiver.awaitFinish())
    }

    private fun receive(intent: Intent) = ScheduledTaskAlarmReceiver().also { it.onReceive(app, intent) }

    private fun alarm(task: ScheduledTask, at: Long?): Intent {
        val store = manager.store()
        store.upsert(task)
        return Intent(app, ScheduledTaskAlarmReceiver::class.java).apply {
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
    }

    private fun retryTask(): ScheduledTask {
        dao.message(session, "user", "fixture retry anchor")
        dao.message(session, "assistant", "fixture old reply")
        return task(ScheduledTargetMode.RerunMessage(session, dao.loadMessages(session).first().id))
    }

    private fun task(
        target: ScheduledTargetMode = ScheduledTargetMode.AppendToSession(session),
        repeat: ScheduledRepeatMode = ScheduledRepeatMode.ONCE,
    ) = ScheduledTask(
        id = UUID.randomUUID().toString(), label = "Fixture", timeOfDayHour = 8,
        timeOfDayMinute = 0, prompt = "fixture prompt", createdAt = 1L,
        repeatMode = repeat, targetMode = target,
    )
}
