package com.openminis.app.ui.components

import ai.tama.media.AgnesImages
import ai.tama.media.AgnesQuickImageTest
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.openminis.app.BuildConfig
import com.openminis.app.R
import com.openminis.app.offload.OffloadPermissionManager
import com.openminis.app.ui.chat.OffloadPermissionDialog
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.LLMMediaAttachment
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.normalizeModalityName
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.logging.AppLogger
import com.openminis.app.provider.ProviderFactory
import com.openminis.app.provider.openai.OpenAIProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import androidx.compose.runtime.rememberCoroutineScope

private const val TAG = "QuickTest"

/**
 * [T-android-model-quick-test] A lightweight half-sheet that fires
 * modality-matched smoke tests against one model so the user can confirm
 * "this model + credential actually works" without leaving the provider
 * screen. Mirrors iOS `ModelQuickTestSheet`.
 *
 * Up to 3 applicable tests run CONCURRENTLY, each with its own
 * running / success / failure state laid out as a stacked card.
 */

/** One testable capability. Priority order (most distinctive first) is
 *  imageGen > speechOut > transcription > text. */
enum class QuickTestKind {
    IMAGE_GEN,
    SPEECH_OUT,
    TRANSCRIPTION,
    TEXT;

    val titleRes: Int
        get() = when (this) {
            TEXT -> R.string.quicktest_kind_text
            IMAGE_GEN -> R.string.quicktest_kind_image
            SPEECH_OUT -> R.string.quicktest_kind_speech
            TRANSCRIPTION -> R.string.quicktest_kind_transcription
        }

    val icon: ImageVector
        get() = when (this) {
            TEXT -> Icons.Outlined.TextFields
            IMAGE_GEN -> Icons.Outlined.Image
            SPEECH_OUT -> Icons.Outlined.GraphicEq
            TRANSCRIPTION -> Icons.Outlined.Mic
        }
}

/** Result state of a single test run. */
sealed class QuickTestState {
    object Ready : QuickTestState()
    object Running : QuickTestState()
    data class TextReply(val text: String) : QuickTestState()
    data class ImageReply(val data: ByteArray) : QuickTestState()
    /** [T-android-provider-voice] Synthesized audio bytes, playable in place. */
    data class AudioReply(val data: ByteArray) : QuickTestState()
    data class Failure(val message: String) : QuickTestState()
}

/** Mutable per-run holder observed by its card. */
private class QuickTestRun(val kind: QuickTestKind) {
    var state by mutableStateOf<QuickTestState>(QuickTestState.Running)
    var elapsedMs by mutableStateOf(0L)
}

/**
 * Top-3 most distinctive applicable test kinds for [entry]. A model is
 * testable for a kind when its effective modality exposes that capability.
 * Text is always included as a baseline if the model has text output;
 * if nothing matches we fall back to text so there is always one test.
 */
