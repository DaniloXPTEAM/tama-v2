// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.scheduled

import android.app.AlarmManager
import android.content.Intent
import com.openminis.app.BuildConfig
import com.openminis.app.scheduled.ScheduledRepeatMode
import com.openminis.app.scheduled.ScheduledTask
import com.openminis.app.scheduled.ScheduledTaskAlarmReceiver
import com.openminis.app.scheduled.ScheduledTaskManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Runs the real receiver and manager, but counts only handoffs to a fake runner. */
class ScheduledAlarmDeliveryHostTest {
    private val testApp = BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"

    @Test fun duplicateDeliveriesDoNotStartTwoRunsInTest() {
        val f = ScheduledHostContext()
        val task = task("daily")
        f.manager().store().upsert(task)
        val trigger = System.currentTimeMillis() - 1_000L
        val first = f.receive(legacyIntent(f, task.id, trigger))
        val second = f.receive(legacyIntent(f, task.id, trigger))
        finished(first)
        finished(second)

        assertEquals(if (testApp) 1 else 2, f.dispatches.size)
        assertFalse(f.dispatches.first().waited)
        assertEquals(trigger, f.dispatches.first().triggerAtMs)
        assertEquals(setOf(task.id), f.armedIds())
    }

    @Test fun aQueuedLegacyBroadcastCannotRunTheEditedRoutineInTest() {
        val f = ScheduledHostContext()
        val previous = task("edit")
        f.manager().store().upsert(previous)
        val oldDelivery = legacyIntent(f, previous.id, System.currentTimeMillis() - 1_000L)
        val edited = f.manager().update(previous.copy(prompt = "new prompt", timeOfDayHour = 16))
        val newAlarm = f.alarms.alarms.single()

        finished(f.receive(oldDelivery))

        if (testApp) {
            assertTrue(f.dispatches.isEmpty())
            assertSame(newAlarm, f.alarms.alarms.single())
        } else {
            assertEquals(edited, f.dispatches.single().task)
        }
    }

    @Test fun anEarlyBroadcastDoesNotConsumeTheCurrentAlarmInTest() {
        val f = ScheduledHostContext()
        val task = f.manager().create(task("not-due"))
        val armed = f.alarms.alarms.single()
        assertTrue(armed.triggerAt > System.currentTimeMillis())

        finished(f.receive(armed.intent))

        assertEquals(if (testApp) 0 else 1, f.dispatches.size)
        assertTrue(f.manager().get(task.id)!!.enabled)
        if (testApp) assertSame(armed, f.alarms.alarms.single())
    }

    @Test fun anUntouchedLegacyOnceWithoutTimestampStillHandsOff() {
        val f = ScheduledHostContext()
        val task = task("legacy-once").copy(repeatMode = ScheduledRepeatMode.ONCE, startDateMs = null)
        f.manager().store().upsert(task)
        finished(f.receive(legacyIntent(f, task.id, null)))
        assertFalse(f.manager().get(task.id)!!.enabled)
        assertEquals(task, f.dispatches.single().task)
        assertNull(f.dispatches.single().triggerAtMs)
        assertFalse(f.dispatches.single().waited)
    }

    @Test fun aDueManagedDeliveryCommitsBeforeHandoffAndCannotReplay() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        val task = task("due").copy(repeatMode = ScheduledRepeatMode.ONCE, startDateMs = null)
        val dueAt = System.currentTimeMillis() - 1_000L
        val intent = managedDueIntent(f, task, dueAt)
        val first = f.receive(intent)
        val second = f.receive(intent)
        finished(first)
        finished(second)

