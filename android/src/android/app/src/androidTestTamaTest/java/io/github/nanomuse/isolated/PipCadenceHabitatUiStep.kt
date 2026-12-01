// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

/** Run a test action on an active UI queue without waiting for the queue to become idle. */
internal class PipCadenceHabitatUiStep(
    private val enqueue: (Runnable) -> Boolean,
    private val remove: (Runnable) -> Unit,
) {
    internal class DispatchFailure(val state: String) : IllegalStateException("habitat_ui_dispatch_failed")
    private enum class State { QUEUED, STARTED, ABANDONED }

    fun <T> await(timeoutMs: Long, action: () -> T): T {
        val state = AtomicReference(State.QUEUED)
        val task = FutureTask {
            if (!state.compareAndSet(State.QUEUED, State.STARTED)) throw CancellationException()
            action()
        }
        if (!enqueue(task)) throw DispatchFailure("rejected")
        fun abandon(): Boolean {
            // Reject queued work even if cancellation races with Handler dispatch. Do not
            // interrupt an action that has entered the UI thread; the guest owns teardown.
            val queued = state.compareAndSet(State.QUEUED, State.ABANDONED)
            task.cancel(false)
            remove(task)
            return queued
        }
        try {
            return task.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (error: ExecutionException) {
            throw error.cause ?: error
        } catch (_: TimeoutException) {
            throw DispatchFailure(if (abandon()) "queued" else "running")
        } catch (error: InterruptedException) {
            abandon()
            Thread.currentThread().interrupt()
            throw error
        }
    }
}
