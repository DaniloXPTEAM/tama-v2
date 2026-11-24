// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.pet

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.AssetManager
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Looper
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext

/** The artwork, including its anchor, is baked on a common square canvas. No user/profile paths. */
internal data class PetGifAsset(val assets: AssetManager, val file: String, val durationMs: Long) {
    init {
        require(file.startsWith("pet/clips/") && file.endsWith(".gif") && ".." !in file)
        require(durationMs in 1L..15_000L)
    }
}

internal class PetClipSession(media: Map<PetClip, PetGifAsset>) {
    val media = media.toMap()
    val controller = PetAnimationController(media.keys)
}

// No released library is registered until the compositing/age art is reviewed. The instrumented
// Test Habitat can register its own fixtures without copying them into either production APK.
internal val PetClipVisibleKey = SemanticsPropertyKey<PetClip>("PetClipVisible")
internal data class PetClipCatalogKey(val species: PetWorldSpecies, val stage: PetGrowthStage)
internal val LocalPipClipLibrary = staticCompositionLocalOf<Map<PetClipCatalogKey, Map<PetClip, PetGifAsset>>> { emptyMap() }

/** A single lifecycle owner for idle, care and egg clips. A missing clip uses the supplied poster. */
@Composable
internal fun PetClipActor(
    session: PetClipSession,
    ambient: PetClip,
    active: Boolean,
    vary: Boolean,
    modifier: Modifier = Modifier,
    onHatchFinished: () -> Unit = {},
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
    val focused = active && motion && nativePetGifAvailable()
    DisposableEffect(controller, focused) {
        if (focused) controller.attach(owner, ambient)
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
        if (nativePetGifAvailable() && item != null && media != null) {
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
    asset: PetGifAsset,
    playback: PetPlayback,
    modifier: Modifier = Modifier,
    onFinished: (PetPlayback, Boolean) -> Unit,
    poster: @Composable () -> Unit,
) {
    var video by remember { mutableStateOf<PetGifView?>(null) }
    var visibleFrame by remember(video) { mutableStateOf<PetPlayback?>(null) }
    val finished by rememberUpdatedState(onFinished)
    DisposableEffect(video) {
        val current = video
        onDispose { current?.release() }
    }
    LaunchedEffect(video, asset, playback) {
        val view = video ?: return@LaunchedEffect
        // The native end listener binds to the Looper of the registering thread, not the one
        // that decoded the asset. A Compose effect can inherit a caller/test coroutine context.
        withContext(Dispatchers.Main.immediate) {
            view.hold()
            val next = withContext(Dispatchers.IO) { decodePetGif(asset) }
            if (next == null) {
                finished(playback, true)
                return@withContext
            }
            try {
                view.play(next, playback.clip.loop, {
                    visibleFrame = playback
                }, { finished(playback, false) })
            } catch (_: IllegalStateException) {
                view.hold()
                finished(playback, true)
                return@withContext
            }
            // Native onAnimationEnd is authoritative; a missing callback must not wedge the queue.
            if (!playback.clip.loop) {
                delay(asset.durationMs + 3_000L)
                finished(playback, true)
            }
        }
    }
    Box(modifier.semantics { if (visibleFrame == playback) this[PetClipVisibleKey] = playback.clip }) {
        if (visibleFrame == null) poster()
        AndroidView(factory = { PetGifView(it).also { view -> video = view } }, modifier = Modifier.fillMaxSize())
    }
}

@RequiresApi(28)
internal fun decodePetGif(asset: PetGifAsset): AnimatedImageDrawable? = try {
    ImageDecoder.decodeDrawable(ImageDecoder.createSource(asset.assets, asset.file)) { _, header, _ ->
        require(header.isAnimated && header.size.width == header.size.height && header.size.width in 1..512)
    } as? AnimatedImageDrawable
} catch (_: IOException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

@RequiresApi(28)
internal class PetGifView(context: Context) : ImageView(context) {
    private var firstDraw: (() -> Unit)? = null
    private var completion: (() -> Unit)? = null
    init { scaleType = ScaleType.FIT_CENTER }

    fun play(next: AnimatedImageDrawable, loop: Boolean, frame: () -> Unit, completed: () -> Unit) {
        check(Looper.myLooper() == Looper.getMainLooper())
        next.repeatCount = if (loop) AnimatedImageDrawable.REPEAT_INFINITE else 0
        if (!loop) next.registerAnimationCallback(object : Animatable2.AnimationCallback() {
            override fun onAnimationEnd(drawable: Drawable) {
                if (this@PetGifView.drawable === drawable) {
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
internal fun nativePetGifAvailable(): Boolean = Build.VERSION.SDK_INT >= 28
