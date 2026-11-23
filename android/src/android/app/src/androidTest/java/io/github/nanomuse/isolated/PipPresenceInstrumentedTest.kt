package io.github.nanomuse.isolated

import ai.tama.pet.PIP_FIGURE_TAG
import ai.tama.pet.PipFrame
import ai.tama.pet.PipMotionRunningKey
import ai.tama.pet.PipPose
import ai.tama.pet.PipPoseKey
import ai.tama.pet.PipRig
import ai.tama.pet.habitatDrawable
import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

/** Private preferences and the real local tracker, with no services or provider calls. */
private class PipFixture {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val target = instrumentation.targetContext
    private val fixture = "pip_presence_${UUID.randomUUID().toString().replace('-', '_')}"
    private val session = "pip-presence-fixture"
    val context = object : ContextWrapper(target) {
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
    val prefs get() = context.getSharedPreferences("minis_settings", Context.MODE_PRIVATE)
    private var initialized = false
    private var activeRun: String? = null

    fun prepare() {
        requireIsolatedEmulator()
        assertEquals("ai.tama.assistant.tamav2test", target.packageName)
        PetStore.forgetForTests()
        SessionActivityTracker.init(context)
        SessionActivityTracker.setCompletionListener(null)
        initialized = true
    }

    fun start() { activeRun = SessionActivityTracker.setActive(session) }

    fun finish(error: Boolean = false, cancel: Boolean = false) {
        val run = checkNotNull(activeRun)
        if (error) SessionActivityTracker.markStreamError(session, run)
        if (cancel) SessionActivityTracker.markReplyIncomplete(session, run)
        SessionActivityTracker.setInactive(session, run)
        activeRun = null
    }

    fun clean() {
        if (!initialized) return
        if (activeRun != null) finish(cancel = true)
        SessionBadgeStore.replies.opened(session)
        SessionActivityTracker.init(target)
        PetStore.forgetForTests()
        target.deleteSharedPreferences(fixture)
        target.deleteSharedPreferences("${fixture}_room")
    }
}

@RunWith(AndroidJUnit4::class)
class PipPresenceInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val fixture = PipFixture()
    private val context get() = fixture.context
    private val moving = SemanticsMatcher.expectValue(PipMotionRunningKey, true)
    private lateinit var registry: LifecycleRegistry
    private var shown = false

    @Before fun prepare() = fixture.prepare()

    @After fun cleanFixture() {
        if (shown) compose.runOnIdle { registry.currentState = Lifecycle.State.CREATED }
        fixture.clean()
    }

    private fun open(energy: Int = 80, expectMotion: Boolean = true) {
        assertTrue(fixture.prefs.edit().putInt("tama.pet.energy", energy).commit())
        val owner = object : LifecycleOwner { override val lifecycle get() = registry }
        compose.runOnUiThread {
            registry = LifecycleRegistry(owner)
            registry.currentState = Lifecycle.State.RESUMED
            PetStore.load(context)
        }
        shown = true
        compose.setContent {
            // Keep the Activity's photo-picker registry when substituting fixture preferences.
            val results = checkNotNull(LocalActivityResultRegistryOwner.current)
            CompositionLocalProvider(
                LocalContext provides context,
                LocalLifecycleOwner provides owner,
                LocalActivityResultRegistryOwner provides results,
            ) {
                MinisTheme { PetScreen(onBack = {}) }
            }
        }
        compose.onNodeWithTag(PIP_FIGURE_TAG).assertIsDisplayed()
        waitForMoving(expectMotion)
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
        compose.runOnIdle { fixture.start() }
        check(PipPose.WORKING)
    }

    private fun finish(error: Boolean = false, cancel: Boolean = false) {
        compose.runOnIdle { fixture.finish(error, cancel) }
    }

    private fun renderMoreFrames() {
        // The test recomposer has its own delay scheduler. A wall-clock sleep alone
        // does not advance LaunchedEffect, and only advancing the main clock would not
        // advance the motion's monotonic time source.
        repeat(5) {
            SystemClock.sleep(60L)
            compose.mainClock.advanceTimeBy(48L)
        }
    }

