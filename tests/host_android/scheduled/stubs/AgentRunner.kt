// SPDX-License-Identifier: GPL-3.0-or-later
package com.openminis.app.scheduled

import ai.tama.scheduled.ScheduledHostContext
import android.content.Context

/** Captures the receiver's handoff; never starts a provider or service. */
object ScheduledAgentRunner {
    data class Call(val task: ScheduledTask, val waited: Boolean, val triggerAtMs: Long?, val priorCommits: Int)

    suspend fun run(
        context: Context,
        task: ScheduledTask,
        waitForCompletion: Boolean = true,
        firedTriggerAtMs: Long? = null,
        fromAlarm: Boolean = false,
    ): String {
        val fixture = context as ScheduledHostContext
        check(fromAlarm) // This fixture is the alarm receiver's handoff, not Run now.
        fixture.dispatches.add(Call(task, waitForCompletion, firedTriggerAtMs, fixture.prefs.commits.get()))
        return "fixture-session"
    }
}
