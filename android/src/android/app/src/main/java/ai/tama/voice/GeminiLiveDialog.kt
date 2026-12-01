package ai.tama.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import ai.tama.providers.KeyDestinationGuard
import ai.tama.providers.ProviderEndpoints
import com.openminis.app.BuildConfig
import com.openminis.app.R
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.speech.VoiceOutputState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private fun ProviderInstance.liveCandidate(): Boolean =
    isEnabled && providerType == ProviderType.gemini && credentialType == ProviderCredential.apiKey &&
        ProviderEndpoints.factoryBase(providerType, customBaseURL, appendV1Suffix) == GeminiLiveProtocol.BASE

private fun ProviderRepository.authorizesLive(snapshot: ProviderRepository.OAuthKeySnapshot): Boolean {
    val instance = instance(snapshot.providerId) ?: return false
    val key = snapshot.key ?: return false
    return instance.liveCandidate() && tamaOwnKeyMaterial(instance, key) &&
        KeyDestinationGuard.review(key, GeminiLiveProtocol.BASE) == null && nmOAuthKeyStillCurrent(snapshot)
}

/** The only entry into Gemini Live. Consent is for this account, model and foreground session. */
@Composable
internal fun GeminiLiveDialog(
    providers: ProviderRepository,
    canStart: Boolean,
    ensureMic: suspend () -> Boolean,
    dismiss: () -> Unit,
) {
    if (BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test") return
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val canStartNow by rememberUpdatedState(canStart)
    val config by providers.config.collectAsState()
    val choices = config.instances.filter { it.liveCandidate() }
    var selection by remember { mutableStateOf<String?>(null) }
    val selected = choices.firstOrNull { it.id == selection }
    var job by remember { mutableStateOf<Job?>(null) }
    var foregroundSession by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var end by remember { mutableStateOf<LiveEnd?>(null) }
    val close by rememberUpdatedState(dismiss)

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP || (event == Lifecycle.Event.ON_PAUSE && foregroundSession)) {
                job?.cancel()
                close()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            job?.cancel()
        }
    }

    LaunchedEffect(canStart) {
        if (!canStart && job != null) {
            job?.cancel()
            end = LiveEnd.BUSY
        }
    }

    fun start(accountId: String) {
        if (!canStartNow || job != null || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        end = null
        val launched = scope.launch(start = CoroutineStart.LAZY) {
            var pausedReadAloud = false
            try {
                val credential = withContext(Dispatchers.IO) {
                    providers.nmOAuthKeySnapshot(accountId).takeIf { providers.authorizesLive(it) }
                }
                val key = credential?.key
                if (credential == null || key == null) {
                    end = LiveEnd.AUTH
                    return@launch
                }
                if (!ensureMic()) {
                    end = LiveEnd.AUDIO
                    return@launch
                }
                val foreground = withTimeoutOrNull(2_000) {
                    lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                }
                ensureActive()
                if (!canStartNow || foreground == null || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    end = LiveEnd.BUSY
                    return@launch
                }
                foregroundSession = true
                val session = GeminiLiveSession(GeminiLiveSocket(), { AndroidLiveAudio.open(context, it) })
                end = session.run(key, authorized = { providers.authorizesLive(credential) }, beforeCapture = {
                    withContext(Dispatchers.Main.immediate) {
                        if (!canStartNow || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            throw LiveFailure(LiveEnd.BUSY)
                        }
                        VoiceOutputState.suspendAllForCapture()
                        pausedReadAloud = true
                    }
                }) {
                    withContext(Dispatchers.Main.immediate) { listening = true }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                end = LiveEnd.CONNECTION // no provider response, URL or exception text shown or logged
            } finally {
                if (pausedReadAloud) VoiceOutputState.resumeAllAfterCapture()
                listening = false
                foregroundSession = false
                job = null
            }
        }
        job = launched
        launched.start()
    }

    fun stop() {
        job?.cancel()
        dismiss()
    }

    AlertDialog(
        onDismissRequest = ::stop,
        title = { Text(stringResource(R.string.nm_live_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(GeminiLiveProtocol.MODEL, style = MaterialTheme.typography.labelLarge)
                if (job == null) {
                    Text(stringResource(R.string.nm_live_consent))
                    if (choices.isEmpty()) Text(stringResource(R.string.nm_live_account))
                    Column(Modifier.selectableGroup()) {
                        choices.forEach { account ->
                            val checked = selected?.id == account.id
                            Row(
                                Modifier.fillMaxWidth().selectable(checked, role = Role.RadioButton) { selection = account.id }
                                    .padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = checked, onClick = null)
                                Text(account.label.ifBlank { ProviderType.gemini.displayName })
                            }
                        }
                    }
                }
                val status = when {
                    listening -> R.string.nm_live_listening
                    job != null -> R.string.nm_live_connecting
                    end == LiveEnd.AUTH -> R.string.nm_live_account
                    end == LiveEnd.TIMEOUT || end == LiveEnd.GO_AWAY -> R.string.nm_live_ended
                    end != null -> R.string.nm_live_failed
                    else -> null
                }
                if (status != null && (status != R.string.nm_live_account || choices.isNotEmpty())) {
                    Text(stringResource(status))
                }
            }
        },
        confirmButton = {
            if (job != null) TextButton(onClick = ::stop) { Text(stringResource(R.string.nm_hands_stop)) }
            else TextButton(onClick = { selected?.let { start(it.id) } }, enabled = selected != null && canStart) {
                Text(stringResource(R.string.nm_live_start))
            }
        },
        dismissButton = if (job == null) {
            { TextButton(onClick = ::stop) { Text(stringResource(R.string.cancel)) } }
        } else null,
    )
}
