package io.github.nanomuse.isolated

import ai.tama.media.AgnesImages
import ai.tama.pricing.ModelCostGuard
import ai.tama.providers.ProviderEndpoints
import ai.tama.router.AutoModelStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.BuildConfig
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.offload.OffloadPermissionManager
import com.openminis.app.ui.settings.ModelEntryDetailScreen
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.avatar.ImageGen
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AgnesQuickTestInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test fun quickTestDoesNotSpendOnOpenAndAuthorizesTheExactImageModelOnce() {
        requireIsolatedEmulator()
        assertEquals("ai.tama.assistant.tamav2test", BuildConfig.APPLICATION_ID)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val evidence = ReferenceEmulatorEvidence(context, "quick-image-steps.log")
        val app = context.applicationContext as MinisApp
        compose.waitUntil(45_000) { app.subsystemsReady() && app.providerRepositoryOrNull?.configLoaded?.value == true }
        val repo = checkNotNull(app.providerRepositoryOrNull)
        assertTrue(repo.config.value.instances.isEmpty())
        assertFalse(ModelCostGuard.permits())
        assertFalse(AutoModelStore.allowUnverifiedAutomaticCost(context))
        val account = ProviderInstance(UUID.randomUUID().toString(), "Agnes quick fixture", ProviderType.openAI,
            ProviderCredential.apiKey, customBaseURL = ProviderEndpoints.AGNES_BASE)
        val permissions = OffloadPermissionManager
        val oldLevel = permissions.getLevel("image_generation")
        try {
            assertTrue(repo.addApiKeyInstanceChecked(account, "fixture-quick-key"))
            val entry = repo.entriesFor(account.id).single { it.model.id == AgnesImages.FLASH_20 }
            ImageGen.save(context, account.id, AgnesImages.DEFAULT) // Quick Test must not use or replace that slot.
            permissions.setLevel("image_generation", OffloadPermissionManager.PermissionLevel.ASK_ONCE)
            LocalOpenAiFixture().use { server ->
                ImageGen.nmAgnesWireFixture = server.agnesClient()
                server.replyImage(ReferenceEmulatorEvidence.portrait(ReferenceEmulatorEvidence.blueShirt))
                var selectedEntry by mutableStateOf(entry)
                compose.setContent {
                    MinisTheme { key(selectedEntry.id) { ModelEntryDetailScreen(account.id, selectedEntry.id, repo, onBack = {}) } }
                }
                fun open() = compose.onNodeWithText(context.getString(R.string.quicktest_button)).performScrollTo().performClick()
                fun close() = compose.onNodeWithText(context.getString(R.string.quicktest_done)).performClick()
                fun begin() = compose.onNodeWithText(context.getString(R.string.nm_quick_image_run)).assertIsDisplayed().performClick()
                fun again() = compose.onNodeWithContentDescription(context.getString(R.string.quicktest_run_again)).assertIsDisplayed().performClick()
                fun waitDialog(expectedModel: String = AgnesImages.FLASH_20): OffloadPermissionManager.PermissionRequest {
                    compose.waitUntil(15_000) { permissions.pendingRequest.value != null }
                    return checkNotNull(permissions.pendingRequest.value).also {
                        assertTrue(it.oneTimeOnly)
                        assertTrue(it.toolTitle.contains(expectedModel))
                        assertTrue(AgnesImages.models.none { model -> model.id != expectedModel && it.toolTitle.contains(model.id) })
                        compose.onNodeWithText(it.toolTitle).assertIsDisplayed()
                    }
                }
                fun waitMessage(id: Int) = compose.waitUntil(15_000) {
                    runCatching { compose.onNodeWithText(context.getString(id)).assertIsDisplayed() }.isSuccess
                }
                fun allow() = compose.onNodeWithText(context.getString(R.string.offload_perm_allow_once)).performClick()
                evidence.step("QUICK_OPEN_WITH_CHAT_FILTER_ZERO_POST") {
                    open()
                    compose.onNodeWithText(context.getString(R.string.nm_quick_image_run)).assertIsDisplayed()
                    assertNull(permissions.pendingRequest.value)
                    assertTrue(server.requests.isEmpty())
                    assertTrue(repo.setTamaImportFreeOnly(account.id, true))
                    assertEquals(entry, repo.entriesFor(account.id).single { it.id == entry.id })
                    assertTrue(server.requests.isEmpty())
                    assertNull(permissions.pendingRequest.value)
                }
                val denied = evidence.step("QUICK_DENIAL_ZERO_POST") {
                    begin()
                    val request = waitDialog()
                    compose.onNodeWithText(context.getString(R.string.offload_perm_deny_session)).performClick()
                    waitMessage(R.string.nm_image_permission_needed)
                    assertTrue(server.requests.isEmpty())
                    request
                }
                evidence.step("QUICK_REVOKED_ZERO_POST") {
                    close()
                    open()
                    begin()
                    waitDialog()
                    // The visible affirmative answer is stale after an ABA change.
                    compose.runOnIdle {
                        permissions.setLevel("image_generation", OffloadPermissionManager.PermissionLevel.NOT_ALLOWED)
                        permissions.setLevel("image_generation", OffloadPermissionManager.PermissionLevel.ASK_ONCE)
                    }
                    allow()
                    waitMessage(R.string.nm_image_permission_needed)
                    assertTrue(server.requests.isEmpty())
                    assertNull(permissions.pendingRequest.value)
                }
                evidence.step("QUICK_ALLOW_ONCE_EXACT_MODEL_AND_PICTURE") {
                    again()
                    val request = waitDialog()
                    assertNotEquals(denied.requestId, request.requestId)
                    assertTrue(server.requests.isEmpty())
                    allow()
                    compose.waitUntil(15_000) {
                        val shot = instrumentation.uiAutomation.takeScreenshot() ?: return@waitUntil false
                        try { ReferenceEmulatorEvidence.visibleColor(shot, ReferenceEmulatorEvidence.blueShirt) }
                        finally { shot.recycle() }
                    }
                    val post = server.imagePosts.single()
                    assertEquals(AgnesImages.FLASH_20, post.body.getString("model"))
                    assertEquals(1, post.body.getInt("n"))
                    assertEquals(setOf("model", "prompt", "size", "n"), post.body.keys().asSequence().toSet())
                    assertEquals("Bearer fixture-quick-key", post.authorization)
                    assertEquals(listOf("POST /v1/images/generations"), server.requests.toList())
                    assertEquals(AgnesImages.DEFAULT, ImageGen.savedChoice(context)?.model)
                    evidence.capture("quick-image-result", checkNotNull(instrumentation.uiAutomation.takeScreenshot()))
                }
                evidence.step("QUICK_UNCONFIRMED_RESULT_NOT_RETRIED") {
                    server.replyImageEmpty()
                    again()
                    waitDialog()
                    assertEquals(1, server.imagePosts.size)
                    allow()
                    waitMessage(R.string.nm_agnes_image_missing)
                    assertEquals(2, server.imagePosts.size)
                    assertTrue(server.posts.isEmpty())
                    assertNull(permissions.pendingRequest.value)
                    assertFalse(ModelCostGuard.permits())
                    assertFalse(AutoModelStore.allowUnverifiedAutomaticCost(context))
                }
                evidence.step("QUICK_STUDIO_21_CHAT_FILTER_STAYS_ON") {
                    close()
                    assertTrue(repo.setTamaImportFreeOnly(account.id, true))
                    val studio = repo.entriesFor(account.id).single { it.model.id == AgnesImages.DEFAULT }
                    ImageGen.save(context, account.id, AgnesImages.FLASH_20)
                    compose.runOnIdle { selectedEntry = studio }
                    server.replyImage(ReferenceEmulatorEvidence.portrait(ReferenceEmulatorEvidence.blueShirt))
                    open()
                    assertNull(permissions.pendingRequest.value)
                    assertEquals(2, server.imagePosts.size)
                    begin()
                    waitDialog(expectedModel = AgnesImages.DEFAULT)
                    assertEquals(2, server.imagePosts.size)
                    allow()
                    compose.waitUntil(15_000) {
                        val shot = instrumentation.uiAutomation.takeScreenshot() ?: return@waitUntil false
                        try { server.imagePosts.size == 3 && ReferenceEmulatorEvidence.visibleColor(shot, ReferenceEmulatorEvidence.blueShirt) }
                        finally { shot.recycle() }
                    }
                    val post = server.imagePosts.last()
                    assertEquals(AgnesImages.DEFAULT, post.body.getString("model"))
                    assertEquals(setOf("model", "prompt", "size", "n"), post.body.keys().asSequence().toSet())
                    assertEquals(1, post.body.getInt("n"))
                    assertEquals(AgnesImages.FLASH_20, ImageGen.savedChoice(context)?.model)
                    assertTrue(repo.tamaFreeChatOnly(checkNotNull(repo.instance(account.id))))
                    assertFalse(ModelCostGuard.permits())
                    assertNull(permissions.pendingRequest.value)
                    assertEquals(List(3) { "POST /v1/images/generations" }, server.requests.toList())
                }
                evidence.step("QUICK_STUDIO_PAYMENT_THEN_FRESH_ATTEMPT") {
                    server.replyImagePaymentRequired()
                    again()
                    val refused = waitDialog(AgnesImages.DEFAULT)
                    assertEquals(3, server.imagePosts.size)
                    allow()
                    waitMessage(R.string.nm_agnes_image_payment)
                    assertEquals(4, server.imagePosts.size)
                    assertFalse(repo.tamaPaymentRefused(account.id, AgnesImages.DEFAULT))
                    // Simulate a previous legacy request leaving a cached refusal on this exact account.
                    repo.tamaRecordPaymentRefusal(account.id, AgnesImages.DEFAULT,
                        ai.tama.router.AutoModelRuntime.accountVersion(account.id))
                    assertTrue(repo.tamaPaymentRefused(account.id, AgnesImages.DEFAULT))
                    server.replyImage(ReferenceEmulatorEvidence.portrait(ReferenceEmulatorEvidence.blueShirt))
                    again()
                    assertNotEquals(refused.requestId, waitDialog(AgnesImages.DEFAULT).requestId)
                    assertEquals(4, server.imagePosts.size)
                    allow()
                    compose.waitUntil(15_000) {
                        val shot = instrumentation.uiAutomation.takeScreenshot() ?: return@waitUntil false
                        try { server.imagePosts.size == 5 && ReferenceEmulatorEvidence.visibleColor(shot, ReferenceEmulatorEvidence.blueShirt) }
                        finally { shot.recycle() }
                    }
                    assertEquals(List(5) { "POST /v1/images/generations" }, server.requests.toList())
                    assertTrue(server.posts.isEmpty())
                }
            }
        } finally {
            ImageGen.nmAgnesWireFixture = null
            ImageGen.clear(context)
            permissions.setLevel("image_generation", oldLevel)
            repo.removeInstance(account.id)
        }
    }
}
