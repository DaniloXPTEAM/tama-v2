// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import ai.tama.pet.PetAnimatedAsset
import ai.tama.pet.decodePetAnimation
import android.app.UiAutomation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.os.Trace
import android.view.FrameMetrics
import android.view.View
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.BuildConfig
import com.openminis.app.R
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** One focused comparison, no care actions, persistence, touch, screenshots or recorder. */
@RunWith(AndroidJUnit4::class)
class PipCadenceInstrumentedTest {
    @get:Rule val activity = ActivityScenarioRule(ComponentActivity::class.java)
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val app = runner.targetContext
    private val testAssets = runner.context.assets

    @Test fun samePixelsAndHolds() {
        requireIsolatedEmulator()
        check(android.os.Build.VERSION.SDK_INT == 35 && BuildConfig.TAMA_HABITAT_CARE_PREVIEW)
        check(app.packageName == "ai.tama.assistant.tamav2test")
        val args = InstrumentationRegistry.getArguments()
        val renderer = args.getString("tama_pip_renderer")
        val presentOnly = args.getString("tama_pip_presentation_only") == "true"
        check(renderer == "swangle" || renderer == "swiftshader")
        val checkpoint = File(app.cacheDir, "pip-cadence-stage.txt").apply { writeText("preflight") }
        assertNoRecorder()
        checkpoint.writeText("inputs")
        val report = File(app.cacheDir, "pip-cadence.txt")
        val scope = if (presentOnly) "idle45_presentation_only" else "idle45_local_buffers_no_recorder"
        report.writeText("scope=$scope\nrenderer=$renderer\n")
        val windows = File(app.cacheDir, "pip-cadence-windows.tsv").apply { writeText("") }
        val original = app.assets.open(IDLE).use { it.readBytes() }
        val sha = MessageDigest.getInstance("SHA-256").digest(original).joinToString("") { "%02x".format(it) }
        check(sha == SOURCE_SHA)
        val spec = JSONObject(testBytes("poses.json").decodeToString())
        check(spec.getString("source_sha256") == sha)
        val rects = spec.getJSONArray("rects_xywh_ms_clear")
        check(rects.length() == POSES)
        val frames = List(POSES) { i ->
            val a = rects.getJSONArray(i)
            RectSpec(a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3), a.getLong(4), a.getInt(5) == 1)
        }
        val holds = frames.map { it.hold }
        check(holds.sum() == CYCLE_MS && holds.count { it == 300L } == 9 && holds.count { it == 100L } == 36)
        report.appendText("source_sha256=$sha poses=$POSES cycle_ms=$CYCLE_MS canvas_px=$SIZE\n")

