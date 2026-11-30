// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import ai.tama.pet.HabitatAppearance
import ai.tama.pet.HabitatBeat
import ai.tama.pet.HabitatBlocking
import ai.tama.pet.HabitatLook
import ai.tama.pet.HabitatPreferences
import ai.tama.pet.HabitatRoom
import ai.tama.pet.HabitatScreen
import ai.tama.pet.LocalPetClipDrawProbe
import ai.tama.pet.LocalPipClipLibrary
import ai.tama.pet.LocalPipBathProbe
import ai.tama.pet.PetAnimatedView
import ai.tama.pet.PetClip
import ai.tama.pet.PetGrowthStage
import ai.tama.pet.PetWorldRehearsal
import ai.tama.pet.PetWorldTiming
import ai.tama.pet.PipBathEvent
import ai.tama.pet.PipBathExit
import ai.tama.pet.PipWalk
import ai.tama.pet.PipScene
import android.accessibilityservice.AccessibilityServiceInfo
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.BuildConfig
import com.openminis.app.R
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.avatar.AvatarStore
import io.github.nanomuse.pet.PetCareAction
import io.github.nanomuse.pet.PetLive
import io.github.nanomuse.pet.PetStage
import io.github.nanomuse.pet.PetStore
import io.github.nanomuse.ui.avatar.AgentMood
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Advance only the fixture clock until the engine accepts hygiene. Keep the young art stage.
private class CareArtFixture(context: Context, key: String) : WorldPrefs(context, key), PetWorldRehearsal {
    override val worldClock = MutableStateFlow(WORLD_START)
    override val worldTiming = PetWorldTiming(2_000L, 600L, 259_200_000L, 518_400_000L, 86_400_000L, 3_600_000L)
}

/** Target-APK art in actual Habitat, using real taps and receipts. No provider or phone data. */
@RunWith(AndroidJUnit4::class)
class PipCareArtInstrumentedTest {
    // This is a wall-clock capture. A Compose test clock does not advance LaunchedEffect delays
    // during sleep/screenshot sampling (the previous gait test never consumed the left invite).
    @get:Rule val activity = if (BuildConfig.TAMA_POCO_EVALUATION) {
        ActivityScenarioRule<ComponentActivity>(pocoFocusedActivityIntent())
    } else ActivityScenarioRule(ComponentActivity::class.java)
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val target = runner.targetContext
    private val clipDrawn = AtomicReference<PetClip?>(null)
    private val careDraws = AtomicInteger(0)
    private val birthDraws = AtomicInteger(0)
    private val name = "tama_pip_visual_${UUID.randomUUID()}"
    private val fixture = CareArtFixture(target, name)
    private val recorded = InstrumentationRegistry.getArguments().getString("tama_profile_recorded") == "true"

    @Before fun seed() {
        requireIsolatedEmulator()
        assertEquals("ai.tama.assistant.tamav2test", target.packageName)
        assertTrue(BuildConfig.TAMA_HABITAT_CARE_PREVIEW || BuildConfig.TAMA_POCO_EVALUATION)
        runner.uiAutomation.serviceInfo = runner.uiAutomation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        PetStore.forgetForTests()
        PetStore.load(fixture)
        val egg = checkNotNull(PetStore.state.value.world)
        fixture.worldClock.value = checkNotNull(egg.hatchAt)
        assertTrue(PetStore.hatch(fixture, egg.id))
        fixture.worldClock.value += 65 * 60_000L
        PetStore.load(fixture)
        val before = PetStore.state.value
        assertEquals(PetStage.AWAKENING, before.progress.stage)
        assertEquals(PetGrowthStage.HATCHLING, before.world?.stage)
        assertTrue(checkNotNull(before.world).cleanliness(fixture.worldClock.value) < 100)
    }

    @After fun discard() {
        activity.scenario.close()
        PetStore.forgetForTests()
        target.deleteSharedPreferences(name)
        target.deleteSharedPreferences("${name}_room")
    }

    private data class BathMark(val time: Long, val event: PipBathEvent, val value: Int, val x: Float, val y: Float)

