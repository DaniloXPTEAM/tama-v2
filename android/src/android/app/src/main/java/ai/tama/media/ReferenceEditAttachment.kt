package ai.tama.media

import ai.tama.net.NativeOffloadSession
import ai.tama.router.ReferenceEditIntent
import com.openminis.app.data.model.MediaRef
import com.openminis.app.data.storage.MediaStore
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import org.json.JSONArray
import org.json.JSONObject

/** The exact original kept in the user's local edit row, never resized for chat. */
internal object ReferenceEditAttachment {
    const val MAX_COUNT = 2
    const val LOCAL_EDIT_FIELD = "tamaLocalReferenceEdit"

    data class Saved(val ref: MediaRef, val original: File)

    fun store(mediaStore: MediaStore, sessionId: String, name: String, mime: String, source: InputStream): Saved? {
        if (!NativeOffloadSession.valid(true, sessionId)) return null
        val ref = mediaStore.saveMediaStreamed(source, mime, sessionId, name) ?: return null
        return Saved(ref, mediaStore.mediaBaseDir.resolve(ref.relativePath))
    }

    fun storeFromConversation(mediaStore: MediaStore, filesDir: File, sessionId: String, file: File): Saved? {
        val owned = ConversationImages.ownedFile(filesDir, sessionId, file) ?: return null
        val length = owned.length()
        if (length !in 12L..AgnesImages.STUDIO_REFERENCE_BYTES.toLong()) return null
        val bytes = ByteArray(length.toInt())
        DataInputStream(Files.newInputStream(owned.toPath(), LinkOption.NOFOLLOW_LINKS)).use {
            it.readFully(bytes)
            if (it.read() != -1) return null
        }
        if (ConversationImages.ownedFile(filesDir, sessionId, file) != owned) return null
        val mime = AgnesImages.mimeType(bytes) ?: return null
        return store(mediaStore, sessionId, owned.name, mime, bytes.inputStream())
    }

    private fun isLocalEdit(part: JSONObject) = part.optString("type") == "text" && part.optBoolean(LOCAL_EDIT_FIELD)

    /** Older builds could store a standalone edit as chat. Keep its photo visible, not replayable. */
    fun blocksChatReplay(parts: JSONArray): Boolean {
        if ((0 until parts.length()).any { parts.optJSONObject(it)?.let(::isLocalEdit) == true }) return true
        // A legacy edit with exactly the caption and its original references
        // must not re-upload them as ordinary vision history on retry.
        if (parts.length() !in 2..(MAX_COUNT + 1)) return false
        val caption = parts.optJSONObject(0) ?: return false
        if (caption.optString("type") != "text") return false
        for (index in 1 until parts.length()) {
            val image = parts.optJSONObject(index) ?: return false
            if (image.optString("type") != "mediaRef" ||
                image.optJSONObject("value")?.optString("mimeType")?.startsWith("image/") != true) return false
        }
        // This can only suppress replay. It is not evidence of consent or of an editor call.
        return ReferenceEditIntent.select(caption.optString("value"), hasImage = true, person = true,
            parallelTest = true) != null
    }
}
