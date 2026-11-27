// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import ai.tama.diagnostics.DiagnosticReport
import ai.tama.media.AgnesImages
import ai.tama.pet.PetClip
import ai.tama.pet.PetClipVisibleKey
import ai.tama.pricing.ModelCostGuard
import ai.tama.providers.ProviderEndpoints
import ai.tama.router.AutoModelStore
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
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
import com.openminis.app.offload.OffloadPermissionManager
import com.openminis.app.ui.chat.ChatViewModel
import com.openminis.app.ui.chat.ChatViewModelStore
import com.openminis.app.ui.chat.InputAttachment
import com.openminis.app.ui.chat.TEST_REFERENCE_ALLOW_ONCE
import com.openminis.app.ui.chat.addAttachment
import io.github.nanomuse.avatar.ImageGen
import io.github.nanomuse.home.MainChat
import io.github.nanomuse.net.ProviderReach
import io.github.nanomuse.pet.PetCareAction
import io.github.nanomuse.pet.PetStore
import io.github.nanomuse.ui.onboarding.FirstRunSetup
import java.io.File
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.runBlocking
import kotlin.math.ceil
import kotlin.math.floor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Test the real Activity and packaged actor, with a synthetic provider confined to this guest. */
@RunWith(AndroidJUnit4::class)
class PocoEvaluationSmokeInstrumentedTest {
    companion object {
        private fun preDeliveryGuest() = InstrumentationRegistry.getArguments().getString("tama_pre_delivery_smoke") == "true"
        private fun integrationGuest() = InstrumentationRegistry.getArguments().getString("tama_integration_qa") == "true"
        private fun localApi35() = Build.VERSION.SDK_INT == 35 && BuildConfig.VERSION_NAME.endsWith("-poco-qa-local")
        private const val QA_PROMPT = "Conversa local de verificação: FOLHA AZUL."
        private const val QA_FORBIDDEN = "Sonda local: pedido recusado."
        private const val QA_PARTIAL = "Recebi a folha"
        private const val QA_REST = " azul, número "
        private const val QA_END = "37."
        private const val QA_REPLY = QA_PARTIAL + QA_REST + QA_END

        @BeforeClass @JvmStatic fun preflight() {
            requireIsolatedEmulator()
            assertEquals("true", InstrumentationRegistry.getArguments().getString("tama_poco_fenced"))
            assertEquals(!preDeliveryGuest(), BuildConfig.TAMA_POCO_EVALUATION)
            assertEquals(preDeliveryGuest(), BuildConfig.TAMA_HABITAT_CARE_PREVIEW)
        }
    }

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val target = runner.targetContext
    private val app get() = target.applicationContext as MinisApp
    private fun label(id: Int) = target.getString(id)
    private fun text(id: Int) = hasText(label(id))
    private fun icon(id: Int) = hasContentDescription(label(id))
    private fun tab(id: Int) = icon(id) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    private val idlePip get() = SemanticsMatcher.expectValue(PetClipVisibleKey, PetClip.IDLE)

    private fun isDisplayed(matcher: SemanticsMatcher, unmerged: Boolean = false) = runCatching {
        compose.onNode(matcher, useUnmergedTree = unmerged).assertIsDisplayed()
    }.isSuccess

    private fun displayed(matcher: SemanticsMatcher, unmerged: Boolean = false) {
        compose.waitUntil(30_000) { isDisplayed(matcher, unmerged) }
    }

