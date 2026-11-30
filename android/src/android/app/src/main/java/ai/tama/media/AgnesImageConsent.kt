package ai.tama.media

import io.github.nanomuse.avatar.ImageGen
import java.util.concurrent.atomic.AtomicBoolean

/** In-memory authority for one operation, not price evidence or a setting. */
internal class AgnesImageConsent private constructor(
    private val endpoint: ImageGen.Endpoint,
    val operation: Operation,
    private val prompt: String,
    private val size: String,
    private val validate: () -> Unit,
) {
    enum class Operation(val hasReference: Boolean) { GENERATE(false), EDIT(true), QUICK_TEST(false) }

    private val posted = AtomicBoolean()

    fun requireCurrent(target: ImageGen.Endpoint, hasReference: Boolean) {
        if (target != endpoint || hasReference != operation.hasReference) throw ImageDispatch.AuthorizationChanged()
        validate()
    }

    fun requirePayload(prompt: String, size: String) {
        if (prompt != this.prompt || size != this.size) throw ImageDispatch.AuthorizationChanged()
    }

    fun beforePost(target: ImageGen.Endpoint, hasReference: Boolean) {
        requireCurrent(target, hasReference)
        if (!posted.compareAndSet(false, true)) throw ImageDispatch.AuthorizationChanged()
    }

    companion object {
        suspend fun request(
            gate: MediaImageGate, endpoint: ImageGen.Endpoint, prompt: String, size: String, sessionId: String?,
            operation: Operation, validate: () -> Unit,
        ): AgnesImageConsent? {
            validate()
            if (!gate.allow(endpoint, prompt, size, sessionId, freshApproval = true)) return null
            return AgnesImageConsent(endpoint, operation, prompt, size, validate)
        }
    }
}
