// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.scheduled

import com.openminis.app.BuildConfig
import com.openminis.app.scheduled.ScheduledTask

internal object TestRoutineWrites {
    val enabled = BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"

    // The UI, receiver and runner use separate managers over one JSON list.
    // In Test, hold the same process-local lock from snapshot to prefs/alarms.
    private val writer = Any()

    fun <T> serialize(operation: () -> T): T = if (enabled) synchronized(writer, operation) else operation()

    // Editing settings does not replace the results recorded by the runner.
    fun keepRunState(edited: ScheduledTask, saved: ScheduledTask?): ScheduledTask =
        if (saved == null) edited else edited.copy(
            lastFiredAt = saved.lastFiredAt,
            lastResultPreview = saved.lastResultPreview,
            lastResultSessionId = saved.lastResultSessionId,
            runHistory = saved.runHistory,
        )
}
