package ai.tama.media

import ai.tama.net.NativeOffloadSession
import ai.tama.router.ReferenceEditIntent
import com.openminis.app.data.model.MediaRef
import com.openminis.app.data.storage.MediaStore
import java.io.File
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONObject

/** The exact original kept in the user's row, never an inferred chat image or a shell upload. */
internal object ReferenceEditAttachment {
    const val LOCAL_EDIT_FIELD = "tamaLocalReferenceEdit"

    data class Saved(val ref: MediaRef, val original: File)

    fun store(mediaStore: MediaStore, sessionId: String, name: String, mime: String, source: InputStream): Saved? {
        if (!NativeOffloadSession.valid(true, sessionId)) return null
        val ref = mediaStore.saveMediaStreamed(source, mime, sessionId, name) ?: return null
        return Saved(ref, mediaStore.mediaBaseDir.resolve(ref.relativePath))
    }

    private fun isLocalEdit(part: JSONObject) = part.optString("type") == "text" && part.optBoolean(LOCAL_EDIT_FIELD)

    /** Older builds could store a standalone edit as chat. Keep its photo visible, not replayable. */
    fun blocksChatReplay(parts: JSONArray): Boolean {
        if ((0 until parts.length()).any { parts.optJSONObject(it)?.let(::isLocalEdit) == true }) return true
        if (parts.length() != 2) return false
        val caption = parts.optJSONObject(0) ?: return false
        val image = parts.optJSONObject(1) ?: return false
        if (caption.optString("type") != "text" || image.optString("type") != "mediaRef" ||
            image.optJSONObject("value")?.optString("mimeType")?.startsWith("image/") != true) return false
        // This can only suppress replay. It is not evidence of consent or of an editor call.
        return ReferenceEditIntent.select(caption.optString("value"), hasImage = true, person = true,
            parallelTest = true) != null
    }
}
