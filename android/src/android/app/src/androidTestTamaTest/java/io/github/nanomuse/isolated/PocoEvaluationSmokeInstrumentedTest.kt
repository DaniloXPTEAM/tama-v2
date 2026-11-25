// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import ai.tama.pet.PetClip
import ai.tama.pet.PetClipVisibleKey
import ai.tama.pricing.ModelCostGuard
import android.graphics.Color
import android.util.Log
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.BuildConfig
import com.openminis.app.MainActivity
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ModelGroup
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import io.github.nanomuse.pet.PetCareAction
import io.github.nanomuse.pet.PetStore
import io.github.nanomuse.ui.onboarding.FirstRunSetup
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Test the real Activity and packaged actor, with a synthetic provider confined to this guest. */
@RunWith(AndroidJUnit4::class)
class PocoEvaluationSmokeInstrumentedTest {
    companion object {
        @BeforeClass @JvmStatic fun preflight() {
            requireIsolatedEmulator()
            assertEquals("true", InstrumentationRegistry.getArguments().getString("tama_poco_fenced"))
            assertTrue(BuildConfig.TAMA_POCO_EVALUATION)
            assertFalse(BuildConfig.TAMA_HABITAT_CARE_PREVIEW)
        }
    }

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val target = runner.targetContext
    private val app get() = target.applicationContext as MinisApp
    private fun label(id: Int) = target.getString(id)
    private fun text(id: Int) = hasText(label(id))
    private fun icon(id: Int) = hasContentDescription(label(id))

    private fun displayed(matcher: SemanticsMatcher, unmerged: Boolean = false) {
        compose.waitUntil(30_000) {
            runCatching { compose.onNode(matcher, useUnmergedTree = unmerged).assertIsDisplayed() }.isSuccess
        }
    }

    private fun tap(matcher: SemanticsMatcher, scroll: Boolean = false) {
        val button = compose.onNode(matcher and hasClickAction())
        if (scroll) button.performScrollTo() else displayed(matcher and hasClickAction())
        button.assertIsDisplayed().performClick()
    }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun step(name: String, check: () -> Unit) {
        Log.i("TamaPocoSmoke", "$name START")
        check()
        Log.i("TamaPocoSmoke", "$name PASS")
    }

    private fun visibleFrame() {
        compose.waitUntil(15_000) { compose.activity.hasWindowFocus() }
        val image = checkNotNull(runner.uiAutomation.takeScreenshot())
        try {
            // Screen, not just semantics. Avoid status/nav bars and reject flat or black frames.
            val colors = mutableSetOf<Int>()
            var nonBlack = 0
            for (x in 2..18) for (y in 2..18) {
                val p = image.getPixel(image.width * x / 20, image.height * y / 20)
                val r = Color.red(p); val g = Color.green(p); val b = Color.blue(p)
                if (maxOf(r, g, b) > 24) nonBlack++
                colors += ((r / 16) shl 8) or ((g / 16) shl 4) or (b / 16)
            }
            assertTrue("Screen appears black or blank", nonBlack > 40 && colors.size >= 4)
        } finally {
            image.recycle()
        }
    }

