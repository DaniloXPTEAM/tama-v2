package com.openminis.app.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.openminis.app.BuildConfig
import com.openminis.app.R
import com.openminis.app.offload.OffloadPermissionManager
import com.openminis.app.ui.components.MinisButton
import com.openminis.app.ui.components.MinisOutlinedButton
import com.openminis.app.ui.components.MinisTextButton

internal const val TEST_REFERENCE_ALLOW_ONCE = "tama_reference_allow_once"

/**
 * Dialog shown when an ASK_ONCE tool requests permission.
 *
 * T338: three session-scoped options. None of them ever upgrade the
 * stored PermissionLevel — to make a permanent change the user goes
 * to Settings → Permissions and picks Bypass / Not Allowed there.
 *
 *   • Allow in this session — grant for the remaining session, no
 *     more prompts for this tool until the session ends.
 *   • Allow once            — grant only this call; next call re-prompts.
 *   • Deny in this session  — refuse + remember, so the agent can't
 *     spam the same dialog after the user already said no.
 *
 * Dismissing via tap-outside or system back maps to DENY_SESSION too;
 * a silent dismiss should not invite the agent to keep retrying.
 */
@Composable
fun OffloadPermissionDialog(quickTestSessionId: String? = null, chatSessionId: String? = null) {
    val request by OffloadPermissionManager.pendingRequest.collectAsState()
    val req = request ?: return
    // nanoMuse: a settings sheet owns its own prompt, not the ChatScreen behind it.
    if (quickTestSessionId != null) {
        if (req.sessionId != quickTestSessionId) return
    } else if (req.sessionId.startsWith(ai.tama.media.AgnesQuickImageTest.SESSION_PREFIX)) return

    // nanoMuse: the Avatar screen owns its requests, even if another chat is composed underneath.
    val avatarSession = ai.tama.media.ImageUploadApproval.AVATAR_SESSION
    if ((chatSessionId == avatarSession || req.sessionId == avatarSession) && req.sessionId != chatSessionId) return
    if ((req.ownerOnly || req.referencePreviews.isNotEmpty()) && req.sessionId != chatSessionId) return
    // nanoMuse: the matching Test chat offers a full consent dialog, not an IME overlay.
    if (req.referencePreviews.isNotEmpty() && BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(req.requestId) {
            focus.clearFocus(force = true)
            keyboard?.hide()
        }
    }

    AlertDialog(
        onDismissRequest = {
            OffloadPermissionManager.respondToRequest(req.requestId, OffloadPermissionManager.Response.DENY_SESSION)
        },
        title = {
            Text(
                stringResource(R.string.offload_perm_dialog_title),
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(modifier = if (req.referencePreviews.isEmpty()) Modifier else Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.offload_perm_dialog_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    req.toolTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.offload_perm_dialog_tool_label, req.toolName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    when {
                        req.ownerOnly && req.referencePreviews.isNotEmpty() -> stringResource(R.string.nm_image_upload_cost) // nanoMuse: this may be vision, not generation.
                        req.toolName == "image_generation" -> stringResource(R.string.nm_image_call_consent)
                        else -> req.description
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                // nanoMuse: one approval covers exactly these references, in this order.
                if (req.referencePreviews.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    val label = stringResource(R.string.nm_reference_edit_preview)
                    Text(label, style = MaterialTheme.typography.bodyMedium)
                    // nanoMuse: keep larger batches legible without reordering the photos.
                    req.referencePreviews.chunked(2).forEachIndexed { row, images ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            images.forEachIndexed { index, preview ->
                                Column(Modifier.weight(1f)) {
                                    val ordinal = "#${row * 2 + index + 1}"
                                    Text(ordinal, style = MaterialTheme.typography.labelMedium)
                                    Image(
                                        bitmap = preview.asImageBitmap(),
                                        contentDescription = "$label $ordinal",
                                        modifier = Modifier.fillMaxWidth().height(108.dp),
                                        contentScale = ContentScale.Fit,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Legacy shell image calls cannot prove which turn asked; they require a fresh yes.
                if (!req.oneTimeOnly) MinisButton(
                    onClick = { OffloadPermissionManager.respondToRequest(req.requestId, OffloadPermissionManager.Response.ALLOW_SESSION) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.offload_perm_allow_session))
                }
                // Allow once — no caching; next call re-prompts.
                MinisOutlinedButton(
                    onClick = { OffloadPermissionManager.respondToRequest(req.requestId, OffloadPermissionManager.Response.ALLOW_ONCE) },
                    // nanoMuse: identify the real reference button independently of locale or merged text semantics.
                    modifier = Modifier.fillMaxWidth().then(
                        if (BuildConfig.DEBUG && req.referencePreviews.isNotEmpty()) Modifier.testTag(TEST_REFERENCE_ALLOW_ONCE)
                        else Modifier,
                    ),
                ) {
                    Text(stringResource(R.string.offload_perm_allow_once))
                }
                // Deny in this session — refuse + remember.
                MinisTextButton(
                    onClick = { OffloadPermissionManager.respondToRequest(req.requestId, OffloadPermissionManager.Response.DENY_SESSION) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text(stringResource(R.string.offload_perm_deny_session))
                }
            }
        },
        dismissButton = null,
    )
}
