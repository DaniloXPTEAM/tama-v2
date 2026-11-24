package io.github.nanomuse.isolated

import ai.tama.pet.HabitatRoom
import ai.tama.pet.HabitatRoomArt
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.ui.theme.MinisTheme
import java.io.File
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** This class and both sheets exist only in the instrumentation APK. No PetStore or life clock. */
internal class EggArt(assets: AssetManager) {
    private val config = assets.open("pip-approved/egg-clips.json").bufferedReader().use {
        JSONObject(it.readText()).getJSONObject("clips")
    }
    val egg = load(assets, "egg")
    val hatch = load(assets, "hatch")
    val bytes = egg.bitmap.allocationByteCount + hatch.bitmap.allocationByteCount

    init { check(egg.loop && !hatch.loop) }

    private fun load(assets: AssetManager, name: String): Clip {
        val meta = config.getJSONObject(name)
        val size = meta.getJSONArray("size")
        val anchor = meta.getJSONArray("anchor")
        val delays = meta.getJSONArray("durations_ms")
        val bitmap = assets.open("pip-approved/$name.webp").use { checkNotNull(BitmapFactory.decodeStream(it)) }
        return Clip(bitmap, size.getInt(0), size.getInt(1), anchor.getInt(0), anchor.getInt(1),
            LongArray(delays.length()) { delays.getLong(it) }, meta.getBoolean("loop"))
    }

    class Clip(
        val bitmap: Bitmap, val width: Int, val height: Int, val anchorX: Int, val anchorY: Int,
        val delays: LongArray, val loop: Boolean,
    ) {
        init {
            check(delays.size == 9 && delays.all { it > 0 })
            check(bitmap.width == 3 * (width + 2) && bitmap.height == 3 * (height + 2))
        }
        val frames = Array(delays.size) { frame ->
            val x = 1 + (frame % 3) * (width + 2)
            val y = 1 + (frame / 3) * (height + 2)
            Rect(x, y, x + width, y + height)
        }
    }
}

private enum class EggPhase { INTACT, HATCHING, BORN }

private class EggSample(private val disk: SharedPreferences) {
    val specimen = checkNotNull(disk.getString("specimen", null))
    val name = checkNotNull(disk.getString("name", null))
    val restored = disk.getBoolean("hatch_consumed", false)
    var phase by mutableStateOf(if (restored) EggPhase.BORN else EggPhase.INTACT)
        private set
    var warning by mutableStateOf(false)
        private set
    var frame by mutableIntStateOf(if (restored) 8 else 0)
        private set
    // Fixture assertions, not telemetry and not preferences.
    val eggFrames = mutableSetOf<Int>()
    val hatchFrames = mutableListOf<Int>()

    fun warn() { if (phase == EggPhase.INTACT) warning = true }

    fun beginBirth(): Boolean {
        if (!warning || phase != EggPhase.INTACT || disk.getBoolean("hatch_consumed", false)) return false
        // Consume before frame 0. Re-opening even in the middle of playback displays frame 8.
        check(disk.edit().putBoolean("hatch_consumed", true).commit())
        frame = 0
        phase = EggPhase.HATCHING
        return true
    }

    fun show(index: Int) {
        frame = index
        if (phase == EggPhase.HATCHING) hatchFrames += index else eggFrames += index
    }

    fun settle() {
        frame = 8
        phase = EggPhase.BORN
    }
}

private const val SIMULATE = "Simular nascimento"
private const val NOTICE = "Seu novo companheiro está prestes a nascer."
private const val REOPENED = "Ensaio reaberto, resultado preservado"
private const val EGG_READY = "Ovo intacto, sem incubação real"

