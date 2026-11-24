// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import ai.tama.pet.PetGifAsset
import ai.tama.pet.PetGifView
import ai.tama.pet.decodePetGif
import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Same frame order, actor rect and backing color. No perpetual View invalidation in any mode. */
@RunWith(AndroidJUnit4::class)
class PipClipPlaybackInstrumentedTest {
    @get:Rule val activity = ActivityScenarioRule(ComponentActivity::class.java)
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val target = runner.targetContext
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
        runner.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    @Test fun gifAndAvatarVideoOnTheSameFrames() {
        requireIsolatedEmulator()
        assertEquals("ai.tama.assistant.tamav2test", target.packageName)
        val recorded = InstrumentationRegistry.getArguments().getString("tama_profile_recorded") == "true"
        fun checkRecorder() = assertEquals(recorded, shell("pidof screenrecord").trim().isNotEmpty())
        checkRecorder()
        val assets = runner.context.assets
        val report = File(target.cacheDir, "tama-clip-probe.txt").apply {
            writeText("scope=gif_vs_avatar_avc_same_derived_egg_frames\nrecorder=$recorded\n")
        }
        lateinit var actor: FrameLayout
        activity.scenario.onActivity { host ->
            val root = FrameLayout(host).apply { setBackgroundColor(Color.rgb(48, 103, 117)) }
            actor = FrameLayout(host)
            val size = (host.resources.displayMetrics.widthPixels / 2).coerceIn(144, 420)
            root.addView(actor, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            host.setContentView(root)
        }
        runner.waitForIdleSync()
        val at = IntArray(2)
        var size = 0
        activity.scenario.onActivity { actor.getLocationOnScreen(at); size = actor.width }
        check(size >= 144)
        val blank = sample(at, size)
        val gfx = "dumpsys gfxinfo ${target.packageName}"
        fun measure(mode: String) {
            checkRecorder()
            shell("$gfx reset")
            val start = SystemClock.elapsedRealtime()
            val cpu = Process.getElapsedCpuTime()
            SystemClock.sleep(5_000)
            val wall = SystemClock.elapsedRealtime() - start
            val spent = Process.getElapsedCpuTime() - cpu
            val rows = shell(gfx).lineSequence().map(String::trim).filter {
                it.startsWith("Total frames rendered:") || it.startsWith("Janky frames:") ||
                    it.startsWith("50th percentile:") || it.startsWith("95th percentile:")
            }.take(4).joinToString("\n")
            val pss = Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss
            report.appendText("[$mode]\nwall_ms=$wall\napp_cpu_ms=$spent\npss_kib=$pss\n$rows\n")
            checkRecorder()
        }
        measure("static_control")
        val gifFirst = CountDownLatch(1)
        val gifFile = PetGifAsset(assets, "pet/clips/egg-probe.gif", 6_300L)
        val startDecode = SystemClock.elapsedRealtime()
        val drawable = checkNotNull(decodePetGif(gifFile))
        report.appendText("gif_decode_ms=${SystemClock.elapsedRealtime() - startDecode}\n")
        lateinit var gif: PetGifView
        activity.scenario.onActivity { host ->
            gif = PetGifView(host)
            actor.addView(gif, FrameLayout.LayoutParams(-1, -1))
            gif.play(drawable, true, { gifFirst.countDown() }, {})
        }
        try {
            assertTrue("GIF did not draw", gifFirst.await(5, TimeUnit.SECONDS))
            val first = sample(at, size)
            assertEquals("GIF should expose the room at the clear corner", blank.first, first.first)
            assertNotEquals(blank.second, first.second)
            verifyChanges(at, size, first.second)
            measure("native_gif")
            activity.scenario.onActivity { gif.hold(); assertTrue(!drawable.isRunning) }
            verifyHeld(at, size)
            report.appendText("gif_alpha=pass\ngif_pixels_and_hold=pass\n")
        } finally {
            activity.scenario.onActivity { gif.release(); actor.removeView(gif) }
        }

        val mp4First = CountDownLatch(1)
        lateinit var video: PetAvatarVideoProbe
        val started = SystemClock.elapsedRealtime()
        activity.scenario.onActivity { host ->
            video = PetAvatarVideoProbe(host, assets, { mp4First.countDown() })
            actor.addView(video, FrameLayout.LayoutParams(-1, -1))
        }
        try {
            assertTrue("Avatar-derived MediaPlayer did not render", mp4First.await(8, TimeUnit.SECONDS))
            report.appendText("mp4_first_frame_ms=${SystemClock.elapsedRealtime() - started}\n")
            // MEDIA_INFO reports decode output before the compositor presents it.
            SystemClock.sleep(350)
            val first = sample(at, size)
            assertNotEquals("A non-opaque TextureView does not make this AVC transparent", blank.first, first.first)
            verifyChanges(at, size, first.second)
            measure("avatar_avc")
            activity.scenario.onActivity { video.pause(); assertTrue(!video.playing) }
            verifyHeld(at, size)
            activity.scenario.onActivity { video.resume() }
            verifyChanges(at, size, sample(at, size).second)
            report.appendText("mp4_alpha=opaque\nmp4_pixels_pause_resume=pass\n")
        } finally {
            activity.scenario.onActivity { video.close(); actor.removeView(video) }
        }
        report.appendText("disposed=pass\n")
    }

    private fun verifyChanges(at: IntArray, size: Int, initial: Int) {
        repeat(4) {
            SystemClock.sleep(760)
            if (sample(at, size).second != initial) return
        }
        error("No actual changes inside the actor rectangle")
    }

    private fun verifyHeld(at: IntArray, size: Int) {
        SystemClock.sleep(350)
        val held = sample(at, size)
        SystemClock.sleep(1_050)
        assertEquals("Paused view changed its pixels", held, sample(at, size))
    }

    private fun sample(at: IntArray, size: Int): Pair<Int, Int> {
        val capture = checkNotNull(runner.uiAutomation.takeScreenshot())
        val pixels = if (capture.config == Bitmap.Config.HARDWARE) {
            try { checkNotNull(capture.copy(Bitmap.Config.ARGB_8888, false)) } finally { capture.recycle() }
        } else capture
        try {
            val corner = pixels.getPixel(at[0] + size / 20, at[1] + size / 20)
            var body = 1
            for (y in 1..15) for (x in 1..15) {
                body = 31 * body + pixels.getPixel(at[0] + size * x / 16, at[1] + size * y / 16)
            }
            return corner to body
        } finally { pixels.recycle() }
    }
}

/**
 * Port of AgentAvatar.kt:LoopingClip (f09e881), only for the Test instrumentation comparison.
 * Preserve the muted async player, first-frame reveal and pause/resume; own/release the Surface.
 * No avatar resource, generation, endpoint, preference or file is read by this player.
 */
private class PetAvatarVideoProbe(
    context: Context, private val assets: AssetManager, private val firstFrame: () -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private var engine: MediaPlayer? = null
    private var surface: Surface? = null
    private var prepared = false
    private var active = true
    val playing get() = prepared && engine?.isPlaying == true

    init { isOpaque = false; alpha = 0f; surfaceTextureListener = this }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        close()
        val output = Surface(texture).also { surface = it }
        val player = MediaPlayer().also { engine = it }
        try {
            assets.openFd("pet/clips/egg-probe.mp4").use { fd ->
                player.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            }
            player.setSurface(output)
            player.isLooping = true
            player.setVolume(0f, 0f)
            player.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            player.setOnPreparedListener { if (it === engine) { prepared = true; if (active) it.start() } }
            player.setOnInfoListener { it, what, _ ->
                if (it === engine && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    alpha = 1f
                    post { if (it === engine) firstFrame() }
                }
                false
            }
            player.setOnErrorListener { it, _, _ -> if (it === engine) close(); true }
            player.prepareAsync()
        } catch (_: Exception) { close() }
    }

    fun pause() { active = false; if (playing) engine?.pause() }
    fun resume() { active = true; if (prepared && !playing) engine?.start() }

    fun close() {
        prepared = false
        engine?.release()
        engine = null
        surface?.release()
        surface = null
        alpha = 0f
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean { close(); return true }
    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
}
