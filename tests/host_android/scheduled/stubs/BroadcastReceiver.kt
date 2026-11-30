// SPDX-License-Identifier: GPL-3.0-or-later
package android.content

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

abstract class BroadcastReceiver {
    private var pending: PendingResult? = null

    abstract fun onReceive(context: Context, intent: Intent)

    fun goAsync(): PendingResult = PendingResult().also {
        check(pending == null)
        pending = it
    }

    fun awaitFinish(): Boolean = pending?.awaitFinish() ?: false

    class PendingResult {
        private val finished = AtomicBoolean()
        private val done = CountDownLatch(1)
        fun finish() {
            check(finished.compareAndSet(false, true))
            done.countDown()
        }
        fun awaitFinish(): Boolean = done.await(10, TimeUnit.SECONDS)
    }
}
