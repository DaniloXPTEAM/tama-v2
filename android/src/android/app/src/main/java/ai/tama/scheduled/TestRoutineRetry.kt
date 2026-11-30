// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.scheduled

import com.openminis.app.data.db.MessageEntity
import io.github.nanomuse.hub.HeadlessTurn
import kotlinx.coroutines.Job

/** A Test alarm replays its selected saved row. It never appends a replacement prompt. */
internal class TestRoutineRetry(
    val anchor: MessageEntity,
    val receipt: HeadlessTurn.Receipt,
) {
    // Bound on Main, before the setup can start. The stream is its child.
    private var setup: Job? = null

    fun ownSetup(job: Job) { setup = job }

    fun owns(job: Job?): Boolean {
        val owner = setup ?: return false
        return job != null && (job === owner || owner.children.any { it === job })
    }

    fun rewindCutoff(sessionId: String, rows: List<MessageEntity>): Int? {
        if (anchor.sessionId != sessionId || anchor.role != "user" || anchor.sortOrder !in 0 until Int.MAX_VALUE) return null
        // This is not a visible-message ordinal. Refuse if the row moved or changed
        // while the chat was resolving, or if the cut would be ambiguous.
        if (rows.singleOrNull { it.sortOrder == anchor.sortOrder } != anchor) return null
        return anchor.sortOrder + 1
    }

    fun bindAfterRewind(remaining: List<MessageEntity>): Boolean {
        // Don't let the receipt accept a terminal result if the rewind didn't
        // retain exactly this anchor at the end of the history.
        if (remaining.lastOrNull() != anchor) return false
        receipt.saved(anchor.id)
        return true
    }
}
