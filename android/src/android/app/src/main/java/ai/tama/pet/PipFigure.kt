package ai.tama.pet

import android.animation.ValueAnimator
import android.content.res.AssetManager
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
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
import com.openminis.app.logging.AppLogger
import io.github.nanomuse.pet.PetNeeds
import io.github.nanomuse.pet.PetStage
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException

internal const val PIP_FIGURE_TAG = "habitat_pip_figure"
internal val PipArtworkReadyKey = SemanticsPropertyKey<Boolean>("HabitatPetArtworkReady")
internal val PipPoseKey = SemanticsPropertyKey<PipPose>("HabitatPetPose")
internal val PipMotionRunningKey = SemanticsPropertyKey<Boolean>("HabitatPetMotionRunning")
internal val PipGestureKey = SemanticsPropertyKey<PipGesture>("HabitatPetGesture")
internal val PipApprovedPoseKey = SemanticsPropertyKey<PipApprovedPose>("HabitatPetApprovedPose")
internal enum class PipApprovedPose { NEUTRAL, SEATED, AIRBORNE }

/** Shared by the room card and the expanded room. Opening the latter doesn't replay an outcome. */
@Stable
internal class PipScene(seed: Long) {
    private val motion = PipMotion(seed)
    private val room = HabitatChoreography(seed xor 0x5017L)
    private var version by mutableIntStateOf(0)
    private var placementVersion by mutableIntStateOf(0)
    private var contactVersion by mutableIntStateOf(0)
    var gesture by mutableStateOf<PipGesture?>(null)
        private set
    var approvedPose by mutableStateOf(PipApprovedPose.NEUTRAL)
        private set
    private var owner: Any? = null
    private var roomAvailable = false
    private var assets: AssetManager? = null
    private var rigStage: PetStage? = null
    private var rig: PipRig? = null
    private val rigPreparation = Mutex()
    private var walk: PipWalk? = null

    fun preparedRig(assets: AssetManager, stage: PetStage): PipRig? =
        rig.takeIf { this.assets === assets && rigStage == stage }

    // The compact and expanded Habitat share one prepared rig. Decode and construct the meshes
    // off the UI thread, then publish them on the caller's UI dispatcher before starting motion.
    suspend fun prepareRig(assets: AssetManager, stage: PetStage): PipRig = rigPreparation.withLock {
        preparedRig(assets, stage) ?: withContext(Dispatchers.IO) { PipRig.load(assets, stage) }.also {
            this.assets = assets
            rigStage = stage
            rig = it
            walk = PipWalk(it.feet)
            contactVersion++
        }
    }

    fun arrive() {
        motion.enter()
        room.enter()
    }