    @Test fun foregroundMotionTouchAndReentryDoNotChangeProgressOrCare() {
        open()
        check(PipPose.CONTENT)
        val before = PetStore.state.value
        val pet = compose.onNodeWithTag(PIP_FIGURE_TAG)
        val first = pet.captureToImage().asAndroidBitmap()
        renderMoreFrames()
        val next = pet.captureToImage().asAndroidBitmap()
        assertFalse("Pip must have rendered different frames at rest", first.sameAs(next))
        first.recycle()
        next.recycle()
        pet.performTouchInput { click(percentOffset(.20f, .36f)) }
        pet.performClick() // TalkBack and keyboard users get the same cosmetic response.
        compose.onNodeWithContentDescription(context.getString(R.string.nm_habitat_expand)).performClick()
        val expandedPet = hasTestTag(PIP_FIGURE_TAG) and hasAnyAncestor(hasTestTag("habitat_scene_expanded"))
        compose.waitUntil(6_000L) { compose.onAllNodes(expandedPet and moving).fetchSemanticsNodes().size == 1 }
        compose.onNode(expandedPet).assertIsDisplayed().assert(moving)
        compose.onAllNodes(hasTestTag(PIP_FIGURE_TAG) and moving).assertCountEquals(1)
        compose.onNodeWithContentDescription(context.getString(R.string.nm_habitat_shrink)).performClick()
        waitForMoving(true)
        compose.runOnIdle { registry.currentState = Lifecycle.State.STARTED }
        waitForMoving(false)
        val parked = pet.captureToImage().asAndroidBitmap()
        renderMoreFrames()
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
            val source = checkNotNull(BitmapFactory.decodeResource(fixture.target.resources, stage.habitatDrawable()))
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

    @Test fun reducedMotionKeepsThePetTouchableWithoutAFrameClock() {
        assertFalse("The isolated runner must turn Android animations off", ValueAnimator.areAnimatorsEnabled())
        open(expectMotion = false)
        val pet = compose.onNodeWithTag(PIP_FIGURE_TAG)
        val still = pet.captureToImage().asAndroidBitmap()
        renderMoreFrames()
        val stillLater = pet.captureToImage().asAndroidBitmap()
        assertTrue("Reduced motion should not animate idle pixels", still.sameAs(stillLater))
        pet.performClick()
        compose.mainClock.advanceTimeBy(64L)
        val touched = pet.captureToImage().asAndroidBitmap()
        assertFalse("A touch still gives restrained visual feedback", still.sameAs(touched))
        compose.mainClock.advanceTimeBy(520L)
        val released = pet.captureToImage().asAndroidBitmap()
        assertTrue("The static response ends", still.sameAs(released))
        listOf(still, stillLater, touched, released).forEach(Bitmap::recycle)
        waitForMoving(false)
    }
}

/** The demonstration uses the production Android frame clock, not Compose's test clock. */
@RunWith(AndroidJUnit4::class)
class PipDemoInstrumentedTest {
    private val fixture = PipFixture()
    private val instrumentation get() = fixture.instrumentation
    private val automation get() = instrumentation.uiAutomation
    private fun recordPhase(phase: String) {
        instrumentation.sendStatus(2, Bundle().apply { putString("tama_pip_stage", phase) })
    }

    @Before fun prepare() = fixture.prepare()
    @After fun cleanFixture() = fixture.clean()

    private fun findDescription(node: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        if (node.isVisibleToUser && node.contentDescription?.toString() == label) return node
        for (i in 0 until node.childCount) {
            val match = node.getChild(i)?.let { findDescription(it, label) }
            if (match != null) return match
        }
        return null
    }

    private fun find(label: Int): AccessibilityNodeInfo = find(fixture.context.getString(label))

    private fun find(text: String): AccessibilityNodeInfo {
        val until = SystemClock.uptimeMillis() + 9_000L
        do {
            val root = automation.rootInActiveWindow
            if (root?.packageName?.toString() == fixture.target.packageName) {
                findDescription(root, text)?.let { return it }
            }
            SystemClock.sleep(70L)
        } while (SystemClock.uptimeMillis() < until)
        error("The expected Habitat control was not visible")
    }

    private fun tap(bounds: Rect, x: Float, y: Float) {
        val at = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(at, SystemClock.uptimeMillis(), action,
                bounds.left + bounds.width() * x, bounds.top + bounds.height() * y, 0)
            try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
        }
    }

