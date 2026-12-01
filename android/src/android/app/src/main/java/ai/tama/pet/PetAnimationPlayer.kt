// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.pet

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.widget.ImageView
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The artwork, including its anchor, is baked on a common square canvas. No user/profile paths. */
internal data class PetAnimatedAsset(
    val assets: AssetManager, val file: String, val durationMs: Long, val bathExit: Boolean = false,
) {
    init {
        require(file.matches(assetPath))
        require(durationMs in 1L..15_000L)
        require(!bathExit || file == "pet/pip-care/bath.webp")
    }

    private companion object {
        val assetPath = Regex("pet/(?:clips|pip-care)/[a-z0-9-]+\\.(?:gif|webp)")
    }
}

internal class PetClipSession(media: Map<PetClip, PetAnimatedAsset>, val standIn: Bitmap? = null) {
    val media = media.toMap()
    val controller = PetAnimationController(media.keys)
}

// An explicit override supplies isolated instrumentation assets. Null uses the optional Test
// care preview; an empty override keeps the legacy rig. Neither override changes pet state.
internal val PetClipVisibleKey = SemanticsPropertyKey<PetClip>("PetClipVisible")
internal val LocalPetClipDrawProbe = staticCompositionLocalOf<((PetClip) -> Unit)?> { null }
internal data class PetClipCatalogKey(val species: PetWorldSpecies, val stage: PetGrowthStage)
internal val LocalPipClipLibrary = staticCompositionLocalOf<Map<PetClipCatalogKey, Map<PetClip, PetAnimatedAsset>>?> { null }

/** A single lifecycle owner for idle, care and egg clips. A missing clip uses the supplied poster. */
@Composable
internal fun PetClipActor(
    session: PetClipSession,
    ambient: PetClip,
    active: Boolean,
    vary: Boolean,
    modifier: Modifier = Modifier,
    onHatchFinished: () -> Unit = {},
    usePoster: Boolean = false,
    poster: @Composable () -> Unit,
) {
    val owner = remember { Any() }
    val controller = session.controller
    val completeHatch by rememberUpdatedState(onHatchFinished)
    var motion by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val scale = currentCoroutineContext()[MotionDurationScale]
        snapshotFlow { (scale?.scaleFactor ?: 1f) > 0f && ValueAnimator.areAnimatorsEnabled() }.collect { motion = it }
    }
    val focused = active && motion && nativePetAnimationAvailable()
    DisposableEffect(controller, focused) {
        if (focused && controller.attach(owner, ambient) == PetClip.EGG_HATCH) completeHatch()
        onDispose {
            if (focused && controller.detach(owner) == PetClip.EGG_HATCH) completeHatch()
        }
    }
    SideEffect { if (focused) controller.ambient(owner, ambient) }
    val current by controller.playback.collectAsState()
    val item = current?.takeIf { focused && it.owner === owner }
    val media = item?.let { session.media[it.clip] }
    var variationIndex by remember(session, focused) { mutableIntStateOf(0) }
    LaunchedEffect(session, item, vary) {
        if (vary && item != null && media != null && (item.clip == PetClip.IDLE || item.clip == PetClip.EGG_IDLE)) {
            // Wait at least a whole idle loop. This is a visual hold, not the incubation clock.
            delay(maxOf(media.durationMs, 5_000L) + (variationIndex % 3) * 1400L)
            withContext(Dispatchers.Main.immediate) {
                if (controller.vary(item, variationIndex)) ++variationIndex
            }
        }
    }
    Box(modifier) {
        if (!usePoster && nativePetAnimationAvailable() && item != null && media != null) {
            PetAnimationPlayer(media, item, Modifier.matchParentSize(), onFinished = { playback, failed ->
                if (controller.finished(playback, failed) && playback.clip == PetClip.EGG_HATCH) completeHatch()
            }, poster = poster)
        } else poster()
    }
}

/**
 * Playback/stand-in split adapted from AgentAvatar.kt:LoopingClip. A single view replaces the held
 * frame only after preparation, with the fallback under it until the first draw. No profile state.
 * Lifecycle/visibility belongs to the Habitat actor that owns this session.
 */
