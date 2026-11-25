// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import ai.tama.pet.PetAnimatedAsset
import ai.tama.pet.decodePetAnimation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.BuildConfig
import com.openminis.app.R
import java.io.File
import kotlin.math.ceil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Decoder and renderer controls only. No recorder, screenshots, pet store, preferences or input. */
@RunWith(AndroidJUnit4::class)
class PipCarePerformanceInstrumentedTest {
    @get:Rule val activity = ActivityScenarioRule(ComponentActivity::class.java)
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val app = runner.targetContext

    private enum class Mode { OFFSCREEN_BITMAP, OFFSCREEN_WEBP, BLANK, ROOM, ALPHA, NATIVE_WEBP, UI_UPDATE }

    @Test fun compareDecoderCompositionUiAndRendererCosts() {
        requireIsolatedEmulator()
        assertEquals(35, android.os.Build.VERSION.SDK_INT)
        assertTrue(BuildConfig.TAMA_HABITAT_CARE_PREVIEW)
        assertNoRecorder()
        val renderer = InstrumentationRegistry.getArguments().getString("tama_pip_renderer")
        check(renderer == "swangle" || renderer == "swiftshader")
        val report = File(app.cacheDir, "tama-care-perf.txt")
        report.writeText("scope=synthetic_controls_without_recording\nrenderer=$renderer\nrequested_tick_ms=100\nsamples_per_mode=2\n")
        val file = "pet/pip-care/idle.webp"
        val room = checkNotNull(BitmapFactory.decodeResource(app.resources, R.drawable.tama_habitat_noite))
        // The alpha control is the exact first frame of the same WebP, not a resized surrogate.
        val still = app.assets.open(file).use { checkNotNull(BitmapFactory.decodeStream(it)) }
        assertTrue(still.hasAlpha() && still.width == 320 && still.height == 320)
        assertEquals(0, still.getPixel(0, 0) ushr 24)
        val callback = HandlerThread("pip-frame-metrics").apply { start() }
        try {
            repeat(2) { round ->
                for (mode in if (round == 0) Mode.entries else Mode.entries.reversed()) {
                    val prep = SystemClock.elapsedRealtimeNanos()
                    val animated = if (mode == Mode.NATIVE_WEBP || mode == Mode.OFFSCREEN_WEBP) {
                        checkNotNull(decodePetAnimation(PetAnimatedAsset(app.assets, file, 6_300L)))
                    } else null
                    val prepUs = if (animated == null) 0 else (SystemClock.elapsedRealtimeNanos() - prep) / 1_000
                    val frames = Metrics()
                    lateinit var probe: Control
                    activity.scenario.onActivity { host ->
                        val view = ProbeView(host, mode, room, still, animated)
                        val label = TextView(host).apply { text = "000" }
                        val root = FrameLayout(host).apply {
                            addView(view)
                            addView(label, FrameLayout.LayoutParams(-2, -2))
                        }
                        host.setContentView(root)
                        if (round == 0 && mode == Mode.BLANK) {
                            @Suppress("DEPRECATION") val hz = host.windowManager.defaultDisplay.refreshRate
                            report.appendText("refresh_hz=$hz\ndisplay_px=${host.resources.displayMetrics.widthPixels}x${host.resources.displayMetrics.heightPixels}\n")
                        }
                        probe = Control(mode, view, label, still, animated)
                        probe.start()
                    }
                    var listening = false
                    try {
                        SystemClock.sleep(900)
                        val gfx = "dumpsys gfxinfo ${app.packageName}"
                        shell("$gfx reset")
                        activity.scenario.onActivity { host ->
                            probe.reset()
                            host.window.addOnFrameMetricsAvailableListener(frames, Handler(callback.looper))
                            listening = true
                        }
                        val cpu = Process.getElapsedCpuTime()
                        val started = SystemClock.elapsedRealtime()
                        SystemClock.sleep(4_000L)
                        val elapsed = SystemClock.elapsedRealtime() - started
                        val used = Process.getElapsedCpuTime() - cpu
                        val pss = Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss
                        var counters = ""
                        var ticks = 0
                        activity.scenario.onActivity { host ->
                            probe.stop()
                            ticks = probe.ticks
                            host.window.removeOnFrameMetricsAvailableListener(frames)
                            listening = false
                            counters = probe.counters()
                        }
                        // Drain this test's listener queue before measuring the next workload.
                        val done = java.util.concurrent.CountDownLatch(1)
                        Handler(callback.looper).post { done.countDown() }
                        assertTrue(done.await(2, java.util.concurrent.TimeUnit.SECONDS))
                        val fields = shell(gfx).lineSequence().map(String::trim).filter(gfxFields::matches).take(4).toList()
                        val summary = if (fields.any { it == "Total frames rendered: 0" }) {
                            "Total frames rendered: 0\ngfxinfo_percentiles=na"
                        } else fields.joinToString("\n")
                        report.appendText("\n[${mode.name.lowercase()}_${round + 1}]\n" +
                            "wall_ms=$elapsed app_cpu_ms=$used pss_kib=$pss prepare_webp_us=$prepUs\n" +
                            "$counters\n${frames.summary()}\n$summary\n")
                        assertTrue("No work sampled for $mode", ticks >= 4)
                        when (mode) {
                            Mode.OFFSCREEN_WEBP -> assertTrue("Offscreen playback did not change pixels", probe.distinct >= 2)
                            Mode.OFFSCREEN_BITMAP -> assertEquals("Bitmap control must be static", 1, probe.distinct)
                            else -> assertTrue("No window metrics for $mode", frames.count >= 4)
                        }
                        assertNoRecorder()
                    } finally {
                        activity.scenario.onActivity { host ->
                            if (listening) host.window.removeOnFrameMetricsAvailableListener(frames)
                            probe.stop()
                        }
                    }
                }
            }
            report.appendText("\ncontrols=pass\n")
        } finally {
            callback.quitSafely()
        }
    }

