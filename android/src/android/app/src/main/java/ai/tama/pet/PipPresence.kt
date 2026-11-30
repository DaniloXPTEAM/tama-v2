package ai.tama.pet

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.openminis.app.service.SessionActivityTracker
import io.github.nanomuse.pet.PetLife
import io.github.nanomuse.pet.PetLive
import io.github.nanomuse.pet.PetTurnRecorder
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Test Habitat's read-only view of the existing tracker and recorded outcomes. */
@Composable
internal fun rememberHabitatPresence(life: PetLife, scene: PipScene): PetLive.Presence {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val sessions = SessionActivityTracker.activeSessions
    val active by sessions.collectAsState()
    var afterglow by remember(life.generation, life.grieving) { mutableStateOf<PetLive.Presence?>(null) }
    LaunchedEffect(lifecycle, life.generation, life.grieving, scene) {
        if (life.grieving) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            launch {
                sessions.collect {
                    if (it.isNotEmpty()) {
                        afterglow = null
                        scene.cancelCelebration()
                    }
                }
            }
            try {
                PetTurnRecorder.reactions.collectLatest { outcome ->
                    // In overlapping sessions the result must not replace the current work pose,
                    // or get queued and later appear to belong to a cancelled run.
                    afterglow = if (sessions.value.isEmpty()) PetLive.afterglowFor(outcome) else null
                    if (afterglow == PetLive.Presence.PLEASED) scene.confirmSuccess() else scene.cancelCelebration()
                    if (afterglow != null) {
                        delay(PetLive.AFTERGLOW_MS)
                        scene.cancelCelebration()
                        afterglow = null
                    }
                }
            } finally {
                scene.cancelCelebration()
                afterglow = null
            }
        }
    }
    return PetLive.presence(streaming = active.isNotEmpty(), afterglow = afterglow)
}
