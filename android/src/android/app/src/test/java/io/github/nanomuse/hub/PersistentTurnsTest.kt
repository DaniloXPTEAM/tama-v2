package io.github.nanomuse.hub

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors

class PersistentTurnsTest {
    private val fixture = JSONObject(checkNotNull(javaClass.getResourceAsStream("/hub-turn-contract.json")).bufferedReader().use { it.readText() })
    private val owner = TurnOwner("account-a", "phone-a", fixture.getString("conversation"))
    private val turn = fixture.getString("turn")
    private val other = fixture.getString("other")

    @Test fun durableAcceptanceAndResultRecovery() {
        var disk = "{}"
        val store = PersistentTurns(disk) { disk = it }
        assertTrue(store.accept(owner, turn, LiveTurn("call")) { "session-a" }.accepted)
        assertEquals(fixture.getJSONObject("accepted").toString(), store.status(owner, turn).toString())
        assertEquals(fixture.getJSONObject("interrupted").toString(), PersistentTurns(disk) {}.status(owner, turn).toString())
        store.finish(owner, turn, fixture.getJSONObject("completed"))
        val reopened = PersistentTurns(disk) {}
        assertEquals("one answer", reopened.status(owner, turn)?.getString("text"))
        assertFalse(reopened.accept(owner, turn, LiveTurn("call")) { error("must not create or execute again") }.accepted)
        assertNull(reopened.status(owner.copy(caller = "phone-b"), turn))
        assertNull(reopened.status(owner.copy(account = "account-b"), turn))
        assertEquals("session-a", reopened.accept(owner, other, LiveTurn("call")) { error("must reuse context") }.session)
    }

    @Test fun concurrentDuplicateIsAcceptedOnce() {
        val store = PersistentTurns("{}") {}
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = List(2) { pool.submit<Boolean> { store.accept(owner, turn, LiveTurn("call")) { "session-a" }.accepted } }
            assertEquals(1, results.count { it.get() })
            assertEquals("busy", runCatching { store.accept(owner, other, LiveTurn("call")) { "session-b" } }
                .exceptionOrNull()?.let { (it as HubActions.Refused).code })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun aWriteFailureDoesNotAcknowledgeAcceptance() {
        val store = PersistentTurns("{}") { error("write failed") }
        assertTrue(runCatching { store.accept(owner, turn, LiveTurn("call")) { "session-a" } }.isFailure)
        assertNull(store.status(owner, turn))
    }

    @Test fun aPreparingStopIsScopedAndCannotBeOverwrittenAfterAReopen() {
        var disk = "{}"
        val store = PersistentTurns(disk) { disk = it }
        val invocation = LiveTurn("call")
        assertTrue(store.accept(owner, turn, invocation) { "session-a" }.accepted)
        assertSame(invocation, store.active(owner, turn))
        for (wrong in listOf(owner.copy(caller = "phone-b"), owner.copy(account = "account-b"), owner.copy(conversation = other))) {
            assertEquals(PersistentTurns.Stop.NotLive, store.stopBeforeDispatch(wrong, turn))
        }
        assertEquals(PersistentTurns.Stop.NotLive, store.stopBeforeDispatch(owner, other))
        assertEquals(PersistentTurns.Stop.Prevented, store.stopBeforeDispatch(owner, turn))
        assertFalse(invocation.beginDispatch())
        assertEquals(PersistentTurns.Stop.NotLive, store.stopBeforeDispatch(owner, turn))
        val recovered = PersistentTurns(disk) {}
        assertEquals("cancelled", recovered.status(owner, turn)?.getString("state"))
        assertFalse(recovered.accept(owner, turn, LiveTurn("another")) { error("must not recreate context") }.accepted)
        assertEquals("busy", (runCatching { store.accept(owner, other, LiveTurn("new")) { error("must not create") } }
            .exceptionOrNull() as? HubActions.Refused)?.code)
        assertEquals("cancelled", store.finish(owner, turn, fixture.getJSONObject("completed")).getString("state"))
        assertEquals("cancelled", PersistentTurns(disk) {}.status(owner, turn)?.getString("state"))
        assertEquals("session-a", store.accept(owner, other, LiveTurn("new")) { error("must reuse context") }.session)
    }

    @Test fun aStopAfterDispatchStillNeedsTheExactRunnerReceipt() {
        var disk = "{}"
        val store = PersistentTurns(disk) { disk = it }
        val invocation = LiveTurn("call")
        assertTrue(store.accept(owner, turn, invocation) { "session-a" }.accepted)
        assertTrue(invocation.beginDispatch())
        assertEquals(PersistentTurns.Stop.Dispatched(invocation), store.stopBeforeDispatch(owner, turn))
        assertEquals("accepted", store.status(owner, turn)?.getString("state"))
        assertEquals("interrupted", PersistentTurns(disk) {}.status(owner, turn)?.getString("state"))
        assertEquals("completed", store.finish(owner, turn, fixture.getJSONObject("completed")).getString("state"))
    }

    @Test fun aFailedStopWriteDoesNotAcknowledgeOrAllowTheSend() {
        var disk = "{}"
        var writable = true
        val store = PersistentTurns(disk) { snapshot -> check(writable); disk = snapshot }
        val invocation = LiveTurn("call")
        assertTrue(store.accept(owner, turn, invocation) { "session-a" }.accepted)
        writable = false
        val failure = runCatching { store.stopBeforeDispatch(owner, turn) }.exceptionOrNull()
        assertEquals("failed", (failure as? HubActions.Refused)?.code)
        assertFalse(invocation.beginDispatch())
        assertEquals("interrupted", PersistentTurns(disk) {}.status(owner, turn)?.getString("state"))
        assertTrue(runCatching { store.finish(owner, turn, fixture.getJSONObject("completed")) }.isFailure)
        assertEquals("interrupted", store.status(owner, turn)?.getString("state"))
        assertNull(store.active(owner, turn))
        assertFalse(store.accept(owner, turn, LiveTurn("retry")) { error("must not retry") }.accepted)
    }

    @Test fun liveProgressReplacesPartialTextAndExpiresApproval() {
        var now = 0L
        val live = LiveTurn("call") { now }
        live.record(JSONObject().put("stage", "text").put("text", "one").put("partial", true))
        live.record(JSONObject().put("stage", "text").put("text", "one two").put("partial", true))
        live.record(JSONObject().put("stage", "approval").put("approval_id", "one").put("timeout", 2))
        assertEquals("one two", live.events().getJSONObject(0).getString("text"))
        assertEquals(2, live.events().length())
        now = 2000L
        assertEquals(1, live.events().length())
    }
}
