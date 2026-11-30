package io.github.nanomuse.isolated

import ai.tama.pet.PIP_FIGURE_TAG
import ai.tama.pet.PipArtworkReadyKey
import ai.tama.pet.PipApprovedPose
import ai.tama.pet.PipApprovedPoseKey
import ai.tama.pet.PipFrame
import ai.tama.pet.PipGesture
import ai.tama.pet.PipGestureKey
import ai.tama.pet.PipMotionRunningKey
import ai.tama.pet.PipPose
import ai.tama.pet.PipPoseKey
import ai.tama.pet.PipRig
import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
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
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.test.swipe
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
import io.github.nanomuse.pet.PetLadder
import io.github.nanomuse.pet.PetLive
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
        val ready = hasTestTag(PIP_FIGURE_TAG) and SemanticsMatcher.expectValue(PipArtworkReadyKey, true)
        compose.waitUntil(6_000L) { compose.onAllNodes(ready).fetchSemanticsNodes().isNotEmpty() }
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
        fun expectGesture(kind: PipGesture) {
            val matcher = hasTestTag(PIP_FIGURE_TAG) and SemanticsMatcher.expectValue(PipGestureKey, kind)
            compose.waitUntil(3_500L) { compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1 }
        }
        pet.performTouchInput { click(percentOffset(.20f, .36f)) }
        expectGesture(PipGesture.TAP)
        pet.performTouchInput { swipe(percentOffset(.32f, .39f), percentOffset(.67f, .40f), 310L) }
        expectGesture(PipGesture.CARESS)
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
        compose.mainClock.advanceTimeBy(PetLive.AFTERGLOW_MS + 100L)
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

    @Test fun aRecordedSuccessLiftsTheVisiblePipButReentryDoesNotReplayIt() {
        open()
        working()
        finish()
        check(PipPose.PLEASED)
        val air = hasTestTag(PIP_FIGURE_TAG) and SemanticsMatcher.expectValue(PipApprovedPoseKey, PipApprovedPose.AIRBORNE)
        // Allow the real monotonic clock as well as Compose's scheduler to cross takeoff.
        compose.waitUntil(3_500L) {
            SystemClock.sleep(30L)
            compose.onAllNodes(air).fetchSemanticsNodes().size == 1
        }
        compose.runOnIdle { registry.currentState = Lifecycle.State.STARTED }
        waitForMoving(false)
        compose.runOnIdle { registry.currentState = Lifecycle.State.RESUMED }
        check(PipPose.CONTENT)
        renderMoreFrames()
        compose.onAllNodes(air).assertCountEquals(0)
    }

    @Test fun allSixApprovedStageBitmapsCanBlinkWithoutBeingReplaced() {
        for (stage in PetStage.entries) {
            val rig = PipRig.load(fixture.target.assets, stage)
            assertEquals(if (stage == PetStage.EVOLVED) 4 else 2, rig.feet.size)
            val open = Bitmap.createBitmap(220, 220, Bitmap.Config.ARGB_8888)
            val shut = Bitmap.createBitmap(220, 220, Bitmap.Config.ARGB_8888)
            rig.draw(Canvas(open), 220f, 220f, PipFrame(), 0f, null)
            rig.draw(Canvas(shut), 220f, 220f, PipFrame(), 1f, null)
            assertFalse("${stage.name}: lids did not change pixels", open.sameAs(shut))
            assertEquals("${stage.name}: neutral corner isn't transparent", 0, open.getPixel(0, 219))
            assertEquals("${stage.name}: blink changed transparency at the ground", open.getPixel(107, 219), shut.getPixel(107, 219))
            fun render(frame: PipFrame) = Bitmap.createBitmap(268, 284, Bitmap.Config.ARGB_8888).also {
                val canvas = Canvas(it)
                canvas.translate(24f, 32f)
                rig.draw(canvas, 220f, 220f, frame, frame.lid, null)
            }
            fun ink(canvas: Bitmap, rows: IntProgression): Int = rows.first { y ->
                (0 until canvas.width).any { x -> android.graphics.Color.alpha(canvas.getPixel(x, y)) >= 40 }
            }
            val standing = render(PipFrame())
            val seated = render(PipFrame().apply { seat = 1f })
            val lifted = render(PipFrame().apply { lift = .11f })
            assertTrue("${stage.name}: seated head settles below the standing silhouette",
                ink(seated, 0 until seated.height) - ink(standing, 0 until standing.height) >= 11)
            assertTrue("${stage.name}: seated lower contacts stay on the floor",
                kotlin.math.abs(ink(seated, seated.height - 1 downTo 0) - ink(standing, standing.height - 1 downTo 0)) <= 2)
            assertTrue("${stage.name}: hop lifts the lowest contact",
                ink(standing, standing.height - 1 downTo 0) - ink(lifted, lifted.height - 1 downTo 0) >= 22)
            listOf(open, shut, standing, seated, lifted).forEach(Bitmap::recycle)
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
        assertTrue(fixture.prefs.edit().putInt("tama.pet.energy", 80)
            .putLong("tama.pet.xp", PetLadder.levelStart(PetStage.COMPANION.fromLevel))
            .putString("tama.pet.name_v1", "Pip").commit())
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
            record()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
        }
    }

    private fun coverHabitat(): ComponentActivity {
        val label = "Fora do Habitat · ensaio"
        val intent = Intent(fixture.target, ComponentActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        val activity = instrumentation.startActivitySync(intent) as ComponentActivity
        instrumentation.runOnMainSync {
            activity.setContent {
                Box(Modifier.fillMaxSize().background(Color(0xFF183C40)), contentAlignment = Alignment.Center) {
                    Text(label, color = Color.White, modifier = Modifier.semantics { contentDescription = label })
                }
            }
        }
        find(label)
        return activity
    }

    private fun record() {
        // Let rig preparation and the first GPU upload settle before either sample.
        SystemClock.sleep(1_500L)
        val target = fixture.target
        val cueFile = File(target.cacheDir, "tama-pip-cues.txt")
        val metricFile = File(target.cacheDir, "tama-pip-metrics.txt")
        cueFile.writeText("")
        val dump = "dumpsys gfxinfo ai.tama.assistant.tamav2test"
        fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        fun checkRecorder(expected: Boolean) {
            val pid = shell("pidof screenrecord").bufferedReader().use { it.readText() }.trim()
            assertEquals("Unexpected Android screen recorder state during idle sampling", expected,
                pid.matches(Regex("[0-9]+(?: [0-9]+)*")))
        }
        fun sampleIdle(file: File, recording: Boolean) {
            checkRecorder(recording)
            shell("$dump reset").use { it.readBytes() }
            val idleStart = SystemClock.elapsedRealtime()
            val cpuStart = android.os.Process.getElapsedCpuTime()
            SystemClock.sleep(6_000L) // no taps or diagnostics during the sample
            val idleMs = SystemClock.elapsedRealtime() - idleStart
            val idleCpu = android.os.Process.getElapsedCpuTime() - cpuStart
            val memory = android.os.Debug.MemoryInfo().also(android.os.Debug::getMemoryInfo)
            val frameSummary = shell(dump).bufferedReader().useLines { lines ->
                val filter = Regex("^(Total frames rendered|Janky frames|[0-9]+th percentile): [0-9]+.*$")
                lines.map(String::trim).filter(filter::matches).take(6).toList()
            }
            assertTrue("Missing frames in the idle sample", frameSummary.any {
                it.startsWith("Total frames rendered: ") && it.substringAfter(": ").toInt() > 0
            })
            checkRecorder(recording)
            file.writeText(
                "idle_ms=$idleMs\nidle_app_cpu_ms=$idleCpu\napp_pss_kib=${memory.totalPss}\n" +
                    "mesh_vertices=${PipRig.VERTICES}\nmesh_arrays_bytes=${PipRig.GRID_BYTES}\n" +
                    frameSummary.joinToString("\n", postfix = "\n"),
            )
        }
        sampleIdle(metricFile, recording = false)
        val beforeTouch = PetStore.state.value
        val start = SystemClock.elapsedRealtime()
        fun cue(name: String, ms: Long) {
            cueFile.appendText("${SystemClock.elapsedRealtime() - start} $name\n")
            SystemClock.sleep(ms)
        }
        fun petBounds(): Rect = Rect().also(find(R.string.tama_pet_face_description)::getBoundsInScreen)
        shell("screenrecord --size 720x1280 --time-limit 100 --bit-rate 1800000 /data/local/tmp/tama-habitat-screen.mp4").use { videoStatus ->
            recordPhase("RECORDER_STARTED")
            cue("IDLE", 0L)
            SystemClock.sleep(2_000L) // let screenrecord attach its virtual display before measuring
            sampleIdle(File(target.cacheDir, "tama-pip-metrics-recorded.txt"), recording = true)
            SystemClock.sleep((65_000L - (SystemClock.elapsedRealtime() - start)).coerceAtLeast(0L))
            tap(petBounds(), .46f, .38f)
            cue("TOUCH_LEFT", 990L)
            tap(petBounds(), .66f, .41f)
            cue("TOUCH_RIGHT", 1_050L)
            val pet = petBounds()
            val startPress = SystemClock.uptimeMillis()
            val x = pet.left + pet.width() * .35f
            val y = pet.top + pet.height() * .47f
            fun press(action: Int, fraction: Float) {
                val event = MotionEvent.obtain(startPress, SystemClock.uptimeMillis(), action,
                    x + fraction * pet.width() * .33f, y, 0)
                event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
            }
            cue("AFFECTION", 0)
            press(MotionEvent.ACTION_DOWN, 0f)
            repeat(9) { i ->
                SystemClock.sleep(28L)
                press(MotionEvent.ACTION_MOVE, (i + 1) / 9f)
            }
            press(MotionEvent.ACTION_UP, 1f)
            SystemClock.sleep(1_040L)
            val expand = Rect().also(find(R.string.nm_habitat_shrink)::getBoundsInScreen)
            val anyPet = petBounds()
            val edge = Rect(anyPet.left, anyPet.bottom, expand.right, anyPet.bottom + 18)
            tap(edge, .88f, .50f)
            cue("FLOOR", 1_850L)
            instrumentation.runOnMainSync {
                val afterGesture = PetStore.state.value
                assertEquals(beforeTouch.progress, afterGesture.progress)
                assertEquals(beforeTouch.needs, afterGesture.needs)
                assertEquals(beforeTouch.memory, afterGesture.memory)
                fixture.start()
            }
            cue("WORKING", 1_000L)
            instrumentation.runOnMainSync { fixture.finish() }
            cue("SUCCESS", 2_520L)
            instrumentation.runOnMainSync { fixture.start() }
            cue("WORKING", 780L)
            instrumentation.runOnMainSync { fixture.finish(error = true) }
            cue("ERROR", 1_490L)
            instrumentation.runOnMainSync { fixture.start() }
            cue("WORKING", 800L)
            instrumentation.runOnMainSync { fixture.finish(error = true, cancel = true) }
            cue("STOP", 1_230L)
            instrumentation.runOnMainSync {
                assertTrue(fixture.prefs.edit().putInt("tama.pet.energy", 22).commit())
                PetStore.forgetForTests()
                PetStore.setVisible(fixture.context, true)
            }
            cue("TIRED", 3_050L)
            val cover = coverHabitat()
            try { cue("OUTSIDE", 1_450L) } finally { instrumentation.runOnMainSync { cover.finish() } }
            find(R.string.nm_habitat_shrink)
            cue("RETURN", 3_350L)
            videoStatus.readBytes()
            recordPhase("RECORDER_ENDED")
        }
    }
}
