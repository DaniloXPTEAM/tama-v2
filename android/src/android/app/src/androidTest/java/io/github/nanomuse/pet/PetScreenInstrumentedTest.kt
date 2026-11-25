package io.github.nanomuse.pet

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.Bundle
import ai.tama.pet.HabitatDecoration
import ai.tama.pet.HabitatLook
import ai.tama.pet.HabitatMonitor
import ai.tama.pet.HabitatPreferences
import ai.tama.pet.HabitatRoom
import ai.tama.pet.HabitatRug
import com.openminis.app.BuildConfig
import com.openminis.app.ui.theme.MinisTheme
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.R
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Clean emulator only. Uses a separate preferences file and never sends a model request. */
@RunWith(AndroidJUnit4::class)
class PetScreenInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var name: String
    private lateinit var context: Context
    private val habitat get() = BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"

    @Before fun setUp() {
        name = "pet_ui_ci_${UUID.randomUUID().toString().replace('-', '_')}"
        context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val fixture = this@PetScreenInstrumentedTest.name
                return super.getSharedPreferences(when (name) {
                    "minis_settings" -> fixture
                    "tama_test_habitat" -> "${fixture}_habitat"
                    else -> name
                }, mode)
            }
        }
        PetStore.forgetForTests()
    }

    @After fun tearDown() {
        // The Compose host is disposed after @After. Mark it absent first so its onDispose cannot
        // recreate the temporary preferences after they have been deleted.
        compose.runOnIdle { PetStore.setVisible(context, false) }
        PetStore.forgetForTests()
        target.deleteSharedPreferences(name)
        target.deleteSharedPreferences("${name}_habitat")
    }

    private fun phase(name: String) {
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("tama_pip_stage", name) })
    }

    private fun tapVisible(label: Int) {
        compose.onNodeWithText(context.getString(label)).performScrollTo().assertIsDisplayed()
            .performTouchInput { click(center) }
    }

    private fun awaitSnackbarDismissed(label: Int) {
        if (!habitat) return
        // These actions deliberately provide temporary feedback over the bottom of the scroll
        // viewport. Wait for it before tapping the workspace or the restore action below it.
        compose.mainClock.advanceTimeBy(5_500L)
        compose.waitUntil(7_000L) {
            compose.onAllNodesWithText(context.getString(label)).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun showPet() {
        compose.setContent {
            // nanoMuse: Keep the real picker owner while using isolated test preferences.
            val results = checkNotNull(LocalActivityResultRegistryOwner.current)
            CompositionLocalProvider(LocalContext provides context, LocalActivityResultRegistryOwner provides results) {
                MinisTheme { PetScreen(onBack = {}) }
            }
        }
    }

    /** Optional Compose diagnostics: they omit system windows and do not replace a phone test. */
    private fun capture(filename: String) {
        compose.waitForIdle()
        runCatching {
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            File(target.cacheDir, filename).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test fun careActivitiesAndBothGamesWorkFromTheScreen() {
        val startXp = PetLadder.levelStart(5)
        context.getSharedPreferences("minis_settings", Context.MODE_PRIVATE).edit()
            .putLong("tama.pet.xp", startXp).commit()
        PetStore.load(context)
        showPet()
        compose.onNodeWithContentDescription(context.getString(R.string.tama_pet_face_description)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.tama_pet_action_feed)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(startXp + 5, PetStore.state.value.progress.xp) }
        capture("pet-alive.png")
        awaitSnackbarDismissed(R.string.nm_habitat_care_done)

        val experiment = context.getString(R.string.nm_pet_activity_cost,
            context.getString(R.string.nm_pet_activity_experiment), PetActivity.EXPERIMENT.energyCost)
        if (habitat) {
            tapVisible(R.string.nm_habitat_apps)
            phase("APPS_TAPPED")
            compose.waitUntil(5_000) { compose.onAllNodesWithText(experiment).fetchSemanticsNodes().size == 1 }
            phase("APPS_DIALOG_ACTIVITY_PRESENT")
        }
        compose.onNodeWithText(experiment).performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        phase("EXPERIMENT_TAPPED")
        compose.runOnIdle {
            assertEquals(startXp + 13, PetStore.state.value.progress.xp)
            assertTrue(PetStore.state.value.daily.completed(PetMission.CREATE))
        }

        compose.onNodeWithText(context.getString(R.string.nm_pet_game_colors)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.nm_pet_game_start)).performClick()
        for (label in listOf(R.string.nm_pet_color_blue, R.string.nm_pet_color_yellow, R.string.nm_pet_color_green)) {
            compose.onNodeWithText(context.getString(label)).performClick()
        }
        compose.runOnIdle { assertEquals(startXp + 18, PetStore.state.value.progress.xp) }

        compose.onNodeWithText(context.getString(R.string.nm_pet_game_numbers)).performScrollTo().performClick()
        compose.onNodeWithText("8").performClick()
        compose.runOnIdle {
            assertEquals(startXp + 18, PetStore.state.value.progress.xp)
            assertTrue(PetStore.state.value.daily.completed(PetMission.MINIGAME))
        }
    }

    @Test fun habitatChangesStayCosmeticAndOnlyTheBackgroundResets() {
        assumeTrue(habitat)
        val now = System.currentTimeMillis()
        PetStore.load(context, now)
        val world = checkNotNull(PetStore.state.value.world).copy(cleanSince = now - 2 * PetDecay.HOUR_MS)
        assertTrue(context.getSharedPreferences("minis_settings", Context.MODE_PRIVATE).edit()
            .putString("tama.pet.world", ai.tama.pet.PetWorldCodec.encode(world)).commit())
        PetStore.forgetForTests()
        PetStore.load(context, now)
        val before = PetStore.state.value
        showPet()
        fun tap(label: Int) {
            compose.onNodeWithText(context.getString(label)).performScrollTo().performClick()
        }
        tapVisible(R.string.nm_habitat_hygiene)
        compose.onNodeWithText(context.getString(R.string.nm_habitat_bath_done)).assertIsDisplayed()
        awaitSnackbarDismissed(R.string.nm_habitat_bath_done)
        val washed = PetStore.state.value.world
        tapVisible(R.string.nm_habitat_hygiene)
        compose.onNodeWithText(context.getString(R.string.nm_habitat_bath_already_clean)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.nm_habitat_status)).assertDoesNotExist()
        compose.runOnIdle { assertEquals(washed, PetStore.state.value.world) }
        awaitSnackbarDismissed(R.string.nm_habitat_bath_already_clean)
        tap(R.string.nm_habitat_furniture)
        tap(R.string.nm_habitat_mint)
        tap(R.string.nm_habitat_equipment)
        tap(R.string.nm_habitat_amber)
        tap(R.string.nm_habitat_decor)
        tap(R.string.nm_habitat_lights)
        tap(R.string.nm_habitat_environment)
        // The heading can be visible while the nested horizontal room choices are still clipped.
        compose.onNodeWithText(context.getString(R.string.nm_habitat_reset)).performScrollTo()
        val beach = compose.onNodeWithContentDescription(context.getString(R.string.nm_habitat_beach))
        beach.performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        phase("BEACH_TAPPED")
        compose.waitUntil(5_000) { HabitatPreferences.read(context).room == HabitatRoom.BEACH }
        beach.assertIsSelected()
        phase("BEACH_PERSISTED")
        tapVisible(R.string.nm_habitat_reset)
        phase("RESTORE_TAPPED")
        compose.waitUntil(5_000) { HabitatPreferences.read(context).room == HabitatRoom.ATELIER }
        compose.runOnIdle {
            val saved = HabitatPreferences.read(context)
            assertEquals(HabitatRoom.ATELIER, saved.room)
            assertEquals(HabitatRug.MINT, saved.rug)
            assertEquals(HabitatMonitor.AMBER, saved.monitor)
            assertEquals(HabitatDecoration.LIGHTS, saved.decoration)
            assertEquals(before.progress, PetStore.state.value.progress)
            assertEquals(before.needs, PetStore.state.value.needs)
            assertEquals(before.life.lastFedAt, PetStore.state.value.life.lastFedAt)
            assertEquals(100, PetStore.state.value.world?.cleanliness(System.currentTimeMillis()))
        }
        tap(R.string.nm_habitat_evolve)
        compose.onNodeWithText(context.getString(R.string.nm_habitat_evolution)).assertIsDisplayed()
        compose.runOnIdle { assertEquals(before.progress, PetStore.state.value.progress) }
    }

    @Test fun bottomHabitatActionOpensExistingDestinationAndPreservesSelectedTab() {
        assumeTrue(habitat)
        PetStore.load(context)
        compose.setContent {
            val nav = rememberNavController()
            val results = checkNotNull(LocalActivityResultRegistryOwner.current)
            val haze = dev.chrisbanes.haze.rememberHazeState()
            CompositionLocalProvider(LocalContext provides context, LocalActivityResultRegistryOwner provides results) {
                MinisTheme {
                    NavHost(nav, startDestination = "fixture_home") {
                        composable("fixture_home") {
                            io.github.nanomuse.ui.home.MuseBottomBar(
                                selected = io.github.nanomuse.ui.home.HomeTab.IDEAS, hazeState = haze,
                                onSelect = { error("Habitat must not select a tab") },
                                onOpenHabitat = { nav.navigate(ROUTE_PET) },
                            )
                        }
                        composable(ROUTE_PET) { PetScreen(onBack = { nav.popBackStack() }) }
                    }
                }
            }
        }
        fun habitatIcon() = compose.onNodeWithContentDescription(context.getString(R.string.nm_habitat_title))
        habitatIcon().assertIsDisplayed().performClick()
        compose.onNodeWithTag(ai.tama.pet.PIP_FIGURE_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.nm_back)).performClick()
        habitatIcon().assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.nm_tab_ideas)).assertIsSelected()
        phase("HABITAT_ROUTE_RESTORED_TAB")
    }

    @Test fun readyPortraitSelectionsStayInHabitatAndSurviveReopening() {
        assumeTrue(habitat)
        PetStore.load(context)
        val before = PetStore.state.value
        val profile = io.github.nanomuse.avatar.AvatarStore.current.value
        val emoji = io.github.nanomuse.avatar.AvatarStore.emoji.value
        val clips = io.github.nanomuse.avatar.AvatarMotion.clips.value
        val ownClip = io.github.nanomuse.avatar.OwnClip.current.value
        val ownMoods = io.github.nanomuse.avatar.OwnClip.moods.value
        showPet()
        fun tap(label: Int) = compose.onNodeWithText(context.getString(label)).performScrollTo().performClick()
        val portraitChoices = listOf(
            HabitatLook.MOSS to R.string.nm_avatar_preset_moss_name,
            HabitatLook.TIDE to R.string.nm_avatar_preset_tide_name,
            HabitatLook.DUSK to R.string.nm_avatar_preset_dusk_name,
            HabitatLook.COPPER to R.string.nm_avatar_preset_copper_name,
        )
        tap(R.string.nm_avatar_title)
        compose.onNodeWithText(context.getString(R.string.nm_habitat_looks_hint)).assertIsDisplayed()
        for ((look, label) in portraitChoices) {
            tap(label)
            compose.onNodeWithTag(ai.tama.pet.PIP_FIGURE_TAG).assertDoesNotExist()
            compose.onNodeWithContentDescription(context.getString(R.string.tama_pet_face_description)).assertIsDisplayed()
            compose.runOnIdle { assertEquals(look, HabitatPreferences.read(context).look) }
            tap(R.string.nm_avatar_title)
            compose.onNodeWithText(context.getString(label)).assertIsSelected()
        }
        compose.runOnIdle {
            assertEquals(profile, io.github.nanomuse.avatar.AvatarStore.current.value)
            assertEquals(emoji, io.github.nanomuse.avatar.AvatarStore.emoji.value)
            assertEquals(clips, io.github.nanomuse.avatar.AvatarMotion.clips.value)
            assertEquals(ownClip, io.github.nanomuse.avatar.OwnClip.current.value)
            assertEquals(ownMoods, io.github.nanomuse.avatar.OwnClip.moods.value)
            assertEquals(before.world, PetStore.state.value.world)
            assertEquals(before.life, PetStore.state.value.life)
            assertEquals(before.progress, PetStore.state.value.progress)
            assertEquals(before.needs, PetStore.state.value.needs)
            assertEquals(before.memory, PetStore.state.value.memory)
        }
        tap(R.string.nm_habitat_original_pip)
        compose.onNodeWithTag(ai.tama.pet.PIP_FIGURE_TAG).assertIsDisplayed()
        phase("FOUR_READY_LOOKS_PROFILE_UNCHANGED")
    }

    @Test fun memorialHasNoCareControlsAndTheNextGenerationStartsFresh() {
        val now = System.currentTimeMillis()
        context.getSharedPreferences("minis_settings", Context.MODE_PRIVATE).edit()
            .putLong("tama.pet.xp", 450L)
            .putLong("tama.pet.born_at_v1", now - 100 * PetDecay.HOUR_MS)
            .putLong("tama.pet.last_fed_v1", now - PetLifeRules.DEATH_AFTER_MS - PetDecay.HOUR_MS)
            .commit()
        PetStore.load(context, now)
        assertTrue(PetStore.state.value.life.grieving)
        showPet()
        compose.onNodeWithContentDescription(context.getString(R.string.nm_pet_ghost)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.tama_pet_action_feed)).assertDoesNotExist()
        capture("pet-memorial.png")

        compose.runOnIdle { PetStore.load(context, now + PetLifeRules.GRIEF_MS) }
        compose.onNodeWithText(context.getString(R.string.tama_pet_action_feed)).performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(2L, PetStore.state.value.life.generation)
            assertEquals(0L, PetStore.state.value.progress.xp)
            assertEquals(450L, PetStore.state.value.archives.single().progress.xp)
        }
    }
}
