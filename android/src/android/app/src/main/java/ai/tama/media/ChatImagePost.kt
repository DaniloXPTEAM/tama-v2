// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.media

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** The provider worker receives this capability, never a mutable flag on a cached client. */
internal class ChatImagePost(private val requireCurrent: () -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ChatImagePost>
    private val used = AtomicBoolean()

    /** The final local check passed; this is not a receipt from the provider. */
    val passedBoundary: Boolean get() = used.get()

    fun beforePost() {
        requireCurrent()
        if (!used.compareAndSet(false, true)) throw AlreadyUsed()
    }

    class AlreadyUsed : Exception("Image upload approval was already used")
}