    private fun tap(matcher: SemanticsMatcher, scroll: Boolean = false) {
        val button = compose.onNode(matcher and hasClickAction())
        if (scroll) button.performScrollTo() else displayed(matcher and hasClickAction())
        button.assertIsDisplayed().performClick()
    }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun chatEditor(): SemanticsNodeInteraction {
        // The closed navigation drawer is composed too, including its search TextField.
        // Find one visible editor only while chat and its attachment button are on screen.
        val editors = compose.onAllNodes(hasSetTextAction())
        val activity = compose.activity
        var selected: SemanticsNodeInteraction? = null
        var total = 0
        var visible = 0
        var chat = false
        var attach = false
        var drawer = false
        var focused = false
        try {
            compose.waitUntil(30_000) {
                total = editors.fetchSemanticsNodes().size
                val shown = (0 until total).map { editors[it] }.filter { it.isDisplayed() }
                visible = shown.size
                chat = isDisplayed(tab(R.string.nm_tab_chat) and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
                attach = isDisplayed(hasContentDescription("Attach"))
                drawer = isDisplayed(text(R.string.nm_drawer_main_chat))
                focused = activity.hasWindowFocus()
                selected = shown.singleOrNull()?.takeIf { chat && attach && !drawer && focused }
                selected != null
            }
        } finally {
            Log.i("TamaPocoSmoke", "EDITOR total=$total visible=$visible chat=$chat attach=$attach drawer=$drawer focused=$focused")
        }
        return checkNotNull(selected)
    }

    private fun step(name: String, check: () -> Unit) {
        Log.i("TamaPocoSmoke", "$name START")
        try { check() } catch (failure: Throwable) {
            Log.i("TamaPocoSmoke", "$name FAIL")
            throw failure
        }
        Log.i("TamaPocoSmoke", "$name PASS")
    }

    private fun visibleFrame(name: String, anchor: SemanticsMatcher, unmerged: Boolean = false, screenshot: String? = null) {
        displayed(anchor, unmerged)
        val activity = compose.activity
        val deadline = SystemClock.uptimeMillis() + 12_000
        var result: String
        // Semantics may be ready before the compositor. Inspect only the expected text or actor's
        // region in an actual display screenshot, not an offscreen render or the system bars.
        do {
            result = if (!activity.hasWindowFocus()) {
                "unfocused"
            } else if (!isDisplayed(anchor, unmerged)) {
                "missing_anchor"
            } else {
                val bounds = compose.onNode(anchor, useUnmergedTree = unmerged).fetchSemanticsNode().boundsInWindow
                val (x, y) = compose.runOnUiThread {
                    val decor = activity.window.decorView
                    val screen = IntArray(2).also(decor::getLocationOnScreen)
                    val window = IntArray(2).also(decor::getLocationInWindow)
                    (screen[0] - window[0]) to (screen[1] - window[1])
                }
                val capture = runner.uiAutomation.takeScreenshot()
                val image = if (capture?.config == Bitmap.Config.HARDWARE) {
                    try { capture.copy(Bitmap.Config.ARGB_8888, false) } finally { capture.recycle() }
                } else capture
                if (image == null) {
                    "no_capture"
                } else try {
                    val left = (floor(bounds.left).toInt() + x).coerceIn(0, image.width)
                    val right = (ceil(bounds.right).toInt() + x).coerceIn(0, image.width)
                    val top = (floor(bounds.top).toInt() + y).coerceIn(0, image.height)
                    val bottom = (ceil(bounds.bottom).toInt() + y).coerceIn(0, image.height)
                    val width = right - left
                    val height = bottom - top
                    if (!activity.hasWindowFocus()) "unfocused"
                    else if (width < 8 || height < 8) "small_bounds"
                    else {
                        val contrast = pocoFrameContrast(width, height) { col, row -> image.getPixel(left + col, top + row) }
                        val status = if (contrast.visible) "pass" else "no_contrast"
                        if (contrast.visible && screenshot != null && integrationGuest()) {
                            // Capture the app window only, excluding system surfaces.
                            val x0 = x.coerceIn(0, image.width - 1)
                            val y0 = y.coerceIn(0, image.height - 1)
                            val (rightEdge, bottomEdge) = compose.runOnUiThread {
                                (x + activity.window.decorView.width) to (y + activity.window.decorView.height)
                            }
                            val cropped = Bitmap.createBitmap(image, x0, y0,
                                rightEdge.coerceIn(x0 + 1, image.width) - x0,
                                bottomEdge.coerceIn(y0 + 1, image.height) - y0)
                            try {
                                File(target.cacheDir, "qa-$screenshot.png").outputStream().use {
                                    check(cropped.compress(Bitmap.CompressFormat.PNG, 100, it))
                                }
                            } finally { if (cropped !== image) cropped.recycle() }
                        }
                        "$status ${width}x$height low=${contrast.low} high=${contrast.high}"
                    }
                } finally {
                    image.recycle()
                }
            }
            if (result.startsWith("pass ")) break
            SystemClock.sleep(175)
        } while (SystemClock.uptimeMillis() < deadline)
        Log.i("TamaPocoSmoke", "FRAME $name $result")
        assertTrue("Expected pixels were not visible on the focused display at $name", result.startsWith("pass "))
    }

    private fun smokeEditor(fixture: LocalOpenAiFixture) {
        val providers = app.providerRepository
        val sid = checkNotNull(ChatViewModelStore.activeSessionId)
        val vm = compose.runOnIdle {
            ViewModelProvider(ChatViewModelStore.ownerFor(sid),
                ChatViewModel.factory(sid, app.chatRepository, providers, target.applicationContext, null, null))[ChatViewModel::class.java]
        }
        compose.waitUntil(20_000) { !vm.isStreaming.value && vm.displayedSessionId.value == sid }
        val gate = OffloadPermissionManager
        val previousLevel = gate.getLevel("image_generation")
        val previousAuto = AutoModelStore.enabled(target)
        val instance = ProviderInstance("poco-smoke-editor", "Synthetic editor", ProviderType.openAI,
            ProviderCredential.apiKey, customBaseURL = ProviderEndpoints.AGNES_BASE)
        val originals = listOf(ReferenceEmulatorEvidence.portrait(ReferenceEmulatorEvidence.redShirt),
            ReferenceEmulatorEvidence.portrait(ReferenceEmulatorEvidence.redShirt, wall = android.graphics.Color.GREEN))
        val files = originals.map { bytes ->
            File.createTempFile("smoke-original-", ".png", target.cacheDir).apply { writeBytes(bytes) }
        }
        val caption = "Use a modelo da primeira imagem no cenário da segunda imagem"
        try {
            assertFalse(ModelCostGuard.permits())
            ImageGen.nmAgnesWireFixture = fixture.agnesClient()
            fixture.replyImage(ReferenceEmulatorEvidence.portrait(ReferenceEmulatorEvidence.blueShirt))
            assertTrue(providers.addApiKeyInstanceChecked(instance, "fixture-editor-key"))
            val editor = providers.entriesFor(instance.id).single { it.model.id == AgnesImages.DEFAULT }
            val live = checkNotNull(providers.instance(instance.id))
            val review = checkNotNull(providers.nmBeginAutoReview(AutoModelStore.identity(editor, live)))
            assertTrue(providers.nmSaveAutoReview(review, chat = false, image = true, edits = emptyMap()))
            AutoModelStore.setEnabled(target, true)
            gate.setLevel("image_generation", OffloadPermissionManager.PermissionLevel.ASK_ONCE)
            compose.runOnIdle {
                files.forEach { file ->
                    vm.addAttachment(InputAttachment(fileName = file.name, uri = Uri.fromFile(file),
                        mimeType = "image/png", kind = InputAttachment.Kind.IMAGE))
                }
            }
            displayed(hasText("#1"))
            displayed(hasText("#2"))
            chatEditor().performTextInput(caption)
            tap(hasContentDescription("Send"))
            compose.waitUntil(20_000) { gate.pendingRequest.value?.sessionId == sid }
            val request = checkNotNull(gate.pendingRequest.value)
            step("EDITOR_PENDING") {
                assertEquals(sid, vm.displayedSessionId.value)
                assertTrue(request.oneTimeOnly)
                assertEquals(2, request.referencePreviews.size)
                assertTrue(fixture.imagePosts.isEmpty())
            }
            step("EDITOR_DIALOG") {
                // The container's isDialog marker can be non-drawing; require its actual previews to be visible.
                val preview = compose.activity.getString(R.string.nm_reference_edit_preview)
                for (index in 1..2) {
                    displayed(hasAnyAncestor(isDialog()) and hasContentDescription("$preview #$index"), unmerged = true)
                }
            }
            step("EDITOR_CONFIRM") {
                val allowOnce = hasTestTag(TEST_REFERENCE_ALLOW_ONCE) and hasAnyAncestor(isDialog()) and hasClickAction()
                displayed(allowOnce, unmerged = true)
                assertEquals(request.requestId, gate.pendingRequest.value?.requestId)
                assertTrue(fixture.imagePosts.isEmpty())
                compose.onNode(allowOnce, useUnmergedTree = true).assertIsDisplayed().performTouchInput { click(center) }
            }
            compose.waitUntil(25_000) {
                vm.nmImageDiagnostic.value?.dispatch == DiagnosticReport.ImageDispatch.IMAGE_SAVED && !vm.isStreaming.value
            }
            compose.waitUntil(10_000) {
                val screenshot = runner.uiAutomation.takeScreenshot() ?: return@waitUntil false
                try { ReferenceEmulatorEvidence.visibleColor(screenshot, ReferenceEmulatorEvidence.blueShirt) }
                finally { screenshot.recycle() }
            }
            val posted = fixture.imagePosts.single().body
            assertEquals(caption, posted.getString("prompt"))
            val sent = posted.getJSONArray("image")
            assertEquals(2, sent.length())
            files.zip(originals).forEachIndexed { index, (file, original) ->
                assertArrayEquals(original, java.util.Base64.getDecoder().decode(sent.getString(index).substringAfter(',')))
                assertArrayEquals(original, file.readBytes())
            }
        } finally {
            compose.runOnIdle { if (vm.isStreaming.value) vm.cancelStream() }
            gate.clearSessionGrants(sid)
            gate.setLevel("image_generation", previousLevel)
            AutoModelStore.setEnabled(target, previousAuto)
            ImageGen.nmAgnesWireFixture = null
            providers.removeInstance(instance.id)
            files.forEach(File::delete)
        }
    }

    @Test fun openChatProfileAvatarSettingsAndHabitat() {
        assertEquals("ai.tama.assistant.tamav2test", target.packageName)
        step("WELCOME") {
            compose.waitUntil(60_000) { app.subsystemsReady() && app.providerRepositoryOrNull?.configLoaded?.value == true }
            assertTrue(app.providerRepository.config.value.instances.isEmpty())
            assertFalse(FirstRunSetup.isDone(target))
            visibleFrame("WELCOME", text(R.string.nm_setup_title))
        }
        // The no-signing preflight includes Pip but doesn't claim the signed edition's RPC policy.
        if (!preDeliveryGuest()) step("DEBUG_RPC_OFF") {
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
                // Let the actual setup state settle after publishing the local model. On a
                // fresh guest, skip the Hands permissions, never enable them.
                val chat = tab(R.string.nm_tab_chat)
                val hands = text(R.string.nm_welcome_hands_title)
                val start = text(R.string.nm_setup_start) and hasClickAction()
                compose.waitUntil(30_000) { isDisplayed(chat) || isDisplayed(hands) || isDisplayed(start) }
                if (!isDisplayed(chat)) {
                    if (isDisplayed(hands)) tap(text(R.string.nm_welcome_skip))
                    tap(start)
                }
                displayed(chat)
                compose.onNode(chat).assertIsSelected()
            }
            step("CHAT") {
                val editor = chatEditor()
                assertEquals(fixture.baseUrl + "/v1", providers.config.value.instances.single().customBaseURL)
                assertEquals("", providers.usableApiKey(instance))
                // Permit only the keyless synthetic send in the loopback-fenced Android guest.
                ModelCostGuard.setAllowedForCurrentProcess(true)
                try {
                    editor.assertIsDisplayed().performTextInput(LocalOpenAiFixture.PROMPT)
                    tap(hasContentDescription("Send"))
                    visibleFrame("CHAT", hasText(LocalOpenAiFixture.REPLY))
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
                    val posts = synchronized(fixture.posts) { fixture.posts.size }
                    val errors = synchronized(fixture.errors) { fixture.errors.size }
                    Log.i("TamaPocoSmoke", "LOCAL_CHAT posts=$posts errors=$errors")
                }
            }
            // Preserve the historical .8 smoke receipt; the new suite opts into the editor.
            if (preDeliveryGuest() || InstrumentationRegistry.getArguments().getString("tama_editor_smoke") == "true") {
                step("EDITOR_TWO_REFERENCES") { smokeEditor(fixture) }
            }
            // Switching tabs clears keyboard focus before checking profile and drawer buttons.
            step("HOME_TABS") {
                for ((tabId, body) in listOf(
                    R.string.nm_tab_feed to R.string.nm_feed_intro_title,
                    R.string.nm_tab_ideas to R.string.nm_ideas_title,
                    R.string.nm_tab_goals to R.string.nm_goals_title,
                    R.string.nm_tab_library to R.string.nm_library_artifacts,
                )) {
                    tap(tab(tabId))
                    displayed(text(body))
                    compose.onNode(tab(tabId)).assertIsSelected()
                }
                tap(tab(R.string.nm_tab_chat))
                compose.onNode(tab(R.string.nm_tab_chat)).assertIsSelected()
            }
            step("PROFILE_AND_AVATAR") {
                tap(icon(R.string.nm_avatar_content_description))
                visibleFrame("PROFILE", text(R.string.nm_profile_online))
                tap(icon(R.string.nm_profile_edit))
                tap(text(R.string.nm_profile_avatar_studio))
                visibleFrame("AVATAR", text(R.string.nm_avatar_title))
                back()
                displayed(text(R.string.nm_profile_online))
                back()
                displayed(icon(R.string.nm_tab_chat))
            }
            step("SETTINGS") {
                tap(icon(R.string.nm_open_drawer))
                tap(icon(R.string.nm_drawer_settings))
                visibleFrame("SETTINGS", text(R.string.settings_title))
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
                visibleFrame("HABITAT_PIP", idlePip, unmerged = true)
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
                visibleFrame("HABITAT_FEED", idlePip, unmerged = true, screenshot = "habitat")
                back()
                displayed(icon(R.string.nm_tab_chat))
            }
            if (integrationGuest()) step("CHAT_STREAM_STORE") { streamAndStore(fixture) }
        }
    }