@RequiresApi(28)
@Composable
internal fun PetAnimationPlayer(
    asset: PetAnimatedAsset,
    playback: PetPlayback,
    modifier: Modifier = Modifier,
    onFinished: (PetPlayback, Boolean) -> Unit,
    poster: @Composable () -> Unit,
) {
    var actorView by remember { mutableStateOf<PetAnimatedView?>(null) }
    var visibleFrame by remember(actorView) { mutableStateOf<PetPlayback?>(null) }
    val finished by rememberUpdatedState(onFinished)
    val bathProbe by rememberUpdatedState(LocalPipBathProbe.current)
    val clipProbe by rememberUpdatedState(LocalPetClipDrawProbe.current)
    DisposableEffect(actorView) {
        val current = actorView
        onDispose { current?.release() }
    }
    LaunchedEffect(actorView, asset, playback) {
        val view = actorView ?: return@LaunchedEffect
        // The native end listener binds to the Looper of the registering thread, not the one
        // that decoded the asset. A Compose effect can inherit a caller/test coroutine context.
        withContext(Dispatchers.Main.immediate) {
            view.hold()
            val prepared = withContext(Dispatchers.IO) { preparePetAnimation(asset) }
            if (prepared == null) {
                finished(playback, true)
                return@withContext
            }
            val exit = prepared.second
            val ended = CompletableDeferred<Unit>()
            val started = SystemClock.uptimeMillis()
            if (exit.isNotEmpty()) bathProbe?.invoke(PipBathEvent.DECODED, -1)
            try {
                view.play(prepared.first, playback.clip.loop, {
                    visibleFrame = playback
                    clipProbe?.invoke(playback.clip)
                }, {
                    if (exit.isEmpty()) finished(playback, false) else ended.complete(Unit)
                })
            } catch (_: IllegalStateException) {
                view.hold()
                finished(playback, true)
                return@withContext
            }
            if (playback.clip.loop) return@withContext
            if (exit.isEmpty()) {
                delay(asset.durationMs + 3_000L)
                finished(playback, true)
                return@withContext
            }
            // Use the callback, not a nominal frame number based on wall time. The guest can
            // take much longer than the asset timeline when its renderer falls behind.
            val natural = withTimeoutOrNull(asset.durationMs + 12_000L) {
                ended.await()
                true
            } == true
            bathProbe?.invoke(if (natural) PipBathEvent.NATIVE_END else PipBathEvent.NATIVE_TIMEOUT,
                (SystemClock.uptimeMillis() - started).toInt())
            if (natural) {
                view.hold()
                for ((index, pose) in exit.withIndex()) {
                    if (!view.submitPose(pose)) {
                        bathProbe?.invoke(PipBathEvent.EXIT_TIMEOUT, index)
                        finished(playback, false)
                        return@withContext
                    }
                    bathProbe?.invoke(PipBathEvent.EXIT_FRAME, index)
                    // Starts after commit (or draw on API 28), not when decoding requested it.
                    delay(PipBathExit.HOLD_MS)
                }
                bathProbe?.invoke(PipBathEvent.FINISHED, exit.size)
            }
            finished(playback, !natural)
        }
    }
    Box(modifier.semantics { if (visibleFrame == playback) this[PetClipVisibleKey] = playback.clip }) {
        if (visibleFrame == null) poster()
        AndroidView(factory = { PetAnimatedView(it).also { view -> actorView = view } }, modifier = Modifier.fillMaxSize())
    }
}

@RequiresApi(28)
private fun preparePetAnimation(asset: PetAnimatedAsset): Pair<AnimatedImageDrawable, List<Bitmap>>? = try {
    decodePetAnimation(asset)?.let { it to if (asset.bathExit) PipBathExit.poses(asset) else emptyList() }
} catch (_: IOException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

@RequiresApi(28)
internal fun decodePetAnimation(asset: PetAnimatedAsset): AnimatedImageDrawable? = try {
    val source = if (asset.bathExit) PipBathExit.source(asset) else ImageDecoder.createSource(asset.assets, asset.file)
    ImageDecoder.decodeDrawable(source) { _, header, _ ->
        require(header.isAnimated && header.size.width == header.size.height && header.size.width in 1..512)
    } as? AnimatedImageDrawable
} catch (_: IOException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

@RequiresApi(28)
internal class PetAnimatedView(context: Context) : ImageView(context) {
    private var firstDraw: (() -> Unit)? = null
    private var completion: (() -> Unit)? = null
    init { scaleType = ScaleType.FIT_CENTER }

    fun play(next: AnimatedImageDrawable, loop: Boolean, frame: () -> Unit, completed: () -> Unit) {
        check(Looper.myLooper() == Looper.getMainLooper())
        next.repeatCount = if (loop) AnimatedImageDrawable.REPEAT_INFINITE else 0
        if (!loop) next.registerAnimationCallback(object : Animatable2.AnimationCallback() {
            override fun onAnimationEnd(drawable: Drawable) {
                if (this@PetAnimatedView.drawable === drawable) {
                    val notify = completion
                    completion = null
                    notify?.invoke()
                }
            }
        })
        firstDraw = frame
        completion = if (loop) null else completed
        setImageDrawable(next)
        next.start()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        firstDraw?.let { firstDraw = null; it() }
    }

    suspend fun submitPose(bitmap: Bitmap): Boolean {
        check(Looper.myLooper() == Looper.getMainLooper())
        val submitted = CompletableDeferred<Unit>()
        val observer = viewTreeObserver
        val needCommit = Build.VERSION.SDK_INT >= 29 && isHardwareAccelerated && observer.isAlive
        var drawn = false
        val onCommit = Runnable { if (drawn) submitted.complete(Unit) }
        val onDraw: () -> Unit = {
            drawn = true
            if (!needCommit) submitted.complete(Unit)
        }
        // ViewRoot gathers callbacks before recording the draw commands for this traversal.
        if (Build.VERSION.SDK_INT >= 29 && needCommit) observer.registerFrameCommitCallback(onCommit)
        firstDraw = onDraw
        setImageBitmap(bitmap)
        invalidate()
        return try {
            withTimeoutOrNull(2_500L) { submitted.await(); true } == true
        } finally {
            if (firstDraw === onDraw) firstDraw = null
            if (Build.VERSION.SDK_INT >= 29 && needCommit && observer.isAlive) observer.unregisterFrameCommitCallback(onCommit)
        }
    }

    fun hold() {
        firstDraw = null
        // stop() may notify asynchronously, including after another drawable has been installed.
        completion = null
        (drawable as? AnimatedImageDrawable)?.stop()
    }

    fun release() {
        hold()
        setImageDrawable(null)
    }

    override fun onDetachedFromWindow() {
        hold()
        super.onDetachedFromWindow()
    }
}

/** API 26/27 retain the original poster/actor. No native animated drawable is created there. */
@ChecksSdkIntAtLeast(api = 28)
internal fun nativePetAnimationAvailable(): Boolean = Build.VERSION.SDK_INT >= 28