        val call = f.dispatches.single()
        assertEquals(1, call.priorCommits)
        assertEquals(1, f.prefs.commits.get())
        assertEquals(dueAt, call.triggerAtMs)
        assertEquals(task, call.task)
        assertFalse(call.waited)
        assertFalse(f.manager().get(task.id)!!.enabled)
    }

    @Test fun editAtTheSameTimeInvalidatesTheOldReceiptAndCurrentFireSkipsTheConsumedSlot() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        val old = f.manager().create(task("same-time").copy(additionalTimes = listOf(18 to 0)))
        val before = f.alarms.alarms.single()
        val oldArmId = before.armId()
        val edited = f.manager().update(old.copy(prompt = "edited"))
        val live = f.alarms.alarms.single()
        assertEquals(before.triggerAt, live.triggerAt)
        assertNotEquals(oldArmId, live.armId())
        val at = live.triggerAt

        assertNull(f.manager().claimAlarm(old.id, at, oldArmId, nowMs = at))
        assertNull(f.manager().claimAlarm(old.id, at - 1, live.armId(), nowMs = at))
        assertSame(live, f.alarms.alarms.single())
        assertEquals(edited, f.manager().claimAlarm(old.id, at, live.armId(), nowMs = at))
        val next = f.alarms.alarms.single()
        assertTrue(next.triggerAt > at)
        assertEquals(edited.nextTriggerMs(at + 1), next.triggerAt)
        assertNull(f.manager().claimAlarm(old.id, at, live.armId(), nowMs = at))
        assertSame(next, f.alarms.alarms.single())
    }

    @Test fun pauseDeleteAndRecreateDoNotMakeAnOldReceiptCurrentAgain() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        val task = f.manager().create(task("reuse"))
        val alarm = f.alarms.alarms.single()
        val oldId = alarm.armId()
        val at = alarm.triggerAt

        f.manager().setEnabled(task.id, false)
        assertNull(f.manager().claimAlarm(task.id, at, oldId, nowMs = at))
        f.manager().delete(task.id)
        assertNull(f.manager().claimAlarm(task.id, at, oldId, nowMs = at))
        f.manager().create(task)
        val live = f.alarms.alarms.single()
        assertEquals(at, live.triggerAt)
        assertNull(f.manager().claimAlarm(task.id, at, oldId, nowMs = at))
        assertSame(live, f.alarms.alarms.single())
        assertEquals(0, f.prefs.commits.get())
    }

    @Test fun aFailedReceiptCommitDoesNotCallTheRunner() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        val task = task("io-failure")
        val intent = managedDueIntent(f, task, System.currentTimeMillis() - 1_000L)
        f.prefs.allowCommit = false

        finished(f.receive(intent))
        assertEquals(1, f.prefs.commits.get())
        assertTrue(f.dispatches.isEmpty())
        assertTrue(f.alarms.alarms.isEmpty())
    }

    @Test fun inconsistentRoutineDataDoesNotStartAnAsyncHandoff() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        val intent = managedDueIntent(f, task("target"), System.currentTimeMillis() - 1_000L)
        intent.data = RoutineAlarmIdentity.testData("another-id")
        assertFalse(f.receive(intent).awaitFinish())
        assertEquals(0, f.prefs.commits.get())
        assertTrue(f.dispatches.isEmpty())
    }

    private fun AlarmManager.Armed.armId() = requireNotNull(intent.getStringExtra(ScheduledTaskManager.EXTRA_ARM_ID))

    private fun managedDueIntent(f: ScheduledHostContext, task: ScheduledTask, dueAt: Long): Intent {
        // Seed the same row and receipt a real alarm would carry at this past
        // instant. This tests receiver routing without sleeping for a timer.
        val store = f.manager().store()
        store.upsert(task)
        val armId = store.deliveryFence().arm(task.id, dueAt)
        return legacyIntent(f, task.id, dueAt).apply {
            data = RoutineAlarmIdentity.testData(task.id)
            putExtra(ScheduledTaskManager.EXTRA_ARM_ID, armId)
        }
    }

    private fun ScheduledHostContext.receive(intent: Intent) = ScheduledTaskAlarmReceiver().also { it.onReceive(this, intent) }

    private fun finished(receiver: ScheduledTaskAlarmReceiver) {
        assertTrue("The receiver must finish its async handoff", receiver.awaitFinish())
    }

    private fun legacyIntent(f: ScheduledHostContext, id: String, triggerAt: Long?) =
        Intent(f, ScheduledTaskAlarmReceiver::class.java).apply {
            action = ScheduledTaskManager.ACTION_FIRE
            putExtra(ScheduledTaskManager.EXTRA_TASK_ID, id)
            if (triggerAt != null) putExtra(ScheduledTaskManager.EXTRA_TRIGGER_AT_MS, triggerAt)
        }

    private fun task(id: String) = ScheduledTask(
        id = id, label = "Fixture", timeOfDayHour = 8, timeOfDayMinute = 0,
        repeatMode = ScheduledRepeatMode.DAILY, prompt = "fixture only", createdAt = 1,
        startDateMs = System.currentTimeMillis() + 2 * 86_400_000L,
    )
}