    private val receipt get() = target.getSharedPreferences("tama-integration-restart", Context.MODE_PRIVATE)

    private fun streamAndStore(fixture: LocalOpenAiFixture) {
        val focusedChat = checkNotNull(MainChat.persisted(target))
        assertEquals(focusedChat, ChatViewModelStore.activeSessionId)
        assertFalse(ModelCostGuard.permits())
        val gate = CountDownLatch(1)
        fun isTurn(post: org.json.JSONObject): Boolean {
            val messages = post.optJSONArray("messages") ?: return false
            val latest = (0 until messages.length()).mapNotNull { messages.optJSONObject(it) }
                .lastOrNull { it.optString("role") == "user" }
            return post.optBoolean("stream") && latest?.optString("content") == QA_PROMPT
        }
        fixture.chatScript = { post ->
            if (isTurn(post)) LocalOpenAiFixture.ChatReply.PacedText(listOf(QA_PARTIAL, QA_REST, QA_END), gate) else null
        }
        ModelCostGuard.setAllowedForCurrentProcess(true)
        try {
            chatEditor().performTextInput(QA_PROMPT)
            tap(hasContentDescription("Send"))
            try {
                displayed(hasText(QA_PARTIAL))
                Log.i("TamaPocoSmoke", "LOOPBACK_STREAM_PARTIAL PASS")
            } finally { gate.countDown() }
            visibleFrame("CHAT_STREAM_STORE", hasText(QA_REPLY), screenshot = "stream")
            compose.waitUntil(10_000) { runBlocking {
                app.chatRepository.loadMessages(focusedChat).count {
                    it.role == "assistant" && it.errorInfo == null && QA_REPLY in it.partsJson
                } == 1
            } }
            val posts = synchronized(fixture.posts) { fixture.posts.filter(::isTurn) }
            assertEquals(1, posts.size)
            assertEquals(LocalOpenAiFixture.MODEL_ID, posts.single().optString("model"))
            val history = posts.single().getJSONArray("messages")
            assertTrue((0 until history.length()).any { index ->
                val message = history.getJSONObject(index)
                message.optString("role") == "assistant" && message.optString("content") == LocalOpenAiFixture.REPLY
            })
            assertTrue(fixture.errors.isEmpty())
            val priorReplyCount = if (localApi35()) rejectNewTurnInMainActivity(fixture, focusedChat) else null
            val pet = PetStore.state.value
            assertTrue(receipt.edit().putInt("writer_pid", Process.myPid()).putString("session", focusedChat)
                .putLong("xp", pet.progress.xp).putInt("care_count", pet.memory.careCount).apply {
                    if (priorReplyCount != null) putInt("assistant_rows_before_403", priorReplyCount)
                }.commit())
        } finally {
            gate.countDown()
            ModelCostGuard.setAllowedForCurrentProcess(false)
            fixture.chatScript = null
        }
    }

