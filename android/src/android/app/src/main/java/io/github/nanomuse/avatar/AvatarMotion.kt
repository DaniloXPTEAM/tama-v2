package io.github.nanomuse.avatar

import ai.tama.media.ImageUploadApproval // nanoMuse
import com.openminis.app.R

import android.content.Context
import com.openminis.app.logging.AppLogger
import io.github.nanomuse.media.MediaModels
import io.github.nanomuse.media.VideoGen
import io.github.nanomuse.ui.avatar.AgentMood
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * The face in motion: one short looping clip per mood, drawn from that mood's pose by the video
 * model — Muse's fixed set: a head shake and a sway at rest, the crystal ball while waiting, the
 * five-pointed star when pleased, headphones and a laptop while working. Clips live next to the
 * pictures (`avatar/motion/<mood>.mp4`) and the header plays whichever exists for the current
 * mood, falling back to the still picture. Clips are made one after another (each takes a few
 * minutes and costs the user per second) and only when a video model is set. A clip drawn here
 * goes with the face to the account's other devices, and theirs come here, through the profile's
 * `clips` ([io.github.nanomuse.cloud.ProfileSync], relay 0.29); the person's own clip
 * ([OwnClip]) stays on this phone.
 */
object AvatarMotion {
    private const val TAG = "AvatarMotion"
    const val SECONDS = 4

    /** The moods that get a clip, in the order they are drawn: the one seen most first. */
    val animated: List<AgentMood> = listOf(AgentMood.IDLE, AgentMood.WORKING, AgentMood.WAITING, AgentMood.HAPPY)

