package io.github.nanomuse.isolated

import ai.tama.pet.PIP_FIGURE_TAG
import ai.tama.pet.PipFrame
import ai.tama.pet.PipMotionRunningKey
import ai.tama.pet.PipPose
import ai.tama.pet.PipPoseKey
import ai.tama.pet.PipRig
import ai.tama.pet.habitatDrawable
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.R
import com.openminis.app.service.SessionActivityTracker
import com.openminis.app.service.SessionBadgeStore
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.pet.PetScreen
import io.github.nanomuse.pet.PetStage
import io.github.nanomuse.pet.PetStore
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the production Habitat, with synthetic preferences and the real local tracker. No provider. */
@RunWith(AndroidJUnit4::class)
class PipPresenceInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val fixture = "pip_presence_${UUID.randomUUID().toString().replace('-', '_')}"
    private val session = "pip-presence-fixture"
    private val context = object : ContextWrapper(target) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            super.getSharedPreferences(when (name) {
                "minis_settings" -> fixture
                "tama_test_habitat" -> "${fixture}_room"
                else -> name
            }, mode)
        override fun startForegroundService(service: Intent): ComponentName? = null
        override fun startService(service: Intent): ComponentName? = null
        override fun stopService(service: Intent): Boolean = true
    }
    private val prefs get() = context.getSharedPreferences("minis_settings", Context.MODE_PRIVATE)
    private val moving = SemanticsMatcher.expectValue(PipMotionRunningKey, true)
    private lateinit var registry: LifecycleRegistry
    private var initialized = false
    private var shown = false
    private var activeRun: String? = null

    @Before fun prepare() {
        requireIsolatedEmulator()
        assertEquals("ai.tama.assistant.tamav2test", target.packageName)
        PetStore.forgetForTests()
        SessionActivityTracker.init(context)
        SessionActivityTracker.setCompletionListener(null)
        initialized = true
    }

    @After fun cleanFixture() {
        if (!initialized) return
        activeRun?.let {
            SessionActivityTracker.markReplyIncomplete(session, it)
            SessionActivityTracker.setInactive(session, it)
        }
        SessionBadgeStore.replies.opened(session)
        if (shown) compose.runOnIdle { registry.currentState = Lifecycle.State.CREATED }
        SessionActivityTracker.init(target)
        PetStore.forgetForTests()
        target.deleteSharedPreferences(fixture)
        target.deleteSharedPreferences("${fixture}_room")
    }

    private fun open(energy: Int = 80) {
        assertTrue(prefs.edit().putInt("tama.pet.energy", energy).commit())
        val owner = object : LifecycleOwner { override val lifecycle get() = registry }
        compose.runOnUiThread {
            registry = LifecycleRegistry(owner)
            registry.currentState = Lifecycle.State.RESUMED
            PetStore.load(context)
        }
        shown = true
        compose.setContent {
            CompositionLocalProvider(LocalContext provides context, LocalLifecycleOwner provides owner) {
                MinisTheme { PetScreen(onBack = {}) }
            }
        }
        compose.onNodeWithTag(PIP_FIGURE_TAG).assertIsDisplayed()
        waitForMoving(true)
    }

    private fun waitForMoving(expected: Boolean) {
        val matcher = hasTestTag(PIP_FIGURE_TAG) and SemanticsMatcher.expectValue(PipMotionRunningKey, expected)
        compose.waitUntil(6_000L) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun check(pose: PipPose) {
        val matcher = hasTestTag(PIP_FIGURE_TAG) and moving and SemanticsMatcher.expectValue(PipPoseKey, pose)
        compose.waitUntil(6_000L) { compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1 }
    }

    private fun working() {
        compose.runOnIdle { activeRun = SessionActivityTracker.setActive(session) }
        check(PipPose.WORKING)
    }

    private fun finish(error: Boolean = false, cancel: Boolean = false) {
        compose.runOnIdle {
            val run = checkNotNull(activeRun)
            if (error) SessionActivityTracker.markStreamError(session, run)
            if (cancel) SessionActivityTracker.markReplyIncomplete(session, run)
            SessionActivityTracker.setInactive(session, run)
            activeRun = null
        }
    }

    @Test fun foregroundMotionTouchAndReentryDoNotChangeProgressOrCare() {
        open()
        check(PipPose.CONTENT)
        val before = PetStore.state.value
        val pet = compose.onNodeWithTag(PIP_FIGURE_TAG)
        val first = pet.captureToImage().asAndroidBitmap()
        SystemClock.sleep(310L)
        val next = pet.captureToImage().asAndroidBitmap()
        assertFalse("Pip must have rendered different frames at rest", first.sameAs(next))
        first.recycle()
        next.recycle()
        pet.performTouchInput { click(percentOffset(.20f, .36f)) }
        pet.performClick() // TalkBack and keyboard users get the same cosmetic response.
        compose.onNodeWithContentDescription(context.getString(R.string.nm_habitat_expand)).performClick()
        val expanded = compose.onNode(hasTestTag(PIP_FIGURE_TAG) and hasAnyAncestor(hasTestTag("habitat_scene_expanded")))
        expanded.assertIsDisplayed().assert(moving)
        compose.onAllNodes(hasTestTag(PIP_FIGURE_TAG) and moving).assertCountEquals(1)
        compose.onNodeWithContentDescription(context.getString(R.string.nm_habitat_shrink)).performClick()
        waitForMoving(true)
        compose.runOnIdle { registry.currentState = Lifecycle.State.STARTED }
        waitForMoving(false)
        val parked = pet.captureToImage().asAndroidBitmap()
        SystemClock.sleep(380L)
        val still = pet.captureToImage().asAndroidBitmap()
        assertTrue("No animated pixel changes while the lifecycle is paused", parked.sameAs(still))
        parked.recycle()
        still.recycle()
        compose.runOnIdle { registry.currentState = Lifecycle.State.RESUMED }
        check(PipPose.CONTENT)
        compose.runOnIdle {
            val after = PetStore.state.value
            assertEquals(before.progress, after.progress)
            assertEquals(before.needs, after.needs)
            assertEquals(before.memory, after.memory)
            assertEquals(before.daily, after.daily)
            assertEquals(before.life, after.life)
        }
    }

    @Test fun workAndConfirmedResultsInterruptDozingButStopNeverCelebrates() {
        open(22)
        check(PipPose.DOZING)
        working()
        finish()
        check(PipPose.PLEASED)
        check(PipPose.DOZING)
        working()
        finish(error = true)
        check(PipPose.WINCED)
        val beforeStop = PetStore.state.value
        working()
        finish(error = true, cancel = true)
        check(PipPose.DOZING)
        compose.runOnIdle {
            val after = PetStore.state.value
            assertEquals(beforeStop.progress, after.progress)
            assertEquals(beforeStop.needs, after.needs)
            assertEquals(beforeStop.life, after.life)
        }
    }

    @Test fun allSixApprovedStageBitmapsCanBlinkWithoutBeingReplaced() {
        for (stage in PetStage.entries) {
            val source = checkNotNull(BitmapFactory.decodeResource(target.resources, stage.habitatDrawable()))
            val rig = PipRig(source, stage)
            val open = Bitmap.createBitmap(220, 220, Bitmap.Config.ARGB_8888)
            val shut = Bitmap.createBitmap(220, 220, Bitmap.Config.ARGB_8888)
            rig.draw(Canvas(open), 220f, 220f, PipFrame(), 0f)
            rig.draw(Canvas(shut), 220f, 220f, PipFrame(), 1f)
            assertFalse("${stage.name}: lids did not change pixels", open.sameAs(shut))
            assertEquals("${stage.name}: background changed", open.getPixel(0, 219), shut.getPixel(0, 219))
            open.recycle()
            shut.recycle()
            source.recycle()
        }
    }

    @Test fun recordSyntheticEmulatorDemo() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("tama_pip_demo") == "true")
        open()
        compose.onNodeWithContentDescription(context.getString(R.string.nm_habitat_expand)).performClick()
        check(PipPose.CONTENT)
        val pet = compose.onNode(hasTestTag(PIP_FIGURE_TAG) and moving)
        val cueFile = File(target.cacheDir, "tama-pip-cues.txt")
        cueFile.writeText("")
        val automation = instrumentation.uiAutomation
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
            "dumpsys gfxinfo ai.tama.assistant.tamav2test reset",
        )).use { it.readBytes() }
        val start = SystemClock.elapsedRealtime()
        val cpuStart = android.os.Process.getElapsedCpuTime()
        val recording = automation.executeShellCommand(
            "screenrecord --time-limit 23 --bit-rate 2000000 /data/local/tmp/tama-p1-screen.mp4",
        )
        fun cue(name: String, ms: Long) {
            cueFile.appendText("${SystemClock.elapsedRealtime() - start} $name\n")
            SystemClock.sleep(ms)
        }
        ParcelFileDescriptor.AutoCloseInputStream(recording).use { videoStatus ->
            cue("IDLE", 3_100L)
            val memory = android.os.Debug.MemoryInfo().also(android.os.Debug::getMemoryInfo)
            File(target.cacheDir, "tama-pip-metrics.txt").writeText(
                "idle_ms=${SystemClock.elapsedRealtime() - start}\n" +
                    "idle_app_cpu_ms=${android.os.Process.getElapsedCpuTime() - cpuStart}\n" +
                    "app_pss_kib=${memory.totalPss}\n" +
                    "mesh_vertices=${PipRig.VERTICES}\nmesh_arrays_bytes=${PipRig.GRID_BYTES}\n",
            )
            pet.performTouchInput { click(percentOffset(.18f, .32f)) }
            cue("TOUCH_LEFT", 1_300L)
            pet.performTouchInput { click(percentOffset(.80f, .36f)) }
            cue("TOUCH_RIGHT", 1_300L)
            working()
            cue("WORKING", 1_450L)
            finish()
            check(PipPose.PLEASED)
            cue("SUCCESS", 2_450L)
            working()
            cue("WORKING", 950L)
            finish(error = true)
            check(PipPose.WINCED)
            cue("ERROR", 1_450L)
            working()
            cue("WORKING", 900L)
            finish(error = true, cancel = true)
            check(PipPose.CONTENT)
            cue("STOP", 1_050L)
            compose.runOnIdle {
                assertTrue(prefs.edit().putInt("tama.pet.energy", 22).commit())
                PetStore.forgetForTests()
                PetStore.setVisible(context, true)
            }
            check(PipPose.DOZING)
            cue("TIRED", 3_800L)
            videoStatus.readBytes()
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
                "dumpsys gfxinfo ai.tama.assistant.tamav2test",
            )).bufferedReader().useLines { lines ->
                val metrics = Regex("^(Total frames rendered|Janky frames|[0-9]+th percentile): [0-9]+.*$")
                val summary = lines.map(String::trim).filter { metrics.matches(it) }.take(8).toList()
                File(target.cacheDir, "tama-pip-metrics.txt").appendText(summary.joinToString("\n", postfix = "\n"))
            }
        }
    }
}
