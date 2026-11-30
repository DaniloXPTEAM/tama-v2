package com.openminis.app.ui.chat

import android.net.Uri
import java.util.UUID

data class InputAttachment(
    val id: String = UUID.randomUUID().toString(),
    val fileName: String,
    val uri: Uri,
    val mimeType: String,
    val kind: Kind,
    /** A same-chat proposal for local editing; never an ordinary chat attachment. */
    val referenceFrom: ChatImageSource? = null,
) {
    data class ChatImageSource(val sessionId: String, val messageId: String)
    enum class Kind { IMAGE, DOCUMENT }

    val isImage: Boolean get() = kind == Kind.IMAGE
}
