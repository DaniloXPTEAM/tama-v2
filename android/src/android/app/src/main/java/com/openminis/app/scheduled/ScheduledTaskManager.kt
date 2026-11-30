package com.openminis.app.scheduled

import ai.tama.scheduled.RoutineAlarmIdentity // nanoMuse: match routine alarms by full ID in Test.
import ai.tama.scheduled.TestRoutineWrites // nanoMuse: isolate Test agenda transactions from Normal.
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.openminis.app.logging.AppLogger

/**
 * [T-android-scheduled-tasks-design] Schedules / cancels AlarmManager
 * entries for [ScheduledTask] rows held in [ScheduledTaskStore]. Pairs with
 * [ScheduledTaskAlarmReceiver] which fires on the trigger and hands the
 * task off to [ScheduledAgentRunner].
 *
 * Repeating tasks (DAILY / WEEKDAYS / CUSTOM) are NOT scheduled via
 * AlarmManager.setRepeating — that primitive is inexact on Android 19+
 * and Doze makes it worse. Instead the receiver re-schedules the next
 * occurrence after every fire, giving Doze-tolerant precision.
 */
class ScheduledTaskManager(private val context: Context) {

    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val store = ScheduledTaskStore(context)
    // nanoMuse: the Test app alone records consumable alarm receipts.
    private val deliveryFence = if (TestRoutineWrites.enabled) store.deliveryFence() else null

    init { ensureNotificationChannel() }

    /** Read-only access to persistence for callers that only need data. */
    fun store(): ScheduledTaskStore = store

    fun list(): List<ScheduledTask> = store.all()
    fun get(taskId: String): ScheduledTask? = store.get(taskId)

    // nanoMuse: in Test, persist and arm under the same process-local lock.
    fun create(task: ScheduledTask): ScheduledTask = TestRoutineWrites.serialize {
        store.upsert(task)
        if (task.enabled) registerAlarm(task)
        else deliveryFence?.close(task.id) // nanoMuse: no delivery can target a newly disabled Test row.
        task
    }

    // nanoMuse: a Test editor snapshot must not replace results written since it opened.
    fun update(task: ScheduledTask): ScheduledTask = TestRoutineWrites.serialize {
        val updated = if (TestRoutineWrites.enabled) TestRoutineWrites.keepRunState(task, store.get(task.id)) else task
        cancelAlarm(updated.id)
        store.upsert(updated)
        // nanoMuse: cancelAlarm already retired the legacy key for this ID.
        if (updated.enabled) registerAlarm(updated, migrateLegacy = false)
        updated
    }

    // nanoMuse: serialize the enabled-state edit with background writes in Test.
    fun setEnabled(taskId: String, enabled: Boolean) = TestRoutineWrites.serialize {
        val t = store.get(taskId) ?: return@serialize
        val updated = t.copy(enabled = enabled)
        store.upsert(updated)
        if (enabled) registerAlarm(updated) else cancelAlarm(taskId)
    }

    // nanoMuse: a concurrent result or re-arm uses the same lock in Test.
    fun delete(taskId: String): Unit = TestRoutineWrites.serialize {
        cancelAlarm(taskId)
        store.delete(taskId)
        deliveryFence?.forget(taskId) // nanoMuse: don't retain receipts for deleted Test rows.
    }

    /**
     * Re-register every enabled task with AlarmManager. Called from
     * [com.openminis.app.offload.AlarmReceiver]'s BOOT_COMPLETED branch
     * so persisted tasks survive a device reboot.
     */
    // nanoMuse: rearming the list must not race with a Test edit/delete.
    fun rescheduleAll() = TestRoutineWrites.serialize {
        val tasks = store.all()
        if (tasks.isEmpty()) {
            AppLogger.info(TAG, "rescheduleAll: no tasks")
            return@serialize
        }
        // nanoMuse: replace each known legacy bucket once, including disabled rows.
        if (TestRoutineWrites.enabled) {
            tasks.distinctBy { RoutineAlarmIdentity.requestCode(it.id) }.forEach { retireLegacyAlarm(it.id) }
        }
        var count = 0
        for (t in tasks) {
            if (!t.enabled) continue
            registerAlarm(t, migrateLegacy = false)
            count++
        }
        AppLogger.info(TAG, "rescheduleAll: re-registered $count enabled task(s)")
    }

