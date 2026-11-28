// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.goals

import android.content.Context
import com.openminis.app.MinisApp

class GoalStore private constructor(private val app: MinisApp) {
    fun forSession(id: String): String? = id.takeIf { it == app.goalSession }
    companion object { fun get(context: Context) = GoalStore(context as MinisApp) }
}
