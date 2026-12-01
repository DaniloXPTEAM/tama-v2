// SPDX-License-Identifier: GPL-3.0-or-later
package androidx.lifecycle

@Suppress("UNUSED_PARAMETER")
class ViewModelProvider(owner: Any, factory: () -> Any) {
    private val model by lazy(factory)
    operator fun <T : Any> get(type: Class<T>): T = type.cast(model)
}

/** The feed's positive notification branch is the background case in this fixture. */
class Lifecycle {
    enum class State { CREATED, STARTED; fun isAtLeast(state: State) = this >= state }
    val currentState = State.CREATED
}
object ProcessLifecycleOwner {
    val lifecycle = Lifecycle()
    fun get() = this
}