    /**
     * Called by the receiver after firing — for repeating tasks, schedule
     * the next occurrence. ONCE tasks get disabled in-place (enabled=false)
     * so they linger in the list with their lastResult* metadata visible.
     */
    // nanoMuse: rearming/auto-disabling uses the current row under the Test lock.
    fun rescheduleNext(taskId: String) = TestRoutineWrites.serialize {
        val t = store.get(taskId) ?: return@serialize
        rearmAfterFire(t)
    }

    // nanoMuse: Test admits a delivery and advances its current row under the
    // same lock. The runner itself stays outside the lock and the prefs write.
    internal fun claimAlarm(
        taskId: String,
        triggerAtMs: Long?,
        armId: String?,
        nowMs: Long? = null,
    ): ScheduledTask? = TestRoutineWrites.serialize {
        val fence = deliveryFence ?: return@serialize null
        val task = store.get(taskId)?.takeIf { it.enabled } ?: return@serialize null
        if (!fence.consume(taskId, armId, triggerAtMs, nowMs ?: System.currentTimeMillis())) return@serialize null
        // nextTriggerMs includes its lower bound; never rearm the slot just consumed.
        val current = nowMs ?: System.currentTimeMillis()
        val afterSlot = triggerAtMs?.takeIf { it < Long.MAX_VALUE }?.plus(1) ?: current
        rearmAfterFire(task, startAtMs = maxOf(current, afterSlot))
        task
    }

    private fun rearmAfterFire(task: ScheduledTask, startAtMs: Long? = null) {
        if (task.repeatMode == ScheduledRepeatMode.ONCE) {
            // Mark fired ONCE task as disabled — keep row so the user can
            // see its last result, re-enable if they want to re-run.
            store.upsert(task.copy(enabled = false))
            // nanoMuse: retire the spent legacy bucket without losing enabled peers in Test.
            if (TestRoutineWrites.enabled) cancelAlarm(task.id)
            return
        }
        registerAlarm(task, startAtMs = startAtMs)
    }

    // nanoMuse: [GH#557] scheduledForMs is the trigger instant the alarm
    // was armed for (null when the run was started by hand); it lands on
    // the run record so the history can name the time a run belongs to.
    // nanoMuse: Test reads the live row and records the result under the writer lock.
    fun markFired(
        taskId: String,
        sessionId: String?,
        resultPreview: String?,
        ok: Boolean = true,
        scheduledForMs: Long? = null,
    ) = TestRoutineWrites.serialize {
        val t = store.get(taskId) ?: return@serialize
        val now = System.currentTimeMillis()
        // [T-android-scheduled-tasks-run-records] Prepend a run record
        // (newest-first), capped at MAX_RUN_HISTORY. lastResult* are kept in
        // sync for back-compat but are no longer surfaced in the list UI.
        val run = ScheduledRun(
            firedAt = now,
            sessionId = sessionId,
            preview = resultPreview,
            ok = ok,
            scheduledForMs = scheduledForMs,
        )
        val history = (listOf(run) + t.runHistory).take(ScheduledTask.MAX_RUN_HISTORY)
        store.upsert(
            t.copy(
                lastFiredAt = now,
                lastResultPreview = resultPreview,
                lastResultSessionId = sessionId,
                runHistory = history,
            ),
        )
    }

    private fun registerAlarm(task: ScheduledTask, migrateLegacy: Boolean = true, startAtMs: Long? = null) {
        // nanoMuse: all alarm mutations, including migration, run under the Test writer lock.
        if (TestRoutineWrites.enabled && migrateLegacy) recoverPeersOfLegacyAlarm(task.id)
        val triggerAt = task.nextTriggerMs(startAtMs ?: System.currentTimeMillis()) ?: run {
            deliveryFence?.close(task.id) // nanoMuse: no future slot leaves no valid receipt.
            AppLogger.warning(TAG, "task ${task.id} has no next trigger — skipping register")
            return
        }
        // nanoMuse: time and the Test arm ID are payload, not token identity.
        val armId = deliveryFence?.arm(task.id, triggerAt)
        val pi = checkNotNull(buildPendingIntent(task.id, triggerAt, armId = armId))
        try {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            AppLogger.info(TAG, "registered task=${task.id} label=\"${task.label}\" triggerAt=$triggerAt")
        } catch (e: SecurityException) {
            // S+ users may have revoked SCHEDULE_EXACT_ALARM — fall back
            // to inexact so we still fire eventually rather than dropping.
            AppLogger.warning(
                TAG,
                "exact-alarm denied for task=${task.id} (${e.message}); falling back to inexact",
            )
            try {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } catch (t2: Throwable) {
                deliveryFence?.close(task.id) // nanoMuse: a failed arm must not authorize a handoff.
                AppLogger.error(TAG, "inexact fallback failed for task=${task.id}: ${t2.message}")
            }
        }
    }

