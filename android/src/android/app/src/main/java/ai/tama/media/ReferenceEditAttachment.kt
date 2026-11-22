package ai.tama.media

import ai.tama.net.NativeOffloadSession
import com.openminis.app.data.model.MediaRef
import com.openminis.app.data.storage.MediaStore
import java.io.File
import java.io.InputStream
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

    fun isLocalEdit(part: JSONObject) = part.optString("type") == "text" && part.optBoolean(LOCAL_EDIT_FIELD)
}
