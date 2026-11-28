// SPDX-License-Identifier: GPL-3.0-or-later
package com.openminis.app.ui.chat

import ai.tama.chat.PromptProfiles
import kotlinx.coroutines.channels.Channel

/** A two-turn script. The VM slice, not the script, decides when the queue may run. */
internal class ControlledChat(val beforeFirstBubble: suspend () -> Unit) {
    data class Request(val userId: String, val text: String, val run: String, val input: PromptProfiles.Input)
    data class Reply(val text: String? = null, val failure: Boolean = false)

    val requests = Channel<Request>(Channel.UNLIMITED)
    val replies = Channel<Reply>(Channel.UNLIMITED)
    val idle = Channel<Unit>(Channel.UNLIMITED)
}

data class QueuedPrompt(
    val id: String, val text: String, val referenceEdit: String? = null,
    val attachments: List<InputAttachment> = emptyList(), val petGeneration: Long? = 1L,
)

internal data class ChatMessage(
    val id: String, val role: String, val content: String, val error: String? = null,
    val isQueued: Boolean = false, val queuedPromptId: String? = null,
)

internal data class PastedText(val id: String)

@Suppress("UNUSED_PARAMETER")
internal object Log {
    fun i(tag: String, message: String) = Unit
    fun d(tag: String, message: String) = Unit
}