@Composable
private fun EggStage(art: EggArt, sample: EggSample, recordingStart: State<Long?>?) {
    val phase = sample.phase
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val clip = if (phase == EggPhase.INTACT) art.egg else art.hatch
    LaunchedEffect(sample, phase, lifecycle) {
        if (phase == EggPhase.BORN) return@LaunchedEffect
        val motion = currentCoroutineContext()[MotionDurationScale]
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { (motion?.scaleFactor ?: 1f) > 0f }.collectLatest { enabled ->
                if (phase == EggPhase.HATCHING && sample.phase != EggPhase.HATCHING) return@collectLatest
                if (!enabled || !ValueAnimator.areAnimatorsEnabled()) {
                    if (phase == EggPhase.HATCHING) sample.settle()
                    return@collectLatest
                }
                try {
                    do {
                        for (i in clip.delays.indices) {
                            if (sample.phase != phase) return@collectLatest
                            sample.show(i)
                            delay(clip.delays[i])
                        }
                    } while (clip.loop)
                } finally {
                    if (phase == EggPhase.HATCHING) sample.settle()
                }
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF102228)), contentAlignment = Alignment.Center) {
        val room = if (sample.restored) HabitatRoom.NIGHT else HabitatRoom.ATELIER
        Box(Modifier.fillMaxWidth(.98f).aspectRatio(1.42f).clip(RoundedCornerShape(18.dp))) {
            HabitatRoomArt(room, null, 0, Modifier.matchParentSize())
            EggArtwork(clip, Modifier.matchParentSize()) { sample.frame }
            Column(Modifier.align(Alignment.TopStart).padding(10.dp)) {
                EggLabel("ENSAIO ISOLADO  /  OVO E ECLOSÃO")
                val status = when (phase) {
                    EggPhase.INTACT -> if (sample.warning) NOTICE else EGG_READY
                    EggPhase.HATCHING -> "Nascimento simulado"
                    EggPhase.BORN -> if (sample.restored) REOPENED else "Nascimento concluído"
                }
                EggLabel(status)
                if (phase != EggPhase.INTACT) EggLabel("${sample.name} · amostra Pip")
                if (phase == EggPhase.INTACT && sample.warning) {
                    Button(onClick = { sample.beginBirth() }) { Text(SIMULATE, fontSize = 12.sp) }
                }
            }
            recordingStart?.value?.let { start ->
                Box(Modifier.align(Alignment.BottomEnd).padding(8.dp)) {
                    EggRecordingTimecode(start, lifecycle)
                }
            }
        }
    }
}

/** Reused by the isolated lifecycle run, with the same anchors and source frames. */
@Composable
internal fun EggArtwork(clip: EggArt.Clip, modifier: Modifier, frameIndex: () -> Int) {
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG) }
    val dst = remember { RectF() }
    Canvas(modifier) {
        val x = size.width * .50f
        val y = size.height * .91f
        val side = size.height * .79f
        val frame = frameIndex()
        val k = side / clip.height
        drawOval(Color(0x42241D14), Offset(x - side * .37f, y - side * .038f), Size(side * .74f, side * .094f))
        // The last two paintings put the newborn in front of the same anchored nest.
        if (!clip.loop && frame >= 7) {
            drawOval(Color(0x42241D14), Offset(x - side * .033f, y + side * .017f), Size(side * .45f, side * .064f))
        }
        val left = x - clip.anchorX * k
        val top = y - clip.anchorY * k
        dst.set(left, top, left + clip.width * k, top + side)
        drawIntoCanvas { it.nativeCanvas.drawBitmap(clip.bitmap, clip.frames[frame], dst, paint) }
    }
}

@Composable
private fun EggRecordingTimecode(start: Long, lifecycle: Lifecycle) {
    // screenrecord can stop emitting samples when the screen is static. Change this separate
    // label once per second so that the unchanged, reopened specimen is actually filmed.
    var seconds by remember(start) {
        mutableIntStateOf(((SystemClock.elapsedRealtime() - start) / 1_000L).toInt())
    }
    LaunchedEffect(start, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val elapsed = SystemClock.elapsedRealtime() - start
                seconds = (elapsed / 1_000L).toInt()
                delay(1_000L - elapsed % 1_000L)
            }
        }
    }
    val minutes = (seconds / 60).toString().padStart(2, '0')
    val remainder = (seconds % 60).toString().padStart(2, '0')
    EggLabel("REC $minutes:$remainder")
}

