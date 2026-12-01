// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.media

import android.content.Context
import android.graphics.Bitmap
import com.openminis.app.offload.OffloadPermissionManager as Permissions
import java.util.UUID
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageUploadApprovalHostTest {
    @get:Rule val temp = TemporaryFolder()
    private val session = UUID.randomUUID().toString()
    private val other = UUID.randomUUID().toString()
    private val tool = "image_generation"

    @Before fun setup() {
        Permissions.init(Context(temp.root))
        Permissions.setLevel(tool, Permissions.PermissionLevel.BYPASS)
    }

    @After fun cleanup() {
        Permissions.clearSessionGrants(session)
        Permissions.clearSessionGrants(other)
        Permissions.setLevel(tool, Permissions.PermissionLevel.ASK_ONCE)
    }

    @Test fun onlyOnceCanApproveAnOwnedRequestEvenInBypassMode() = runBlocking {
        val images = listOf(Bitmap(), Bitmap())
        val rejected = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { ImageUploadApproval.request(session, "fixture model", images) { true } }.exceptionOrNull()
        }
        val first = checkNotNull(Permissions.pendingRequest.value)
        assertEquals(session, first.sessionId)
        assertTrue(first.oneTimeOnly && first.ownerOnly)
        assertEquals(images, first.referencePreviews)
        Permissions.respondToRequest(first.requestId, Permissions.Response.ALLOW_SESSION)
        assertTrue(rejected.await() is ImageUploadApproval.Blocked)

        val approved = async(start = CoroutineStart.UNDISPATCHED) {
            ImageUploadApproval.request(other, "fixture model") { true }.use { approval ->
                approval.chatPost.beforePost()
                runCatching { approval.chatPost.beforePost() }.exceptionOrNull()
            }
        }
        val second = checkNotNull(Permissions.pendingRequest.value)
        assertEquals(other, second.sessionId)
        Permissions.respondToRequest(first.requestId, Permissions.Response.ALLOW_ONCE)
        assertFalse(approved.isCompleted)
        Permissions.respondToRequest(second.requestId, Permissions.Response.ALLOW_ONCE)
        assertTrue(approved.await() is ChatImagePost.AlreadyUsed)
        assertNull(Permissions.pendingRequest.value)
    }

    @Test fun revocationAndRecipientChangeAreCheckedAfterTheDialog() = runBlocking {
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { ImageUploadApproval.request(session, "fixture") { true } }.exceptionOrNull()
        }
        val stale = checkNotNull(Permissions.pendingRequest.value)
        Permissions.clearSessionGrants(session)
        Permissions.respondToRequest(stale.requestId, Permissions.Response.ALLOW_ONCE)
        assertTrue(first.await() is ImageUploadApproval.Blocked)

        var current = true
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { ImageUploadApproval.request(other, "fixture") { current } }.exceptionOrNull()
        }
        val req = checkNotNull(Permissions.pendingRequest.value)
        current = false
        Permissions.respondToRequest(req.requestId, Permissions.Response.ALLOW_ONCE)
        assertTrue(second.await() is ImageUploadApproval.Blocked)
    }

    @Test fun cancellingTheOwnerWithdrawsTheRequestBeforeAnotherChatCanApprove() = runBlocking {
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            ImageUploadApproval.request(session, "fixture") { true }.close()
        }
        val stale = checkNotNull(Permissions.pendingRequest.value)
        pending.cancelAndJoin()
        assertNull(Permissions.pendingRequest.value)
        Permissions.respondToRequest(stale.requestId, Permissions.Response.ALLOW_ONCE)
        assertNull(Permissions.pendingRequest.value)
    }
}
