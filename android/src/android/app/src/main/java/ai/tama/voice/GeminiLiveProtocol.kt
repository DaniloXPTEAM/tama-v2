package ai.tama.voice

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/** Gemini Developer API Live. This is not the TTS, transcription or chat SSE protocol. */
internal object GeminiLiveProtocol {
    const val MODEL = "gemini-3.1-flash-live-preview"
    const val BASE = "https://generativelanguage.googleapis.com/v1beta"
    const val URL = "wss://generativelanguage.googleapis.com/ws/" +
        "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    const val INPUT_RATE = 16_000
    const val OUTPUT_RATE = 24_000
    const val INPUT_FRAME_BYTES = 640 // 20 ms, signed little-endian PCM16, mono
    const val MAX_MESSAGE = 512 * 1024
    private const val MAX_AUDIO = 96 * 1024
    private val outputMime = Regex("audio/pcm(?:\\s*;\\s*rate=24000)?(?:\\s*;\\s*channels=1)?")

    fun setup(): String = JSONObject().put("setup", JSONObject()
        .put("model", "models/$MODEL")
        .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO")))
        .put("realtimeInputConfig", JSONObject().put("activityHandling", "START_OF_ACTIVITY_INTERRUPTS")))
        .toString()

    fun audio(bytes: ByteArray): String {
        if (bytes.size !in 2..INPUT_FRAME_BYTES || bytes.size % 2 != 0) throw LiveFailure(LiveEnd.AUDIO)
        return JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject()
            .put("mimeType", "audio/pcm;rate=$INPUT_RATE")
            .put("data", Base64.getEncoder().encodeToString(bytes)))).toString()
    }

    internal sealed interface Message {
        data object Ready : Message
        data object Interrupt : Message
        data object Closing : Message
        data object Ignore : Message
        class Audio(val pcm: List<ByteArray>) : Message
    }

    fun parse(text: String): Message = try {
        if (text.length > MAX_MESSAGE) throw LiveFailure(LiveEnd.PROTOCOL)
        val root = JSONObject(text)
        // There is no tool dispatcher on this path, including when a server insists on one.
        if (root.has("toolCall") || root.has("error")) throw LiveFailure(LiveEnd.PROTOCOL)
        when {
            root.has("goAway") -> Message.Closing
            root.has("setupComplete") -> { root.getJSONObject("setupComplete"); Message.Ready }
            root.has("serverContent") -> content(root.getJSONObject("serverContent"))
            else -> Message.Ignore // usage, resumption and other non-audio metadata are not retained
        }
    } catch (e: LiveFailure) {
        throw e
    } catch (_: Exception) {
        throw LiveFailure(LiveEnd.PROTOCOL) // metadata may contain private text; never surface it
    }

    private fun content(content: JSONObject): Message {
        if (content.optBoolean("interrupted")) return Message.Interrupt // any audio here is from the old reply
        val parts = content.optJSONObject("modelTurn")?.optJSONArray("parts") ?: return Message.Ignore
        val pcm = mutableListOf<ByteArray>()
        var total = 0
        for (i in 0 until parts.length()) {
            val part = parts.getJSONObject(i)
            if (part.has("functionCall") || part.has("executableCode")) throw LiveFailure(LiveEnd.PROTOCOL)
            if (!part.has("inlineData")) continue // do not persist text, thoughts or transcriptions
            val data = part.getJSONObject("inlineData")
            if (!outputMime.matches(data.getString("mimeType"))) throw LiveFailure(LiveEnd.PROTOCOL)
            val base64 = data.getString("data")
            if (base64.length > (MAX_AUDIO + 2) / 3 * 4) throw LiveFailure(LiveEnd.PROTOCOL)
            val bytes = Base64.getDecoder().decode(base64)
            total += bytes.size
            if (bytes.isEmpty() || bytes.size % 2 != 0 || total > MAX_AUDIO) throw LiveFailure(LiveEnd.PROTOCOL)
            pcm += bytes
        }
        return if (pcm.isEmpty()) Message.Ignore else Message.Audio(pcm)
    }
}