    data class Progress(
        val done: Int,
        val total: Int,
        val failed: List<AgentMood>,
        val running: Boolean,
        val current: AgentMood? = null,
        val stage: VideoGen.Progress? = null,
        val error: String? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress
    private val _clips = MutableStateFlow<Map<AgentMood, File>>(emptyMap())
    /** The clips on disk, by mood. */
    val clips: StateFlow<Map<AgentMood, File>> = _clips

    private fun dir(): File = File(AvatarStore.root(), "motion").apply { mkdirs() }
    fun clipFile(mood: AgentMood): File = File(dir(), mood.name.lowercase() + ".mp4")

    fun init() { rescan() }

    fun rescan() {
        _clips.value = AgentMood.entries.mapNotNull { m -> clipFile(m).takeIf { it.exists() && it.length() > 0 }?.let { m to it } }.toMap()
    }

    /** A new face, or none: the old clips belonged to the old face. */
    fun clear() {
        job?.cancel()
        _progress.value = null
        dir().listFiles()?.forEach { it.delete() }
        rescan()
    }

    /** True when a video model is set and the user has not turned the animation off. */
    fun enabled(context: Context): Boolean = MediaModels.animateAvatar(context) && MediaModels.videoEndpoint(context) != null

    // nanoMuse: video batches have no exact-model automatic approval yet.
    private fun requireManualVideoMode(context: Context) = ai.tama.media.AutomaticVideoGuard.requireAllowed(
        parallelTest = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test",
        automatic = { ai.tama.router.AutoModelStore.enabled(context) },
    )

    /**
     * Draws the missing clips (all of them with [force]). No-op without a face or a video model.
     * Returns false when nothing was started.
     */
    fun animateAll(context: Context, force: Boolean = false): Boolean {
        if (!AvatarStore.baseFile().exists()) return false
        val todo = animated.filter { force || !clipFile(it).exists() }
        if (todo.isEmpty()) return false
        // nanoMuse: the explicit batch cannot bypass automatic-mode authorization.
        try { requireManualVideoMode(context) } catch (_: ai.tama.media.AutomaticVideoGuard.Blocked) {
            job?.cancel()
            _progress.value = Progress(0, todo.size, emptyList(), running = false,
                error = context.getString(com.openminis.app.R.string.nm_avatar_auto_unavailable))
            return false
        }
        // nanoMuse: refuse before resolving a key, and stop any previous batch.
        if (!ai.tama.pricing.ModelCostGuard.permits()) {
            job?.cancel()
            _progress.value = Progress(0, todo.size, emptyList(), running = false,
                error = context.getString(com.openminis.app.R.string.nm_model_cost_blocked))
            return false
        }
        val selectedEndpoint = MediaModels.videoEndpoint(context) ?: return false
        // nanoMuse: the parallel package does not follow later in-place route edits.
        val parallel = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        val ep = if (parallel) selectedEndpoint.copy(instance = selectedEndpoint.instance.copy()) else selectedEndpoint
        val choice = MediaModels.videoChoiceRevision()
        val account = ai.tama.router.AutoModelRuntime.accountRevision()
        val policy = ai.tama.router.AutoModelStore.automaticPolicyRevision()
        val cost = ai.tama.pricing.ModelCostGuard.observe()
        job?.cancel()
        _progress.value = Progress(0, todo.size, emptyList(), running = true)
        job = scope.launch {
            val failed = mutableListOf<AgentMood>()
            var lastError: String? = null
            todo.forEachIndexed { i, mood ->
                _progress.value = Progress(i, todo.size, failed.toList(), running = true, current = mood)
                val frame = AvatarStore.decodeBitmap(AvatarStore.moodFile(mood).takeIf { it.exists() } ?: AvatarStore.baseFile())
                if (frame == null) { failed += mood; return@forEachIndexed }
                val result = runCatching {
                    suspend fun render(before: () -> Unit) = VideoGen.imageToVideo(ep, frame, motionPrompt(mood), SECONDS,
                        beforeRequest = before) { stage ->
                        _progress.value = Progress(i, todo.size, failed.toList(), running = true, current = mood, stage = stage)
                    }
                    if (!parallel) render { requireManualVideoMode(context) }
                    else {
                        // nanoMuse: each selected clip sends a frame. Show it and recheck the route at every network step.
                        val host = runCatching { java.net.URI(ep.host).host }.getOrNull() ?: ep.label
                        val target = io.github.nanomuse.net.ProviderReach.redactedText("${ep.model} ($host)", listOf(ep.apiKey), 128)
                        ImageUploadApproval.request(ImageUploadApproval.AVATAR_SESSION,
                            context.getString(R.string.nm_image_upload_once, target), listOf(frame)) {
                            requireManualVideoMode(context)
                            choice == MediaModels.videoChoiceRevision() && account == ai.tama.router.AutoModelRuntime.accountRevision() &&
                                policy == ai.tama.router.AutoModelStore.automaticPolicyRevision() && cost.isCurrent() && MediaModels.videoEndpoint(context) == ep
                        }.use { approval -> render(approval::requireCurrent) }
                    }
                }
                result.onSuccess { bytes ->
                    val f = clipFile(mood)
                    val tmp = File(f.parentFile, f.name + ".tmp")
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
                    rescan()
                    // the account's other devices take this clip instead of drawing their own (relay 0.29)
                    io.github.nanomuse.cloud.ProfileSync.shareClip(context, mood, bytes)
                }.onFailure { e ->
                    // nanoMuse: these local refusals stop the batch before another clip is sent.
                    val localRefusal = when (e) {
                        is ai.tama.media.AutomaticVideoGuard.Blocked -> com.openminis.app.R.string.nm_avatar_auto_unavailable
                        is ai.tama.media.MediaModelChangeGuard.Blocked -> com.openminis.app.R.string.nm_media_model_change_blocked
                        is ImageUploadApproval.Blocked -> R.string.nm_image_permission_needed
                        else -> null
                    }
                    if (localRefusal != null) {
                        _progress.value = Progress(i, todo.size, failed.toList() + mood, running = false,
                            error = context.getString(localRefusal))
                        return@launch
                    }
                    // nanoMuse: a local cost refusal stops the whole batch, not just this clip.
                    if (ai.tama.pricing.ModelCostGuard.causedByBlock(e)) {
                        _progress.value = Progress(i, todo.size, failed.toList() + mood, running = false,
                            error = context.getString(com.openminis.app.R.string.nm_model_cost_blocked))
                        return@launch
                    }
                    if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        AppLogger.warning(TAG, "clip failed")
                        lastError = context.getString(com.openminis.app.R.string.nm_error_private_generic)
                    } else {
                        AppLogger.warning(TAG, "clip $mood failed: ${e.message}")
                        lastError = e.message
                    }
                    failed += mood
                }
            }
            _progress.value = Progress(todo.size, todo.size, failed.toList(), running = false, error = lastError)
        }
        return true
    }

    fun cancel() {
        job?.cancel()
        _progress.value = _progress.value?.copy(running = false)
    }

    /** [cancel], and wait for the run to end: the account is leaving and its folder is about to move. */
    suspend fun stop() {
        val j = job
        cancel()
        j?.let { runCatching { it.join() } }
    }

    fun clearProgress() { if (_progress.value?.running == false) _progress.value = null }

    /** Muse's fixed motions, one per mood, on top of the pose picture. */
    internal fun motionPrompt(mood: AgentMood): String {
        val action = when (mood) {
            AgentMood.IDLE -> "The character stays in place and gently shakes its head left and right while its round body sways very slightly, calm and friendly, like the idle animation of a mascot."
            AgentMood.WAITING -> "The character holds a small glowing crystal ball in its hands and plays with it, turning it slowly and peeking into it with curiosity."
            AgentMood.HAPPY -> "The character plays happily with a small golden five-pointed star, tossing it up a little and catching it, bouncing gently with joy."
            AgentMood.WORKING -> "The character wears headphones and types busily on the small laptop in front of it, nodding slightly to the rhythm, focused and content."
            AgentMood.ERROR -> "The character looks a little flustered, a sweat drop on its brow, then takes a breath and settles."
        }
        return "$action Plain white background, static camera, no zoom, no cuts, soft even studio lighting, the same 3D toy look as the picture throughout, " +
            "nothing else appears in the frame, and the motion loops naturally with the character back in its starting pose at the end."
    }
}