internal fun applicableKinds(entry: ModelEntry): List<QuickTestKind> {
    val model = entry.model
    // nanoMuse: the two exact image IDs cannot be probed via chat, even with legacy metadata.
    if (AgnesImages.imageOnlyInTest(model.id)) return listOf(QuickTestKind.IMAGE_GEN)
    val outputs = (model.outputModalities ?: emptyList()).map { it.normalizeModalityName() }
    val inputs = (model.inputModalities ?: emptyList()).map { it.normalizeModalityName() }
    val kinds = mutableListOf<QuickTestKind>()
    if ("image" in outputs) kinds.add(QuickTestKind.IMAGE_GEN)
    if ("audio" in outputs) kinds.add(QuickTestKind.SPEECH_OUT)
    if ("audio" in inputs) kinds.add(QuickTestKind.TRANSCRIPTION)
    // outputModalities null/empty ⇒ text-out (documented convention), so text
    // is applicable whenever the list is empty OR explicitly contains text.
    if (outputs.isEmpty() || "text" in outputs) kinds.add(QuickTestKind.TEXT)
    if (kinds.isEmpty()) kinds.add(QuickTestKind.TEXT)
    return kinds.take(3)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickTestSheet(
    entry: ModelEntry,
    providerRepository: ProviderRepository,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val testApp = BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
    val imageTestSessionId = remember(entry.id) {
        if (testApp) AgnesQuickImageTest.SESSION_PREFIX + java.util.UUID.randomUUID() else null
    }
    androidx.compose.runtime.DisposableEffect(imageTestSessionId) {
        onDispose { imageTestSessionId?.let(OffloadPermissionManager::clearSessionGrants) }
    }
    val runs = remember(entry.id) {
        mutableStateListOf<QuickTestRun>().apply {
            applicableKinds(entry).forEach { kind ->
                add(QuickTestRun(kind).also { if (testApp && kind == QuickTestKind.IMAGE_GEN) it.state = QuickTestState.Ready })
            }
        }
    }
    val isRunning by remember { derivedStateOf { runs.any { it.state is QuickTestState.Running } } }

    // nanoMuse: opening a sheet isn't a request to buy an image. Run that lane only on a tap.
    androidx.compose.runtime.LaunchedEffect(entry.id) {
        runAll(scope, context, entry, providerRepository, runs.filterNot { it.state == QuickTestState.Ready }, imageTestSessionId)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            // Toolbar row: title + Run again / Done.
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.quicktest_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { runAll(scope, context, entry, providerRepository, runs, imageTestSessionId) },
                    enabled = !isRunning,
                ) {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = stringResource(if (runs.any { it.state == QuickTestState.Ready })
                            R.string.nm_quick_image_run else R.string.quicktest_run_again),
                    )
                }
                MinisTextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.quicktest_done))
                }
            }

            Spacer(Modifier.height(8.dp))

            // Header: icon + name + id.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .background(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            RoundedCornerShape(8.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.Bolt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        entry.model.displayName,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        entry.model.id,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            runs.forEach { run ->
                TestCard(run, if (run.state != QuickTestState.Ready) null else {
                    { runAll(scope, context, entry, providerRepository, listOf(run), imageTestSessionId) }
                })
                Spacer(Modifier.height(10.dp))
            }
        }
    }
    if (imageTestSessionId != null) OffloadPermissionDialog(quickTestSessionId = imageTestSessionId)
}

@Composable
private fun TestCard(run: QuickTestRun, start: (() -> Unit)? = null) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                MaterialTheme.colorScheme.surfaceContainerLow,
                RoundedCornerShape(12.dp),
            )
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                run.kind.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(run.kind.titleRes),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            StatusBadge(run)
        }
        Spacer(Modifier.height(8.dp))
        TestContent(run)
        if (start != null) MinisButton(onClick = start) { Text(stringResource(R.string.nm_quick_image_run)) }
    }
}

