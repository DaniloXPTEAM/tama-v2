// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import ai.tama.pet.HabitatAppearance
import ai.tama.pet.HabitatLook
import ai.tama.pet.HabitatPreferences
import ai.tama.pet.HabitatRoom
import ai.tama.pet.HabitatScreen
import ai.tama.pet.LocalPetClipDrawProbe
import ai.tama.pet.PetAnimatedView
import ai.tama.pet.PetClip
import ai.tama.pet.PetGrowthStage
import ai.tama.pet.PetWorldLifecycle
import ai.tama.pet.PipScene
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.os.Trace
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.BuildConfig
import com.openminis.app.R
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.pet.PetLadder
import io.github.nanomuse.pet.PetLife
import io.github.nanomuse.pet.PetLive
import io.github.nanomuse.pet.PetNeeds
import io.github.nanomuse.pet.PetState
import io.github.nanomuse.ui.avatar.AgentMood
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Warm, matched pose comparison in the actual Habitat. No persistence, care actions or capture. */
@RunWith(AndroidJUnit4::class)
class PipCadenceHabitatInstrumentedTest {
    @get:Rule val activity = ActivityScenarioRule(ComponentActivity::class.java)
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val app = runner.targetContext

    @Test fun measureIdleInsideHabitat() {
        requireIsolatedEmulator()
        check(app.packageName == "ai.tama.assistant.tamav2test")
        check(Build.VERSION.SDK_INT == 35 && BuildConfig.TAMA_HABITAT_CARE_PREVIEW)
        check(ValueAnimator.areAnimatorsEnabled())
        val renderer = InstrumentationRegistry.getArguments().getString("tama_pip_renderer")
        check(renderer == "swangle" || renderer == "swiftshader")
        val checkpoint = File(app.cacheDir, "pip-cadence-stage.txt").apply { writeText("preflight") }
        assertNoRecorder()
        val report = File(app.cacheDir, "pip-cadence.txt")
        val windows = File(app.cacheDir, "pip-cadence-windows.tsv").apply { writeText("") }
        checkpoint.writeText("inputs")
        val sha = MessageDigest.getInstance("SHA-256").digest(app.assets.open("pet/pip-care/idle.webp").use { it.readBytes() })
            .joinToString("") { "%02x".format(it) }
        check(sha == SOURCE_SHA)
        fun input(name: String) = runner.context.assets.open("pip-cadence/$name").use { it.readBytes() }
        val spec = JSONObject(input("poses.json").decodeToString())
        check(spec.getString("source_sha256") == sha)
        val rects = spec.getJSONArray("rects_xywh_ms_clear")
        check(rects.length() == 45)
        val holds = List(45) { rects.getJSONArray(it).getLong(4) }
        check(holds.sum() == CYCLE_MS && holds.count { it == 100L } == 36 && holds.count { it == 300L } == 9)
        // These are the controls already verified against the source; no timed decoder or GL probe.
        val poses = holds.indices.map { i ->
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(input("pose-$i.png")))) { d, _, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }.apply {
                check(width == 320 && height == 320 && config == Bitmap.Config.ARGB_8888 && hasAlpha())
                density = Bitmap.DENSITY_NONE
            }
        }
        report.writeText("scope=habitat_screen_idle45_no_recorder\nrenderer=$renderer\n" +
            "source_sha256=$sha poses=45 cycle_ms=$CYCLE_MS canvas_px=320\n")
        val name = "tama_pip_habitat_cadence_${UUID.randomUUID()}"
        val fixture = WorldPrefs(app, name)
        val state = PetState(PetLadder.progressFor(0), PetNeeds(), 0,
            life = PetLife(bornAt = WORLD_START, lastFedAt = WORLD_START),
            world = PetWorldLifecycle.create(1, PetGrowthStage.HATCHLING, WORLD_START, UUID(0, 59)))
        val room = HabitatAppearance(room = HabitatRoom.NIGHT, look = HabitatLook.PIP)
        try {
            HabitatPreferences.write(fixture, room)
            var geometry: Rect? = null
            for ((index, mode) in listOf("webp_1", "rgba_1", "rgba_2", "webp_2").withIndex()) {
                checkpoint.writeText(mode)
                val measured = measure(fixture, state, poses, holds, mode, index, geometry)
                geometry = measured.actorBounds
                report.appendText("\n[$mode]\nwall_ms=${(measured.end - measured.start) / 1_000_000L} " +
                    "cpu_ms=${measured.cpu} pss_kib=${measured.pss} scheduled_updates=${measured.updates}\n" +
                    "actor_px=${geometry.width()}x${geometry.height()} refresh_hz=${measured.hz}\n")
                windows.appendText("$mode\t${measured.start}\t${measured.end}\t${Process.myPid()}\n")
            }
            checkpoint.writeText("final_checks")
            check(HabitatPreferences.read(fixture) == room)
            assertNoRecorder()
            report.appendText("\ncontrols=pass\n")
            checkpoint.writeText("completed")
        } finally {
            activity.scenario.close()
            app.deleteSharedPreferences("${name}_room")
        }
    }

    private data class WindowReceipt(
        val start: Long, val end: Long, val cpu: Long, val pss: Int,
        val updates: Int, val actorBounds: Rect, val hz: Int,
    )

    private fun measure(
        fixture: WorldPrefs, state: PetState, poses: List<Bitmap>, holds: List<Long>,
        mode: String, index: Int, expectedBounds: Rect?,
    ): WindowReceipt {
        val firstDraw = CountDownLatch(1)
        val scene = PipScene(59L)
        var starts = 0
        activity.scenario.onActivity { host ->
            host.setContent {
                key(index) {
                    CompositionLocalProvider(
                        LocalContext provides fixture,
                        LocalActivityResultRegistryOwner provides host,
                        LocalPetClipDrawProbe provides { clip ->
                            if (clip == PetClip.IDLE) {
                                ++starts
                                firstDraw.countDown()
                            }
                        },
                    ) {
                        MinisTheme {
                            HabitatScreen(state, WORLD_START, PetLive.Presence.RESTING, AgentMood.IDLE,
                                R.string.tama_pet_action_rest, scene, onBack = host::finish)
                        }
                    }
                }
            }
        }
        // Readiness is not evidence of upload or presentation. Those come only from the trace.
        check(firstDraw.await(9, TimeUnit.SECONDS)) { "habitat_idle_not_drawn" }
        val marker = "PipHabitat_$mode"
        lateinit var actor: PetAnimatedView
        lateinit var native: AnimatedImageDrawable
        var control: RgbaClock? = null
        var traceOpen = false
        try {
            activity.scenario.onActivity { host ->
                actor = actorIn(host.window.decorView)
                native = checkNotNull(actor.drawable as? AnimatedImageDrawable) { "habitat_native_missing" }
                check(native.isRunning && native.intrinsicWidth == 320 && native.intrinsicHeight == 320)
                if (mode.startsWith("rgba")) {
                    // Test-only control in the same ImageView and scene, after default IDLE is ready.
                    // No image library override, layer replacement, texture hints or production changes.
                    actor.hold()
                    control = RgbaClock(actor, poses, holds).apply { run() }
                }
            }
            SystemClock.sleep(CYCLE_MS + 350L)
            var start = 0L
            var cpu = 0L
            var base = 0
            var receipt: WindowReceipt? = null
            activity.scenario.onActivity {
                check(Trace.isEnabled()) { "habitat_trace_not_enabled" }
                base = control?.updates ?: 0
                Trace.beginAsyncSection(marker, index)
                traceOpen = true
                start = SystemClock.elapsedRealtimeNanos()
                cpu = Process.getElapsedCpuTime()
            }
            SystemClock.sleep(maxOf(0L, start / 1_000_000 + 2 * CYCLE_MS - SystemClock.elapsedRealtime()))
            activity.scenario.onActivity { host ->
                val end = SystemClock.elapsedRealtimeNanos()
                val elapsedCpu = Process.getElapsedCpuTime() - cpu
                Trace.endAsyncSection(marker, index)
                traceOpen = false
                val bounds = Rect()
                check(actor.isHardwareAccelerated && actor.getGlobalVisibleRect(bounds) &&
                    bounds.width() == actor.width && bounds.height() == actor.height && bounds.width() > 0 &&
                    (expectedBounds == null || expectedBounds == bounds) && starts == 1 &&
                    actor === actorIn(host.window.decorView)) { "habitat_actor_changed" }
                val rgba = control
                val updates = (rgba?.updates ?: 0) - base
                if (rgba != null) {
                    check(!native.isRunning && (actor.drawable as? BitmapDrawable)?.bitmap === poses[rgba.pose] &&
                        updates in 89..91) { "habitat_control_cadence" }
                } else {
                    check(native.isRunning && actor.drawable === native) { "habitat_native_changed" }
                }
                rgba?.stop()
                actor.hold()
                val hz = checkNotNull(actor.display).mode.refreshRate.roundToInt()
                receipt = WindowReceipt(start, end, elapsedCpu, Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss,
                    updates, bounds, hz)
            }
            return checkNotNull(receipt)
        } finally {
            activity.scenario.onActivity {
                if (traceOpen) Trace.endAsyncSection(marker, index)
                control?.stop()
            }
        }
    }

    private fun actorIn(root: View): PetAnimatedView {
        fun descendants(view: View): Sequence<View> = sequence {
            yield(view)
            if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
        }
        return checkNotNull(descendants(root).filterIsInstance<PetAnimatedView>().singleOrNull()) { "habitat_actor_missing" }
    }

    private fun assertNoRecorder() {
        val fd = runner.uiAutomation.executeShellCommand("pidof screenrecord")
        check(ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { it.readText().isBlank() })
    }

    private class RgbaClock(
        private val actor: PetAnimatedView, private val poses: List<Bitmap>, private val holds: List<Long>,
    ) : Runnable {
        private var due = SystemClock.uptimeMillis()
        var updates = 0
            private set
        var pose = 0
            private set
        override fun run() {
            pose = updates++ % poses.size
            actor.setImageBitmap(poses[pose])
            due += holds[pose]
            actor.handler.postAtTime(this, due)
        }
        fun stop() { actor.removeCallbacks(this) }
    }

    private companion object {
        const val CYCLE_MS = 6300L
        const val SOURCE_SHA = "7c4e5d8e186bd6e9863349d88cb5a4b1772364168a44f77b82e9562867a10de1"
    }
}
