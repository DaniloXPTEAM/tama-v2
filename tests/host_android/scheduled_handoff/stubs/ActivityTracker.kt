// SPDX-License-Identifier: GPL-3.0-or-later
package com.openminis.app.service

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/** The real VM exercises PetRunBindings and calls this recorder instead of drawing UI. */
@Suppress("UNUSED_PARAMETER")
object SessionActivityTracker {
    private val active = ConcurrentHashMap<String, String>()
    val excerpts = ConcurrentLinkedQueue<Pair<String, String>>()
    fun setActive(id: String): String = UUID.randomUUID().toString().also { active[id] = it }
    fun isCurrentRun(id: String, turnId: String): Boolean = active[id] == turnId
    fun markStreamError(id: String, turnId: String) = Unit
    fun markReplyIncomplete(id: String, turnId: String) = Unit
    fun setInactive(id: String, turnId: String) { active.remove(id, turnId) }
    fun clearToolRunning(outcome: ToolOutcome) = Unit
    fun publishLastReply(id: String, text: String?) { if (!text.isNullOrBlank()) excerpts.add(id to text) }
}

enum class ToolOutcome { Cancelled }
