package ai.tama.pet

import android.animation.ValueAnimator
import android.content.res.Resources
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.ui.geometry.Offset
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
import io.github.nanomuse.pet.PetNeeds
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
    private val room = HabitatChoreography(seed xor 0x5017L)
    private var version by mutableIntStateOf(0)
    private var placementVersion by mutableIntStateOf(0)
    private var contactVersion by mutableIntStateOf(0)
    private var owner: Any? = null
    private var roomAvailable = false
    private var resources: Resources? = null
    private var rigStage: PetStage? = null
    private var rig: PipRig? = null

    fun rigFor(resources: Resources, stage: PetStage): PipRig {
        val previous = rig
        if (previous != null && this.resources === resources && rigStage == stage) return previous
        val bitmap = checkNotNull(BitmapFactory.decodeResource(resources, stage.habitatDrawable()))
        return PipRig(bitmap, stage).also {
            this.resources = resources
            rigStage = stage
            rig = it
        }
    }

    fun arrive() {
        motion.enter()
        room.enter()
    }

    fun touch(x: Float, y: Float, stroke: Boolean) {
        if (owner == null || (roomAvailable && room.blocking.beat == HabitatBeat.BATH)) return
        motion.touch(x, y)
        if (roomAvailable) room.touch(stroke)
    }

    fun invite(x: Float, y: Float): Boolean {
        if (!roomAvailable) return false
        room.invite(x, y)
        return true
    }

    fun bathe() {
        if (!roomAvailable) return
        motion.clearTouch()
        room.bathe()
    }

    fun play(owner: Any, pip: Boolean) {
        this.owner = owner
        roomAvailable = pip
    }

    fun park(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        roomAvailable = false
        motion.clearTouch()
        room.park()
        contactVersion++
    }

    fun step(owner: Any, dt: Long, floor: HabitatFloor, stage: PetStage, pose: PipPose, needs: PetNeeds, curiosity: Int) {
        if (this.owner !== owner) return
        val beforeLift = motion.frame.lift
        if (roomAvailable) {
            val block = room.blocking
            val x = block.x
            val y = block.y
            val scale = block.scale
            val hadCue = block.cueOpacity > .02f
            room.step(dt, floor, stage, pose, needs, curiosity)
            val moved = x != block.x || y != block.y || scale != block.scale
            if (moved) placementVersion++
            motion.step(dt, pose, needs.bond, curiosity)
            if (moved || hadCue || block.cueOpacity > .02f || beforeLift != motion.frame.lift) contactVersion++
        } else {
            motion.step(dt, pose, needs.bond, curiosity)
        }
        version++
    }

    // Only draw and graphics layers subscribe, never the screen composition.
    fun frame(): PipFrame { version; return motion.frame }
    fun blocking(observe: Boolean = true): HabitatBlocking { if (observe) placementVersion; return room.blocking }
    fun contact(observe: Boolean): HabitatBlocking { if (observe) contactVersion; return room.blocking }
    fun lift(): Float = motion.frame.lift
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
    needs: PetNeeds,
    curiosity: Int,
    floor: HabitatFloor,
    scene: PipScene,
    front: Boolean,
    modifier: Modifier = Modifier,
    custom: (@Composable () -> Unit)? = null,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    var placed by remember { mutableStateOf(false) }
    val active = front && placed && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val owner = remember { Any() }
    val pip = custom == null
    var moving by remember(scene) { mutableStateOf(false) }
    var tapCount by remember(scene) { mutableIntStateOf(0) }
    var stillTouch by remember(scene) { mutableStateOf(false) }
    val nextPose by rememberUpdatedState(pose)
    val nextNeeds by rememberUpdatedState(needs)
    val nextFloor by rememberUpdatedState(floor)
    val nextStage by rememberUpdatedState(stage)
    val nextCuriosity by rememberUpdatedState(curiosity)
    val staticTouch = active && stillTouch && (pose.resting || !pip)
    val stillFrame = remember(pose, staticTouch) {
        PipFrame().apply {
            lid = when {
                staticTouch -> .68f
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
    LaunchedEffect(scene, active, pip) {
        if (!active) return@LaunchedEffect
        val duration = currentCoroutineContext()[MotionDurationScale]
        snapshotFlow { (duration?.scaleFactor ?: 1f) > 0f }.collectLatest { useMotion ->
            if (!useMotion || !ValueAnimator.areAnimatorsEnabled()) return@collectLatest
            var last = SystemClock.uptimeMillis()
            try {
                scene.play(owner, pip)
                scene.step(owner, 1, nextFloor, nextStage, nextPose, nextNeeds, nextCuriosity)
                moving = true
                while (isActive) {
                    // Slower clock when asleep. The layer/canvas, not the layout, sees the ticks.
                    delay(if (pip && nextPose == PipPose.DOZING) 66L else 33L)
                    val now = SystemClock.uptimeMillis()
                    scene.step(owner, now - last, nextFloor, nextStage, nextPose, nextNeeds, nextCuriosity)
                    last = now
                }
            } finally {
                scene.park(owner)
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
    val touch: (Float, Float, Boolean) -> Boolean = { x, y, stroke ->
        if (pip && !pose.resting) false else {
            if (animate) scene.touch(x, y, stroke) else tapCount++
            true
        }
    }
    val currentTouch by rememberUpdatedState(touch)
    val target = if (active) {
        Modifier.onKeyEvent { event ->
            if (event.type == KeyEventType.KeyUp &&
                (event.key == Key.Enter || event.key == Key.DirectionCenter || event.key == Key.Spacebar)) {
                currentTouch(0f, 0f, false)
            } else false
        }.focusable().pointerInput(scene, pip) {
            fun respond(point: Offset, stroke: Boolean) {
                val x = (point.x / size.width.coerceAtLeast(1) - .5f) * 2.65f
                val y = (point.y / size.height.coerceAtLeast(1) - .34f) * 2.3f
                currentTouch(x, y, stroke)
            }
            detectTapGestures(onTap = { respond(it, false) }, onLongPress = if (pip) { { respond(it, true) } } else null)
        }.then(if (pip) Modifier.pointerInput(scene) {
            // Lateral strokes don't capture the page's vertical scrolling.
            detectHorizontalDragGestures(onDragStart = { currentTouch(0f, -.25f, true) }) { change, _ ->
                change.consume()
            }
        } else Modifier)
    } else Modifier
    Box(
        modifier.onGloballyPositioned { layout ->
            val visible = layout.boundsInWindow()
            placed = visible.width > 1f && visible.height > 1f
        }.testTag(PIP_FIGURE_TAG).semantics(mergeDescendants = true) {
            if (pip) contentDescription = faceLabel
            this[PipPoseKey] = pose
            this[PipMotionRunningKey] = animate
            if (active && (!pip || pose.resting)) {
                role = Role.Button
                onClick(touchLabel) { currentTouch(0f, 0f, false) }
            }
        }.then(target),
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (custom == null) {
            val resources = LocalContext.current.resources
            val rig = remember(scene, resources, stage) { scene.rigFor(resources, stage) }
            Canvas(Modifier.fillMaxSize()) {
                val frame = if (animate) scene.frame() else stillFrame
                drawIntoCanvas { canvas ->
                    rig.draw(canvas.nativeCanvas, size.width, size.height, frame, if (animate) scene.lid() else frame.lid)
                }
            }
        } else {
            // Existing custom-avatar motion and player, with no Habitat travel or Pip rig.
            Box(Modifier.graphicsLayer {
                if (animate) {
                    val frame = scene.frame()
                    translationX = frame.shift * size.height
                    translationY = -frame.lift * size.height
                    rotationZ = frame.tilt * .65f
                }
                alpha = if (staticTouch) .84f else 1f
            }, contentAlignment = Alignment.Center) { custom() }
        }
    }
}
