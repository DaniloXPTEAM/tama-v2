package ai.tama.pet

import android.animation.ValueAnimator
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.openminis.app.R
import io.github.nanomuse.pet.PetStage
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive

internal const val PIP_FIGURE_TAG = "habitat_pip_figure"
internal val PipPoseKey = SemanticsPropertyKey<PipPose>("HabitatPetPose")
internal val PipMotionRunningKey = SemanticsPropertyKey<Boolean>("HabitatPetMotionRunning")

/** Shared by the room card and the expanded room. Opening the latter doesn't replay an outcome. */
@Stable
internal class PipScene(seed: Long) {
    private val motion = PipMotion(seed)
    private var version by mutableIntStateOf(0)

    fun arrive() = motion.enter()
    fun touch(x: Float, y: Float) = motion.touch(x, y)
    fun park() = motion.clearTouch()
    fun step(dt: Long, pose: PipPose, bond: Int, curiosity: Int) {
        motion.step(dt, pose, bond, curiosity)
        version++
    }

    // Only the draw (or layer) phase observes this mutable state, never the screen composition.
    fun frame(): PipFrame {
        version
        return motion.frame
    }

    fun lid(): Float = motion.blinkLid
}

@Composable
internal fun rememberPipScene(generation: Long): PipScene {
    val scene = remember(generation) { PipScene(generation xor SystemClock.uptimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(scene, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            scene.arrive()
            awaitCancellation()
        }
    }
    return scene
}

@Composable
internal fun PipFigure(
    stage: PetStage,
    pose: PipPose,
    bond: Int,
    curiosity: Int,
    scene: PipScene,
    front: Boolean,
    modifier: Modifier = Modifier,
    custom: (@Composable () -> Unit)? = null,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    var placed by remember { mutableStateOf(false) }
    val active = front && placed && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    var moving by remember(scene) { mutableStateOf(false) }
    var tapCount by remember(scene) { mutableIntStateOf(0) }
    var stillTouch by remember(scene) { mutableStateOf(false) }
    val nextPose by rememberUpdatedState(pose)
    val nextBond by rememberUpdatedState(bond)
    val nextCuriosity by rememberUpdatedState(curiosity)
    val stillFrame = remember(pose, stillTouch) {
        PipFrame().apply {
            lid = when {
                stillTouch -> .68f
                pose == PipPose.DOZING -> .94f
                pose == PipPose.DROWSY -> .52f
                pose == PipPose.WINCED -> .69f
                pose == PipPose.PLEASED -> .44f
                else -> 0f
            }
            headY = if (pose.tired) .025f else if (pose == PipPose.WINCED) .016f else 0f
            headX = if (pose == PipPose.WORKING) .013f else 0f
            stretch = if (pose.tired) -.025f else 0f
        }
    }
    LaunchedEffect(scene, active) {
        if (!active) return@LaunchedEffect
        val duration = currentCoroutineContext()[MotionDurationScale]
        snapshotFlow { (duration?.scaleFactor ?: 1f) > 0f }.collectLatest { useMotion ->
            if (!useMotion || !ValueAnimator.areAnimatorsEnabled()) return@collectLatest
            var last = SystemClock.uptimeMillis()
            try {
                scene.step(1, nextPose, nextBond, nextCuriosity)
                moving = true
                while (isActive) {
                    // Draw on demand, at up to 30 Hz, even on high-refresh displays.
                    delay(33L)
                    val now = SystemClock.uptimeMillis()
                    scene.step(now - last, nextPose, nextBond, nextCuriosity)
                    last = now
                }
            } finally {
                scene.park()
                moving = false
            }
        }
    }
    val animate = active && moving
    LaunchedEffect(tapCount) {
        if (tapCount == 0) return@LaunchedEffect
        stillTouch = true
        try { delay(460L) } finally { stillTouch = false }
    }
    val touchLabel = stringResource(R.string.nm_habitat_pet_touch)
    val faceLabel = stringResource(R.string.tama_pet_face_description)
    val touch: (Float, Float) -> Unit = { x, y ->
        if (animate) scene.touch(x, y) else tapCount++
    }
    val currentTouch by rememberUpdatedState(touch)
    val target = if (active) {
        Modifier.onKeyEvent { event ->
            if (event.type == KeyEventType.KeyUp &&
                (event.key == Key.Enter || event.key == Key.DirectionCenter || event.key == Key.Spacebar)) {
                currentTouch(0f, 0f)
                true
            } else false
        }.focusable().pointerInput(scene) {
            detectTapGestures { point ->
                val x = (point.x / size.width.coerceAtLeast(1) - .5f) * 2.65f
                val y = (point.y / size.height.coerceAtLeast(1) - .34f) * 2.3f
                currentTouch(x, y)
            }
        }
    } else Modifier
    Box(
        modifier.onGloballyPositioned { layout ->
            val visible = layout.boundsInWindow()
            placed = visible.width > 1f && visible.height > 1f
        }.testTag(PIP_FIGURE_TAG).semantics(mergeDescendants = true) {
            if (custom == null) contentDescription = faceLabel
            this[PipPoseKey] = pose
            this[PipMotionRunningKey] = animate
            if (active) {
                role = Role.Button
                onClick(touchLabel) { currentTouch(0f, 0f); true }
            }
        }.then(target),
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (custom == null) {
            val resources = LocalContext.current.resources
            val rig = remember(resources, stage) {
                val bitmap = checkNotNull(BitmapFactory.decodeResource(resources, stage.habitatDrawable()))
                PipRig(bitmap, stage)
            }
            Canvas(Modifier.fillMaxSize()) {
                val frame = if (animate) scene.frame() else stillFrame
                drawIntoCanvas { canvas ->
                    rig.draw(canvas.nativeCanvas, size.width, size.height, frame, if (animate) scene.lid() else frame.lid)
                }
            }
        } else {
            // Unknown eyes stay untouched. Keep the local avatar/emoji/clip and its original outfit.
            Box(Modifier.graphicsLayer {
                if (animate) {
                    val frame = scene.frame()
                    translationX = frame.shift * size.height
                    translationY = -frame.lift * size.height
                    rotationZ = frame.tilt * .65f
                }
                alpha = if (active && stillTouch) .84f else 1f
            }, contentAlignment = Alignment.Center) { custom() }
        }
    }
}
EOF