        // Use the platform decoder for both independent VP8L strips and full offline PNGs.
        // Data is already in memory: timed calls omit disk/ZIP reads and all drawing.
        val bitmaps = if (presentOnly) List(POSES) { decode(testBytes("pose-$it.png")) }
            else validateInputsAndMeasureDecode(report, original, frames)
        checkNotNull(decodePetAnimation(nativeAsset())) // prime decoder class loading before any timing
        val room = checkNotNull(BitmapFactory.decodeResource(app.resources, R.drawable.tama_habitat_noite))
        val callback = HandlerThread("pip-cadence-metrics").apply { start() }
        val handler = Handler(callback.looper)
        val automation = if (presentOnly) runner.uiAutomation else null
        try {
            for ((index, native) in listOf(true, false, false, true).withIndex()) {
                val name = if (native) "webp_${if (index == 0) 1 else 2}" else "rgba_${index}"
                checkpoint.writeText(name)
                measure(name, index, if (native) nativeAsset() else null, bitmaps, holds, room, handler, report, windows,
                    automation)
            }
            assertNoRecorder()
        } finally {
            callback.quitSafely()
        }
        checkpoint.writeText("final_checks")
        if (!presentOnly) report.appendText(probeCadenceTextureTransfer(bitmaps))
        assertNoRecorder()
        report.appendText("\ncontrols=pass\n")
        checkpoint.writeText("completed")
    }

    private fun validateInputsAndMeasureDecode(report: File, original: ByteArray, frames: List<RectSpec>): List<Bitmap> {
        val png = List(POSES) { testBytes("pose-$it.png") }
        val webp = List(POSES) { testBytes("rect-$it.webp") }
        repeat(4) { decode(png[it]).recycle(); decode(webp[it]).recycle() }
        val pngNs = mutableListOf<Long>()
        val webpNs = mutableListOf<Long>()
        val assembled = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val stitch = Canvas(assembled)
        val src = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
        val clear = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
        val prep = SystemClock.elapsedRealtimeNanos()
        var exact = 0
        var maxDelta = 0
        val bitmaps = List(POSES) { i ->
            val p = decodeTimed(png[i], pngNs)
            val tile = decodeTimed(webp[i], webpNs)
            val f = frames[i]
            check(tile.width == f.w && tile.height == f.h && p.width == SIZE && p.height == SIZE)
            val bounds = Rect(f.x, f.y, f.x + f.w, f.y + f.h)
            stitch.drawBitmap(tile, null, bounds, src)
            tile.recycle()
            val delta = pixelDelta(assembled, p)
            check(delta <= 1) { "Pip cadence pixel mismatch at pose $i" }
            if (delta == 0) exact++
            maxDelta = maxOf(maxDelta, delta)
            if (f.clear) stitch.drawRect(bounds, clear)
            p
        }
        assembled.recycle()
        report.appendText("android_pixels_exact=$exact android_premultiplied_delta_max=$maxDelta validation_us=${(SystemClock.elapsedRealtimeNanos() - prep) / 1000}\n")
        report.appendText("\n[decode_memory_no_render]\n${stats("webp_vp8l_rect", webpNs)}\n${stats("png_full_pose", pngNs)}\n")
        val first = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(original))) { d, _, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        check(pixelDelta(first, bitmaps.first()) <= 1) { "Animated WebP first pose differs" }
        first.recycle()
        return bitmaps
    }

    private fun measure(
        name: String, cookie: Int, asset: PetAnimatedAsset?, frames: List<Bitmap>, holds: List<Long>,
        room: Bitmap, handler: Handler, report: File, windows: File, automation: UiAutomation?,
    ) {
        val startPrep = SystemClock.elapsedRealtimeNanos()
        val webp = asset?.let { checkNotNull(decodePetAnimation(it)) }
        val prepUs = if (asset != null) (SystemClock.elapsedRealtimeNanos() - startPrep) / 1000 else 0L
        val metrics = Metrics()
        lateinit var view: ActorView
        var attached = false
        var listening = false
        var tracing = false
        var baseTicks = 0
        var baseDraws = 0
        var basePoses = 0
        var cpu = 0L
        var pss = 0
        var started = 0L
        var wall = 0L
        var counters = ""
        var startBootNs = 0L
        var endBootNs = 0L
        var startMonotonicNs = 0L
        var endMonotonicNs = 0L
        try {
            activity.scenario.onActivity { host ->
                view = ActorView(host, room, webp, frames, holds)
                attached = true
                host.setContentView(view)
                view.start()
            }
            SystemClock.sleep(CYCLE_MS + 350L)
            activity.scenario.onActivity { host ->
                check(view.isHardwareAccelerated && view.width >= SIZE && view.height >= SIZE) { "window_not_ready" }
                host.window.addOnFrameMetricsAvailableListener(metrics, handler)
                listening = true
                baseTicks = view.updates
                baseDraws = view.draws
                basePoses = view.poseDraws
                if (cookie == 0) {
                    @Suppress("DEPRECATION") val hz = host.windowManager.defaultDisplay.refreshRate
                    report.appendText("refresh_hz=$hz viewport_px=${view.width}x${view.height}\n")
                }
                Trace.beginAsyncSection("PipCadence_$name", cookie)
                tracing = true
                startMonotonicNs = System.nanoTime()
                startBootNs = SystemClock.elapsedRealtimeNanos()
                started = startBootNs / 1_000_000L
                cpu = Process.getElapsedCpuTime()
            }
            SystemClock.sleep(maxOf(0L, started + 2 * CYCLE_MS - SystemClock.elapsedRealtime()))
            activity.scenario.onActivity { host ->
                endMonotonicNs = System.nanoTime()
                endBootNs = SystemClock.elapsedRealtimeNanos()
                wall = (endBootNs - startBootNs) / 1_000_000L
                cpu = Process.getElapsedCpuTime() - cpu
                Trace.endAsyncSection("PipCadence_$name", cookie)
                tracing = false
                host.window.removeOnFrameMetricsAvailableListener(metrics)
                listening = false
                counters = "scheduled_updates=${view.updates - baseTicks} " +
                    "on_draw=${view.draws - baseDraws} offline_distinct_draws=${view.poseDraws - basePoses}"
                view.stop()
                pss = Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss
            }
            // The handler owns metrics; do not read until callbacks already queued are consumed.
            val done = CountDownLatch(1)
            handler.post { done.countDown() }
            check(done.await(3, TimeUnit.SECONDS)) { "window_metrics_timeout" }
            report.appendText("\n[$name]\nwall_ms=$wall cpu_ms=$cpu pss_kib=$pss drawable_prepare_us=$prepUs\n" +
                "$counters\n${metrics.report()}\n")
            check(metrics.count >= 30) { "window_metrics_insufficient" }
            // Local correlation only. Do not publish an app PID or absolute trace clock.
            windows.appendText("$name\t$startBootNs\t$endBootNs\t${Process.myPid()}\n")
            if (automation != null) {
                // Query compositor timestamps only after the timed interval and after stopping draws.
                report.appendText(windowPresentation(automation, startMonotonicNs, endMonotonicNs) + "\n")
            }
        } finally {
            activity.scenario.onActivity { host ->
                if (tracing) Trace.endAsyncSection("PipCadence_$name", cookie)
                if (listening) host.window.removeOnFrameMetricsAvailableListener(metrics)
                if (attached) view.stop()
            }
        }
    }

    private fun windowPresentation(automation: UiAutomation, beginNs: Long, endNs: Long): String {
        return try {
            val node = automation.rootInActiveWindow
            if (node == null || node.packageName?.toString() != app.packageName || node.windowId < 0) {
                return "sf_stats=app_window_unavailable"
            }
            val source = automation.getWindowContentFrameStats(node.windowId)
                ?: return "sf_stats=not_available"
            if (source.frameCount !in 1..4096) return "sf_stats=invalid_count"
            val indices = (0 until source.frameCount).filter { source.getFramePresentedTimeNano(it) in beginNs until endNs }
                .distinctBy { source.getFramePresentedTimeNano(it) }.sortedBy { source.getFramePresentedTimeNano(it) }
            val times = indices.map(source::getFramePresentedTimeNano)
            val waits = indices.mapNotNull {
                val ready = source.getFrameReadyTimeNano(it)
                val presented = source.getFramePresentedTimeNano(it)
                if (ready in 1..presented) presented - ready else null
            }
            "sf_stats=available sf_actual_presents=${times.size}\n" +
                stats("sf_actual_gap", times.zipWithNext { a, b -> b - a }) + "\n" +
                stats("sf_ready_to_actual", waits)
        } catch (_: RuntimeException) {
            "sf_stats=unavailable"
        }
    }

    // Android loaders can round partial-alpha RGB by one. Alpha and opaque RGB must remain exact.
    private fun pixelDelta(a: Bitmap, b: Bitmap): Int {
        if (a.sameAs(b)) return 0
        check(a.rowBytes == SIZE * 4 && b.rowBytes == a.rowBytes)
        val left = ByteBuffer.allocate(a.byteCount).also { a.copyPixelsToBuffer(it) }.array()
        val right = ByteBuffer.allocate(b.byteCount).also { b.copyPixelsToBuffer(it) }.array()
        var maxDelta = 0
        for (i in left.indices) {
            if (left[i] == right[i]) continue
            if (i % 4 == 3 || left[i / 4 * 4 + 3] == (-1).toByte()) return 255
            maxDelta = maxOf(maxDelta, kotlin.math.abs((left[i].toInt() and 255) - (right[i].toInt() and 255)))
        }
        return maxDelta
    }

    private fun nativeAsset() = PetAnimatedAsset(app.assets, IDLE, CYCLE_MS)
    private fun testBytes(name: String) = testAssets.open("pip-cadence/$name").use { it.readBytes() }
    private fun assertNoRecorder() {
        val fd = runner.uiAutomation.executeShellCommand("pidof screenrecord")
        check(ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { it.readText().isBlank() })
    }
    private fun decode(data: ByteArray) = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(data))) { d, _, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    private fun decodeTimed(data: ByteArray, timings: MutableList<Long>): Bitmap {
        val started = SystemClock.elapsedRealtimeNanos()
        val bitmap = decode(data)
        timings += SystemClock.elapsedRealtimeNanos() - started
        return bitmap
    }

    private data class RectSpec(val x: Int, val y: Int, val w: Int, val h: Int, val hold: Long, val clear: Boolean)

    private class ActorView(
        context: Context, private val room: Bitmap, private val webp: AnimatedImageDrawable?,
        private val frames: List<Bitmap>, private val holds: List<Long>,
    ) : View(context) {
        private val roomBox = Rect()
        private val actorBox = Rect()
        private val filter = Paint(Paint.FILTER_BITMAP_FLAG)
        private var due = 0L
        private var pose = 0
        private var lastDrawn = -1
        var updates = 0
            private set
        var draws = 0
            private set
        var poseDraws = 0
            private set
        private val step = object : Runnable {
            override fun run() {
                pose = (pose + 1) % POSES
                ++updates
                invalidate()
                due += holds[pose]
                handler.postAtTime(this, due)
            }
        }
        override fun verifyDrawable(who: Drawable) = who === webp || super.verifyDrawable(who)
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            roomBox.set(0, 0, w, h)
            val x = (w - SIZE) / 2
            val y = (h - SIZE) / 2
            actorBox.set(x, y, x + SIZE, y + SIZE)
            webp?.bounds = actorBox
        }
        fun start() {
            if (webp == null) {
                due = SystemClock.uptimeMillis() + holds[0]
                postDelayed(step, holds[0])
            } else {
                webp.callback = this
                webp.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                webp.start()
            }
            invalidate()
        }
        fun stop() {
            removeCallbacks(step)
            webp?.stop()
            webp?.callback = null
        }
        override fun onDraw(canvas: Canvas) {
            ++draws
            canvas.drawColor(Color.rgb(28, 59, 57))
            canvas.drawBitmap(room, null, roomBox, filter)
            if (webp != null) {
                webp.draw(canvas)
            } else {
                canvas.drawBitmap(frames[pose], null, actorBox, filter)
                if (lastDrawn != updates) ++poseDraws
                lastDrawn = updates
            }
        }
    }

    private class Metrics : Window.OnFrameMetricsAvailableListener {
        private val rows = mutableListOf<LongArray>()
        private var missed = 0
        val count get() = synchronized(this) { rows.size }
        @Synchronized override fun onFrameMetricsAvailable(window: Window, metrics: FrameMetrics, dropped: Int) {
            if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return
            rows += ids.map { metrics.getMetric(it) }.toLongArray()
            missed += dropped
        }
        @Synchronized fun report(): String = buildString {
            appendLine("window_samples=${rows.size} callback_losses=$missed " +
                "app_late=${rows.count { it.last() > 0 && it.first() > it.last() }} " +
                "app_deadline_samples=${rows.count { it.last() > 0 }}")
            for ((i, label) in labels.withIndex()) appendLine(stats(label, rows.map { it[i] }))
        }.trimEnd()
        companion object {
            val ids = listOf(FrameMetrics.TOTAL_DURATION, FrameMetrics.DRAW_DURATION, FrameMetrics.SYNC_DURATION,
                FrameMetrics.COMMAND_ISSUE_DURATION, FrameMetrics.SWAP_BUFFERS_DURATION, FrameMetrics.GPU_DURATION,
                FrameMetrics.DEADLINE)
            val labels = listOf("window_total", "ui_draw", "hwui_sync", "hwui_issue", "buffer_swap", "gpu", "deadline")
        }
    }

    private companion object {
        const val POSES = 45
        const val SIZE = 320
        const val CYCLE_MS = 6300L
        const val IDLE = "pet/pip-care/idle.webp"
        const val SOURCE_SHA = "7c4e5d8e186bd6e9863349d88cb5a4b1772364168a44f77b82e9562867a10de1"
    }
}

internal fun cadencePercentiles(ns: List<Long>): List<Long> {
    val samples = ns.filter { it >= 0 }.sorted()
    return listOf(.5, .95).map { if (samples.isEmpty()) -1L else samples[ceil(samples.size * it).toInt() - 1] / 1000 }
}

internal fun stats(name: String, ns: List<Long>): String {
    val (median, p95) = cadencePercentiles(ns)
    return "${name}_n=${ns.count { it >= 0 }} ${name}_us_p50=$median ${name}_us_p95=$p95"
}
