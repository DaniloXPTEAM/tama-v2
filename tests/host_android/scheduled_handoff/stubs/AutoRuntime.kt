// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.router

enum class Need { CHAT, TOOLS, VISION, IMAGE_GENERATION }

@Suppress("UNUSED_PARAMETER")
internal object AutoModelRuntime {
    fun invalidateAccount(id: String): Unit = error("No account in the schedule fixture")
    fun accountVersion(id: String): Long = error("No account in the schedule fixture")
    fun runIfCurrent(id: String, expected: Long?, action: () -> Unit): Boolean =
        error("No account in the schedule fixture")
}
