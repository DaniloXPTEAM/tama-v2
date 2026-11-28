// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.scheduled

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Intent
import com.openminis.app.BuildConfig
import com.openminis.app.scheduled.ScheduledRepeatMode
import com.openminis.app.scheduled.ScheduledTask
import com.openminis.app.scheduled.ScheduledTaskAlarmReceiver
import com.openminis.app.scheduled.ScheduledTaskManager
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The real manager calls a model of broadcast token matching, not Android's alarm service. */
class ScheduledAlarmIdentityHostTest {
    private val testApp = BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
    private val start = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, 2)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test fun differentUuidsWithTheSameLegacyCodeHaveSeparateAlarmsInTest() {
        val f = ScheduledHostContext()
        assertNotEquals(First, Second)
        assertEquals(legacyCode(First), legacyCode(Second))
        f.manager().create(task(First, hour = 8))
        f.manager().create(task(Second, hour = 12))

        assertEquals(setOf(First, Second), f.manager().list().map { it.id }.toSet())
        if (testApp) {
            assertEquals(setOf(First, Second), f.armedIds())
            assertEquals(2, f.alarms.alarms.size)
            val left = f.armed(First)
            val right = f.armed(Second)
            assertNotEquals(left.triggerAt, right.triggerAt)
            assertNotNull(left.intent.data)
            assertNotNull(right.intent.data)
            assertNotEquals(left.intent.data, right.intent.data)
        } else {
            assertEquals(setOf(Second), f.armedIds())
            assertNull(f.alarms.alarms.single().intent.data)
        }
    }

    @Test fun disablingAndDeletingOneRoutineLeavesTheCollidingPeerArmed() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        f.manager().create(task(First))
        f.manager().create(task(Second))
        val peer = f.armed(Second)

        f.manager().setEnabled(First, false)
        assertFalse(f.manager().get(First)!!.enabled)
        assertCurrent(f, Second)
        assertSame(peer, f.armed(Second))
        f.manager().delete(First)
        assertNull(f.manager().get(First))
        assertCurrent(f, Second)
        assertSame(peer, f.armed(Second))
    }

    @Test fun editingTheTimeAndRearmingUsesOneTokenForTheSameRoutine() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        val original = f.manager().create(task(First, hour = 8))
        f.manager().create(task(Second, hour = 12))
        val peer = f.armed(Second)
        val old = f.armed(First)
        f.manager().update(original.copy(timeOfDayHour = 10))
        f.manager().setEnabled(First, true)

        assertCurrent(f, First, Second)
        val rearmed = f.armed(First)
        assertSame(peer, f.armed(Second))
        assertEquals(old.intent.data, rearmed.intent.data)
        assertNotEquals(old.triggerAt, rearmed.triggerAt)
        assertEquals(rearmed.triggerAt, rearmed.intent.getLongExtra(ScheduledTaskManager.EXTRA_TRIGGER_AT_MS, -1))
    }

    @Test fun creatingAColliderRetiresTheLegacyTokenAndArmsBothRoutines() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        val old = task(First)
        f.manager().store().upsert(old)
        f.armLegacy(old)
        val rowsBefore = f.manager().list()
        assertEquals(listOf(old), rowsBefore)
        assertNull(f.armed(First).intent.data)

        f.manager().create(task(Second))
        assertCurrent(f, First, Second)
        assertEquals(old, f.manager().get(First))
    }

    @Test fun pausingOneOldRoutineRepairsTheAliasedLegacyAlarmForItsPeer() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        f.manager().store().upsert(task(First))
        val peer = task(Second)
        f.manager().store().upsert(peer)
        // Legacy Android could retain only one token for this pair.
        f.armLegacy(peer)

        f.manager().setEnabled(First, false)
        assertFalse(f.manager().get(First)!!.enabled)
        assertEquals(peer, f.manager().get(Second))
        assertCurrent(f, Second)
    }

    @Test fun aCurrentPeerIsNotRearmedWhenDeletingALegacyRoutine() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        f.manager().create(task(Second))
        val peer = f.armed(Second)
        val old = task(First)
        f.manager().store().upsert(old)
        f.armLegacy(old)

        f.manager().delete(First)
        assertCurrent(f, Second)
        assertSame(peer, f.armed(Second))
        assertEquals(peer.triggerAt, peer.intent.getLongExtra(ScheduledTaskManager.EXTRA_TRIGGER_AT_MS, -1))
    }

    @Test fun fullRearmClearsKnownLegacyTokensAndDoesNotDuplicateCurrentOnes() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        val left = task(First)
        val right = task(Second)
        val disabled = task("disabled").copy(enabled = false)
        for (t in listOf(left, right, disabled)) f.manager().store().upsert(t)
        f.armLegacy(right)
        f.armLegacy(disabled)
        assertTrue(f.alarms.alarms.all { it.intent.data == null })
        val before = f.manager().list()

        repeat(2) {
            f.manager().rescheduleAll()
            assertCurrent(f, First, Second)
            assertEquals(before, f.manager().list())
        }
    }

    @Test fun retiringALegacyOnceAlarmDoesNotLeaveItsPeerUnarmed() {
        assumeTrue(testApp)
        val f = ScheduledHostContext()
        val once = task(First).copy(repeatMode = ScheduledRepeatMode.ONCE)
        f.manager().store().upsert(once)
        f.manager().store().upsert(task(Second))
        f.armLegacy(once)

        f.manager().rescheduleNext(once.id)
        assertFalse(f.manager().get(once.id)!!.enabled)
        assertCurrent(f, Second)
    }

    private fun task(id: String, hour: Int = 8) = ScheduledTask(
        id = id, label = "Fixture", timeOfDayHour = hour, timeOfDayMinute = 0,
        repeatMode = ScheduledRepeatMode.DAILY, prompt = "fixture only", startDateMs = start, createdAt = 1,
    )

    private fun ScheduledHostContext.armed(id: String): AlarmManager.Armed = alarms.alarms.single {
        it.intent.getStringExtra(ScheduledTaskManager.EXTRA_TASK_ID) == id
    }

    private fun ScheduledHostContext.armLegacy(task: ScheduledTask) {
        val trigger = start + 60_000L
        val intent = Intent(this, ScheduledTaskAlarmReceiver::class.java).apply {
            action = ScheduledTaskManager.ACTION_FIRE
            putExtra(ScheduledTaskManager.EXTRA_TASK_ID, task.id)
            putExtra(ScheduledTaskManager.EXTRA_TRIGGER_AT_MS, trigger)
        }
        val token = requireNotNull(PendingIntent.getBroadcast(
            this, legacyCode(task.id), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ))
        alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, token)
    }

    private fun assertCurrent(f: ScheduledHostContext, vararg expected: String) {
        assertEquals(expected.toSet(), f.armedIds())
        assertEquals(expected.size, f.alarms.alarms.size)
        assertTrue("No legacy token may still be armed", f.alarms.alarms.all { it.intent.data != null })
        assertTrue("A retired legacy token must be removed", f.broadcastTokens.keys.none { it.data == null })
    }

    private fun legacyCode(id: String) = id.hashCode() and Int.MAX_VALUE

    private companion object {
        // Deterministic synthetic UUIDs that collide at legacy code 1952595181.
        const val First = "f52a029b-1767-41fb-9e95-bebf7c438c74"
        const val Second = "f8c88b64-198b-4a20-8442-939d21f76f82"
    }
}
