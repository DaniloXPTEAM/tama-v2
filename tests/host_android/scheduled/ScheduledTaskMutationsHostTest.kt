// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.scheduled

import com.openminis.app.BuildConfig
import com.openminis.app.scheduled.ScheduledRepeatMode
import com.openminis.app.scheduled.ScheduledRun
import com.openminis.app.scheduled.ScheduledTask
import com.openminis.app.scheduled.ScheduledTaskManager
import java.lang.management.ManagementFactory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.locks.LockSupport
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ScheduledTaskMutationsHostTest {
    private val testApp = BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"

    @Test fun savingAnOldEditorSnapshotKeepsTheLatestRunInTest() {
        val f = ScheduledHostContext()
        val original = f.manager().create(task("routine"))
        f.manager().markFired(original.id, "first-chat", "first result")
        // The real editor carries an old lastResult* snapshot and builds a
        // ScheduledTask without runHistory.
        val edited = f.manager().get(original.id)!!.copy(
            label = "Renamed", prompt = "New prompt", timeOfDayHour = 16, runHistory = emptyList(),
        )
        f.manager().markFired(original.id, "second-chat", "second result", ok = false, scheduledForMs = 1234)
        val live = f.manager().get(original.id)!!
        val returned = f.manager().update(edited)
        val saved = f.manager().get(original.id)!!

        assertEquals(edited.label, saved.label)
        assertEquals(edited.prompt, saved.prompt)
        assertEquals(16, saved.timeOfDayHour)
        val expectedRunState = if (testApp) live else edited
        assertEquals(expectedRunState.runHistory, saved.runHistory)
        assertEquals(expectedRunState.lastFiredAt, saved.lastFiredAt)
        assertEquals(expectedRunState.lastResultSessionId, saved.lastResultSessionId)
        assertEquals(expectedRunState.lastResultPreview, saved.lastResultPreview)
        assertEquals(saved, returned)
    }

    @Test fun aCompletionOverlappingDeleteCannotPutTheRowBack() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        f.manager().create(task("removed"))
        f.manager().create(task("kept"))

        overlap(f,
            first = { f.manager().markFired("removed", "late-chat", "late result") },
            second = { f.manager().delete("removed") },
        )

        assertNull("The user deleted this routine", f.manager().get("removed"))
        assertEquals(listOf("kept"), f.manager().list().map { it.id })
        assertEquals(setOf("kept"), f.armedIds())
    }

    @Test fun aCompletionOverlappingDisableKeepsTheResultButDoesNotEnableTheRoutine() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        f.manager().create(task("paused"))

        overlap(f,
            first = { f.manager().markFired("paused", "last-chat", "finished") },
            second = { f.manager().setEnabled("paused", false) },
        )

        val saved = f.manager().get("paused")!!
        assertFalse("The result must not undo a user's disable", saved.enabled)
        assertEquals("last-chat", saved.runHistory.single().sessionId)
        assertEquals(emptySet<String>(), f.armedIds())
    }

    @Test fun aCompletionOverlappingAnEditKeepsBothTheNewScheduleAndTheResult() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        val original = f.manager().create(task("edited"))
        val edit = original.copy(timeOfDayHour = 17, additionalTimes = listOf(20 to 0), prompt = "edited prompt")

        overlap(f,
            first = { f.manager().markFired("edited", "our-chat", "finished") },
            second = { f.manager().update(edit) },
        )

        val saved = f.manager().get("edited")!!
        assertEquals(edit.prompt, saved.prompt)
        assertEquals(edit.timesOfDay, saved.timesOfDay)
        assertEquals("our-chat", saved.runHistory.single().sessionId)
        assertEquals(setOf("edited"), f.armedIds())
    }

    @Test fun twoCompletionsKeepBothNewEntriesAndTheHistoryLimit() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        val prior = List(ScheduledTask.MAX_RUN_HISTORY - 1) { i ->
            ScheduledRun(100L - i, "historic-$i", null, ok = true)
        }
        f.manager().create(task("routine").copy(runHistory = prior))

        overlap(f,
            first = { f.manager().markFired("routine", "run-a", "first result", scheduledForMs = 111) },
            second = { f.manager().markFired("routine", "run-b", "second result", ok = false, scheduledForMs = 222) },
        )

        val saved = f.manager().get("routine")!!
        assertEquals(ScheduledTask.MAX_RUN_HISTORY, saved.runHistory.size)
        assertEquals(listOf("run-b", "run-a"), saved.runHistory.take(2).map { it.sessionId })
        assertEquals(listOf(222L, 111L), saved.runHistory.take(2).map { it.scheduledForMs })
        assertEquals(prior.dropLast(1), saved.runHistory.drop(2))
        assertFalse(saved.runHistory.first().ok)
        assertEquals("run-b", saved.lastResultSessionId)
    }

    @Test fun twoCreatesWithDifferentIdsPersistBothRows() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()

        overlap(f,
            first = { f.manager().create(task("first")) },
            second = { f.manager().create(task("second")) },
        )

        assertEquals(setOf("first", "second"), f.manager().list().map { it.id }.toSet())
        assertEquals(setOf("first", "second"), f.armedIds())
    }

    @Test fun rearmingAllCannotBringBackTheAlarmForADeletedRoutine() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        f.manager().create(task("removed"))
        f.manager().create(task("kept"))

        overlap(f,
            first = { f.manager().rescheduleAll() },
            second = { f.manager().delete("removed") },
        )

        assertNull(f.manager().get("removed"))
        assertEquals(setOf("kept"), f.armedIds())
    }

    @Test fun finishingAOnceRoutineDisablesItWithoutDiscardingAnOverlappingRecord() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        f.manager().create(task("once").copy(repeatMode = ScheduledRepeatMode.ONCE))

        overlap(f,
            first = { f.manager().rescheduleNext("once") },
            second = { f.manager().markFired("once", "once-chat", "finished") },
        )

        val saved = f.manager().get("once")!!
        assertFalse(saved.enabled)
        assertEquals("once-chat", saved.runHistory.single().sessionId)
    }

    @Test fun normalAlarmCallsAndInexactFallbackStillWorkUnderBothIdentities() {
        val f = ScheduledHostContext()
        val t = task("one").copy(enabled = false)
        f.manager().create(t)
        assertTrue(f.armedIds().isEmpty())
        f.manager().setEnabled(t.id, true)
        val exact = f.alarms.alarms.single()
        assertTrue(exact.exact)
        assertEquals(ScheduledTaskManager.ACTION_FIRE, exact.intent.action)
        assertEquals(t.id, exact.intent.getStringExtra(ScheduledTaskManager.EXTRA_TASK_ID))
        assertEquals(exact.triggerAt, exact.intent.getLongExtra(ScheduledTaskManager.EXTRA_TRIGGER_AT_MS, 0))

        f.alarms.denyExact = true
        f.manager().update(t.copy(enabled = true, timeOfDayMinute = 45))
        assertFalse(f.alarms.alarms.single().exact)
        assertEquals(setOf(t.id), f.armedIds())
        f.manager().setEnabled(t.id, false)
        assertTrue(f.armedIds().isEmpty())
        assertFalse(f.manager().get(t.id)!!.enabled)
    }

    private fun task(id: String) = ScheduledTask(
        id = id, label = "Routine $id", timeOfDayHour = 9, timeOfDayMinute = 30,
        repeatMode = ScheduledRepeatMode.DAILY, prompt = "fixture only", createdAt = 1,
    )

    /**
     * Freeze the first mutation after its initial preference read. Let the
     * competitor finish (legacy) or reach that thread's monitor (serialized)
     * before releasing it. No assumption about scheduler timing or sleep.
     */
    @Suppress("DEPRECATION") // Thread.id also works with Java 17.
    private fun overlap(f: ScheduledHostContext, first: () -> Unit, second: () -> Unit) {
        val snapshot = CountDownLatch(1)
        val release = CountDownLatch(1)
        val a = Worker("routine-first") {
            f.prefs.afterRead.set {
                snapshot.countDown()
                check(release.await(15, SECONDS)) { "Snapshot was not released" }
            }
            first()
        }
        var b: Worker? = null
        try {
            assertTrue("First writer got its snapshot", snapshot.await(5, SECONDS))
            val next = Worker("routine-second", second).also { b = it }
            val mx = ManagementFactory.getThreadMXBean()
            val until = System.nanoTime() + SECONDS.toNanos(5)
            while (!next.result.isDone && mx.getThreadInfo(next.thread.id)?.lockOwnerId != a.thread.id) {
                check(System.nanoTime() < until) { "Second writer neither finished nor reached the write monitor" }
                LockSupport.parkNanos(1_000_000)
            }
        } finally {
            release.countDown()
            a.result.get(5, SECONDS)
            b?.result?.get(5, SECONDS)
        }
    }

    private class Worker(name: String, operation: () -> Unit) {
        val result = FutureTask(operation, Unit)
        val thread = thread(name = name, isDaemon = true) { result.run() }
    }
}
