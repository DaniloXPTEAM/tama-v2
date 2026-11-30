package io.github.nanomuse.isolated

import ai.tama.pet.LocalPipIncubation
import ai.tama.pet.PetGrowthStage
import ai.tama.pet.PipIncubationActor
import ai.tama.pet.PipIncubationBeat
import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.R
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.pet.PetCareAction
import io.github.nanomuse.pet.PetDecay
import io.github.nanomuse.pet.PetScreen
import io.github.nanomuse.pet.PetStore
import java.io.File
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

internal const val WORLD_EGG_WAIT = "Ovo em incubação"
internal const val WORLD_NOTICE = "Seu companheiro está prestes a nascer."
internal const val WORLD_HATCH = "Acompanhar nascimento"
private const val BABY = "Filhote"
private const val JUVENILE = "Juvenil"
private const val ADULT = "Adulto"

/** The source art is in the test APK; start/consumption and all care are handled by PetScreen. */
@Composable
internal fun WorldEgg(
    art: EggArt, beat: PipIncubationBeat, hatch: () -> Unit, finished: () -> Unit,
    actor: PipIncubationActor?,
) {
    Box(Modifier.fillMaxSize()) {
        if (actor != null) actor { EggArtwork(art.egg, Modifier.fillMaxSize()) { 0 } }
        else WorldEggAtlas(art, beat == PipIncubationBeat.HATCHING, finished, Modifier.matchParentSize())
        Column(Modifier.align(Alignment.TopStart).padding(8.dp)) {
            EggLabel(when (beat) {
                PipIncubationBeat.WAITING -> WORLD_EGG_WAIT
                PipIncubationBeat.NOTICE -> WORLD_NOTICE
                PipIncubationBeat.READY -> "Prazo cumprido"
                PipIncubationBeat.HATCHING -> "Eclosão única"
            })
            if (beat == PipIncubationBeat.READY) Button(onClick = hatch) { Text(WORLD_HATCH) }
        }
    }
}

@Composable
private fun WorldEggAtlas(art: EggArt, hatching: Boolean, finished: () -> Unit, modifier: Modifier) {
    val clip = if (hatching) art.hatch else art.egg
    var frame by remember(clip) { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val finish by rememberUpdatedState(finished)
    LaunchedEffect(clip, lifecycle) {
        val enabled = (currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f) > 0f
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                if (!enabled || !ValueAnimator.areAnimatorsEnabled()) return@repeatOnLifecycle
                do {
                    for (i in clip.delays.indices) {
                        frame = i
                        delay(clip.delays[i])
                    }
                } while (clip.loop)
            } finally {
                // Backgrounding or closing a birth scene never replays a persisted hatch.
                if (hatching) finish()
            }
        }
    }
    EggArtwork(clip, modifier) { frame }
}

@Composable
private fun WorldRehearsalLabel(time: Long) {
    val state by PetStore.state.collectAsState()
    // Reserve the same space before and after committing the hatch. The test banner must not
    // move the real Habitat (and with it the nest) as its extra labels appear.
    Column(Modifier.fillMaxWidth().height(88.dp)) {
        EggLabel("F1 | ENSAIO COM RELÓGIO SINTÉTICO")
        EggLabel(when {
            state.life.grieving -> "Memorial"
            else -> when (state.world?.stage) {
                PetGrowthStage.HATCHLING -> BABY
                PetGrowthStage.JUVENILE -> JUVENILE
                PetGrowthStage.ADULT -> ADULT
                else -> "Ovo | geração ${state.life.generation}"
            }
        })
        if (state.allowsCare) state.world?.let {
            EggLabel("${state.life.name} | geração ${state.life.generation} | higiene ${it.cleanliness(time)}%")
            EggLabel("Aparência legada, ainda sem arte das três fases")
        }
    }
}

