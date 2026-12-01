package io.github.nanomuse.hub

import android.content.Context
import android.util.AtomicFile
import io.github.nanomuse.cloud.NanoMuseCloud
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException

internal class PersistentTaskEndpoint(private val journal: PersistentTurns) {
    fun status(owner: TurnOwner, turn: String): JSONObject {
        val result = journal.status(owner, turn) ?: return PersistentTurns.state("unknown")
        if (result.optString("state") == "accepted") active(owner, turn)?.let { result.put("events", it.events()) }
        return result
    }

    fun active(owner: TurnOwner, turn: String): LiveTurn? = journal.active(owner, turn)
    fun callId(owner: TurnOwner, turn: String): String? = active(owner, turn)?.callId

    // Call the executor outside the journal lock. It must still match this invocation.
    fun stop(owner: TurnOwner, turn: String, cancel: (LiveTurn) -> Boolean): Boolean =
        when (val stop = journal.stopBeforeDispatch(owner, turn)) {
            PersistentTurns.Stop.NotLive -> false
            PersistentTurns.Stop.Prevented -> true
            is PersistentTurns.Stop.Dispatched -> cancel(stop.invocation)
        }

    fun run(
        owner: TurnOwner, turn: String, call: IncomingCall, create: () -> String,
        execute: (String, (JSONObject) -> Unit, LiveTurn) -> JSONObject, // nanoMuse: pass the live invocation witness.
    ): JSONObject {
        val live = LiveTurn(call.id)
        val reservation = journal.accept(owner, turn, live, create)
        if (!reservation.accepted) return reservation.result
        val emit: (JSONObject) -> Unit = { event ->
            if (!live.dispatchPrevented) {
                live.record(event)
                call.event(event)
            }
        }
        val result = try {
            emit(JSONObject().put("stage", "accepted").put("turn_id", turn))
            if (live.dispatchPrevented) PersistentTurns.state("cancelled")
            else PersistentTurns.state("completed").put("text", execute(reservation.session, emit, live).optString("text"))
        } catch (failure: HubActions.Refused) {
            if (failure.code == "cancelled") PersistentTurns.state("cancelled")
            else PersistentTurns.state("failed").put("error", failure.code).put("message", failure.message)
        } catch (_: Exception) {
            PersistentTurns.state("failed").put("error", "failed").put("message", "The execution device could not finish the turn")
        }
        return journal.finish(owner, turn, result)
    }

    companion object {
        @Volatile private var instance: PersistentTaskEndpoint? = null

        fun owner(context: Context, call: IncomingCall): TurnOwner {
            val account = NanoMuseCloud.account(context)?.accountId?.takeIf { it.isNotBlank() }
                ?: throw HubActions.Refused("not_allowed", "Sign in to use persistent conversations")
            return TurnOwner(account, call.from.optString("id"), call.args.optString("conversation"))
        }

        @Synchronized fun get(context: Context): PersistentTaskEndpoint {
            instance?.let { return it }
            val file = AtomicFile(File(context.noBackupFilesDir, "hub-turns.json"))
            val initial = try {
                file.readFully().toString(Charsets.UTF_8)
            } catch (_: FileNotFoundException) {
                "{}"
            }
            val journal = PersistentTurns(initial) { snapshot ->
                val bytes = snapshot.toByteArray(Charsets.UTF_8)
                val stream = file.startWrite()
                try {
                    stream.write(bytes)
                    stream.fd.sync()
                    file.finishWrite(stream)
                } catch (error: Exception) {
                    file.failWrite(stream)
                    throw error
                }
                // AtomicFile can log a failed rename without throwing it to the writer.
                check(file.readFully().contentEquals(bytes)) { "Could not commit the turn journal" }
            }
            return PersistentTaskEndpoint(journal).also { instance = it }
        }
    }
}