    private fun rejectNewTurnInMainActivity(fixture: LocalOpenAiFixture, session: String): Int {
        val vm = compose.runOnIdle {
            ViewModelProvider(ChatViewModelStore.ownerFor(session), ChatViewModel.factory(
                session, app.chatRepository, app.providerRepository, target.applicationContext, null, null,
            ))[ChatViewModel::class.java]
        }
        compose.waitUntil(20_000) { !vm.isStreaming.value && vm.displayedSessionId.value == session }
        val old = runBlocking { app.chatRepository.loadMessages(session) }.filter { it.role == "assistant" }
        assertEquals(1, old.count { QA_REPLY in it.partsJson })
        fixture.failPrompt(QA_FORBIDDEN, 403)
        chatEditor().performTextInput(QA_FORBIDDEN)
        tap(hasContentDescription("Send"))
        displayed(hasTestTag("provider-error-card"))
        compose.waitUntil(20_000) { !vm.isStreaming.value }
        val reach = checkNotNull(ProviderReach.classify(checkNotNull(vm.messages.value.last { it.role == "assistant" }.error)))
        assertEquals(403, reach.httpStatus)
        assertEquals(LocalOpenAiFixture.MODEL_ID, reach.modelId)
        val requests = synchronized(fixture.posts) { fixture.posts.filter { LocalOpenAiFixture.matchesPrompt(it, QA_FORBIDDEN) } }
        assertEquals(1, requests.size)
        assertEquals(LocalOpenAiFixture.MODEL_ID, requests.single().optString("model"))
        val loaded = runBlocking { app.chatRepository.loadMessages(session) }
        assertEquals(old, loaded.filter { it.role == "assistant" })
        assertEquals(1, loaded.count { it.role == "user" && QA_FORBIDDEN in it.partsJson })
        assertTrue(fixture.errors.isEmpty())
        Log.i("TamaPocoSmoke", "LOOPBACK_403_PREVIOUS_REPLY_UNCHANGED PASS")
        return old.size
    }