@Composable
internal fun EggLabel(text: String) {
    Text(text, fontSize = 12.sp, lineHeight = 16.sp, color = Color.White,
        modifier = Modifier.drawBehind { drawRect(Color(0xE614282B)) }.padding(horizontal = 6.dp, vertical = 2.dp))
}

@RunWith(AndroidJUnit4::class)
class PipEggInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val automation get() = instrumentation.uiAutomation
    private lateinit var art: EggArt

    @Before fun isolate() {
        requireIsolatedEmulator()
        assertEquals("ai.tama.assistant.tamav2test", target.packageName)
        art = EggArt(instrumentation.context.assets)
        assertEquals(6_300L, art.egg.delays.sum())
        assertEquals(4_500L, art.hatch.delays.sum())
    }

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))

    private fun fixture(run: (String, SharedPreferences) -> Unit) {
        val key = "egg_sample_${UUID.randomUUID()}"
        val disk = target.getSharedPreferences(key, Context.MODE_PRIVATE)
        // Fixed sample of this art for the isolated rehearsal only. No catalogue or draw.
        assertTrue(disk.edit().putString("specimen", "asset-02-sample").putString("name", "Nilo").commit())
        try { run(key, disk) } finally { target.deleteSharedPreferences(key) }
    }

    private fun open(sample: EggSample, recordingStart: State<Long?>? = null): ComponentActivity {
        val intent = Intent(target, ComponentActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        val activity = instrumentation.startActivitySync(intent) as ComponentActivity
        instrumentation.runOnMainSync {
            activity.setContent { MinisTheme { EggStage(art, sample, recordingStart) } }
        }
        return activity
    }

    private fun close(activity: ComponentActivity) {
        instrumentation.runOnMainSync { activity.finish() }
        instrumentation.waitForIdleSync()
    }

    private fun waitUntil(predicate: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 6_000L
        do {
            var ready = false
            instrumentation.runOnMainSync { ready = predicate() }
            if (ready) return
            SystemClock.sleep(50L)
        } while (SystemClock.uptimeMillis() < until)
        error("The scripted egg state was not reached")
    }

    private fun findText(node: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? {
        if (node.isVisibleToUser && node.text?.toString() == text) return node
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { findText(it, text) }?.let { return it }
        }
        return null
    }

    private fun visible(text: String): AccessibilityNodeInfo {
        val until = SystemClock.uptimeMillis() + 6_000L
        do {
            val root = automation.rootInActiveWindow
            if (root?.packageName?.toString() == target.packageName) findText(root, text)?.let { return it }
            SystemClock.sleep(70L)
        } while (SystemClock.uptimeMillis() < until)
        error("The scripted egg label was not visible")
    }

    private fun pressBirthButton() {
        // The Compose text accessibility node itself need not expose ACTION_CLICK. Send a real
        // tap at its on-screen label, inside the button, rather than assuming it owns the action.
        val bounds = Rect().also(visible(SIMULATE)::getBoundsInScreen)
        assertTrue(!bounds.isEmpty)
        val down = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val touch = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                bounds.exactCenterX(), bounds.exactCenterY(), 0)
            touch.source = InputDevice.SOURCE_TOUCHSCREEN
            try { instrumentation.sendPointerSync(touch) } finally { touch.recycle() }
        }
    }

    private fun clockFacts() {
        val dump = "dumpsys gfxinfo ${target.packageName}"
        shell("$dump reset").use { it.readBytes() }
        val start = SystemClock.elapsedRealtime()
        val cpu = android.os.Process.getElapsedCpuTime()
        SystemClock.sleep(6_000L)
        val elapsed = SystemClock.elapsedRealtime() - start
        val used = android.os.Process.getElapsedCpuTime() - cpu
        val pss = android.os.Debug.MemoryInfo().also(android.os.Debug::getMemoryInfo).totalPss
        val frames = shell(dump).bufferedReader().useLines { lines ->
            val info = Regex("^(Total frames rendered|Janky frames|[0-9]+th percentile): [0-9]+.*$")
            lines.map(String::trim).filter(info::matches).take(6).toList()
        }
        File(target.cacheDir, "tama-pip-egg-metrics.txt").writeText(
            "egg_idle_ms=$elapsed\negg_idle_app_cpu_ms=$used\negg_app_pss_kib=$pss\negg_atlas_bytes=${art.bytes}\n" +
                frames.joinToString("\n", postfix = "\n"),
        )
    }

    @Test fun recordIntactEggOneHatchAndReopen() = fixture { key, disk ->
        assertTrue(ValueAnimator.areAnimatorsEnabled())
        val sample = EggSample(disk)
        val recordingStart = mutableStateOf<Long?>(null)
        val initial = open(sample, recordingStart)
        var reopened: ComponentActivity? = null
        try {
            visible(EGG_READY)
            clockFacts()
            val cues = File(target.cacheDir, "tama-pip-egg-cues.txt").apply { writeText("") }
            val start = SystemClock.elapsedRealtime()
            instrumentation.runOnMainSync { recordingStart.value = start }
            fun cue(name: String) { cues.appendText("${SystemClock.elapsedRealtime() - start} $name\n") }
            val cmd = "screenrecord --size 720x1280 --time-limit 94 --bit-rate 1800000 /data/local/tmp/tama-pip-egg.mp4"
            shell(cmd).use { recorder ->
                instrumentation.sendStatus(2, Bundle().apply { putString("tama_pip_stage", "EGG_RECORDING") })
                cue("EGG")
                SystemClock.sleep(63_000L)
                instrumentation.runOnMainSync {
                    assertEquals(EggPhase.INTACT, sample.phase)
                    assertEquals((0..8).toSet(), sample.eggFrames)
                    assertTrue(sample.hatchFrames.isEmpty())
                    assertFalse(sample.beginBirth())
                    sample.warn()
                }
                cue("NOTICE")
                visible(NOTICE)
                SystemClock.sleep(1_700L)
                cue("BIRTH")
                pressBirthButton()
                waitUntil { sample.phase == EggPhase.BORN }
                cue("HATCHED")
                visible("Nascimento concluído")
                instrumentation.runOnMainSync {
                    assertEquals((0..8).toList(), sample.hatchFrames)
                    assertTrue(disk.getBoolean("hatch_consumed", false))
                    assertFalse(sample.beginBirth())
                }
                val saved = disk.all.toMap()
                SystemClock.sleep(580L)
                // Replace the Activity and rebuild the model from its private preferences.
                val restored = EggSample(target.getSharedPreferences(key, Context.MODE_PRIVATE))
                reopened = open(restored, recordingStart)
                close(initial)
                visible(REOPENED)
                cue("REOPENED")
                SystemClock.sleep(5_250L)
                instrumentation.runOnMainSync {
                    assertEquals(sample.specimen, restored.specimen)
                    assertEquals(sample.name, restored.name)
                    assertEquals(EggPhase.BORN, restored.phase)
                    assertEquals(8, restored.frame)
                    assertTrue(restored.hatchFrames.isEmpty())
                    assertFalse(restored.beginBirth())
                    assertEquals(saved, disk.all)
                }
                cue("STILL_SAVED")
                recorder.readBytes()
            }
        } finally {
            if (!initial.isFinishing) close(initial)
            reopened?.let(::close)
        }
    }

    @Test fun interruptedHatchIsConsumedAtStartAndNeverRerolled() = fixture { key, disk ->
        val sample = EggSample(disk)
        val activity = open(sample)
        try {
            visible(EGG_READY)
            instrumentation.runOnMainSync { sample.warn() }
            pressBirthButton()
            waitUntil { sample.phase == EggPhase.HATCHING && sample.frame > 0 }
            assertTrue(disk.getBoolean("hatch_consumed", false))
        } finally { close(activity) }
        val restored = EggSample(target.getSharedPreferences(key, Context.MODE_PRIVATE))
        val next = open(restored)
        try {
            visible(REOPENED)
            instrumentation.runOnMainSync {
                assertEquals(EggPhase.BORN, restored.phase)
                assertEquals(8, restored.frame)
                assertEquals(sample.name to sample.specimen, restored.name to restored.specimen)
                assertTrue(restored.hatchFrames.isEmpty())
            }
        } finally { close(next) }
    }
}
