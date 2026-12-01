package io.github.nanomuse.hub

import org.json.JSONArray
import org.json.JSONObject

internal data class TurnOwner(val account: String, val caller: String, val conversation: String)

/** Commit the snapshot before publishing acceptance or a terminal result. */
internal class PersistentTurns(initial: String, private val write: (String) -> Unit) {
    private var journal = JSONObject(initial)
    private val live = mutableMapOf<Pair<String, String>, LiveTurn>()
    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")

    data class Reservation(val accepted: Boolean, val session: String, val result: JSONObject)
    sealed interface Stop {
        data object NotLive : Stop
        data object Prevented : Stop
        data class Dispatched(val invocation: LiveTurn) : Stop
    }

    private fun key(owner: TurnOwner, turn: String): String {
        if (owner.account.isBlank() || owner.caller.isBlank() ||
            !uuid.matches(owner.conversation) || !uuid.matches(turn)
        ) throw HubActions.Refused("usage", "A conversation UUID and turn UUID are required")
        return ownerKey(owner)
    }

    private fun ownerKey(owner: TurnOwner): String =
        JSONArray(listOf(owner.account, owner.caller, owner.conversation)).toString()

    @Synchronized fun status(owner: TurnOwner, turn: String): JSONObject? {
        val key = key(owner, turn)
        val result = result(key, turn) ?: return null
        if (result.optString("state") == "accepted" && (key to turn) !in live) return state("interrupted")
        return JSONObject(result.toString())
    }

    @Synchronized fun active(owner: TurnOwner, turn: String): LiveTurn? {
        val key = ownerKey(owner)
        return live[key to turn]?.takeIf { result(key, turn)?.optString("state") == "accepted" }
    }

    @Synchronized fun accept(owner: TurnOwner, turn: String, invocation: LiveTurn, create: () -> String): Reservation {
        val key = key(owner, turn)
        val prior = journal.optJSONObject(key)
        status(owner, turn)?.let { return Reservation(false, checkNotNull(prior).getString("session"), it) }
        if (live.keys.any { it.first == key }) throw HubActions.Refused("busy", "This conversation is already running a turn")
        val session = prior?.getString("session") ?: create()
        val next = JSONObject(journal.toString())
        val row = next.optJSONObject(key) ?: JSONObject().put("session", session).put("turns", JSONObject())
        row.getJSONObject("turns").put(turn, state("accepted"))
        commit(next.put(key, row))
        // No accepted snapshot is visible without its exact in-process invocation.
        live[key to turn] = invocation
        return Reservation(true, session, state("accepted"))
    }

    @Synchronized fun stopBeforeDispatch(owner: TurnOwner, turn: String): Stop {
        val invocation = active(owner, turn) ?: return Stop.NotLive
        if (!invocation.preventDispatch()) return Stop.Dispatched(invocation)
        try {
            saveResult(key(owner, turn), turn, state("cancelled"))
        } catch (_: Exception) {
            // Do not reopen the send gate or acknowledge a cancellation we could not save.
            throw HubActions.Refused("failed", "Could not persist cancellation on the execution device")
        }
        return Stop.Prevented
    }

    @Synchronized fun finish(owner: TurnOwner, turn: String, outcome: JSONObject): JSONObject {
        val key = key(owner, turn)
        val invocation = checkNotNull(live[key to turn])
        try {
            val current = checkNotNull(result(key, turn))
            if (current.getString("state") != "accepted") return JSONObject(current.toString())
            val terminal = if (invocation.dispatchPrevented) state("cancelled") else outcome
            saveResult(key, turn, terminal)
            return terminal
        } finally {
            live.remove(key to turn)
        }
    }

    private fun result(key: String, turn: String): JSONObject? =
        journal.optJSONObject(key)?.optJSONObject("turns")?.optJSONObject(turn)

    private fun saveResult(key: String, turn: String, result: JSONObject) {
        val next = JSONObject(journal.toString())
        next.getJSONObject(key).getJSONObject("turns").put(turn, JSONObject(result.toString()))
        commit(next)
    }

    private fun commit(next: JSONObject) {
        write(next.toString())
        journal = next
    }

    companion object {
        fun state(value: String): JSONObject = JSONObject().put("state", value)
    }
}