    private fun cancelAlarm(taskId: String) {
        // nanoMuse: Test looks up its exact key without creating/updating a token.
        if (TestRoutineWrites.enabled) {
            deliveryFence?.close(taskId) // nanoMuse: already queued deliveries may survive cancellation.
            recoverPeersOfLegacyAlarm(taskId)
            buildPendingIntent(taskId, lookupOnly = true)?.let(::releaseAlarm)
        } else {
            releaseAlarm(checkNotNull(buildPendingIntent(taskId)))
        }
    }

    private fun releaseAlarm(pi: PendingIntent) {
        alarmManager.cancel(pi)
        pi.cancel()
    }

    // nanoMuse: a legacy key may belong to any ID with the same request code.
    // Retire it once, then arm the other eligible rows without disturbing
    // already-converted tokens. The caller handles the requested row itself.
    private fun recoverPeersOfLegacyAlarm(taskId: String) {
        if (!retireLegacyAlarm(taskId)) return
        val code = RoutineAlarmIdentity.requestCode(taskId)
        for (peer in store.all()) {
            if (peer.id == taskId || !peer.enabled || RoutineAlarmIdentity.requestCode(peer.id) != code) continue
            if (buildPendingIntent(peer.id, lookupOnly = true) == null) {
                registerAlarm(peer, migrateLegacy = false)
            }
        }
    }

    // nanoMuse: never create or change extras on a legacy token while looking it up.
    private fun retireLegacyAlarm(taskId: String): Boolean {
        val legacy = buildPendingIntent(taskId, fullId = false, lookupOnly = true) ?: return false
        releaseAlarm(legacy)
        return true
    }

    // nanoMuse: [GH#557] the trigger time stays payload-only. Test adds the
    // full routine ID as data, stable across scheduling, editing and cancellation.
    private fun buildPendingIntent(
        taskId: String,
        triggerAtMs: Long? = null,
        fullId: Boolean = TestRoutineWrites.enabled,
        lookupOnly: Boolean = false,
        armId: String? = null, // nanoMuse: Test delivery receipt, deliberately not an identity field.
    ): PendingIntent? {
        val intent = Intent(context, ScheduledTaskAlarmReceiver::class.java).apply {
            action = ACTION_FIRE
            if (fullId) data = RoutineAlarmIdentity.testData(taskId)
            putExtra(EXTRA_TASK_ID, taskId)
            if (triggerAtMs != null) putExtra(EXTRA_TRIGGER_AT_MS, triggerAtMs)
            if (armId != null) putExtra(EXTRA_ARM_ID, armId)
        }
        val requestCode = RoutineAlarmIdentity.requestCode(taskId)
        val flags = PendingIntent.FLAG_IMMUTABLE or
            (if (lookupOnly) PendingIntent.FLAG_NO_CREATE else PendingIntent.FLAG_UPDATE_CURRENT)
        return PendingIntent.getBroadcast(context, requestCode, intent, flags)
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Posts when a scheduled task finishes running."
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "ScheduledTaskManager"
        const val ACTION_FIRE = "com.openminis.app.scheduled.FIRE"
        const val EXTRA_TASK_ID = "task_id"
        // nanoMuse: [GH#557]
        const val EXTRA_TRIGGER_AT_MS = "trigger_at_ms"
        // nanoMuse: only full-ID Test alarms carry a per-arm receipt.
        internal const val EXTRA_ARM_ID = "tama_arm_id"
        const val CHANNEL_ID = "minis_scheduled_tasks"
        private const val CHANNEL_NAME = "Scheduled Tasks"
    }
}
