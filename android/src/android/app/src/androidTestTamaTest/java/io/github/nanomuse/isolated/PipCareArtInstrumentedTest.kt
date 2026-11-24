// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import ai.tama.pet.HabitatAppearance
import ai.tama.pet.HabitatBeat
import ai.tama.pet.HabitatLook
import ai.tama.pet.HabitatPreferences
import ai.tama.pet.HabitatRoom
import ai.tama.pet.HabitatScreen
import ai.tama.pet.LocalPipClipLibrary
import ai.tama.pet.PIP_FIGURE_TAG
import ai.tama.pet.PetAnimatedView
import ai.tama.pet.PetClip
import ai.tama.pet.PetClipVisibleKey
import ai.tama.pet.PetGrowthStage
import ai.tama.pet.PetWorldRehearsal
import ai.tama.pet.PetWorldTiming
import ai.tama.pet.PipMotionRunningKey
import ai.tama.pet.PipScene
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.BuildConfig
import com.openminis.app.R
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.pet.PetCareAction
import io.github.nanomuse.pet.PetLive
import io.github.nanomuse.pet.PetScreen
import io.github.nanomuse.pet.PetStage
import io.github.nanomuse.pet.PetStore
import io.github.nanomuse.ui.avatar.AgentMood
import java.io.File
import java.util.UUID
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
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val target = runner.targetContext
    private val name = "tama_pip_visual_${UUID.randomUUID()}"
    private val fixture = CareArtFixture(target, name)
    private val recorded = InstrumentationRegistry.getArguments().getString("tama_profile_recorded") == "true"
    private val gfx get() = "dumpsys gfxinfo ${target.packageName}"

    @Before fun seed() {
        requireIsolatedEmulator()
        assertEquals("ai.tama.assistant.tamav2test", target.packageName)
        assertTrue(BuildConfig.TAMA_HABITAT_CARE_PREVIEW)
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
        compose.activityRule.scenario.close()
        PetStore.forgetForTests()
        target.deleteSharedPreferences(name)
        target.deleteSharedPreferences("${name}_room")
    }

    @Test fun playActualCareClipsOverTheHabitat() {
        HabitatPreferences.write(fixture, HabitatAppearance(room = HabitatRoom.NIGHT, look = HabitatLook.PIP))
        compose.setContent {
            val results = checkNotNull(LocalActivityResultRegistryOwner.current)
            CompositionLocalProvider(LocalContext provides fixture, LocalActivityResultRegistryOwner provides results) {
                MinisTheme { PetScreen(onBack = {}) }
            }
        }
        awaitClip(PetClip.IDLE)
        val actor = actorBounds()
        stage("CARE_ACTOR_READY")
        val clear = sample(actor).corners
        assertTrue("The room must be visible at more than one clear-edge color", clear.toSet().size >= 3)
        capture("care-art") { cue ->
            measure("care-art") { facts ->
                cue("REPOUSO")
                facts += watch("idle", actor, clear, 6_500L, 7)
                val before = PetStore.state.value
                tap(R.string.tama_pet_action_feed)
                cue("COMER")
                awaitClip(PetClip.EAT)
                val fed = PetStore.state.value
                assertEquals(PetCareAction.FEED, fed.memory.lastCare)
                assertEquals(before.progress.xp + 5, fed.progress.xp)
                assertEquals(fixture.worldClock.value, fed.life.lastFedAt)
                facts += watch("eat", actor, clear, 4_600L, 7)
                awaitClip(PetClip.IDLE)
                cue("VOLTOU_DO_COMER")
                SystemClock.sleep(800)
                tap(R.string.nm_habitat_hygiene)
                cue("BANHO")
                awaitClip(PetClip.BATH)
                assertEquals(100, checkNotNull(PetStore.state.value.world).cleanliness(fixture.worldClock.value))
                assertEquals(fed.progress, PetStore.state.value.progress)
                assertEquals(fed.life.lastFedAt, PetStore.state.value.life.lastFedAt)
                assertEquals(fed.world?.id, PetStore.state.value.world?.id)
                facts += watch("bath", actor, clear, 4_600L, 7)
                awaitClip(PetClip.IDLE)
                cue("VOLTOU_DO_BANHO")
                SystemClock.sleep(1_400)
                assertEquals(actor, actorBounds())
                facts += "aligned_actor_rect_px=${actor.width()}x${actor.height()}"
                facts += "composited_alpha_and_nonblank=pass"
                facts += "care_receipts_and_returns=pass"
            }
        }
    }

    @Test fun inspectLegacyGaitWithThePackOff() {
        val scene = PipScene(59L)
        HabitatPreferences.write(fixture, HabitatAppearance(look = HabitatLook.PIP))
        val before = PetStore.state.value
        compose.setContent {
            val results = checkNotNull(LocalActivityResultRegistryOwner.current)
            val state by PetStore.state.collectAsState()
            CompositionLocalProvider(LocalContext provides fixture, LocalActivityResultRegistryOwner provides results,
                LocalPipClipLibrary provides emptyMap()) {
                MinisTheme {
                    HabitatScreen(state, fixture.worldClock.value, PetLive.Presence.RESTING,
                        AgentMood.IDLE,
                        R.string.tama_pet_action_rest, scene, onBack = {})
                }
            }
        }
        compose.waitUntil(10_000L) {
            val moving = SemanticsMatcher.expectValue(PipMotionRunningKey, true)
            compose.onAllNodes(hasTestTag(PIP_FIGURE_TAG) and moving, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertFalse(playing(PetClip.IDLE))
        // Prime the rig away from the left edge. An AWAKENING visit is capped at .17 of the
        // room width. Use the normal choreography request, not a hit on a moving gesture target.
        File(target.cacheDir, "tama-care-walk-diagnostic.txt").writeText("")
        requestVisit(scene, .75f)
        compose.waitUntil(7_000L) {
            val now = gait(scene)
            now.x >= .55f && !now.traveling && now.id >= 1
        }
        stage("WALK_ACTOR_READY")
        capture("care-walk") { cue ->
            measure("care-walk") { facts ->
                cue("RIG_LEGADO")
                SystemClock.sleep(800)
                cue("ESQUERDA")
                facts += measureSteps(scene, "left")
                cue("DIREITA")
                facts += measureSteps(scene, "right")
                cue("PARADA")
                SystemClock.sleep(1_400)
                assertEquals(before.progress, PetStore.state.value.progress)
                assertEquals(before.life.lastFedAt, PetStore.state.value.life.lastFedAt)
                facts += "rig_direction_probe=pass"
            }
        }
    }

    private fun tap(label: Int) = compose.onNodeWithText(target.getString(label)).performTouchInput { click() }

    private fun playing(clip: PetClip): Boolean = compose.onAllNodes(
        SemanticsMatcher.expectValue(PetClipVisibleKey, clip), useUnmergedTree = true,
    ).fetchSemanticsNodes().isNotEmpty()

    private fun awaitClip(clip: PetClip) = compose.waitUntil(12_000L) { playing(clip) }

    private fun nativeActor(view: View): PetAnimatedView? {
        if (view is PetAnimatedView && view.drawable != null && view.isShown) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) nativeActor(view.getChildAt(i))?.let { return it }
        return null
    }

    private fun actorBounds(): Rect {
        val out = Rect()
        compose.activityRule.scenario.onActivity { host ->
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
        val x: Float, val y: Float, val targetX: Float, val targetY: Float, val id: Int,
        val beat: HabitatBeat, val plants: List<Plant>,
    ) { val traveling get() = beat == HabitatBeat.TRAVEL }

    private fun gait(scene: PipScene): Gait {
        var snapshot: Gait? = null
        runner.runOnMainSync {
            val block = scene.blocking(observe = false)
            val feet = checkNotNull(scene.walker()).plants.map { Plant(it.x, it.y, it.air, it.active) }
            snapshot = Gait(block.x, block.y, block.destinationX, block.destinationY, block.travelId, block.beat, feet)
        }
        return checkNotNull(snapshot)
    }

    private fun requestVisit(scene: PipScene, x: Float): Pair<Float, Int> {
        var request: Pair<Float, Int>? = null
        runner.runOnMainSync {
            val block = scene.blocking(observe = false)
            request = block.x to (block.travelId + 1)
            assertTrue(scene.invite(x, .90f))
        }
        return checkNotNull(request)
    }

    private fun measureSteps(scene: PipScene, label: String): String {
        val direction = if (label == "left") -1f else 1f
        val (origin, travel) = requestVisit(scene, if (label == "left") .29f else .75f)
        val diagnostic = File(target.cacheDir, "tama-care-walk-diagnostic.txt")
        val trace = mutableListOf("$label accepted=true expected_id=$travel origin_x=$origin")
        var previous: Gait? = null
        var plantedPairs = 0
        var activeSamples = 0
        var maxDrift = 0f
        val lift = mutableMapOf<Int, Float>()
        var advance = 0f
        // Sample the requested travel plus landing, before the autonomous next visit can
        // shorten the reverse path. Do not pause or replace the Habitat clock for the camera.
        val start = SystemClock.elapsedRealtime()
        val end = start + 2_450L
        while (SystemClock.elapsedRealtime() < end) {
            val now = gait(scene)
            val ms = SystemClock.elapsedRealtime() - start
            val mask = now.plants.mapIndexed { i, p -> if (p.active) 1 shl i else 0 }.sum()
            trace += "ms=$ms id=${now.id} beat=${now.beat} root=${now.x},${now.y} " +
                "target=${now.targetX},${now.targetY} swing=$mask lift=${now.plants.joinToString(",") { it.lift.toString() }}"
            if (now.id == travel && now.traveling) {
                activeSamples++
                advance = maxOf(advance, (now.x - origin) * direction)
                now.plants.forEachIndexed { index, foot ->
                    lift[index] = maxOf(lift[index] ?: 0f, foot.lift)
                    val old = previous?.takeIf { it.traveling && it.id == now.id }?.plants?.get(index)
                    if (!foot.active && old?.active == false) {
                        plantedPairs++
                        maxDrift = maxOf(maxDrift, hypot(foot.x - old.x, foot.y - old.y))
                    }
                }
            }
            previous = now
            SystemClock.sleep(42)
        }
        val distance = (advance * 1000).roundToInt()
        trace += "$label active_samples=$activeSamples advance_permille=$distance planted_pairs=$plantedPairs drift_px=$maxDrift"
        diagnostic.appendText(trace.joinToString("\n", postfix = "\n"))
        stage("WALK_${label.uppercase(java.util.Locale.ROOT)}_SAMPLED")
        assertTrue("The requested travel must be visible in the expected direction", advance >= .12f && activeSamples >= 6)
        val contact = if (lift.values.count { it > .02f } != 2 || plantedPairs < 4) "inconclusive"
            else if (maxDrift > .01f) "drift_observed" else "stable"
        return "${label}_travel_permille=$distance travel_samples=$activeSamples support_pairs=$plantedPairs " +
            "lift_permille=${lift.values.joinToString(",") { (it * 1000).roundToInt().toString() }} " +
            "max_support_drift_millipx=${(maxDrift * 1000).roundToInt()} contact=$contact"
    }

    private fun stage(name: String) = runner.sendStatus(2, Bundle().apply { putString("tama_pip_stage", name) })

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
        runner.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private fun recorderRunning() = shell("pidof screenrecord").trim().matches(Regex("[0-9]+(?: [0-9]+)*"))

    private fun capture(name: String, block: ((String) -> Unit) -> Unit) {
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
        block { tag ->
            cues.appendText("${SystemClock.elapsedRealtime() - start} $tag\n")
            stage(tag)
        }
    }

    private fun measure(name: String, action: (MutableList<String>) -> Unit) {
        assertEquals(recorded, recorderRunning())
        shell("$gfx reset")
        val t = SystemClock.elapsedRealtime()
        val cpu = Process.getElapsedCpuTime()
        val facts = mutableListOf("recorder=$recorded")
        action(facts)
        facts += "wall_ms=${SystemClock.elapsedRealtime() - t}"
        facts += "app_cpu_ms=${Process.getElapsedCpuTime() - cpu}"
        facts += "pss_kib=${Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss}"
        facts += shell(gfx).lineSequence().map(String::trim).filter {
            it.startsWith("Total frames rendered:") || it.startsWith("Janky frames:") ||
                it.startsWith("50th percentile:") || it.startsWith("95th percentile:")
        }.take(4).toList()
        assertEquals(recorded, recorderRunning())
        File(target.cacheDir, "tama-$name.txt").writeText(facts.joinToString("\n", postfix = "\n"))
    }
}
