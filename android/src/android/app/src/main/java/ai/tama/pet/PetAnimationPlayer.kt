// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.pet

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.ImageView
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The artwork, including its anchor, is baked on a common square canvas. No user/profile paths. */
internal data class PetGifAsset(val assets: AssetManager, val file: String, val durationMs: Long) {
    init {
        require(file.startsWith("pet/clips/") && file.endsWith(".gif") && ".." !in file)
        require(durationMs in 1L..15_000L)
    }
}

internal class PetClipSession(val media: Map<PetClip, PetGifAsset>) {
    val controller = PetAnimationController(media.keys)
}

// No released library is registered until the compositing/age art is reviewed. The instrumented
// Test Habitat can register its own fixtures without copying them into either production APK.
internal val PetClipVisibleKey = SemanticsPropertyKey<PetClip>("PetClipVisible")
internal val LocalPipClipLibrary = staticCompositionLocalOf<Map<PetGrowthStage?, Map<PetClip, PetGifAsset>>> { emptyMap() }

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
    onFrame: (PetPlayback) -> Unit = {},
    onFinished: (PetPlayback, Boolean) -> Unit,
    poster: @Composable () -> Unit,
) {
    var video by remember { mutableStateOf<PetGifView?>(null) }
    var visibleFrame by remember(video) { mutableStateOf<PetPlayback?>(null) }
    val finished by rememberUpdatedState(onFinished)
    val frame by rememberUpdatedState(onFrame)
    DisposableEffect(video) {
        val current = video
        onDispose { current?.release() }
    }
    LaunchedEffect(video, asset, playback) {
        val view = video ?: return@LaunchedEffect
        view.hold()
        val next = withContext(Dispatchers.IO) { decodePetGif(asset) }
        if (next == null) {
            finished(playback, true)
            return@LaunchedEffect
        }
        view.play(next, playback.clip.loop, {
            visibleFrame = playback
            frame(playback)
        }, { finished(playback, false) })
        // Native onAnimationEnd is authoritative; a missing callback must not wedge the queue.
        if (!playback.clip.loop) {
            delay(asset.durationMs + 3_000L)
            finished(playback, true)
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
    init { scaleType = ScaleType.FIT_CENTER }

    fun play(next: AnimatedImageDrawable, loop: Boolean, frame: () -> Unit, completed: () -> Unit) {
        firstDraw = frame
        next.repeatCount = if (loop) AnimatedImageDrawable.REPEAT_INFINITE else 0
        if (!loop) next.registerAnimationCallback(object : Animatable2.AnimationCallback() {
            override fun onAnimationEnd(drawable: Drawable) { completed() }
        })
        setImageDrawable(next)
        next.start()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        firstDraw?.let { firstDraw = null; it() }
    }

    fun hold() {
        firstDraw = null
        (drawable as? AnimatedImageDrawable)?.apply { clearAnimationCallbacks(); stop() }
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