    @Test fun integrationReopensThePersistedStreamAndCareAfterProcessStop() {
        assumeTrue("Only run the restart probe after the QA smoke", integrationGuest())
        val session = checkNotNull(receipt.getString("session", null))
        val oldPid = receipt.getInt("writer_pid", 0)
        assertTrue(oldPid > 0)
        assertNotEquals(oldPid, Process.myPid())
        compose.waitUntil(45_000) { app.subsystemsReady() && app.providerRepositoryOrNull?.configLoaded?.value == true }
        assertEquals(session, MainChat.persisted(target))
        assertFalse(ModelCostGuard.permits())
        val messages = runBlocking { app.chatRepository.loadMessages(session) }
        assertEquals(1, messages.count { it.role == "user" && QA_PROMPT in it.partsJson })
        assertEquals(1, messages.count { it.role == "assistant" && it.errorInfo == null && QA_REPLY in it.partsJson })
        if (localApi35()) {
            val assistants = messages.filter { it.role == "assistant" }
            assertEquals(receipt.getInt("assistant_rows_before_403", -1), assistants.size)
            assertEquals(1, assistants.count { QA_REPLY in it.partsJson })
            assertTrue(assistants.none { it.errorInfo != null })
            assertEquals(1, messages.count { it.role == "user" && QA_FORBIDDEN in it.partsJson })
        }
        visibleFrame("REOPENED", hasText(QA_REPLY), screenshot = "reopened")
        if (localApi35()) {
            assertFalse(isDisplayed(hasTestTag("provider-error-card")))
            Log.i("TamaPocoSmoke", "REOPENED_403_WITHOUT_PHANTOM_REPLY PASS")
        }
        PetStore.load(target)
        assertEquals(receipt.getLong("xp", -1L), PetStore.state.value.progress.xp)
        assertEquals(receipt.getInt("care_count", -1), PetStore.state.value.memory.careCount)
        assertEquals(PetCareAction.FEED, PetStore.state.value.memory.lastCare)
    }
}