@Composable
private fun StatusBadge(run: QuickTestRun) {
    when (val s = run.state) {
        QuickTestState.Ready -> Unit
        is QuickTestState.Running -> CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
        )
        is QuickTestState.Failure -> Icon(
            Icons.Filled.Cancel,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(18.dp),
        )
        else -> Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            if (run.elapsedMs > 0) {
                Spacer(Modifier.width(4.dp))
                Text(
                    String.format("%.1fs", run.elapsedMs / 1000.0),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TestContent(run: QuickTestRun) {
    when (val s = run.state) {
        QuickTestState.Ready -> Text(stringResource(R.string.nm_image_call_consent), style = MaterialTheme.typography.bodySmall)
        is QuickTestState.Running -> Text(
            stringResource(R.string.quicktest_testing),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        is QuickTestState.TextReply -> Text(
            s.text,
            style = MaterialTheme.typography.bodyMedium,
        )
        is QuickTestState.ImageReply -> {
            val bmp = remember(s.data) {
                runCatching { BitmapFactory.decodeByteArray(s.data, 0, s.data.size) }.getOrNull()
            }
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .background(
                            MaterialTheme.colorScheme.surfaceContainer,
                            RoundedCornerShape(8.dp),
                        ),
                )
            } else {
                Text(
                    "Received ${s.data.size} bytes (couldn't decode preview)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        is QuickTestState.AudioReply -> AudioReplyContent(s.data)
        is QuickTestState.Failure -> Text(
            s.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * [T-android-provider-voice] Playable synthesized-audio result. Writes the
 * bytes to a cache file and drives a MediaPlayer; auto-plays once on first
 * appearance (mirrors iOS Quick Test playing the returned clip).
 */
@Composable
private fun AudioReplyContent(data: ByteArray) {
    val context = LocalContext.current
    var isPlaying by remember { mutableStateOf(false) }
    val player = remember { android.media.MediaPlayer() }
    val file = remember(data) {
        java.io.File(context.cacheDir, "quicktest-audio-${data.hashCode()}.bin").apply {
            writeBytes(data)
        }
    }

    fun play() {
        runCatching {
            player.reset()
            player.setDataSource(file.absolutePath)
            player.setOnCompletionListener { isPlaying = false }
            player.prepare()
            player.start()
            isPlaying = true
        }.onFailure {
            AppLogger.warning(TAG, "[QuickTest] audio playback failed: ${it.message}")
            isPlaying = false
        }
    }

    androidx.compose.runtime.LaunchedEffect(file) { play() }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            runCatching { player.release() }
            runCatching { file.delete() }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { if (!isPlaying) play() }) {
            Icon(
                if (isPlaying) Icons.Outlined.GraphicEq else Icons.Filled.PlayArrow,
                contentDescription = stringResource(
                    if (isPlaying) R.string.quicktest_audio_play else R.string.quicktest_audio_replay,
                ),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            "%.1f KB".format(data.size / 1024.0),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Reset every run to Running and fire each test concurrently. */
private fun runAll(
    scope: CoroutineScope,
    context: android.content.Context,
    entry: ModelEntry,
    providerRepository: ProviderRepository,
    requested: List<QuickTestRun>,
    imageTestSessionId: String?,
) {
    val runs = requested.filterNot { it.state == QuickTestState.Running && imageTestSessionId != null && it.kind == QuickTestKind.IMAGE_GEN }
    runs.forEach { it.state = QuickTestState.Running; it.elapsedMs = 0 }
    runs.forEach { run ->
        AppLogger.info(TAG, "[QuickTest] start model=${entry.model.id} kind=${run.kind}")
        scope.launch {
            val start = System.currentTimeMillis()
            val result = performTest(run.kind, entry, providerRepository, context, imageTestSessionId)
            run.elapsedMs = System.currentTimeMillis() - start
            run.state = result
            when (result) {
                is QuickTestState.Failure ->
                    AppLogger.warning(TAG, "[QuickTest] FAIL model=${entry.model.id} kind=${run.kind}: ${result.message}")
                else ->
                    AppLogger.info(TAG, "[QuickTest] OK model=${entry.model.id} kind=${run.kind} in ${run.elapsedMs}ms")
            }
        }
    }
}

/** Run one smoke test against a real provider (no mocks). */
internal suspend fun performTest(
    kind: QuickTestKind,
    entry: ModelEntry,
    providerRepository: ProviderRepository,
    context: android.content.Context,
    imageTestSessionId: String? = null,
): QuickTestState = withContext(Dispatchers.IO) {
    // nanoMuse: provider errors can echo prompts or credentials. Keep only known
    // local messages in the parallel app; an image failure may still be billable.
    fun failure(msg: String): QuickTestState.Failure {
        if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test")
            return QuickTestState.Failure(msg)
        val allowed = listOf(
            context.getString(R.string.quicktest_voice_unsupported),
            context.getString(R.string.quicktest_no_audio),
            context.getString(R.string.quicktest_clip_failed),
            context.getString(R.string.quicktest_image_unsupported),
            context.getString(R.string.quicktest_speech_unavailable),
            context.getString(R.string.nm_model_cost_blocked), // nanoMuse: locally authored refusal
        )
        val generic = context.getString(if (kind == QuickTestKind.IMAGE_GEN) R.string.nm_image_request_failed
            else R.string.nm_error_private_generic)
        return QuickTestState.Failure(ai.tama.net.ProviderErrorPrivacy.localOrGeneric(msg, allowed, generic))
    }
    // nanoMuse: a test is a real model request, not evidence of a free plan.
    fun requestFailure(error: Throwable, fallback: String): QuickTestState.Failure {
        if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test" &&
            error is kotlinx.coroutines.CancellationException) throw error
        return failure(if (ai.tama.pricing.ModelCostGuard.causedByBlock(error))
            context.getString(R.string.nm_model_cost_blocked) else error.message ?: fallback)
    }
    // nanoMuse: exact Agnes image mode resolves capability/account/price before
    // asking for one call, and sends through the same dedicated client as chat.
    if (kind != QuickTestKind.IMAGE_GEN && AgnesImages.imageOnlyInTest(entry.model.id)) {
        return@withContext QuickTestState.Failure(context.getString(R.string.nm_image_capability_missing))
    }
    if (kind == QuickTestKind.IMAGE_GEN && BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
        val saved = providerRepository.instance(entry.providerInstanceId)
        if (AgnesImages.imageOnlyInTest(entry.model.id) || saved?.let(AgnesImages::account) == true) {
            return@withContext when (val result = AgnesQuickImageTest.run(context, providerRepository, entry, imageTestSessionId)) {
                is AgnesQuickImageTest.Result.Picture -> QuickTestState.ImageReply(result.bytes)
                is AgnesQuickImageTest.Result.Blocked -> QuickTestState.Failure(
                    ai.tama.media.CustomImageRoute.withRetryHint(context, context.getString(result.message), result.retryAfterSeconds),
                )
            }
        }
        val imageGen = io.github.nanomuse.avatar.ImageGen
        if (imageGen.freeImagesOnly(context) || imageGen.freeImagesOnly(context, entry.providerInstanceId))
            return@withContext QuickTestState.Failure(context.getString(R.string.nm_image_free_only_action))
    }
    if (!ai.tama.pricing.ModelCostGuard.permits())
        return@withContext failure(context.getString(R.string.nm_model_cost_blocked))

    val instance = providerRepository.instance(entry.providerInstanceId)
        ?: return@withContext failure("Provider instance not found.")
    // [T-android-keyless-provider-selection] usableApiKey, NOT loadApiKey.
    //
    // A self-hosted OpenAI/Anthropic-compatible endpoint (ollama, LM Studio,
    // LiteLLM, an unauthenticated internal gateway) legitimately stores no key,
    // so `loadApiKey` returns null and Quick Test refused to run at all —
    // reporting "No API key configured" for a provider that needs none, before
    // any request was attempted. That is the same local short-circuit the
    // refresh path had (f2be9a834); the credential decision belongs to the
    // server, not to a pre-flight null check.
    //
    // `usableApiKey` substitutes "" exactly where an empty key is a valid
    // configuration (`ProviderInstance.allowsEmptyAPIKey`) and still returns
    // null for an official endpoint with no key, so providers that genuinely
    // require one keep failing fast with the same message.
    val apiKey = providerRepository.usableApiKey(instance)
        ?: return@withContext failure("No API key configured for this provider.")

    // [T-android-provider-voice] Speech tests route through the VoiceProvider
    // stack (vendor adapters + endpoints), NOT the chat provider — mirrors iOS
    // ModelQuickTestSheet .speechOut / .transcription.
    if (kind == QuickTestKind.SPEECH_OUT || kind == QuickTestKind.TRANSCRIPTION) {
        val voice = com.openminis.app.provider.voice.VoiceProviderFactory.make(instance, apiKey)
            ?: return@withContext failure(context.getString(R.string.quicktest_voice_unsupported))
        return@withContext when (kind) {
            QuickTestKind.SPEECH_OUT -> {
                if (!voice.supportsVoiceOutput) {
                    failure(context.getString(R.string.quicktest_voice_unsupported))
                } else {
                    runCatching {
                        // The selected entry id is the model AND the voice id
                        // (template voices carry the voice id as the model id) —
                        // iOS 0a52bdbf: pass entry.model.id for both so the test
                        // speaks in THAT voice, not the vendor default.
                        // nanoMuse: the cost guard can change during setup.
                        ai.tama.pricing.ModelCostGuard.requireAllowed()
                        val data = voice.synthesize(
                            com.openminis.app.provider.voice.VoiceOutputRequest(
                                input = "Hi! This is TAMA AI testing text to speech.",
                                model = entry.model.id,
                                voice = entry.model.id,
                                // nanoMuse: use the native format for fixed-format speech APIs.
                                responseFormat = voice.preferredOutputFormat(entry.model.id),
                            ),
                        )
                        if (data.isEmpty()) {
                            failure(context.getString(R.string.quicktest_no_audio))
                        } else {
                            QuickTestState.AudioReply(data)
                        }
                    }.getOrElse { requestFailure(it, "Speech request failed.") }
                }
            }
            else -> { // TRANSCRIPTION
                if (!voice.supportsVoiceInput) {
                    failure(context.getString(R.string.quicktest_voice_unsupported))
                } else {
                    val spoken = "Hello from TAMA AI, testing speech to text."
                    val clip = synthesizeTestClip(context, spoken)
                        ?: return@withContext failure(context.getString(R.string.quicktest_clip_failed))
                    runCatching {
                        // nanoMuse: recheck after synthesizing the local test clip.
                        ai.tama.pricing.ModelCostGuard.requireAllowed()
                        val resp = voice.transcribe(
                            com.openminis.app.provider.voice.VoiceInputRequest(
                                audioData = clip,
                                model = entry.baseModel.id,
                                language = "en",
                                resolvedModel = entry.model,
                            ),
                        )
                        val heard = resp.text.trim().ifEmpty { "(empty transcription)" }
                        QuickTestState.TextReply(
                            context.getString(R.string.quicktest_transcript_result, spoken, heard),
                        )
                    }.getOrElse { requestFailure(it, "Transcription request failed.") }
                }
            }
        }
    }

    val provider = runCatching {
        ProviderFactory.create(instance, apiKey, entry.model, context, record = false) // nanoMuse: a test is not a chat turn; the image test needs the concrete provider
    }.getOrElse { return@withContext failure(it.message ?: "Couldn't create provider.") }

    when (kind) {
        QuickTestKind.TEXT -> {
            runCatching {
                val resp = provider.sendMessage(
                    messages = listOf(
                        LLMMessage(
                            role = LLMMessage.Role.USER,
                            content = "Hi! I'm setting you up in TAMA AI. Say hello back in one short, friendly sentence.",
                        ),
                    ),
                    systemPrompt = null,
                    maxTokens = 128,
                    temperature = null,
                )
                val text = resp.text.trim()
                QuickTestState.TextReply(
                    text.ifEmpty { context.getString(R.string.quicktest_empty_reply) },
                )
            }.getOrElse { requestFailure(it, "Request failed.") }
        }

        QuickTestKind.IMAGE_GEN -> {
            val openAI = provider as? OpenAIProvider
                ?: return@withContext failure(context.getString(R.string.quicktest_image_unsupported))
            runCatching {
                val resp = openAI.generateImage(
                    prompt = "A friendly cute mascot logo for an app called TAMA AI, minimalist, centered, soft colors",
                    n = 1,
                    size = "1024x1024",
                    quality = null,
                )
                val img = resp.mediaAttachments.firstOrNull {
                    it.type == LLMMediaAttachment.MediaType.IMAGE
                } ?: return@runCatching failure(context.getString(R.string.quicktest_no_image))
                QuickTestState.ImageReply(img.data)
            }.getOrElse { requestFailure(it, "Image request failed.") }
        }

        // Handled above.
        QuickTestKind.SPEECH_OUT, QuickTestKind.TRANSCRIPTION ->
            failure(context.getString(R.string.quicktest_speech_unavailable))
    }
}

/**
 * [T-android-provider-voice] Synthesize a short English test clip as a WAV via
 * the system TextToSpeech engine (no bundled audio asset). Android equivalent
 * of iOS synthesizeTestWAV (AVSpeechSynthesizer buffer capture); Android's
 * synthesizeToFile already writes a WAV container. Returns null on any
 * engine/init failure (caller reports a friendly message). 15 s guard so a
 * stuck engine can't hang the test card forever.
 */
private suspend fun synthesizeTestClip(context: android.content.Context, text: String): ByteArray? {
    val file = java.io.File(context.cacheDir, "quicktest-clip-${System.currentTimeMillis()}.wav")
    return try {
        kotlinx.coroutines.withTimeoutOrNull(15_000) {
            kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                var tts: android.speech.tts.TextToSpeech? = null
                fun finish(ok: Boolean) {
                    runCatching { tts?.shutdown() }
                    if (cont.isActive) cont.resumeWith(Result.success(ok))
                }
                tts = android.speech.tts.TextToSpeech(context) { status ->
                    if (status != android.speech.tts.TextToSpeech.SUCCESS) {
                        finish(false)
                        return@TextToSpeech
                    }
                    tts?.language = java.util.Locale.US
                    tts?.setOnUtteranceProgressListener(
                        object : android.speech.tts.UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {}
                            override fun onDone(utteranceId: String?) = finish(true)
                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) = finish(false)
                            override fun onError(utteranceId: String?, errorCode: Int) = finish(false)
                        },
                    )
                    val result = tts?.synthesizeToFile(text, android.os.Bundle(), file, "quicktest-clip")
                    if (result != android.speech.tts.TextToSpeech.SUCCESS) finish(false)
                }
                cont.invokeOnCancellation { runCatching { tts?.shutdown() } }
            }
        }?.takeIf { it }?.let { file.readBytes() }
    } catch (e: Exception) {
        AppLogger.warning(TAG, "[QuickTest] test clip synthesis failed: ${e.message}")
        null
    } finally {
        runCatching { file.delete() }
    }
}
