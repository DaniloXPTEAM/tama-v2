package io.github.nanomuse.isolated

import ai.tama.pet.PipFrame
import ai.tama.pet.PipRig
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.github.penfeizhou.animation.io.StreamReader
import com.github.penfeizhou.animation.loader.Loader
import com.github.penfeizhou.animation.webp.WebPDrawable
import com.openminis.app.R
import io.github.nanomuse.pet.PetStage
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Same input, window, alpha and cadence for both decoders. This is not overall Habitat FPS. */
@RunWith(AndroidJUnit4::class)
class PipWorldProfileInstrumentedTest {
    @get:Rule val activity = ActivityScenarioRule(ComponentActivity::class.java)
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext
    private val file = "pip-approved/egg-decoder-probe.webp"
    private val frameFields = Regex("^(Total frames rendered|Janky frames|[0-9]+th percentile): [0-9]+.*$")

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    @Test fun decomposeHabitatRendererAndCompareDecoders() {
        requireIsolatedEmulator()
        assertEquals("ai.tama.assistant.tamav2test", app.packageName)
        assertTrue(Build.VERSION.SDK_INT >= 28)
        val hasRecorder = InstrumentationRegistry.getArguments().getString("tama_profile_recorded") == "true"
        fun checkRecorder() {
            assertEquals("The Android recorder must match the requested sample", hasRecorder,
                shell("pidof screenrecord").trim().matches(Regex("[0-9]+(?: [0-9]+)*")))
        }
        checkRecorder()
        val assets = instrumentation.context.assets
        val report = File(app.cacheDir, "tama-world-profile.txt")
        report.writeText(
            "scope=renderer_probe_33ms_invalidation\n" +
                "shared_256_alpha_art=bitmap_alpha,native_webp,apng4android_webp\n" +
                "mesh_art=legacy_awakening\nrecorder=$hasRecorder\n",
        )
        fun <T> timed(label: String, result: () -> T): T {
            val t = SystemClock.elapsedRealtimeNanos()
            return result().also { report.appendText("${label}_us=${(SystemClock.elapsedRealtimeNanos() - t) / 1000L}\n") }
        }
        val room = timed("decode_room") { checkNotNull(BitmapFactory.decodeResource(app.resources, R.drawable.tama_habitat_atelier)) }
        val still = timed("decode_first_frame") { assets.open(file).use { checkNotNull(BitmapFactory.decodeStream(it)) } }
        assertEquals(0, still.getPixel(0, 0) ushr 24)
        assertTrue(still.getPixel(128, 128) ushr 24 > 0)
        val rig = timed("decode_and_prepare_mesh") { PipRig.load(app.assets, PetStage.AWAKENING) }
        for (mode in listOf("blank", "room", "bitmap_alpha", "mesh", "native_webp", "apng4android_webp")) {
            instrumentation.sendStatus(2, Bundle().apply { putString("tama_pip_stage", "PROBE_${mode.uppercase(Locale.ROOT)}") })
            val drawable = when (mode) {
                "native_webp" -> timed("prepare_native") {
                    ImageDecoder.decodeDrawable(ImageDecoder.createSource(assets, file)) as AnimatedImageDrawable
                }
                "apng4android_webp" -> timed("prepare_apng_metadata") {
                    // AssetStreamLoader calls getApplicationContext(), which can point at the
                    // target (not test) APK. Give the original decoder the exact same test bytes.
                    WebPDrawable(Loader { StreamReader(assets.open(file)) }).apply {
                        setAutoPlay(false)
                        setLoopLimit(0)
                        val until = SystemClock.uptimeMillis() + 2_000L
                        var width = intrinsicWidth
                        while (width == 0 && SystemClock.uptimeMillis() < until) {
                            SystemClock.sleep(25)
                            width = intrinsicWidth
                        }
                        check(width == 256 && intrinsicHeight == 256)
                    }
                }
                else -> null
            }
            lateinit var view: ProbeView
            activity.scenario.onActivity { host ->
                view = ProbeView(host, room.takeUnless { mode == "blank" }, still.takeIf { mode == "bitmap_alpha" }, rig.takeIf { mode == "mesh" }, drawable)
                host.setContentView(view)
                if (drawable is AnimatedImageDrawable) {
                    drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                    drawable.start()
                } else if (drawable is WebPDrawable) drawable.start()
            }
            try {
                SystemClock.sleep(1_200)
                if (drawable is Animatable) {
                    activity.scenario.onActivity { assertTrue("Player did not start in $mode", drawable.isRunning) }
                    var actor = Rect()
                    activity.scenario.onActivity { actor = view.actorOnScreen() }
                    val initial = fingerprint(actor)
                    var changed = false
                    for (attempt in 1..4) {
                        SystemClock.sleep(380)
                        if (fingerprint(actor) != initial) {
                            changed = true
                            break
                        }
                    }
                    assertTrue("No different visible pixels in the actor rectangle for $mode", changed)
                }
                checkRecorder()
                val gfx = "dumpsys gfxinfo ${app.packageName}"
                shell("$gfx reset")
                activity.scenario.onActivity { view.resetSample() }
                val start = SystemClock.elapsedRealtime()
                val cpu = Process.getElapsedCpuTime()
                SystemClock.sleep(5_000)
                val wall = SystemClock.elapsedRealtime() - start
                val spent = Process.getElapsedCpuTime() - cpu
                val pss = Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss
                val rows = shell(gfx).lineSequence().map(String::trim).filter(frameFields::matches).take(6).toList()
                assertTrue("No measured frames for $mode", rows.any { it.startsWith("Total frames rendered") && it.substringAfter(": ").toInt() > 0 })
                var sample = ""
                activity.scenario.onActivity { sample = view.sample() }
                checkRecorder()
                report.appendText("[$mode]\nwall_ms=$wall\napp_cpu_ms=$spent\npss_kib=$pss\n$sample\n${rows.joinToString("\n")}\n")
            } finally {
                activity.scenario.onActivity { view.finish() }
            }
            if (drawable is Animatable) {
                // APNG4Android removes the listener and stops on the decoder's worker handler.
                val startStop = SystemClock.uptimeMillis()
                val deadline = startStop + 2_000L
                fun stopped(): Boolean {
                    var running = true
                    activity.scenario.onActivity { running = drawable.isRunning }
                    return !running
                }
                while (!stopped() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(25)
                assertTrue("Player did not stop within 2 seconds in $mode", stopped())
                report.appendText("visible_actor_changed=1\nstop_observed_ms=${SystemClock.uptimeMillis() - startStop}\n")
            }
        }
    }

    /** Sample only the probe actor. The disposable display is never saved or exported here. */
    private fun fingerprint(bounds: Rect): Int {
        val screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        val image = if (screenshot.config == Bitmap.Config.HARDWARE) {
            try { checkNotNull(screenshot.copy(Bitmap.Config.ARGB_8888, false)) } finally { screenshot.recycle() }
        } else screenshot
        try {
            check(bounds.width() > 40 && bounds.height() > 40 && bounds.left >= 0 && bounds.top >= 0
                && bounds.right <= image.width && bounds.bottom <= image.height)
            var hash = 1
            for (y in 1..20) for (x in 1..20) {
                hash = 31 * hash + image.getPixel(bounds.left + bounds.width() * x / 21, bounds.top + bounds.height() * y / 21)
            }
            return hash
        } finally {
            image.recycle()
        }
    }

    private class ProbeView(
        context: Context,
        private val room: Bitmap?,
        private val still: Bitmap?,
        private val rig: PipRig?,
        private val actor: Drawable?,
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val bounds = Rect()
        private val actorBounds = Rect()
        private val pose = PipFrame()
        private var drawCpu = 0L
        private var draws = 0
        private var running = true

        init { actor?.callback = this }

        override fun verifyDrawable(who: Drawable): Boolean = who === actor || super.verifyDrawable(who)

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            bounds.set(0, 0, w, h)
            val size = minOf(w, h) / 2
            actorBounds.set((w - size) / 2, (h - size) / 2, (w + size) / 2, (h + size) / 2)
            // APNG4Android setBounds scales its matrix but draws at the canvas origin. Give
            // both players local bounds and the same canvas translation; otherwise the visible
            // actor comparison can sample the room while APNG is actually drawing at (0, 0).
            actor?.setBounds(0, 0, actorBounds.width(), actorBounds.height())
        }

        override fun onDraw(canvas: Canvas) {
            val start = Debug.threadCpuTimeNanos()
            if (room == null) canvas.drawColor(Color.rgb(28, 59, 57))
            else canvas.drawBitmap(room, null, bounds, paint)
            if (rig != null) {
                val save = canvas.save()
                canvas.translate(actorBounds.left.toFloat(), actorBounds.top.toFloat())
                rig.draw(canvas, actorBounds.width().toFloat(), actorBounds.height().toFloat(), pose,
                    if (draws % 12 == 0) .8f else 0f, null)
                canvas.restoreToCount(save)
            } else if (still != null) canvas.drawBitmap(still, null, actorBounds, paint)
            else if (actor != null) {
                val save = canvas.save()
                canvas.translate(actorBounds.left.toFloat(), actorBounds.top.toFloat())
                actor.draw(canvas)
                canvas.restoreToCount(save)
            }
            draws++
            drawCpu += Debug.threadCpuTimeNanos() - start
            if (running) postInvalidateDelayed(33)
        }

        fun actorOnScreen(): Rect {
            val where = IntArray(2).also(::getLocationOnScreen)
            return Rect(actorBounds).apply { offset(where[0], where[1]) }
        }

        fun resetSample() { draws = 0; drawCpu = 0 }
        fun sample(): String = "hw=$isHardwareAccelerated\nview_draws=$draws\nview_draw_cpu_us_mean=${drawCpu / maxOf(1, draws) / 1000}"
        fun finish() {
            running = false
            when (actor) {
                is AnimatedImageDrawable -> actor.stop()
                is WebPDrawable -> actor.stop()
            }
            actor?.callback = null
        }
    }
}