    fun touch(x: Float, y: Float, stroke: Boolean) {
        if (owner == null || (roomAvailable && room.blocking.beat == HabitatBeat.BATH)) return
        motion.touch(x, y, if (!roomAvailable) PipGesture.LEGACY else if (stroke) PipGesture.CARESS else PipGesture.TAP)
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

    fun confirmSuccess() {
        // Only a result received while the Pip clock is visible can start a hop. Do not queue it
        // under a panel, a custom look, a paused screen or a reduced-motion pose.
        if (roomAvailable) motion.confirmSuccess()
    }

    fun cancelCelebration() = motion.cancelCelebration()

    fun play(owner: Any, pip: Boolean) {
        if (this.owner !== owner) motion.park()
        this.owner = owner
        roomAvailable = pip
    }

    fun park(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        roomAvailable = false
        motion.park()
        gesture = null
        approvedPose = PipApprovedPose.NEUTRAL
        room.park()
        walk?.reset()
        contactVersion++
    }

    fun step(owner: Any, dt: Long, floor: HabitatFloor, projection: PipProjection, stage: PetStage, pose: PipPose, needs: PetNeeds, curiosity: Int) {
        if (this.owner !== owner) return
        val beforeLift = motion.frame.lift
        if (roomAvailable) {
            val block = room.blocking
            val x = block.x
            val y = block.y
            val scale = block.scale
            val hadCue = block.cueOpacity > .02f
            room.step(dt, floor, stage, pose, needs, curiosity)
            val activeFeet = walk?.stopped == false
            walk?.step(dt, projection, floor, block)
            val moved = x != block.x || y != block.y || scale != block.scale
            if (moved) placementVersion++
            motion.step(
                dt, pose, needs.bond, curiosity, seat = block.seat,
                grounded = walk?.stopped != false, hasEnergy = needs.energy >= PetNeeds.CONTENT_THRESHOLD,
            )
            val nextGesture = motion.gesturePlaying
            if (gesture != nextGesture) gesture = nextGesture
            val nextDisplay = when {
                motion.frame.lift > .010f -> PipApprovedPose.AIRBORNE
                motion.frame.seat > .73f -> PipApprovedPose.SEATED
                else -> PipApprovedPose.NEUTRAL
            }
            if (approvedPose != nextDisplay) approvedPose = nextDisplay
            if (moved || activeFeet || walk?.stopped == false || hadCue || block.cueOpacity > .02f ||
                beforeLift != motion.frame.lift) contactVersion++
        } else {
            motion.step(dt, pose, needs.bond, curiosity, customAvatar = true)
        }
        version++
    }

    // Only draw and graphics layers subscribe, never the screen composition.
    fun frame(): PipFrame { version; return motion.frame }
    fun blocking(observe: Boolean = true): HabitatBlocking { if (observe) placementVersion; return room.blocking }
    fun contact(observe: Boolean): HabitatBlocking { if (observe) contactVersion; return room.blocking }
    fun walker(): PipWalk? = walk
    fun pawWidth(index: Int): Float = rig?.pawWidth(index) ?: .16f
    fun lift(): Float = if (walk?.stopped != false) motion.frame.lift else 0f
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
    projection: PipProjection,
    scene: PipScene,
    front: Boolean,
    modifier: Modifier = Modifier,
    clips: PetClipSession? = null,
    custom: (@Composable () -> Unit)? = null,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    var placed by remember { mutableStateOf(false) }
    val active = front && placed && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val owner = remember { Any() }
    val pip = custom == null
    val assets = LocalContext.current.assets
    var rig by remember(scene, assets, stage, pip, clips) {
        mutableStateOf(if (pip && clips == null) scene.preparedRig(assets, stage) else null)
    }
    LaunchedEffect(scene, assets, stage, pip, clips) {
        if (pip && clips == null && rig == null) {
            try {
                rig = scene.prepareRig(assets, stage)
            } catch (_: IOException) {
                AppLogger.warning("PipFigure", "Test Habitat art could not be loaded")
            } catch (_: JSONException) {
                AppLogger.warning("PipFigure", "Test Habitat art manifest could not be read")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalStateException) {
                AppLogger.warning("PipFigure", "Test Habitat art could not be decoded")
            } catch (_: IllegalArgumentException) {
                AppLogger.warning("PipFigure", "Test Habitat art has invalid texture bounds")
            }
        }
    }
    val ready = !pip || rig != null || clips != null
    var moving by remember(scene) { mutableStateOf(false) }
    var tapCount by remember(scene) { mutableIntStateOf(0) }
    var stillTouch by remember(scene) { mutableStateOf(false) }
    val nextPose by rememberUpdatedState(pose)
    val nextNeeds by rememberUpdatedState(needs)
    val nextFloor by rememberUpdatedState(floor)
    val nextProjection by rememberUpdatedState(projection)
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
    val ambient = if (pose == PipPose.DOZING) PetClip.SLEEP else PetClip.IDLE
    val nextAmbient by rememberUpdatedState(ambient)
    SideEffect { clips?.controller?.ambient(owner, ambient) }
    LaunchedEffect(scene, active, pip, ready, stage.takeIf { clips == null }, clips) {
        if (!active || !ready) return@LaunchedEffect
        val duration = currentCoroutineContext()[MotionDurationScale]
        snapshotFlow { (duration?.scaleFactor ?: 1f) > 0f }.collectLatest { useMotion ->
            if (!useMotion || !ValueAnimator.areAnimatorsEnabled()) return@collectLatest
            if (clips != null) {
                // Do not also tick the old rig or slide a poster without an approved walk clip.
                clips.controller.attach(owner, nextAmbient)
                try { awaitCancellation() } finally { clips.controller.detach(owner) }
            }
            var last = SystemClock.uptimeMillis()
            try {
                scene.play(owner, pip)
                scene.step(owner, 1, nextFloor, nextProjection, nextStage, nextPose, nextNeeds, nextCuriosity)
                moving = true
                while (isActive) {
                    // Slower clock when asleep. The layer/canvas, not the layout, sees the ticks.
                    delay(if (pip && nextPose == PipPose.DOZING) 66L else 33L)
                    val now = SystemClock.uptimeMillis()
                    scene.step(owner, now - last, nextFloor, nextProjection, nextStage, nextPose, nextNeeds, nextCuriosity)
                    last = now
                }
            } finally {
                scene.park(owner)
                moving = false
            }
        }
    }
    val animate = active && ready && moving
    LaunchedEffect(tapCount) {
        if (tapCount == 0) return@LaunchedEffect
        stillTouch = true
        try { delay(460L) } finally { stillTouch = false }
    }
    val touchLabel = stringResource(R.string.nm_habitat_pet_touch)
    val faceLabel = stringResource(R.string.tama_pet_face_description)
    val touch: (Float, Float, Boolean) -> Boolean = { x, y, stroke ->
        if (pip && !pose.resting) false else {
            if (clips != null) clips.controller.offer(if (stroke) PetClip.PET else PetClip.HOP)
            else {
                if (animate) scene.touch(x, y, stroke) else tapCount++
                true
            }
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
            this[PipArtworkReadyKey] = ready
            this[PipPoseKey] = pose
            this[PipMotionRunningKey] = animate
            if (pip && animate) {
                this[PipApprovedPoseKey] = scene.approvedPose
                scene.gesture?.let { this[PipGestureKey] = it }
            }
            if (active && (!pip || pose.resting)) {
                role = Role.Button
                onClick(touchLabel) { currentTouch(0f, 0f, false) }
            }
        }.then(target),
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (custom == null && clips != null && nativePetGifAvailable()) {
            val playing by clips.controller.playback.collectAsState()
            val playback = playing.takeIf { active }
            val asset = playback?.let { clips.media[it.clip] }
            val poster: @Composable () -> Unit = {
                Image(painterResource(stage.habitatDrawable()), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
            if (playback != null && asset != null) {
                PetAnimationPlayer(asset, playback, Modifier.matchParentSize(), onFinished = { item, failed ->
                    clips.controller.finished(owner, item.token, failed)
                }, poster = poster)
            } else poster()
        } else if (custom == null) {
            val drawing = rig
            if (drawing == null) {
                // Only the existing unanimated painting while preparation is pending. No travel.
                Image(painterResource(stage.habitatDrawable()), contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            } else {
                Canvas(Modifier.fillMaxSize()) {
                    val frame = if (animate) scene.frame() else stillFrame
                    drawIntoCanvas { canvas ->
                        drawing.draw(canvas.nativeCanvas, size.width, size.height, frame,
                            if (animate) scene.lid() else frame.lid, if (animate) scene.walker() else null)
                    }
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