    @Test fun controlFrameIsVisibleBeforeTestingHabitat() {
        val label = "TAMA emulator control frame"
        val intent = Intent(fixture.target, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as ComponentActivity
        recordPhase("CONTROL_ACTIVITY_STARTED")
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    Box(Modifier.fillMaxSize().background(Color(0xFF285F64)).semantics { contentDescription = label })
                }
            }
            recordPhase("CONTROL_COMPOSITION_INSTALLED")
            find(label)
            recordPhase("CONTROL_NODE_VISIBLE")
            val end = SystemClock.uptimeMillis() + 2_500L
            do {
                var matched = false
                automation.takeScreenshot()?.let { screenshot ->
                    val pixel = screenshot.getPixel(screenshot.width / 2, screenshot.height / 2)
                    screenshot.recycle()
                    matched = kotlin.math.abs(android.graphics.Color.red(pixel) - 0x28) < 20 &&
                        kotlin.math.abs(android.graphics.Color.green(pixel) - 0x5F) < 20 &&
                        kotlin.math.abs(android.graphics.Color.blue(pixel) - 0x64) < 20
                }
                if (matched) {
                    recordPhase("CONTROL_PIXELS_VISIBLE")
                    return
                }
                SystemClock.sleep(100L)
            } while (SystemClock.uptimeMillis() < end)
            error("Control Compose pixels were not visible on the guest display")
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
        }
    }

    @Test fun recordSyntheticEmulatorDemo() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("tama_pip_demo") == "true")
        assertTrue("The demo requires Android animations enabled", ValueAnimator.areAnimatorsEnabled())
        assertTrue(fixture.prefs.edit().putInt("tama.pet.energy", 80).commit())
        val target = fixture.target
        val intent = Intent(target, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as ComponentActivity
        recordPhase("ACTIVITY_STARTED")
        try {
            instrumentation.runOnMainSync {
                PetStore.load(fixture.context)
                activity.setContent {
                    CompositionLocalProvider(
                        LocalContext provides fixture.context,
                        LocalActivityResultRegistryOwner provides activity,
                    ) {
                        MinisTheme { PetScreen(onBack = {}) }
                    }
                }
            }
            recordPhase("COMPOSITION_INSTALLED")
            val expand = Rect().also(find(R.string.nm_habitat_expand)::getBoundsInScreen)
            recordPhase("HABITAT_LAID_OUT")
            tap(expand, .5f, .5f)
            find(R.string.nm_habitat_shrink)
            val pet = Rect().also(find(R.string.tama_pet_face_description)::getBoundsInScreen)
            recordPhase("EXPANDED_PIP_VISIBLE")
            assertTrue("Visible Pip touch target", pet.width() > 20 && pet.height() > 20)
            record(pet)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
        }
    }

    private fun record(pet: Rect) {
        val target = fixture.target
        val cueFile = File(target.cacheDir, "tama-pip-cues.txt")
        cueFile.writeText("")
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
            "dumpsys gfxinfo ai.tama.assistant.tamav2test reset",
        )).use { it.readBytes() }
        val start = SystemClock.elapsedRealtime()
        val cpuStart = android.os.Process.getElapsedCpuTime()
        val recording = automation.executeShellCommand(
            "screenrecord --size 720x1280 --time-limit 23 --bit-rate 2000000 /data/local/tmp/tama-p1-screen.mp4",
        )
        fun cue(name: String, ms: Long) {
            cueFile.appendText("${SystemClock.elapsedRealtime() - start} $name\n")
            SystemClock.sleep(ms)
        }
        ParcelFileDescriptor.AutoCloseInputStream(recording).use { videoStatus ->
            recordPhase("RECORDER_STARTED")
            cue("IDLE", 3_100L)
            val memory = android.os.Debug.MemoryInfo().also(android.os.Debug::getMemoryInfo)
            File(target.cacheDir, "tama-pip-metrics.txt").writeText(
                "idle_ms=${SystemClock.elapsedRealtime() - start}\n" +
                    "idle_app_cpu_ms=${android.os.Process.getElapsedCpuTime() - cpuStart}\n" +
                    "app_pss_kib=${memory.totalPss}\n" +
                    "mesh_vertices=${PipRig.VERTICES}\nmesh_arrays_bytes=${PipRig.GRID_BYTES}\n",
            )
            tap(pet, .18f, .32f)
            cue("TOUCH_LEFT", 1_300L)
            tap(pet, .80f, .36f)
            cue("TOUCH_RIGHT", 1_300L)
            instrumentation.runOnMainSync { fixture.start() }
            cue("WORKING", 1_450L)
            instrumentation.runOnMainSync { fixture.finish() }
            cue("SUCCESS", 2_450L)
            instrumentation.runOnMainSync { fixture.start() }
            cue("WORKING", 950L)
            instrumentation.runOnMainSync { fixture.finish(error = true) }
            cue("ERROR", 1_450L)
            instrumentation.runOnMainSync { fixture.start() }
            cue("WORKING", 900L)
            instrumentation.runOnMainSync { fixture.finish(error = true, cancel = true) }
            cue("STOP", 1_050L)
            instrumentation.runOnMainSync {
                assertTrue(fixture.prefs.edit().putInt("tama.pet.energy", 22).commit())
                PetStore.forgetForTests()
                PetStore.setVisible(fixture.context, true)
            }
            cue("TIRED", 3_800L)
            videoStatus.readBytes()
            recordPhase("RECORDER_ENDED")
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
