// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.openminis.app.offload.OffloadPermissionManager
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** Approval for one explicit Test operation, not a preference, account grant, or retry token. */
internal object ImageUploadApproval {
    const val AVATAR_SESSION = "tama-avatar-upload"
    private const val PERMISSION = "image_generation"
    private const val TIMEOUT_MS = 120_000L

    class Blocked : Exception("Image upload was not authorized for this operation")

    /** Thumbnail the exact in-memory input, never a re-read from a mutable file path. */
    fun preview(bytes: ByteArray): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        val edge = maxOf(options.outWidth, options.outHeight)
        var sample = 1
        while (edge.toLong() > 512L * sample) sample *= 2
        options.inSampleSize = sample
        options.inJustDecodeBounds = false
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    class Permit internal constructor(
        private val owner: CoroutineContext,
        private val permission: OffloadPermissionManager.PermissionObservation,
        private val stillCurrent: () -> Boolean,
    ) : AutoCloseable {
        val chatPost = ChatImagePost(::requireCurrent)

        fun requireCurrent() {
            owner.ensureActive()
            if (!permission.isCurrent() || !stillCurrent()) throw Blocked()
        }

        override fun close() = permission.close()
    }

    suspend fun request(
        sessionId: String,
        title: String,
        previews: List<Bitmap> = emptyList(),
        stillCurrent: () -> Boolean,
    ): Permit {
        val permit = Permit(currentCoroutineContext(), OffloadPermissionManager.observePermission(PERMISSION, sessionId), stillCurrent)
        try {
            permit.requireCurrent()
            val approved = withTimeoutOrNull(TIMEOUT_MS) {
                OffloadPermissionManager.checkPermission(PERMISSION, title, sessionId,
                    requireFreshApproval = true, referencePreviews = previews, ownerOnly = true)
            }
            if (approved != true) throw Blocked()
            permit.requireCurrent()
            return permit
        } catch (t: Throwable) {
            permit.close()
            throw t
        }
    }
}
