// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.scheduled

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import com.openminis.app.scheduled.ScheduledAgentRunner
import com.openminis.app.scheduled.ScheduledTaskManager
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

internal class ScheduledHostContext : Context() {
    val alarms = AlarmManager()
    val dispatches = ConcurrentLinkedQueue<ScheduledAgentRunner.Call>()
    val prefs = ScheduledHostPrefs()
    private val notifications = NotificationManager()

    fun manager() = ScheduledTaskManager(this)
    fun armedIds(): Set<String> = alarms.alarms.map {
        requireNotNull(it.intent.getStringExtra(ScheduledTaskManager.EXTRA_TASK_ID))
    }.toSet()

    override fun getSystemService(name: String): Any = when (name) {
        ALARM_SERVICE -> alarms
        NOTIFICATION_SERVICE -> notifications
        else -> error("Unexpected service: $name")
    }

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
        check(name == "minis_scheduled_tasks_prefs" && mode == MODE_PRIVATE)
        return prefs
    }
}

/** Reads/writes of a preference are atomic; a sequence of them is not. */
internal class ScheduledHostPrefs : SharedPreferences {
    private val values = ConcurrentHashMap<String, String>()
    val afterRead = ThreadLocal<() -> Unit>()
    val commits = AtomicInteger()
    @Volatile var allowCommit = true

    override fun getString(key: String, defValue: String?): String? {
        val value = values[key] ?: defValue
        val callback = afterRead.get()
        afterRead.remove()
        callback?.invoke()
        return value
    }

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val edits = mutableMapOf<String, String?>()
        override fun putString(key: String, value: String?) = apply { edits[key] = value }
        override fun remove(key: String) = putString(key, null)
        override fun apply() {
            for ((key, value) in edits) {
                if (value == null) values.remove(key) else values[key] = value
            }
        }
        override fun commit(): Boolean {
            apply() // Model the live map only; a return value is not disk durability proof.
            commits.incrementAndGet()
            return allowCommit
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
}
