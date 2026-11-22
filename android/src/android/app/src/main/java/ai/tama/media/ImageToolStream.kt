package ai.tama.media

import com.openminis.app.data.model.LLMStreamChunk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow

/** Quarantine textual imitations. The signal is neither tool evidence nor a retry trigger. */
internal object ImageToolStream {
    fun filter(upstream: Flow<LLMStreamChunk>, onTranscript: suspend () -> Unit): Flow<LLMStreamChunk> = flow {
        val filter = ImageRawToolFilter()
        var reported = false
        suspend fun emitText(text: String) {
            if (filter.suppressed) {
                if (!reported) {
                    reported = true
                    onTranscript()
                }
            } else if (text.isNotEmpty()) emit(LLMStreamChunk.Text(text))
        }
        upstream.collect { chunk ->
            if (chunk is LLMStreamChunk.Text) {
                emitText(filter.push(chunk.text))
            } else {
                // Classify a held suffix before the terminal event, not after it.
                if (chunk is LLMStreamChunk.Finished) emitText(filter.finish())
                emit(chunk)
            }
        }
        emitText(filter.finish())
    }
}