    @Test fun openChatProfileAvatarSettingsAndHabitat() {
        assertEquals("ai.tama.assistant.tamav2test", target.packageName)
        step("WELCOME") {
            compose.waitUntil(60_000) { app.subsystemsReady() && app.providerRepositoryOrNull?.configLoaded?.value == true }
            assertTrue(app.providerRepository.config.value.instances.isEmpty())
            assertFalse(FirstRunSetup.isDone(target))
            displayed(text(R.string.nm_setup_title))
            visibleFrame()
        }
        step("DEBUG_RPC_OFF") {
            val listening = try {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", 5321), 1_000) }
                true
            } catch (_: ConnectException) {
                false
            }
            assertFalse("Unexpected development listener", listening)
        }
        val providers = app.providerRepository
        LocalOpenAiFixture().use { fixture ->
            val instance = ProviderInstance("poco-smoke-local", "POCO smoke", ProviderType.openAI,
                ProviderCredential.apiKey, customBaseURL = fixture.baseUrl + "/v1")
            step("LOCAL_SETUP") {
                assertFalse(ModelCostGuard.permits())
                assertTrue(providers.addApiKeyInstanceChecked(instance, ""))
                providers.addEntry(ModelEntry(instance.id, LLMModel(LocalOpenAiFixture.MODEL_ID,
                    LocalOpenAiFixture.MODEL_NAME, "fixture", inputModalities = listOf("text"),
                    outputModalities = listOf("text")), isCustom = true))
                val entry = providers.visibleEntries(instance.id).single { it.model.id == LocalOpenAiFixture.MODEL_ID }
                val group = ModelGroup(name = "Local smoke", memberEntryIds = mutableListOf(entry.id))
                providers.addGroup(group)
                providers.defaultPrimaryGroupId = group.id
                // A main session may already exist on first launch; otherwise finish the visible setup.
                if (!runCatching { compose.onNode(icon(R.string.nm_tab_chat)).assertIsDisplayed() }.isSuccess) {
                    tap(text(R.string.nm_welcome_skip))
                    tap(text(R.string.nm_setup_start))
                }
                displayed(icon(R.string.nm_tab_chat))
            }
            step("CHAT") {
                displayed(hasSetTextAction())
                visibleFrame()
                assertEquals(fixture.baseUrl + "/v1", providers.config.value.instances.single().customBaseURL)
                assertEquals("", providers.usableApiKey(instance))
                // Permit only the keyless synthetic send in the loopback-fenced Android guest.
                ModelCostGuard.setAllowedForCurrentProcess(true)
                try {
                    compose.onNode(hasSetTextAction()).performTextInput(LocalOpenAiFixture.PROMPT)
                    tap(hasContentDescription("Send"))
                    displayed(hasText(LocalOpenAiFixture.REPLY))
                    val seen = synchronized(fixture.posts) { fixture.posts.any { post ->
                        val messages = post.getJSONArray("messages")
                        post.optString("model") == LocalOpenAiFixture.MODEL_ID && (0 until messages.length()).any { i ->
                            val row = messages.getJSONObject(i)
                            row.optString("role") == "user" && row.optString("content") == LocalOpenAiFixture.PROMPT
                        }
                    } }
                    assertTrue("The local fixture did not receive the user turn", seen)
                } finally {
                    ModelCostGuard.setAllowedForCurrentProcess(false)
                }
            }
            // Switching tabs clears keyboard focus before checking profile and drawer buttons.
            step("HOME_TABS") {
                for ((tab, body) in listOf(
                    R.string.nm_tab_feed to R.string.nm_feed_intro_title,
                    R.string.nm_tab_ideas to R.string.nm_ideas_title,
                    R.string.nm_tab_goals to R.string.nm_goals_title,
                    R.string.nm_tab_library to R.string.nm_library_artifacts,
                )) {
                    tap(icon(tab))
                    displayed(text(body))
                }
                tap(icon(R.string.nm_tab_chat))
            }
            step("PROFILE_AND_AVATAR") {
                tap(icon(R.string.nm_avatar_content_description))
                displayed(text(R.string.nm_profile_online))
                visibleFrame()
                tap(icon(R.string.nm_profile_edit))
                tap(text(R.string.nm_profile_avatar_studio))
                displayed(text(R.string.nm_avatar_title))
                visibleFrame()
                back()
                displayed(text(R.string.nm_profile_online))
                back()
                displayed(icon(R.string.nm_tab_chat))
            }
            step("SETTINGS") {
                tap(icon(R.string.nm_open_drawer))
                tap(icon(R.string.nm_drawer_settings))
                displayed(text(R.string.settings_title))
                visibleFrame()
                tap(text(R.string.settings_section_appearance), scroll = true)
                displayed(text(R.string.appearance_title))
                back()
                displayed(text(R.string.settings_title))
                back()
                displayed(icon(R.string.nm_tab_chat))
            }
            step("HABITAT_PIP") {
                tap(icon(R.string.nm_habitat_title))
                displayed(text(R.string.nm_habitat_intro))
                compose.onNodeWithTag("habitat_scene").assertIsDisplayed()
                displayed(SemanticsMatcher.expectValue(PetClipVisibleKey, PetClip.IDLE), unmerged = true)
                visibleFrame()
            }
            step("HABITAT_EXPAND") {
                tap(icon(R.string.nm_habitat_expand))
                compose.onNodeWithTag("habitat_scene_expanded").assertIsDisplayed()
                tap(icon(R.string.nm_habitat_shrink))
                displayed(text(R.string.nm_habitat_intro))
            }
            step("HABITAT_FEED") {
                val before = PetStore.state.value.memory.careCount
                tap(text(R.string.tama_pet_action_feed), scroll = true)
                compose.waitUntil(5_000) { PetStore.state.value.memory.careCount == before + 1 }
                assertEquals(PetCareAction.FEED, PetStore.state.value.memory.lastCare)
                // Return to the actor after the button's scroll. The receipt above is distinct
                // from a presentation claim: this smoke is not a timing measurement.
                compose.onNodeWithTag("habitat_scene").performScrollTo().assertIsDisplayed()
                displayed(SemanticsMatcher.expectValue(PetClipVisibleKey, PetClip.IDLE), unmerged = true)
                visibleFrame()
                back()
                displayed(icon(R.string.nm_tab_chat))
            }
        }
    }
}
