package io.github.nanomuse.isolated

import ai.tama.pet.LocalPipClipLibrary
import ai.tama.pet.PetClip
import ai.tama.pet.PetClipCatalogKey
import ai.tama.pet.PetClipVisibleKey
import ai.tama.pet.PetAnimatedAsset
import ai.tama.pet.PetGrowthStage
import ai.tama.pet.PetWorldSpecies
import android.animation.ValueAnimator
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.R
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.pet.PetCareAction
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

/** Actual care widgets and persistence. Geometric GIFs mark receipts, not approved care art. */
@RunWith(AndroidJUnit4::class)
class PipClipHabitatInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val target = runner.targetContext
    private val name = "tama_clip_receipts_${UUID.randomUUID()}"
    private val clock = MutableStateFlow(WORLD_START)
    private val fixture = WorldFixture(target, name, clock)

    @Before fun setUp() {
        requireIsolatedEmulator()
        assertEquals("ai.tama.assistant.tamav2test", target.packageName)
        PetStore.forgetForTests()
        PetStore.load(fixture)
        val egg = checkNotNull(PetStore.state.value.world)
        val hatchAt = checkNotNull(egg.hatchAt)
        clock.value = hatchAt
        assertTrue(PetStore.hatch(fixture, egg.id))
        clock.value = hatchAt + 65 * 60_000L
        PetStore.load(fixture)
    }

    @After fun tearDown() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED)
        PetStore.forgetForTests()
        target.deleteSharedPreferences(name)
        target.deleteSharedPreferences("${name}_room")
    }

    private fun show() {
        val qa = PetAnimatedAsset(runner.context.assets, "pet/clips/qa-receipt.gif", 3_000L)
        val media = mapOf(PetClipCatalogKey(PetWorldSpecies.PIP_DRAGON, PetGrowthStage.JUVENILE) to
            listOf(PetClip.IDLE, PetClip.EAT, PetClip.BATH, PetClip.HOP).associateWith { qa })
        compose.setContent {
            val results = checkNotNull(LocalActivityResultRegistryOwner.current)
            CompositionLocalProvider(LocalContext provides fixture, LocalActivityResultRegistryOwner provides results,
                LocalPipClipLibrary provides media) {
                MinisTheme { PetScreen(onBack = {}) }
            }
        }
    }

    private fun playing(clip: PetClip) = compose.onAllNodes(
        SemanticsMatcher.expectValue(PetClipVisibleKey, clip), useUnmergedTree = true,
    ).fetchSemanticsNodes().isNotEmpty()

    private fun await(clip: PetClip) = compose.waitUntil(10_000) { playing(clip) }

    private fun click(id: Int) = compose.onNodeWithText(target.getString(id)).performClick()

    @Test fun careReceiptsPlayOnceAndReturnToIdle() {
        assertTrue(ValueAnimator.areAnimatorsEnabled())
        show()
        await(PetClip.IDLE)
        val before = PetStore.state.value
        assertTrue(checkNotNull(before.world).cleanliness(clock.value) < 100)
        click(R.string.tama_pet_action_feed)
        await(PetClip.EAT)
        val ate = PetStore.state.value
        assertEquals(PetCareAction.FEED, ate.memory.lastCare)
        assertEquals(clock.value, ate.life.lastFedAt)
        assertEquals(before.progress.xp + 5, ate.progress.xp)
        // Bath arrives during the food clip. It must use the receipt, not an animation callback.
        click(R.string.nm_habitat_hygiene)
        assertEquals(100, checkNotNull(PetStore.state.value.world).cleanliness(clock.value))
        await(PetClip.BATH)
        await(PetClip.IDLE)
        assertEquals(ate.progress, PetStore.state.value.progress)
        assertEquals(ate.life.lastFedAt, PetStore.state.value.life.lastFedAt)
        assertFalse(playing(PetClip.BATH))
        val cleanWorld = PetStore.state.value.world
        click(R.string.nm_habitat_hygiene)
        compose.onNodeWithText(target.getString(R.string.nm_habitat_status)).assertDoesNotExist()
        assertFalse(playing(PetClip.BATH))
        assertEquals(cleanWorld, PetStore.state.value.world)
        assertEquals(ate.progress, PetStore.state.value.progress)
    }

    @Test fun pauseCancelsAnEventAndResumeDoesNotReplayIt() {
        assertTrue(ValueAnimator.areAnimatorsEnabled())
        show()
        await(PetClip.IDLE)
        click(R.string.tama_pet_action_feed)
        await(PetClip.EAT)
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.awaitNoRunningPetGif()
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        await(PetClip.IDLE)
        assertFalse(playing(PetClip.EAT))
        assertEquals(PetCareAction.FEED, PetStore.state.value.memory.lastCare)
    }

    @Test fun reducedMotionKeepsCareButNeverStartsTheDecoder() {
        assertFalse(ValueAnimator.areAnimatorsEnabled())
        show()
        compose.waitForIdle()
        assertFalse(playing(PetClip.IDLE))
        click(R.string.tama_pet_action_feed)
        compose.waitForIdle()
        assertEquals(PetCareAction.FEED, PetStore.state.value.memory.lastCare)
        assertFalse(playing(PetClip.EAT))
        assertFalse(playing(PetClip.IDLE))
    }
}
