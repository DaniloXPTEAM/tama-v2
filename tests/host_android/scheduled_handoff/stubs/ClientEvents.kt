// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.cloud

import java.util.concurrent.ConcurrentLinkedQueue

/** Captures the event target rather than starting the relay. */
object ClientEvents {
    data class End(val sessionId: String, val reason: String, val turn: Provenance.TurnRef?)
    val ends = ConcurrentLinkedQueue<End>()
    fun turnEnded(sessionId: String, reason: String) { ends.add(End(sessionId, reason, Provenance.turnRef(sessionId))) }
    @Suppress("UNUSED_PARAMETER") fun turnStopped(sessionId: String, reason: String) = Unit
    @Suppress("UNUSED_PARAMETER") fun turnFeedback(sessionId: String, vote: String, reason: String?, turnNo: Int?) = Unit
}
