// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.scheduled

import android.content.SharedPreferences
import java.util.UUID

/** One current alarm receipt per routine, alongside its row but not in its saved/exported JSON. */
internal class TestRoutineDeliveryFence(private val prefs: SharedPreferences) {
    // All calls are made under TestRoutineWrites.serialize. A new arm is a
    // new receipt, even if the user edited the task back to the same time.
    fun arm(taskId: String, triggerAtMs: Long): String {
        val armId = UUID.randomUUID().toString()
        prefs.edit().putString(key(taskId), receipt(armId, triggerAtMs)).apply()
        return armId
    }

    fun close(taskId: String) {
        prefs.edit().putString(key(taskId), CLOSED).apply()
    }

    fun forget(taskId: String) {
        prefs.edit().remove(key(taskId)).apply()
    }

    fun consume(taskId: String, armId: String?, triggerAtMs: Long?, nowMs: Long): Boolean {
        if (triggerAtMs != null && triggerAtMs !in 1..nowMs) return false
        val key = key(taskId)
        val saved = prefs.getString(key, null)
        if (armId == null) {
            // An untouched pre-fence alarm can still hand off once. A closed
            // receipt is deliberately different from no receipt at all.
            if (saved != null) return false
        } else if (triggerAtMs == null || saved != receipt(armId, triggerAtMs)) {
            return false
        }
        // Fail closed if consumption cannot be persisted. Do not send first
        // and rely on history, which is only written after the runner returns.
        return prefs.edit().putString(key, CLOSED).commit()
    }

    private fun key(taskId: String) = "tama_alarm_receipt:$taskId"
    private fun receipt(armId: String, triggerAtMs: Long) = "$triggerAtMs:$armId"

    private companion object {
        const val CLOSED = "closed"
    }
}
