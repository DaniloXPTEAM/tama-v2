package io.github.nanomuse.isolated

import ai.tama.pet.LocalPipClipLibrary
import ai.tama.pet.LocalPipIncubation
import ai.tama.pet.PetClip
import ai.tama.pet.PetClipCatalogKey
import ai.tama.pet.PetClipVisibleKey
import ai.tama.pet.PetAnimatedAsset
import ai.tama.pet.PetGrowthStage
import ai.tama.pet.PetWorldCodec
import ai.tama.pet.PipIncubationActor
import ai.tama.pet.PipIncubationBeat
import android.animation.ValueAnimator
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.pet.PetScreen
import io.github.nanomuse.pet.PetStore
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** One real store transaction, followed by an authored one-shot or a cancelled presentation. */
@RunWith(AndroidJUnit4::class)
class PipClipEggInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val name = "tama_clip_egg_${UUID.randomUUID()}"
    private val clock = MutableStateFlow(WORLD_START)
    private val fixture = WorldFixture(target, name, clock)

    @Before fun setUp() {
        requireIsolatedEmulator()
        assertEquals("ai.tama.assistant.tamav2test", target.packageName)
        assertTrue(ValueAnimator.areAnimatorsEnabled())
        PetStore.forgetForTests()
        PetStore.load(fixture)
    }

    @After fun tearDown() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED)
        PetStore.forgetForTests()
        target.deleteSharedPreferences(name)
        target.deleteSharedPreferences("${name}_room")
    }

    private fun exercise(interrupt: Boolean) {
        val egg = checkNotNull(PetStore.state.value.world)
        val at = checkNotNull(egg.hatchAt)
        val assets = instrumentation.context.assets
        val art = EggArt(assets)
        val library = mapOf(PetClipCatalogKey(egg.species, PetGrowthStage.EGG) to mapOf(
            PetClip.EGG_IDLE to PetAnimatedAsset(assets, "pet/clips/egg-probe.gif", 6_300L),
            PetClip.EGG_HATCH to PetAnimatedAsset(assets, "pet/clips/egg-hatch.gif", 4_500L),
        ))
        val controls: @Composable (PipIncubationBeat, () -> Unit, () -> Unit, PipIncubationActor?) -> Unit =
            { beat, hatch, finished, actor -> WorldEgg(art, beat, hatch, finished, actor) }
        compose.setContent {
            val results = checkNotNull(LocalActivityResultRegistryOwner.current)
            CompositionLocalProvider(LocalContext provides fixture, LocalActivityResultRegistryOwner provides results,
                LocalPipIncubation provides controls, LocalPipClipLibrary provides library) {
                MinisTheme { PetScreen(onBack = {}) }
            }
        }
        fun hasClip(clip: PetClip) = compose.onAllNodes(
            SemanticsMatcher.expectValue(PetClipVisibleKey, clip), useUnmergedTree = true,
        ).fetchSemanticsNodes().isNotEmpty()
        fun hasLabel(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        compose.waitUntil(10_000) { hasClip(PetClip.EGG_IDLE) }
        assertFalse(hasLabel(WORLD_HATCH))
        clock.value = checkNotNull(egg.noticeAt)
        compose.waitUntil(8_000) { hasLabel(WORLD_NOTICE) }
        clock.value = at
        compose.waitUntil(8_000) { hasLabel(WORLD_HATCH) }
        compose.onNodeWithText(WORLD_HATCH).performClick()
        compose.waitUntil(10_000) { hasClip(PetClip.EGG_HATCH) }
        val saved = checkNotNull(PetWorldCodec.decode(fixture.prefs.getString("tama.pet.world", null)))
        assertEquals(egg.id, saved.id)
        assertEquals(PetGrowthStage.HATCHLING, saved.stage)
        assertEquals(at, PetStore.state.value.life.bornAt)
        assertFalse(PetStore.hatch(fixture, egg.id))
        if (interrupt) {
            compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
            compose.activityRule.scenario.awaitNoRunningPetGif()
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        }
        compose.waitUntil(10_000) { !hasLabel("Eclosão única") }
        assertFalse(hasClip(PetClip.EGG_HATCH))
        assertFalse(hasClip(PetClip.EGG_IDLE))
        assertFalse(hasLabel(WORLD_HATCH))
        assertEquals(saved, PetStore.state.value.world)
    }

    @Test fun hatchStartsOnlyAfterCommitThenRevealsTheBornPip() = exercise(interrupt = false)
    @Test fun pausedBirthDoesNotReplayOnResume() = exercise(interrupt = true)
}