/** A continuous Android capture, no device profiles, no test UI in the distributable APK. */
@RunWith(AndroidJUnit4::class)
class PipWorldHabitatInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val clock = MutableStateFlow(WORLD_START)
    private val filename = "tama_world_habitat_${UUID.randomUUID()}"
    private val fixture = WorldFixture(target, filename, clock)
    private lateinit var art: EggArt

    private fun open(): ComponentActivity {
        val intent = Intent(target, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val host = instrumentation.startActivitySync(intent) as ComponentActivity
        val eggContent: @Composable (PipIncubationBeat, () -> Unit, () -> Unit, PipIncubationActor?) -> Unit =
            { beat, hatch, finished, actor -> WorldEgg(art, beat, hatch, finished, actor) }
        instrumentation.runOnMainSync {
            PetStore.load(fixture)
            host.setContent {
                CompositionLocalProvider(
                    LocalContext provides fixture,
                    LocalActivityResultRegistryOwner provides host,
                    LocalPipIncubation provides eggContent,
                ) {
                    MinisTheme {
                        Column(Modifier.fillMaxSize()) {
                            val time by clock.collectAsState()
                            WorldRehearsalLabel(time)
                            Box(Modifier.weight(1f)) { PetScreen(onBack = host::finish) }
                        }
                    }
                }
            }
        }
        return host
    }

    private fun close(host: ComponentActivity) {
        instrumentation.runOnMainSync { host.finish() }
        instrumentation.waitForIdleSync()
    }

    private fun find(node: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        if (node.isVisibleToUser && (node.text?.toString() == label || node.contentDescription?.toString() == label)) return node
        for (i in 0 until node.childCount) node.getChild(i)?.let { find(it, label) }?.let { return it }
        return null
    }

    private fun visible(label: String): AccessibilityNodeInfo {
        val end = SystemClock.uptimeMillis() + 10_000L
        do {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            if (root?.packageName?.toString() == target.packageName) find(root, label)?.let { return it }
            SystemClock.sleep(70L)
        } while (SystemClock.uptimeMillis() < end)
        error("The expected Habitat control was not visible")
    }

    private fun tap(label: String) {
        val rect = Rect().also(visible(label)::getBoundsInScreen)
        check(!rect.isEmpty)
        val at = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(at, SystemClock.uptimeMillis(), action, rect.exactCenterX(), rect.exactCenterY(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
        }
        instrumentation.waitForIdleSync()
    }

    @Test fun recordTheRealHabitatCycleWithAnInjectedClock() {
        requireIsolatedEmulator()
        assertEquals("ai.tama.assistant.tamav2test", target.packageName)
        assertTrue(ValueAnimator.areAnimatorsEnabled())
        art = EggArt(instrumentation.context.assets)
        PetStore.forgetForTests()
        var host = open()
        try {
            val nestTop = Rect().also(visible(WORLD_EGG_WAIT)::getBoundsInScreen).top
            val egg = checkNotNull(PetStore.state.value.world)
            assertEquals(PetGrowthStage.EGG, egg.stage)
            val at = checkNotNull(egg.hatchAt)
            assertTrue(PetStore.rename(fixture, egg.id, "Aurora"))
            val cues = File(target.cacheDir, "tama-world-cycle-cues.txt").apply { writeText("") }
            val start = SystemClock.elapsedRealtime()
            fun cue(name: String, ms: Long) {
                cues.appendText("${SystemClock.elapsedRealtime() - start} $name\n")
                instrumentation.sendStatus(2, Bundle().apply { putString("tama_pip_stage", name) })
                SystemClock.sleep(ms)
            }
            val recorder = "screenrecord --size 720x1280 --time-limit 75 --bit-rate 1800000 /data/local/tmp/tama-world-cycle.mp4"
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(recorder)).use {
                cue("OVO", 7_150L)
                clock.value = checkNotNull(egg.noticeAt)
                visible(WORLD_NOTICE)
                cue("AVISO", 2_200L)
                clock.value = at
                visible(WORLD_HATCH)
                cue("PRONTO", 1_600L)
                tap(WORLD_HATCH)
                assertEquals("The incubation area must not shift when the hatch is committed", nestTop,
                    Rect().also(visible("Eclosão única")::getBoundsInScreen).top)
                cue("ECLOSAO", 0L)
                visible(target.getString(R.string.tama_pet_face_description))
                visible(BABY)
                val baby = PetStore.state.value
                assertEquals(egg.id, baby.world?.id)
                assertEquals(at, baby.life.bornAt)
                assertEquals("Aurora", baby.life.name)
                assertFalse(PetStore.hatch(fixture, egg.id))
                cue("FILHOTE", 2_400L)

                val fedAt = at + PetDecay.HOUR_MS + 5 * 60_000L
                clock.value = fedAt
                visible(JUVENILE)
                val before = PetStore.state.value
                assertTrue(checkNotNull(before.world).cleanliness(fedAt) < 100)
                cue("JUVENIL", 1_900L)
                tap(target.getString(R.string.tama_pet_action_feed))
                assertEquals(fedAt, PetStore.state.value.life.lastFedAt)
                assertEquals(PetCareAction.FEED, PetStore.state.value.memory.lastCare)
                cue("COMER", 1_800L)
                val justFed = PetStore.state.value
                tap(target.getString(R.string.nm_habitat_hygiene))
                assertEquals(100, PetStore.state.value.world?.cleanliness(fedAt))
                assertEquals(justFed.progress, PetStore.state.value.progress)
                assertEquals(justFed.life.lastFedAt, PetStore.state.value.life.lastFedAt)
                cue("BANHO", 2_200L)
                tap(target.getString(R.string.tama_pet_action_play))
                assertEquals(PetCareAction.PLAY, PetStore.state.value.memory.lastCare)
                cue("BRINCAR", 1_700L)
                tap(target.getString(R.string.tama_pet_action_rest))
                assertEquals(PetCareAction.REST, PetStore.state.value.memory.lastCare)
                cue("DESCANSAR", 2_100L)

                clock.value = at + fixture.worldTiming.adultAgeMs
                visible(ADULT)
                val adult = PetStore.state.value
                assertEquals(egg.id, adult.world?.id)
                cue("ADULTO", 2_100L)
                close(host)
                PetStore.forgetForTests()
                host = open()
                visible(ADULT)
                assertEquals(adult.world, PetStore.state.value.world)
                assertEquals(adult.life, PetStore.state.value.life)
                assertEquals(adult.progress, PetStore.state.value.progress)
                cue("REABERTO", 2_300L)

                val death = fixture.worldTiming.deathAt(fedAt)
                clock.value = death
                visible(target.getString(R.string.nm_pet_ghost))
                assertFalse(PetStore.state.value.allowsCare)
                assertEquals(death, PetStore.state.value.life.deathAt)
                cue("MEMORIAL", 3_000L)
                clock.value = fixture.worldTiming.memorialEndsAt(death)
                visible(WORLD_EGG_WAIT)
                val next = PetStore.state.value
                assertNotEquals(egg.id, next.world?.id)
                assertEquals(egg.generation + 1, next.life.generation)
                assertEquals(egg.id, next.archives.single().world?.id)
                visible(target.getString(R.string.nm_pet_archive_entry, adult.life.name, adult.life.generation, adult.progress.xp))
                cue("NOVO_OVO_HISTORICO", 3_000L)
                clock.value = death + 80 * PetDecay.HOUR_MS
                visible(WORLD_HATCH)
                assertEquals(next.world, PetStore.state.value.world)
                assertEquals(next.archives, PetStore.state.value.archives)
                cue("SEM_DUPLICAR", 2_200L)
                it.readBytes()
            }
        } finally {
            if (!host.isFinishing) close(host)
            PetStore.forgetForTests()
            target.deleteSharedPreferences(filename)
            target.deleteSharedPreferences("${filename}_room")
        }
    }
}
