package testfixtures.resume

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred

/** Fake writes can block without cooperating with cancellation; no Room semantics are implied. */
class ResumeRepository(var blockClear: Boolean = false, var blockAppend: Boolean = false) {
    val clearEntered = CompletableDeferred<Unit>()
    val appendEntered = CompletableDeferred<Unit>()
    val clearDone = CompletableDeferred<Unit>()
    val appendDone = CompletableDeferred<Unit>()
    val releaseClear = CountDownLatch(1)
    val releaseAppend = CountDownLatch(1)
    val cleared = Collections.synchronizedList(mutableListOf<String>())
    val appended = Collections.synchronizedList(mutableListOf<String>())

    val errorWrites = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
    val scopedTargets = Collections.synchronizedList(mutableListOf<Pair<String, String>>())

    suspend fun updateLastAssistantError(sessionId: String, error: String?) = writeError("legacy:$sessionId", error)
    suspend fun updateMessageErrorInfo(id: String, error: String?) = writeError(id, error)
    suspend fun updateAssistantErrorInfo(sessionId: String, id: String, error: String?) {
        scopedTargets.add(sessionId to id)
        writeError(id, error)
    }

    private fun writeError(target: String, error: String?) {
        if (error != null) {
            errorWrites.add(target to error)
            return
        }
        clearEntered.complete(Unit)
        if (blockClear) check(releaseClear.await(5, TimeUnit.SECONDS))
        cleared.add(target)
        clearDone.complete(Unit)
    }

    @Suppress("UNUSED_PARAMETER")
    suspend fun appendMessage(sessionId: String, role: String, partsJson: String) {
        appendEntered.complete(Unit)
        if (blockAppend) check(releaseAppend.await(5, TimeUnit.SECONDS))
        appended.add(sessionId)
        appendDone.complete(Unit)
    }
}
