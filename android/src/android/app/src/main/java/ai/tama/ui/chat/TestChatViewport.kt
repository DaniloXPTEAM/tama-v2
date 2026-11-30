// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.ui.chat

import androidx.compose.ui.semantics.SemanticsPropertyKey

/** Debug Test only: numeric layout facts, never the prompt, key or screen image. */
internal data class TestChatViewport(
    val headerPx: Int,
    val footerPx: Int,
    val imePx: Int,
    val toolsShown: Boolean,
)

internal val TestChatViewportKey = SemanticsPropertyKey<TestChatViewport>("TestChatViewport")