    @OptIn(ExperimentalComposeUiApi::class)
    private fun mount(
        scene: PipScene, preview: Boolean, bath: MutableList<BathMark> = mutableListOf(), configureRoom: Boolean = true,
    ) {
        if (configureRoom) {
            val room = if (preview) HabitatRoom.NIGHT else HabitatRoom.ATELIER
            HabitatPreferences.write(fixture, HabitatAppearance(room = room, look = HabitatLook.PIP))
        }
        activity.scenario.onActivity { host ->
            host.setContent {
                val state by PetStore.state.collectAsState()
                CompositionLocalProvider(
                    LocalContext provides fixture, LocalActivityResultRegistryOwner provides host,
                    LocalPipClipLibrary provides if (preview) null else emptyMap(),
                    LocalPetClipDrawProbe provides { clip ->
                        if (clip == PetClip.EAT || clip == PetClip.BATH) careDraws.incrementAndGet()
                        if (clip == PetClip.EGG_HATCH) birthDraws.incrementAndGet()
                        clipDrawn.set(clip)
                    },
                    LocalPipBathProbe provides { event, value ->
                        val block = scene.blocking(observe = false)
                        bath += BathMark(SystemClock.elapsedRealtime(), event, value, block.x, block.y)
                    },
                ) {
                    MinisTheme {
                        Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                            HabitatScreen(state, fixture.worldClock.value, PetLive.Presence.RESTING,
                                AgentMood.IDLE, R.string.tama_pet_action_rest, scene, onBack = host::finish)
                        }
                    }
                }
            }
        }
    }

    @Test fun playContinuousPreviewThroughBothVisitsAndCare() {
        val scene = PipScene(59L)
        val bath = mutableListOf<BathMark>()
        mount(scene, true, bath)
        awaitClip(PetClip.IDLE)
        stage("CARE_ACTOR_READY")
        val startActor = actorBounds()
        val startClear = sample(startActor).corners
        assertTrue("More than one room color must show through the clip", startClear.toSet().size >= 3)
        capture("care-sequence") { cue, captureStart ->
            measure("care-sequence") { facts ->
                cue("REPOUSO")
                facts += watch("idle", startActor, startClear, 6_500L, 7)
                val before = PetStore.state.value
                cue("ESQUERDA")
                clipDrawn.set(null)
                traceVisit(scene, "left", .31f, .90f, captureStart, facts) { tapFloor(.31f, .90f) }
                cue("CHEGOU_ESQUERDA")
                awaitClip(PetClip.IDLE)
                SystemClock.sleep(650L)
                cue("DIREITA")
                clipDrawn.set(null)
                traceVisit(scene, "right", .72f, .90f, captureStart, facts) { tapFloor(.72f, .90f) }
                cue("CHEGOU_DIREITA")
                awaitClip(PetClip.IDLE)
                assertEquals(before, PetStore.state.value)
                val actor = actorBounds()
                val clear = sample(actor).corners
                SystemClock.sleep(650L)
                cue("COMER")
                tap(R.string.tama_pet_action_feed)
                awaitClip(PetClip.EAT)
                val fed = PetStore.state.value
                assertEquals(PetCareAction.FEED, fed.memory.lastCare)
                assertEquals(before.progress.xp + 5, fed.progress.xp)
                assertEquals(fixture.worldClock.value, fed.life.lastFedAt)
                facts += watch("eat", actor, clear, 4_600L, 7)
                awaitClip(PetClip.IDLE)
                cue("VOLTOU_DO_COMER")
                SystemClock.sleep(800L)
                cue("BANHO")
                tap(R.string.nm_habitat_hygiene)
                awaitClip(PetClip.BATH)
                assertEquals(100, checkNotNull(PetStore.state.value.world).cleanliness(fixture.worldClock.value))
                assertEquals(fed.progress, PetStore.state.value.progress)
                assertEquals(fed.life.lastFedAt, PetStore.state.value.life.lastFedAt)
                assertEquals(fed.world?.id, PetStore.state.value.world?.id)
                facts += watch("bath", actor, clear, 4_600L, 7)
                try {
                    awaitClip(PetClip.IDLE, 24_000L)
                } finally {
                    var delivered = emptyList<BathMark>()
                    runner.runOnMainSync { delivered = bath.toList() }
                    for ((ms, event, value, x, y) in delivered) {
                        facts += "bath_event=${event.name} t_ms=${ms - captureStart} value=$value x=$x y=$y"
                    }
                }
                val committed = bath.filter { it.event == PipBathEvent.EXIT_FRAME }
                assertEquals(1, bath.count { it.event == PipBathEvent.NATIVE_END })
                assertFalse(bath.any { it.event == PipBathEvent.NATIVE_TIMEOUT || it.event == PipBathEvent.EXIT_TIMEOUT })
                assertEquals((0 until PipBathExit.POSES).toList(), committed.map { it.value })
                assertTrue(committed.zipWithNext().all { (a, b) -> b.time - a.time >= PipBathExit.HOLD_MS - 5 })
                assertEquals(1, bath.count { it.event == PipBathEvent.FINISHED })
                assertEquals(1, bath.map { it.x to it.y }.toSet().size)
                cue("VOLTOU_DO_BANHO")
                SystemClock.sleep(1_400L)
                assertEquals(actor, actorBounds())
                facts += "aligned_actor_rect_px=${actor.width()}x${actor.height()}"
                facts += "composited_alpha_and_nonblank=pass"
                facts += "care_receipts_and_returns=pass"
            }
        }
    }

    @Test fun pauseAndReopenDoNotRepeatCareOrBirth() {
        val evidence = ReferenceEmulatorEvidence(target, "pip-pause-steps.log")
        val scene = PipScene(59L)
        val avatar = AvatarStore.current.value
        val emoji = AvatarStore.emoji.value
        mount(scene, true)
        awaitClip(PetClip.IDLE)
        tap(R.string.tama_pet_action_feed)
        awaitClip(PetClip.EAT)
        val fed = PetStore.state.value
        assertEquals(PetCareAction.FEED, fed.memory.lastCare)
        evidence.step("PIP_STOP_ON_PAUSE") {
            activity.scenario.moveToState(Lifecycle.State.STARTED)
            activity.scenario.awaitNoRunningPetGif()
        }
        evidence.step("PIP_RESUME_NO_REPLAY") {
            val drawn = careDraws.get()
            clipDrawn.set(null)
            activity.scenario.moveToState(Lifecycle.State.RESUMED)
            awaitClip(PetClip.IDLE)
            assertEquals(drawn, careDraws.get())
            assertEquals(0, birthDraws.get())
        }
        evidence.step("PIP_REOPEN_AND_STATE") {
            val drawn = careDraws.get()
            PetStore.forgetForTests()
            PetStore.load(fixture)
            // A second setContent on the same Activity may retain a running IDLE
            // token, which does not emit another first-draw callback. Recreate the Activity.
            activity.scenario.recreate()
            clipDrawn.set(null)
            mount(PipScene(59L), true, configureRoom = false)
            awaitClip(PetClip.IDLE)
            assertEquals(drawn, careDraws.get())
            assertEquals(0, birthDraws.get())
            val reloaded = PetStore.state.value
            assertEquals(fed.progress, reloaded.progress)
            assertEquals(fed.memory, reloaded.memory)
            assertEquals(fed.world, reloaded.world)
            assertEquals(HabitatRoom.NIGHT, HabitatPreferences.read(fixture).room)
            assertEquals(avatar, AvatarStore.current.value)
            assertEquals(emoji, AvatarStore.emoji.value)
        }
    }

    @Test fun reducedMotionRetainsCareWithoutPlayingPack() {
        val evidence = ReferenceEmulatorEvidence(target, "pip-reduced-steps.log")
        evidence.step("PIP_REDUCED_MOTION") {
            assertFalse(ValueAnimator.areAnimatorsEnabled())
            mount(PipScene(59L), true)
            bounds { it.viewIdResourceName == "habitat_scene" }
            val before = PetStore.state.value
            tap(R.string.tama_pet_action_feed)
            waitUntil(8_000L, "persisted care") { PetStore.state.value.memory.careCount == before.memory.careCount + 1 }
            assertEquals(PetCareAction.FEED, PetStore.state.value.memory.lastCare)
            assertEquals(before.progress.xp + 5, PetStore.state.value.progress.xp)
            activity.scenario.awaitNoRunningPetGif()
            assertEquals(null, clipDrawn.get())
            assertEquals(0, birthDraws.get())
        }
    }

    @Test fun inspectLegacyGaitWithThePackOff() {
        val scene = PipScene(59L)
        val before = PetStore.state.value
        val rigDrawn = AtomicBoolean(false)
        runner.runOnMainSync { scene.drawProbe = { _, _ -> rigDrawn.set(true) } }
        mount(scene, false)
        waitUntil(12_000L, "pack-off rig draws") { rigDrawn.get() }
        runner.runOnMainSync { scene.drawProbe = null }
        assertEquals(null, clipDrawn.get())
        // Witness the stage-limited endpoints, not the unbounded point the test invites it to.
        // Start promptly before any subsequent autonomous visit, rather than sleeping to a wall deadline.
        var primed = false
        runner.runOnMainSync { primed = scene.invite(.75f, .90f) }
        assertTrue(primed)
        waitUntil(10_000L, "pack-off rig gets to the starting side") {
            var ready = false
            runner.runOnMainSync {
                val now = scene.blocking(observe = false)
                ready = now.x >= .55f && now.beat == HabitatBeat.INVESTIGATE && scene.walker()?.stopped == true
            }
            ready
        }
        measure("care-walk") { facts ->
            for (x in listOf(.29f, .75f)) {
                traceVisit(scene, if (x < .5f) "left" else "right", x, .90f, SystemClock.elapsedRealtime(), facts,
                    legacy = true) {
                    var accepted = false
                    runner.runOnMainSync { accepted = scene.invite(x, .90f) }
                    assertTrue(accepted)
                }
            }
            assertEquals(before.progress, PetStore.state.value.progress)
            assertEquals(before.life.lastFedAt, PetStore.state.value.life.lastFedAt)
            facts += "rig_direction_probe=pass"
        }
    }

    private fun bounds(matches: (AccessibilityNodeInfo) -> Boolean): Rect {
        fun find(node: AccessibilityNodeInfo): Rect? {
            if (node.isVisibleToUser && matches(node)) {
                val rect = Rect().also(node::getBoundsInScreen)
                if (!rect.isEmpty) return rect
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                find(child)?.let { return it }
            }
            return null
        }
        var result: Rect? = null
        waitUntil(8_000L, "visible Habitat control") {
            val root = runner.uiAutomation.rootInActiveWindow
            result = root?.takeIf { it.packageName?.toString() == target.packageName }?.let(::find)
            result != null
        }
        return checkNotNull(result)
    }

    private fun tap(box: Rect, x: Float, y: Float) {
        val at = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(at, SystemClock.uptimeMillis(), action,
                box.left + box.width() * x, box.top + box.height() * y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { runner.sendPointerSync(event) } finally { event.recycle() }
        }
    }

    private fun tapFloor(x: Float, y: Float) = tap(bounds { it.viewIdResourceName == "habitat_scene" }, x, y)

    private fun tap(label: Int) {
        val text = target.getString(label)
        tap(bounds { it.text?.toString() == text || it.contentDescription?.toString() == text }, .5f, .5f)
    }

    private fun waitUntil(timeout: Long, label: String, predicate: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeout
        do {
            if (predicate()) return
            SystemClock.sleep(25L)
        } while (SystemClock.elapsedRealtime() < end)
        error("Timed out waiting for $label")
    }

    private fun awaitClip(clip: PetClip, timeout: Long = 12_000L) = waitUntil(timeout, clip.name) { clipDrawn.get() == clip }

    private fun nativeActor(view: View): PetAnimatedView? {
        if (view is PetAnimatedView && view.drawable != null && view.isShown) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) nativeActor(view.getChildAt(i))?.let { return it }
        return null
    }

    private fun actorBounds(): Rect {
        val out = Rect()
        activity.scenario.onActivity { host ->
            val view = checkNotNull(nativeActor(host.window.decorView))
            val at = IntArray(2)
            view.getLocationOnScreen(at)
            out.set(at[0], at[1], at[0] + view.width, at[1] + view.height)
        }
        assertTrue(out.width() >= 80 && out.height() >= 80)
        return out
    }

    private data class ImageSample(val corners: List<Int>, val body: Int, val warmPixels: Int)

    private fun sample(rect: Rect): ImageSample {
        val screen = checkNotNull(runner.uiAutomation.takeScreenshot())
        val pixels = if (screen.config == Bitmap.Config.HARDWARE) {
            try { checkNotNull(screen.copy(Bitmap.Config.ARGB_8888, false)) } finally { screen.recycle() }
        } else screen
        try {
            fun point(x: Int, y: Int) = pixels.getPixel(rect.left + rect.width() * x / 100,
                rect.top + rect.height() * y / 100)
            val corners = listOf(point(4, 9), point(93, 8), point(95, 31), point(5, 51))
            var body = 1
            var warm = 0
            for (y in 20..94 step 6) for (x in 15..85 step 5) {
                val p = point(x, y)
                if (Color.red(p) >= 168 && Color.green(p) >= 100 && Color.red(p) - Color.blue(p) >= 23) warm++
                body = 31 * body + p
            }
            return ImageSample(corners, body, warm)
        } finally { pixels.recycle() }
    }

    private fun watch(label: String, actor: Rect, room: List<Int>, windowMs: Long, samples: Int): String {
        val seen = mutableSetOf<Int>()
        var minWarm = Int.MAX_VALUE
        val start = SystemClock.elapsedRealtime()
        repeat(samples) { index ->
            val until = start + windowMs * index / (samples - 1)
            SystemClock.sleep((until - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            val image = sample(actor)
            assertTrue("The recorded player may not cover the room edges", image.corners.zip(room).all { (a, b) ->
                abs(Color.red(a) - Color.red(b)) <= 8 && abs(Color.green(a) - Color.green(b)) <= 8 &&
                    abs(Color.blue(a) - Color.blue(b)) <= 8
            })
            seen += image.body
            minWarm = minOf(minWarm, image.warmPixels)
        }
        assertTrue("Must show at least three composited poses for $label", seen.size >= 3)
        assertTrue("The actor must stay present for $label", minWarm >= 6)
        return "${label}_samples=$samples distinct=${seen.size} min_warm=$minWarm"
    }

    private data class Plant(val x: Float, val y: Float, val lift: Float, val active: Boolean)
    private data class Gait(
        val ms: Long, val dt: Long, val x: Float, val y: Float, val tx: Float, val ty: Float,
        val id: Int, val beat: HabitatBeat, val stopped: Boolean, val plants: List<Plant>,
    ) {
        val mask: Int get() = plants.mapIndexed { i, p -> if (p.lift > .018f) 1 shl i else 0 }.sum()
        fun line(): String = "t_ms=$ms dt=$dt id=$id beat=${beat.name} root=$x,$y target=$tx,$ty mask=$mask " +
            "soles=${plants.joinToString(";") { "${it.x},${it.y},${it.lift},${it.active}" }}"
    }

    private fun traceVisit(
        scene: PipScene, label: String, x: Float, y: Float, captureStart: Long, facts: MutableList<String>,
        legacy: Boolean = false, request: () -> Unit,
    ) {
        val steps = mutableListOf<Gait>()
        val draws = mutableListOf<Gait>()
        val done = AtomicBoolean(false)
        var origin = 0f
        var expected = 0f
        var id = -1
        var accepted = false
        val trace = File(target.cacheDir, "tama-care-${if (legacy) "walk" else "sequence"}-trace.txt")
        fun frame(b: HabitatBlocking, w: PipWalk, dt: Long) = Gait(
            SystemClock.elapsedRealtime() - captureStart, dt, b.x, b.y, b.destinationX, b.destinationY,
            b.travelId, b.beat, w.stopped, w.plants.map { Plant(it.x, it.y, it.air, it.active) },
        )
        runner.runOnMainSync {
            val b = scene.blocking(observe = false)
            origin = b.x
            expected = if (legacy) origin + (x - origin).coerceIn(-.17f, .17f) else x
            id = b.travelId + 1
            scene.stepProbe = { block, walk, dt ->
                if (steps.size < 500 && !done.get()) steps += frame(block, walk, dt)
                if (block.travelId == id && block.beat == HabitatBeat.INVESTIGATE && walk.stopped) done.set(true)
            }
            scene.drawProbe = { block, walk ->
                if (draws.size < 200 && block.travelId == id) draws += frame(block, walk, 0L)
            }
        }
        try {
            request()
            val until = SystemClock.elapsedRealtime() + 12_000L
            while (!done.get() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(20L)
        } finally {
            runner.runOnMainSync {
                scene.stepProbe = null
                scene.drawProbe = null
            }
            accepted = steps.any { it.id == id && it.beat == HabitatBeat.TRAVEL }
            trace.appendText(buildString {
                appendLine("$label accepted=$accepted id=$id origin_x=$origin requested=$x,$y expected_x=$expected settled=${done.get()}")
                steps.forEach { appendLine("step ${it.line()}") }
                draws.forEach { appendLine("draw ${it.line()}") }
            })
        }
        val traveling = steps.filter { it.id == id && it.beat == HabitatBeat.TRAVEL }
        val arrival = steps.firstOrNull { it.id == id && it.beat == HabitatBeat.INVESTIGATE }
        var pairs = 0
        var drift = 0f
        for ((old, next) in traveling.zipWithNext()) for ((a, b) in old.plants.zip(next.plants)) {
            if (!a.active && !b.active && old.x != next.x) {
                pairs++
                drift = maxOf(drift, hypot(a.x - b.x, a.y - b.y))
            }
        }
        fun masks(frames: List<Gait>) = frames.map { it.mask }.filter { it != 0 }
            .fold(mutableListOf<Int>()) { acc, mask -> acc.apply { if (lastOrNull() != mask) add(mask) } }
        val visibleTravel = draws.filter { it.beat == HabitatBeat.TRAVEL }
        val direction = if (label == "left") -1 else 1
        val advance = ((arrival?.x ?: traveling.lastOrNull()?.x ?: origin) - origin) * direction
        val drawnAdvance = visibleTravel.maxOfOrNull { (it.x - origin) * direction } ?: 0f
        val distinctDraws = visibleTravel.map { it.x to it.y }.toSet().size
        val solverMasks = masks(traveling)
        val drawnMasks = masks(visibleTravel)
        facts += "$label accepted=$accepted id=$id sim_ms=${traveling.sumOf { it.dt }} steps=${traveling.size} " +
            "advance_milli=${(advance * 1000).roundToInt()} drawn_milli=${(drawnAdvance * 1000).roundToInt()} " +
            "draws=$distinctDraws planted_pairs=$pairs drift_px=$drift " +
            "solver_masks=${solverMasks.joinToString(",")} draw_masks=${drawnMasks.joinToString(",")} " +
            "arrival=${arrival?.x ?: -1f},${arrival?.y ?: -1f} target=$expected,$y settled=${done.get()}"
        stage("WALK_${label.uppercase(java.util.Locale.ROOT)}_SAMPLED")
        assertTrue("$label request must produce the expected travel ID", accepted)
        assertTrue("$label must arrive and settle on both feet", done.get() && arrival != null)
        val at = checkNotNull(arrival)
        assertEquals(y, at.y, .002f)
        assertEquals(expected, at.x, .002f)
        assertTrue("$label must advance >= .12 room widths with >= 6 drawn positions", advance >= .12f &&
            drawnAdvance >= .12f && distinctDraws >= 6)
        assertTrue("$label must alternate both supports in model and draw", solverMasks.size >= 3 &&
            solverMasks.toSet() == setOf(1, 2) && drawnMasks.size >= 2 && drawnMasks.toSet() == setOf(1, 2))
        assertTrue("$label stance pixels should not drift", pairs >= 4 && drift <= .01f)
    }

    private fun stage(name: String) = runner.sendStatus(2, Bundle().apply { putString("tama_pip_stage", name) })

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
        runner.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private fun recorderRunning() = shell("pidof screenrecord").trim().matches(Regex("[0-9]+(?: [0-9]+)*"))

    private fun capture(name: String, block: ((String) -> Unit, Long) -> Unit) {
        val cues = File(target.cacheDir, "tama-$name-cues.txt").apply { writeText("") }
        // Host ADB owns the recorder and its output. Do not block UiAutomation on a second
        // shell stream or on the MP4 close while taking samples from the compositor.
        val start = if (recorded) {
            val origin = checkNotNull(InstrumentationRegistry.getArguments()
                .getString("tama_profile_capture_start_ms")?.toLongOrNull())
            check(SystemClock.elapsedRealtime() - origin in 0L..28_000L)
            origin
        } else SystemClock.elapsedRealtime()
        assertEquals(recorded, recorderRunning())
        block({ tag ->
            cues.appendText("${SystemClock.elapsedRealtime() - start} $tag\n")
            stage(tag)
        }, start)
    }

    private fun measure(name: String, action: (MutableList<String>) -> Unit) {
        assertEquals(recorded, recorderRunning())
        val result = File(target.cacheDir, "tama-$name.txt")
        File(target.cacheDir, "tama-$name-trace.txt").writeText("")
        val facts = mutableListOf("recorder=$recorded")
        try {
            action(facts)
            assertEquals(recorded, recorderRunning())
            facts += "functional=pass"
        } finally {
            result.writeText(facts.joinToString("\n", postfix = "\n"))
        }
    }
}
