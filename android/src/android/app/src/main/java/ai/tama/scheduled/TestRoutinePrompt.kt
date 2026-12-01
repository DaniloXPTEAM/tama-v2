// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.scheduled

import android.content.Context
import com.openminis.app.data.db.MessageEntity
import io.github.nanomuse.chat.RoutineWakes
import io.github.nanomuse.cloud.Provenance
import io.github.nanomuse.hub.HeadlessTurn
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Job
import org.json.JSONArray

/** One new prompt from a Test alarm. Nothing here is armed on the shared session. */
internal class TestRoutinePrompt(
    val sessionId: String,
    private val wake: RoutineWakes.Wake,
    val receipt: HeadlessTurn.Receipt,
) {
    // Published on Main before either job starts. Kept distinct from the next send's jobs.
    private var setup: Job? = null
    private var stream: Job? = null

    fun ownSetup(job: Job) { setup = job }
    fun ownStream(job: Job) { stream = job }
    fun owns(job: Job?): Boolean = job != null && (job === setup || job === stream)

    /** Reply boundary for a local batch. Its queued bubbles may be above the alarm's reply. */
    data class QueuedTurn(val previousAssistantId: String?, val previousRef: Provenance.TurnRef?)
    @Volatile var queuedTurn: QueuedTurn? = null
        private set

    // The same stream can continue, but only a saved batch moves UI/feedback to the local turn.
    fun queuedTurnSaved(previousAssistantId: String?) {
        queuedTurn = QueuedTurn(previousAssistantId, Provenance.turnRef(sessionId))
    }

    /** Before the next request reports a different ref, feedback would still name an earlier turn. */
    fun canReportQueuedFeedback(): Boolean {
        val queued = queuedTurn ?: return false
        return Provenance.turnRef(sessionId)?.let { it != queued.previousRef } == true
    }

    /** Called only after the owning setup returns from saving this row. No pending wake to steal. */
    fun markSaved(context: Context, row: MessageEntity): String {
        check(receipt.started && receipt.userId == row.id && row.sessionId == sessionId && row.role == "user")
        RoutineWakes.markSaved(context, row.id, wake)
        return RoutineWakes.framing(wake)
    }

    /** The owned stream inherits this, but a drained prompt has a different user anchor. */
    fun provenance(context: Context, parent: CoroutineContext): CoroutineContext {
        // A promoted draft's VM can still have its original Session in the parent scope.
        val session = Provenance.Session(sessionId).also { it.turns = parent[Provenance.Session]?.turns }
        return session + Provenance.RoutineRun(sessionId, RoutineWakes.runKind(context, sessionId)) {
            receipt.userId.takeIf { receipt.pending }
        }
    }

    // Hooks need the exact persisted reply, not the latest UI bubble or a tool preamble.
    fun finish(rows: List<MessageEntity>, terminal: HeadlessTurn.TerminalAssistant?): String? {
        val accepted = receipt.complete(rows, terminal) ?: return null
        val parts = JSONArray(accepted.partsJson) // the strict receipt already validated all parts as text
        return buildString {
            for (index in 0 until parts.length()) append(parts.getJSONObject(index).getString("value"))
        }.takeIf { it.isNotBlank() }
    }
}