    private fun assertNoRecorder() = assertFalse(shell("pidof screenrecord").trim().isNotEmpty())
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
        runner.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private class ProbeView(
        context: Context, private val mode: Mode, private val room: Bitmap, private val still: Bitmap,
        private val actor: AnimatedImageDrawable?,
    ) : View(context) {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val viewport = Rect()
        private val showRoom = mode == Mode.ROOM || mode == Mode.ALPHA || mode == Mode.NATIVE_WEBP || mode == Mode.UI_UPDATE
        private val box = Rect()
        var draws = 0
        var drawCpuNs = 0L

        init { if (mode == Mode.NATIVE_WEBP) actor?.callback = this }
        override fun verifyDrawable(who: Drawable) = who === actor || super.verifyDrawable(who)
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            viewport.set(0, 0, w, h)
            val size = 320.coerceAtMost(minOf(w, h))
            box.set((w - size) / 2, (h - size) / 2, (w + size) / 2, (h + size) / 2)
            if (mode == Mode.NATIVE_WEBP) actor?.bounds = box
        }

        override fun onDraw(canvas: Canvas) {
            val t = Debug.threadCpuTimeNanos()
            canvas.drawColor(Color.rgb(28, 59, 57))
            if (showRoom) {
                canvas.drawBitmap(room, null, viewport, paint)
            }
            if (mode == Mode.NATIVE_WEBP) actor?.draw(canvas)
            if (mode == Mode.ALPHA || mode == Mode.UI_UPDATE) canvas.drawBitmap(still, null, box, paint)
            drawCpuNs += Debug.threadCpuTimeNanos() - t
            ++draws
        }
    }

    private class Control(
        private val mode: Mode, private val view: ProbeView, private val label: TextView,
        private val still: Bitmap, private val actor: AnimatedImageDrawable?,
    ) : Runnable {
        private val handler = Handler(Looper.getMainLooper())
        private val scratch = if (mode == Mode.OFFSCREEN_WEBP || mode == Mode.OFFSCREEN_BITMAP) {
            Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        } else null
        private val canvas = scratch?.let(::Canvas)
        private val fingerprints = mutableSetOf<Int>()
        var ticks = 0
        val distinct get() = fingerprints.size
        private var workNs = 0L
        private var running = false

        fun start() {
            if (scratch != null) actor?.setBounds(0, 0, 320, 320)
            actor?.apply { repeatCount = AnimatedImageDrawable.REPEAT_INFINITE; start() }
            running = true
            handler.post(this)
        }

        override fun run() {
            if (!running) return
            val t = Debug.threadCpuTimeNanos()
            if (canvas != null && scratch != null) {
                scratch.eraseColor(Color.TRANSPARENT)
                if (actor == null) canvas.drawBitmap(still, 0f, 0f, null) else actor.draw(canvas)
                var hash = 1
                for (y in 64..296 step 24) for (x in 72..265 step 24) hash = hash * 31 + scratch.getPixel(x, y)
                fingerprints += hash
            } else {
                if (mode == Mode.UI_UPDATE) {
                    label.text = if (ticks % 2 == 0) "111" else "000"
                    label.requestLayout()
                }
                view.invalidate()
            }
            workNs += Debug.threadCpuTimeNanos() - t
            ticks++
            handler.postDelayed(this, 100L)
        }

        fun reset() {
            ticks = 0
            workNs = 0L
            view.draws = 0
            view.drawCpuNs = 0L
            fingerprints.clear()
        }

        fun stop() {
            if (!running) return
            running = false
            handler.removeCallbacks(this)
            actor?.stop()
            actor?.callback = null
            scratch?.recycle()
        }

        fun counters() = "hardware_window=${view.isHardwareAccelerated} ticks=$ticks tick_cpu_us=${workNs / 1000} " +
            "view_draws=${view.draws} view_draw_cpu_us=${view.drawCpuNs / 1000} offscreen_distinct=${fingerprints.size}"
    }

    private class Metrics : Window.OnFrameMetricsAvailableListener {
        private val samples = mutableListOf<LongArray>()
        private var lost = 0
        val count get() = synchronized(this) { samples.size }

        @Synchronized override fun onFrameMetricsAvailable(window: Window, metrics: FrameMetrics, dropped: Int) {
            samples += metricIds.map { metrics.getMetric(it) }.toLongArray()
            lost += dropped
        }

        @Synchronized fun summary(): String = buildString {
            val withDeadline = samples.filter { it[deadlineIndex] > 0 }
            appendLine("metrics_frames=${samples.size} callback_losses=$lost " +
                "deadline_frames=${withDeadline.size} late=${withDeadline.count { it[0] > it[deadlineIndex] }}")
            for ((index, name) in metricNames.withIndex()) {
                val values = samples.map { it[index] }.filter { it >= 0 }.sorted()
                fun pct(q: Double) = if (values.isEmpty()) "na" else (values[ceil(values.size * q).toInt() - 1] / 1000).toString()
                appendLine("${name}_us_p50=${pct(.5)} ${name}_us_p95=${pct(.95)} n=${values.size}")
            }
        }.trimEnd()
    }

    private companion object {
        val gfxFields = Regex("(Total frames rendered|Janky frames|50th percentile|95th percentile): [0-9]+(?:ms| \\([0-9.]+%\\))?")
        val metricIds = listOf(FrameMetrics.TOTAL_DURATION, FrameMetrics.LAYOUT_MEASURE_DURATION,
            FrameMetrics.DRAW_DURATION, FrameMetrics.SYNC_DURATION, FrameMetrics.COMMAND_ISSUE_DURATION,
            FrameMetrics.SWAP_BUFFERS_DURATION, FrameMetrics.GPU_DURATION, FrameMetrics.DEADLINE)
        val metricNames = listOf("total", "layout", "draw", "sync", "issue", "swap", "gpu", "deadline")
        const val deadlineIndex = 7
    }
}
