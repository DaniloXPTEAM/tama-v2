// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.ui.avatar

import ai.tama.media.ImageUploadApproval
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.openminis.app.BuildConfig
import com.openminis.app.offload.OffloadPermissionManager
import com.openminis.app.ui.chat.OffloadPermissionDialog

@Composable
internal fun AvatarUploadPermissionHost() {
    if (BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test") return
    val session = ImageUploadApproval.AVATAR_SESSION
    DisposableEffect(session) {
        onDispose { OffloadPermissionManager.clearSessionGrants(session) }
    }
    OffloadPermissionDialog(chatSessionId = session)
}
