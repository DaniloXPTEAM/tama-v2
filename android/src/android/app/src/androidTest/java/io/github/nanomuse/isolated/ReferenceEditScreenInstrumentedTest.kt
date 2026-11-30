package io.github.nanomuse.isolated

import ai.tama.diagnostics.DiagnosticReport
import ai.tama.media.AgnesImages
import ai.tama.media.AgnesImageConsent
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.BitmapFactory
import java.util.Base64
import ai.tama.media.AndroidMediaImageServices
import ai.tama.media.MediaImageServices
import ai.tama.media.MediaPicture
import ai.tama.media.ReferenceImageEditor
import ai.tama.pricing.ModelCostGuard
import ai.tama.providers.ProviderEndpoints
import ai.tama.router.AutoModelRuntime
import ai.tama.router.AutoModelStore
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.BuildConfig
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.data.db.compositeEntryKey
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.data.storage.MediaStore
import com.openminis.app.offload.OffloadPermissionManager
import com.openminis.app.share.PendingShare
import com.openminis.app.share.ShareCoordinator
import com.openminis.app.share.SharedShareStore
import com.openminis.app.ui.chat.ChatScreen
import com.openminis.app.ui.chat.ChatViewModel
import com.openminis.app.ui.chat.ChatViewModelStore
import com.openminis.app.ui.chat.FlatChatItem
import com.openminis.app.ui.chat.InputAttachment
import com.openminis.app.ui.chat.addAttachment
import com.openminis.app.ui.chat.buildFlatChatItems
import com.openminis.app.ui.chat.clearAttachments
import com.openminis.app.ui.chat.resolveMdMediaFile
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.avatar.ImageGen
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Mount the production ChatScreen and composer, using its own session VM, Room, dialog and Coil. */
@RunWith(AndroidJUnit4::class)
class ReferenceEditScreenInstrumentedTest {
    companion object {
        @BeforeClass @JvmStatic fun isolate() {
            requireIsolatedEmulator()
            assertEquals("ai.tama.assistant.tamav2test", BuildConfig.APPLICATION_ID)
        }
    }

    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun reportedShareUsesTheRealAgnesClientAndReopensTheResult() {
        val evidence = ReferenceEmulatorEvidence(context)
        val app = context.applicationContext as MinisApp
        compose.waitUntil(45_000) { app.subsystemsReady() && app.providerRepositoryOrNull?.configLoaded?.value == true }
        val providers = checkNotNull(app.providerRepositoryOrNull)
        val chats = checkNotNull(app.chatRepositoryOrNull)
        assertTrue("Only test-owned accounts are allowed", providers.config.value.instances.isEmpty())
        assertFalse(ModelCostGuard.permits())
        assertFalse(AutoModelStore.allowUnverifiedAutomaticCost(context))
        val previousMode = AutoModelStore.enabled(context)
        val permission = OffloadPermissionManager
        val previousLevel = permission.getLevel("image_generation")
        val original = ReferenceEmulatorEvidence.portrait(ReferenceEmulatorEvidence.redShirt)
        val edited = ReferenceEmulatorEvidence.portrait(ReferenceEmulatorEvidence.blueShirt)
        val pickerFiles = File(context.cacheDir, "shared").apply { check(isDirectory || mkdirs()) }
        val photo = File.createTempFile("synthetic-portrait-", ".png", pickerFiles).apply { writeBytes(original) }
        val photoUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photo)
        val queueScene = File.createTempFile("synthetic-second-", ".png", pickerFiles).apply { writeBytes(edited) }
        val settingCaption = "use a mesma modelo com a mesma roupa em outro ambiente"
        val wardrobeCaption = "mantenha a mesma modelo use só a roupa  para saia branca e top"
        val poseCaption = "mantenha a mesma modelo e faca ela em pé de saia branca e top"
        val readCaption = "Leia o texto desta foto"
        var pickerLaunches = 0
        val pickerOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                    input: I, options: ActivityOptionsCompat?) {
                    check(contract is ActivityResultContracts.PickMultipleVisualMedia)
                    pickerLaunches++
                    // Stand in for the system chooser only. The real contract parses the URI,
                    // and the real ChatScreen callback attaches it via ContentResolver.
                    Handler(Looper.getMainLooper()).post {
                        check(dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(photoUri)))
                    }
                }
            }
        }
        val caption = "recria a imagem com a modelo em pé e usando biquíni"
        val stopCaption = "Troque a roupa por um casaco verde."
        val queueCaption = "Coloque a modelo da primeira foto no cenário da segunda foto."
        val heldBeforeSend = AtomicBoolean(false)
        val editor = ProviderInstance(UUID.randomUUID().toString(), "Agnes fixture", ProviderType.openAI,
            ProviderCredential.apiKey, customBaseURL = ProviderEndpoints.AGNES_BASE)
        var shown by mutableStateOf(true)
        var sessionId: String? = null
        try {
            LocalOpenAiFixture().use { server ->
                server.replyImage(edited)
                ImageGen.nmAgnesWireFixture = server.agnesClient()
                val text = ProviderInstance(UUID.randomUUID().toString(), "Text fixture", ProviderType.openAI,
                    ProviderCredential.apiKey, customBaseURL = server.baseUrl + "/v1")
                try {
                    assertTrue(providers.addApiKeyInstanceChecked(text, "fixture-text-key"))
                    assertTrue(providers.addApiKeyInstanceChecked(editor, "fixture-editor-key"))
                    assertTrue(providers.setTamaImportFreeOnly(editor.id, true))
                    assertTrue(providers.tamaFreeChatOnly(checkNotNull(providers.instance(editor.id))))
                    fun registerTextModel(model: LLMModel): ModelEntry {
                        val draft = ModelEntry(text.id, model)
                        providers.addEntry(draft)
                        // Room publishes a composite entry ID, not the draft's random UUID.
                        // Prove that the same review API used by Settings rejects the draft.
                        val live = checkNotNull(providers.instance(text.id))
                        assertNull(providers.nmBeginAutoReview(AutoModelStore.identity(draft, live)))
                        return providers.entriesFor(text.id).single { it.model.id == model.id }.also {
                            assertEquals(compositeEntryKey(live.id, model.id), it.id)
                            assertNotEquals(draft.id, it.id)
                        }
                    }
                    fun saveReview(entry: ModelEntry, chat: Boolean, image: Boolean) {
                        val instance = checkNotNull(providers.instance(entry.providerInstanceId))
                        val identity = AutoModelStore.identity(entry, instance)
                        val review = checkNotNull(providers.nmBeginAutoReview(identity))
                        assertTrue(providers.nmSaveAutoReview(review, chat, image, emptyMap()))
                        val saved = checkNotNull(providers.nmBeginAutoReview(identity))
                        assertEquals(chat, saved.chatApproved)
                        assertEquals(image, saved.imageApproved)
                    }
                    val laguna = registerTextModel(LLMModel("poolside/laguna-xs-2.1", "Laguna XS 2.1", "fixture",
                        inputModalities = listOf("text"), outputModalities = listOf("text")))
                    saveReview(laguna, chat = true, image = false)
                    val compatible = providers.entriesFor(editor.id).single { it.model.id == AgnesImages.DEFAULT }
                    saveReview(compatible, chat = false, image = true)
                    AutoModelStore.setEnabled(context, true)
                    permission.setLevel("image_generation", OffloadPermissionManager.PermissionLevel.ASK_ONCE)
                    val sid = runBlocking {
                        chats.createSession(laguna.model.id, title = "Synthetic reference", memoryEnabled = false).also {
                            chats.updateSessionBinding(it.id, """{"type":"entry","entryId":"${laguna.id}"}""", laguna.model.id)
                        }.id
                    }
                    sessionId = sid
                    // Only the Stop control parks the editor, before its transport boundary.
                    val stopServices = object : MediaImageServices by AndroidMediaImageServices(context) {
                        override suspend fun scopedAgnes(endpoint: ImageGen.Endpoint, references: List<ByteArray>,
                            prompt: String, size: String, consent: AgnesImageConsent, beforeRequest: (() -> Unit)?): MediaPicture {
                            assertEquals(stopCaption, prompt)
                            heldBeforeSend.set(true)
                            awaitCancellation()
                        }
                    }
                    fun model() = ViewModelProvider(ChatViewModelStore.ownerFor(sid),
                        ChatViewModel.factory(sid, chats, providers, context.applicationContext, null, null))[ChatViewModel::class.java]
                    val vm = compose.runOnUiThread { model() }
                    compose.setContent {
                        MinisTheme {
                            CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickerOwner) {
                                if (shown) ChatScreen(sid, chats, providers, onBack = { shown = false })
                            }
                        }
                    }
                    fun sharePhoto(draft: ChatViewModel) {
                        // Begin where MainActivity hands a staged share to the real ChatScreen.
                        // This never opens the OS chooser or imports user data.
                        val staged = File.createTempFile("synthetic-share-", ".png", SharedShareStore.sharedFileDirectory(context))
                            .apply { writeBytes(original) }
                        compose.runOnIdle {
                            SharedShareStore.savePendingShare(context, PendingShare(
                                listOf(PendingShare.Item(PendingShare.Item.Kind.ATTACHMENT, staged.name)),
                                System.currentTimeMillis(),
                            ))
                            ShareCoordinator.processPendingShare(context)
                        }
                        // Wait for ChatScreen to also clean the staging file before testing the copy.
                        compose.waitUntil(10_000) {
                            draft.hasInjectedShareContent.value && draft.attachments.value.size == 1 && !staged.exists()
                        }
                        assertTrue(draft.attachments.value.single().isImage)
                        assertArrayEquals(original, File(checkNotNull(draft.attachments.value.single().uri.path)).readBytes())
                        assertNull(permission.pendingRequest.value)
                        assertEquals(0, server.posts.size)
                    }
                    var lastSubmit = 0L
                    fun submit(draft: ChatViewModel, prompt: String) {
                        // ChatScreen ignores late IME commits for 300 ms after Send.
                        compose.waitUntil(3_000) { SystemClock.elapsedRealtime() - lastSubmit >= 350 }
                        compose.onNode(hasSetTextAction()).performTextInput(prompt)
                        compose.runOnIdle { assertEquals(prompt, draft.inputText.value) }
                        compose.onNodeWithContentDescription("Send").assertIsDisplayed().performClick()
                        lastSubmit = SystemClock.elapsedRealtime()
                    }
                    fun sendFromPicker(prompt: String) {
                        // Supply only the synthetic picker result; text and Send still use the real composer.
                        compose.runOnIdle { vm.addAttachment(InputAttachment(fileName = "synthetic.png", uri = Uri.fromFile(photo),
                            mimeType = "image/png", kind = InputAttachment.Kind.IMAGE)) }
                        submit(vm, prompt)
                    }
                    fun pickPhoto(draft: ChatViewModel) {
                        val before = compose.runOnIdle {
                            assertTrue(draft.attachments.value.isEmpty())
                            pickerLaunches
                        }
                        compose.onNodeWithContentDescription("Attach").assertIsDisplayed().performClick()
                        compose.onNodeWithText(context.getString(R.string.chat_attach_choose_photos_videos)).assertIsDisplayed().performClick()
                        compose.waitUntil(8_000) { draft.attachments.value.size == 1 }
                        compose.runOnIdle {
                            assertEquals(before + 1, pickerLaunches)
                            val attachment = draft.attachments.value.single()
                            assertEquals(photoUri, attachment.uri)
                            assertEquals("image/png", attachment.mimeType)
                            assertTrue(attachment.isImage)
                        }
                    }
                    fun waitPermission() = run {
                        compose.waitUntil(20_000) { permission.pendingRequest.value?.sessionId == sid }
                        checkNotNull(permission.pendingRequest.value)
                    }
                    fun allowOnce() = compose.onNodeWithText(context.getString(R.string.offload_perm_allow_once)).performClick()
                    fun assertStudioPost(post: LocalOpenAiFixture.ImagePost, prompt: String, expectedReference: ByteArray = original) {
                        assertEquals("Bearer fixture-editor-key", post.authorization)
                        assertEquals(prompt, post.body.getString("prompt"))
                        assertEquals("agnes-image-2.1-flash", post.body.getString("model"))
                        assertEquals(1, post.body.getInt("n"))
                        val extra = post.body.getJSONObject("extra_body")
                        assertEquals(setOf("response_format"), extra.keys().asSequence().toSet())
                        assertEquals("url", extra.getString("response_format"))
                        val references = post.body.getJSONArray("image")
                        assertEquals(1, references.length())
                        val reference = references.getString(0)
                        assertTrue(reference.startsWith("data:image/png;base64,"))
                        assertArrayEquals(expectedReference, Base64.getDecoder().decode(reference.substringAfter(',')))
                    }
                    fun editedPixelsVisible(color: Int = ReferenceEmulatorEvidence.blueShirt): Boolean {
                        // A fixture-only colour in the production chat proves actual pixels, not only Markdown.
                        val image = instrumentation.uiAutomation.takeScreenshot() ?: return false
                        return try { ReferenceEmulatorEvidence.visibleColor(image, color) }
                        finally { image.recycle() }
                    }
                    fun captureEdited(name: String, color: Int = ReferenceEmulatorEvidence.blueShirt) {
                        compose.waitUntil(20_000) { editedPixelsVisible(color) }
                        evidence.screen(compose, name)
                    }
                    evidence.step("OPEN_AUTO") {
                        val label = context.getString(R.string.nm_router_request_profile_chip,
                            context.getString(R.string.nm_router_profile_auto))
                        compose.onNodeWithText(label).assertIsDisplayed()
                        assertNull(vm.nmProfileOverride.value)
                        assertTrue(AutoModelStore.enabled(context))
                        evidence.screen(compose, "reference-auto")
                    }
                    val first = evidence.step("SHARE_CAPTION_AND_APPROVAL") {
                        sharePhoto(vm)
                        assertEquals(0, server.imagePosts.size)
                        submit(vm, "$caption\n")
                        val request = waitPermission()
                        assertFalse(vm.hasInjectedShareContent.value)
                        assertTrue(request.oneTimeOnly)
                        assertTrue(request.toolTitle.contains(context.getString(R.string.nm_reference_edit_title)))
                        assertTrue(request.toolTitle.contains(AgnesImages.DEFAULT))
                        assertTrue(request.toolTitle.contains(editor.label))
                        assertTrue(request.toolTitle.contains(context.getString(R.string.nm_agnes_reference_send_once, "1024x1024")))
                        assertEquals(0, server.imagePosts.size)
                        assertEquals(0, server.posts.size)
                        compose.onNodeWithText(request.toolTitle).assertIsDisplayed()
                        evidence.capture("reference-approval", checkNotNull(instrumentation.uiAutomation.takeScreenshot()))
                        request
                    }
                    evidence.step("ONE_EDIT_RENDERED") {
                        allowOnce()
                        compose.waitUntil(20_000) { !vm.isStreaming.value && vm.nmImageDiagnostic.value?.dispatch == DiagnosticReport.ImageDispatch.IMAGE_SAVED }
                        val attempt = checkNotNull(vm.nmImageDiagnostic.value)
                        assertEquals(DiagnosticReport.ImageLane.REFERENCE_EDIT, attempt.lane)
                        assertEquals(DiagnosticReport.ImageRoute.AUTOMATIC_AGNES_EDIT, attempt.route)
                        assertEquals(DiagnosticReport.LastProfile.NOT_USED, attempt.effectiveProfile)
                        assertEquals(DiagnosticReport.ImageApproval.GRANTED_ONCE, attempt.approval)
                        val eligibility = checkNotNull(vm.nmImageEligibility.value)
                        assertEquals(setOf(DiagnosticReport.Requirement.REFERENCE_EDIT), eligibility.report.required)
                        val chosen = eligibility.report.rows.single { it.slot == eligibility.report.selectedSlot }
                        assertEquals(DiagnosticReport.EligibilityGate.SELECTED, chosen.gate)
                        assertEquals(DiagnosticReport.PriceEvidence.UNKNOWN, chosen.price)
                        assertTrue(chosen.approved && chosen.missing.isEmpty())
                        assertEquals("${AgnesImages.DEFAULT} (${editor.label})", eligibility.labels.toMap()[chosen.slot])
                        assertStudioPost(server.imagePosts.single(), caption)
                        assertEquals(1, server.requests.count { it == "POST /v1/images/generations" })
                        assertEquals(0, server.posts.size)
                        captureEdited("reference-result")
                    }
                    evidence.step("FIFO_STOP_AND_DENIAL") {
                        compose.runOnIdle { vm.nmReferenceEditorFixture = ReferenceImageEditor(context, images = stopServices) }
                        sendFromPicker(stopCaption)
                        val stopped = waitPermission()
                        assertTrue(stopped.oneTimeOnly)
                        assertNotEquals(first.requestId, stopped.requestId)
                        allowOnce()
                        compose.waitUntil(15_000) { heldBeforeSend.get() && permission.pendingRequest.value == null }
                        sharePhoto(vm)
                        compose.runOnIdle { vm.addAttachment(InputAttachment(fileName = "scene.png", uri = Uri.fromFile(queueScene),
                            mimeType = "image/png", kind = InputAttachment.Kind.IMAGE)) }
                        submit(vm, "$queueCaption\n")
                        val queued = vm.promptQueue.value.single()
                        assertEquals(queueCaption, queued.text)
                        assertEquals(queueCaption, queued.referenceEdit?.prompt)
                        assertEquals(2, queued.referenceEdit?.minimumReferences)
                        assertEquals(Uri.fromFile(queueScene), queued.attachments[1].uri)
                        assertFalse(vm.hasInjectedShareContent.value)
                        compose.onNodeWithContentDescription("Stop").assertIsDisplayed().performClick()
                        val next = waitPermission()
                        assertTrue(next.oneTimeOnly)
                        assertEquals(2, next.referencePreviews.size)
                        assertNotEquals(stopped.requestId, next.requestId)
                        assertEquals(queueCaption, vm.messages.value.last { it.isLocalReferenceEdit }.content)
                        assertTrue(vm.promptQueue.value.isEmpty())
                        compose.onNodeWithText(context.getString(R.string.offload_perm_deny_session)).performClick()
                        compose.waitUntil(20_000) { !vm.isStreaming.value && permission.pendingRequest.value == null }
                        assertEquals(1, server.imagePosts.size)
                        assertEquals(0, server.posts.size)
                    }
                    compose.runOnIdle { shown = false }
                    val reopened = compose.runOnIdle {
                        ChatViewModelStore.release(sid)
                        model().also { shown = true }
                    }
                    val (rows, saved, url) = evidence.step("REOPEN_ORIGINAL_AND_SAVED_BYTES") {
                        compose.waitUntil(20_000) { reopened.messages.value.count { it.isLocalReferenceEdit } == 3 }
                        val rows = reopened.messages.value
                        val originals = rows.filter { it.isLocalReferenceEdit }
                        assertEquals(listOf(caption, stopCaption, queueCaption), originals.map { it.content })
                        originals.forEach { row ->
                            val expected = if (row.content == queueCaption) listOf(original, edited) else listOf(original)
                            assertEquals(expected.size, row.imageUris.size)
                            expected.forEachIndexed { i, bytes ->
                                assertArrayEquals(bytes, File(checkNotNull(row.imageUris[i].path)).readBytes())
                            }
                        }
                        assertArrayEquals(original, photo.readBytes())
                        val saved = rows.single { it.role == "assistant" && it.content.startsWith("![](") }
                        val url = saved.content.substringAfter("![](").substringBefore(')')
                        val file = checkNotNull(resolveMdMediaFile(context, url, sid))
                        val rendered = checkNotNull(BitmapFactory.decodeFile(file.path))
                        val expected = BitmapFactory.decodeByteArray(edited, 0, edited.size)
                        try { assertTrue(rendered.sameAs(expected)) }
                        finally { rendered.recycle(); expected.recycle() }
                        compose.runOnIdle {
                            assertFalse(reopened.canResume.value)
                            reopened.resume()
                            reopened.retryLast()
                            assertNull(reopened.editMessage(originals.last().id))
                            reopened.retryFromMessage(originals.last().id)
                            assertFalse(reopened.isStreaming.value)
                        }
                        Triple(rows, saved, url)
                    }
                    evidence.step("REOPEN_RESULT_RENDERED") {
                        // ChatScreen flattens messages into UI rows, reverses them and adds extra rows.
                        // Locate the persisted image's stable lazy-item key, not its DB list index.
                        val imageRow = buildFlatChatItems(rows, showSteps = false).single { item ->
                            when (item) {
                                is FlatChatItem.AssistantMarkdownBlock -> item.messageId == saved.id && url in item.rawText
                                is FlatChatItem.AssistantLegacyContent -> item.messageId == saved.id && url in item.content
                                else -> false
                            }
                        }
                        val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.IndexForKey))
                        compose.waitUntil(20_000) {
                            list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey](imageRow.key) >= 0
                        }
                        list.performScrollToKey(imageRow.key)
                        try {
                            compose.waitUntil(4_000) { editedPixelsVisible() }
                        } catch (_: ComposeTimeoutException) {
                            // Keep the original observation, then check with touch input. A lazy-list
                            // jump can land the row under the chat chrome or race a first-layout pin.
                            evidence.screen(compose, "reference-reopen-probe")
                            for (towardOlder in listOf(true, false)) {
                                repeat(5) {
                                    if (!editedPixelsVisible()) list.performTouchInput {
                                        if (towardOlder) swipeDown(startY = height * .32f, endY = height * .65f, durationMillis = 650L)
                                        else swipeUp(startY = height * .65f, endY = height * .32f, durationMillis = 650L)
                                    }
                                }
                            }
                        }
                        captureEdited("reference-reopened")
                        assertEquals(1, server.imagePosts.size)
                        assertEquals(0, server.posts.size)
                        assertTrue(AutoModelStore.enabled(context))
                        assertFalse(ModelCostGuard.permits())
                        assertFalse(AutoModelStore.allowUnverifiedAutomaticCost(context))
                    }
                    evidence.step("MIXED_ATTACHMENTS_STAY_IN_DRAFT") {
                        sharePhoto(reopened)
                        compose.runOnIdle { reopened.addAttachment(InputAttachment(fileName = "not-an-image.txt", uri = Uri.fromFile(photo),
                            mimeType = "text/plain", kind = InputAttachment.Kind.DOCUMENT)) }
                        submit(reopened, caption)
                        compose.runOnIdle {
                            assertEquals(caption, reopened.inputText.value)
                            assertEquals(2, reopened.attachments.value.size)
                            assertFalse(reopened.isStreaming.value)
                            assertEquals(3, reopened.messages.value.count { it.isLocalReferenceEdit })
                            assertNull(permission.pendingRequest.value)
                            assertEquals(0, server.posts.size)
                            reopened.setInputText("")
                            reopened.clearAttachments()
                            reopened.clearShareInjectedFlag()
                        }
                    }
                    evidence.step("MISSING_NEW_ATTACHMENT_NO_UPLOAD") {
                        val missing = "Mude a roupa da foto anexada para um casaco verde."
                        submit(reopened, missing)
                        compose.runOnIdle {
                            assertEquals(1, server.imagePosts.size)
                            assertEquals(0, server.posts.size)
                            assertEquals(missing, reopened.inputText.value)
                            assertFalse(reopened.isStreaming.value)
                            reopened.setInputText("")
                        }
                    }
                    evidence.step("DESCRIPTION_STAYS_IN_VISION") {
                        // Two proven native-vision entries, but different gates for this same attempt.
                        val needsReview = registerTextModel(LLMModel("fixture-vision-no-consent", "Needs review", "fixture",
                            inputModalities = listOf("text", "image"), outputModalities = listOf("text")))
                        val paymentRefused = registerTextModel(LLMModel("fixture-vision-payment-refused", "Payment refused", "fixture",
                            inputModalities = listOf("text", "image"), outputModalities = listOf("text")))
                        saveReview(needsReview, chat = false, image = true)
                        saveReview(paymentRefused, chat = true, image = false)
                        val live = checkNotNull(providers.instance(text.id))
                        // Set only the local fact a simulated payment refusal would record. No request is sent.
                        providers.tamaRecordPaymentRefusal(live.id, paymentRefused.model.id, AutoModelRuntime.accountVersion(live.id))
                        assertTrue(providers.tamaPaymentRefused(live.id, paymentRefused.model.id))
                        sharePhoto(reopened)
                        submit(reopened, "Descreva a foto")
                        compose.waitUntil(20_000) {
                            !reopened.isStreaming.value && reopened.nmImageDiagnostic.value?.lane == DiagnosticReport.ImageLane.AUTOMATIC_VISION
                        }
                        assertEquals(DiagnosticReport.ImageDispatch.NOT_SENT, reopened.nmImageDiagnostic.value?.dispatch)
                        val eligibility = checkNotNull(reopened.nmImageEligibility.value)
                        val labels = eligibility.labels.toMap()
                        assertEquals(setOf(DiagnosticReport.Requirement.CHAT, DiagnosticReport.Requirement.VISION), eligibility.report.required)
                        assertNull(eligibility.report.selectedSlot)
                        assertFalse(labels.values.any { it.startsWith("agnes-image-") })
                        fun row(model: ModelEntry) = eligibility.report.rows.single { labels[it.slot] == "${model.model.id} (${text.label})" }
                        val noConsent = row(needsReview)
                        assertEquals(DiagnosticReport.EligibilityGate.NOT_APPROVED, noConsent.gate)
                        assertFalse(noConsent.approved)
                        val payment = row(paymentRefused)
                        // Only a fixed enum enters the test evidence, not the row's local label.
                        evidence.step("VISION_GATE_${payment.gate.name}") {
                            assertEquals(DiagnosticReport.EligibilityGate.PAYMENT_REQUIRED, payment.gate)
                            assertTrue(payment.approved)
                            assertEquals(DiagnosticReport.PriceEvidence.PAYMENT_REQUIRED, payment.price)
                            assertTrue(noConsent.missing.isEmpty() && payment.missing.isEmpty())
                        }
                        assertEquals(setOf(DiagnosticReport.Requirement.VISION), row(laguna).missing)
                        assertTrue(row(laguna).approved)
                        // Chat explains the operation and action, without the candidate list.
                        val message = reopened.messages.value.last { it.role == "assistant" }.content
                        assertTrue(message.startsWith(context.getString(R.string.nm_auto_cap_vision)))
                        assertTrue(message.contains(context.getString(R.string.nm_image_no_route)))
                        assertTrue(message.contains(context.getString(R.string.nm_auto_reason_consent)))
                        assertTrue(message.contains(context.getString(R.string.nm_free_paid_action)))
                        assertFalse(Regex("\\bC[0-9]+:").containsMatchIn(message))
                        assertTrue(message.contains("minis://settings/models"))
                        pickPhoto(reopened)
                        submit(reopened, readCaption)
                        compose.waitUntil(20_000) {
                            !reopened.isStreaming.value && reopened.nmImageDiagnostic.value?.lane == DiagnosticReport.ImageLane.AUTOMATIC_VISION
                        }
                        assertEquals(DiagnosticReport.ImageDispatch.NOT_SENT, reopened.nmImageDiagnostic.value?.dispatch)
                        assertNull(permission.pendingRequest.value)
                        assertEquals(1, server.imagePosts.size)
                        assertEquals(0, server.posts.size)
                    }
                    // The queue control denied image_generation for this synthetic session.
                    // Reset only that fixture's grants before testing a new approval.
                    compose.runOnIdle { permission.clearSessionGrants(sid) }
                    val settingColor = Color.rgb(116, 65, 144)
                    server.replyImage(ReferenceEmulatorEvidence.portrait(ReferenceEmulatorEvidence.redShirt, settingColor))
                    fun settingApproval(postsBefore: Int) = run {
                        pickPhoto(reopened)
                        submit(reopened, settingCaption)
                        val request = waitPermission()
                        assertTrue(request.oneTimeOnly)
                        assertTrue(request.toolTitle.contains(context.getString(R.string.nm_reference_edit_title)))
                        assertTrue(request.toolTitle.contains("agnes-image-2.1-flash"))
                        assertTrue(request.toolTitle.contains(context.getString(R.string.nm_agnes_reference_send_once, "1024x1024")))
                        assertEquals(settingCaption, reopened.messages.value.last { it.role == "user" && it.isLocalReferenceEdit }.content)
                        assertEquals(postsBefore, server.imagePosts.size)
                        assertTrue(server.posts.isEmpty())
                        compose.onNodeWithText(request.toolTitle).assertIsDisplayed()
                        request.requestId
                    }
                    val settingRequest = evidence.step("COMPOSER_SETTING_EDIT") {
                        // A previous response is not a price decision for this new user-approved edit.
                        providers.tamaRecordPaymentRefusal(editor.id, AgnesImages.DEFAULT, AutoModelRuntime.accountVersion(editor.id))
                        assertTrue(providers.tamaPaymentRefused(editor.id, AgnesImages.DEFAULT))
                        val requestId = settingApproval(postsBefore = 1)
                        allowOnce()
                        compose.waitUntil(20_000) {
                            !reopened.isStreaming.value && reopened.nmImageDiagnostic.value?.dispatch == DiagnosticReport.ImageDispatch.IMAGE_SAVED
                        }
                        val attempt = checkNotNull(reopened.nmImageDiagnostic.value)
                        assertEquals(DiagnosticReport.ImageLane.REFERENCE_EDIT, attempt.lane)
                        assertEquals(DiagnosticReport.ImageRoute.AUTOMATIC_AGNES_EDIT, attempt.route)
                        assertEquals(DiagnosticReport.ImageApproval.GRANTED_ONCE, attempt.approval)
                        assertFalse(ModelCostGuard.permits())
                        assertFalse(AutoModelStore.allowUnverifiedAutomaticCost(context))
                        val eligibility = checkNotNull(reopened.nmImageEligibility.value).report
                        assertEquals(setOf(DiagnosticReport.Requirement.REFERENCE_EDIT), eligibility.required)
                        assertEquals(DiagnosticReport.PriceEvidence.UNKNOWN, eligibility.rows.single { it.slot == eligibility.selectedSlot }.price)
                        assertEquals(2, server.imagePosts.size)
                        assertStudioPost(server.imagePosts.last(), settingCaption)
                        assertArrayEquals(original, photo.readBytes())
                        assertTrue(server.posts.isEmpty())
                        captureEdited("reference-setting-result", settingColor)
                        requestId
                    }
                    evidence.step("COMPOSER_SETTING_DENIAL") {
                        assertNotEquals(settingRequest, settingApproval(postsBefore = 2))
                        compose.onNodeWithText(context.getString(R.string.offload_perm_deny_session)).performClick()
                        compose.waitUntil(20_000) { !reopened.isStreaming.value && permission.pendingRequest.value == null }
                        val attempt = checkNotNull(reopened.nmImageDiagnostic.value)
                        assertEquals(DiagnosticReport.ImageLane.REFERENCE_EDIT, attempt.lane)
                        assertEquals(DiagnosticReport.ImageOutcome.OPERATION_NOT_APPROVED, attempt.outcome)
                        assertEquals(DiagnosticReport.ImageDispatch.NOT_SENT, attempt.dispatch)
                        assertEquals(2, server.imagePosts.size)
                        assertTrue(server.posts.isEmpty())
                    }
                    fun assertPendingEdit(before: Int, prompt: String) = waitPermission().also { request ->
                        assertTrue(request.oneTimeOnly)
                        assertTrue(request.toolTitle.contains(context.getString(R.string.nm_reference_edit_title)))
                        assertTrue(request.toolTitle.contains("agnes-image-2.1-flash"))
                        compose.onNodeWithText(request.toolTitle).assertIsDisplayed()
                        assertEquals(prompt, reopened.messages.value.last { it.isLocalReferenceEdit }.content)
                        assertEquals(before, server.imagePosts.size)
                        assertEquals(before, server.requests.count { it.startsWith("POST ") })
                        assertTrue(server.posts.isEmpty())
                    }
                    fun completeReportedEdit(before: Int, prompt: String) {
                        allowOnce()
                        compose.waitUntil(20_000) {
                            !reopened.isStreaming.value && reopened.nmImageDiagnostic.value?.dispatch == DiagnosticReport.ImageDispatch.IMAGE_SAVED
                        }
                        val attempt = checkNotNull(reopened.nmImageDiagnostic.value)
                        assertEquals(DiagnosticReport.ImageLane.REFERENCE_EDIT, attempt.lane)
                        assertEquals(DiagnosticReport.ImageRoute.AUTOMATIC_AGNES_EDIT, attempt.route)
                        assertEquals(DiagnosticReport.ImageApproval.GRANTED_ONCE, attempt.approval)
                        assertEquals(before + 1, server.imagePosts.size)
                        assertEquals(before + 1, server.requests.count { it.startsWith("POST ") })
                        assertStudioPost(server.imagePosts.last(), prompt)
                        assertTrue(server.posts.isEmpty())
                        assertFalse(ModelCostGuard.permits())
                        assertFalse(AutoModelStore.allowUnverifiedAutomaticCost(context))
                        assertTrue(providers.tamaFreeChatOnly(checkNotNull(providers.instance(editor.id))))
                    }
                    evidence.step("COMPOSER_REPORTED_WARDROBE") {
                        compose.runOnIdle { permission.clearSessionGrants(sid) }
                        pickPhoto(reopened)
                        submit(reopened, wardrobeCaption)
                        assertPendingEdit(2, wardrobeCaption)
                        completeReportedEdit(2, wardrobeCaption)
                    }
                    val sourceMessage = reopened.messages.value.single { it.role == "user" && it.content == readCaption }
                    assertFalse(sourceMessage.isLocalReferenceEdit)
                    val sourceUri = sourceMessage.imageUris.single()
                    val source = File(checkNotNull(sourceUri.path))
                    val history = runBlocking { chats.loadMessages(sid) }
                    val historyIds = history.map { it.id }.toSet()
                    fun openPoseDraft() {
                        compose.waitUntil(3_000) { SystemClock.elapsedRealtime() - lastSubmit >= 350 }
                        // Enter through the production Edit action. No gesture test against an
                        // off-screen lazy row, and no injected attachment: editMessage restores it.
                        compose.runOnIdle {
                            reopened.setInputText(checkNotNull(reopened.editMessage(sourceMessage.id)))
                        }
                        compose.onNodeWithText(context.getString(R.string.chat_edit_exit_button)).assertIsDisplayed()
                        compose.onNodeWithContentDescription("Remove").assertIsDisplayed()
                        compose.onNode(hasSetTextAction()).performTextReplacement(poseCaption)
                        compose.onNodeWithText(context.getString(R.string.nm_reference_edit_append_hint)).assertIsDisplayed()
                        compose.runOnIdle {
                            assertEquals(sourceMessage.id, reopened.editingMessageId.value)
                            assertEquals(sourceUri, reopened.attachments.value.single().uri)
                            assertEquals(poseCaption, reopened.inputText.value)
                            assertNull(permission.pendingRequest.value)
                        }
                    }
                    fun sendPose(): Long {
                        compose.onNodeWithContentDescription("Send").assertIsDisplayed().performClick()
                        lastSubmit = SystemClock.elapsedRealtime()
                        val request = assertPendingEdit(3, poseCaption)
                        assertNull(reopened.editingMessageId.value)
                        assertEquals(history, runBlocking { chats.loadMessages(sid) }.filter { it.id in historyIds })
                        assertArrayEquals(original, source.readBytes())
                        return request.requestId
                    }
                    val denied = evidence.step("EDIT_MODE_DENIAL_NO_UPLOAD") {
                        openPoseDraft()
                        val requestId = sendPose()
                        compose.onNodeWithText(context.getString(R.string.offload_perm_deny_session)).performClick()
                        compose.waitUntil(20_000) { !reopened.isStreaming.value && permission.pendingRequest.value == null }
                        val attempt = checkNotNull(reopened.nmImageDiagnostic.value)
                        assertEquals(DiagnosticReport.ImageOutcome.OPERATION_NOT_APPROVED, attempt.outcome)
                        assertEquals(DiagnosticReport.ImageDispatch.NOT_SENT, attempt.dispatch)
                        assertEquals(3, server.imagePosts.size)
                        assertEquals(3, server.requests.count { it.startsWith("POST ") })
                        requestId
                    }
                    evidence.step("EDIT_MODE_APPENDS_WITH_VISIBLE_PHOTO") {
                        compose.runOnIdle { permission.clearSessionGrants(sid) }
                        openPoseDraft()
                        assertNotEquals(denied, sendPose())
                        completeReportedEdit(3, poseCaption)
                        assertEquals(history, runBlocking { chats.loadMessages(sid) }.filter { it.id in historyIds })
                        assertArrayEquals(original, source.readBytes())
                        val lastEdit = reopened.messages.value.last { it.role == "user" && it.isLocalReferenceEdit }
                        assertEquals(poseCaption, lastEdit.content)
                        assertNotEquals(sourceUri, lastEdit.imageUris.single())
                        assertArrayEquals(original, File(checkNotNull(lastEdit.imageUris.single().path)).readBytes())
                    }
                    val previousOutput = checkNotNull(reopened.messages.value.last { it.role == "assistant" }.savedLocalImage)
                    compose.runOnIdle { shown = false }
                    val continued = compose.runOnIdle {
                        ChatViewModelStore.release(sid)
                        model().also { shown = true }
                    }
                    compose.waitUntil(20_000) { continued.messages.value.lastOrNull { it.role == "assistant" }?.savedLocalImage == previousOutput }
                    evidence.step("TEXT_QUESTIONS_NO_VISION_OR_POST") {
                        assertTrue(continued.messages.value.any { it.content == readCaption && it.imageUris.size == 1 })
                        for ((text, answer) in listOf(
                            "não consegue editar a última imagem ?" to R.string.nm_reference_edit_how,
                            "pq ainda precisa confirmar preço desse modelo ?" to R.string.nm_image_price_explanation,
                        )) {
                            submit(continued, text)
                            compose.runOnIdle {
                                assertFalse(continued.isStreaming.value)
                                assertNull(continued.nmImageDiagnostic.value)
                                assertNull(permission.pendingRequest.value)
                                assertEquals(context.getString(answer), continued.messages.value.last().toolBlocks.single().content)
                            }
                        }
                        assertEquals(4, server.requests.count { it.startsWith("POST ") })
                        assertTrue(server.posts.isEmpty())
                    }
                    val originalOutput = File(context.filesDir, "minis-sessions/$sid/attachments/$previousOutput").readBytes()
                    val releaseEdit = CompletableDeferred<Unit>()
                    val parked = AtomicBoolean(false)
                    val androidImageServices = AndroidMediaImageServices(context)
                    val parkReference = object : MediaImageServices by androidImageServices {
                        override suspend fun scopedAgnes(endpoint: ImageGen.Endpoint, references: List<ByteArray>,
                            prompt: String, size: String, consent: AgnesImageConsent, beforeRequest: (() -> Unit)?): MediaPicture {
                            if (prompt == settingCaption) {
                                parked.set(true)
                                releaseEdit.await()
                            }
                            return androidImageServices.scopedAgnes(endpoint, references, prompt, size, consent, beforeRequest)
                        }
                    }
                    fun assertPreview(expectedBytes: ByteArray): Long {
                        val request = waitPermission()
                        assertTrue(request.oneTimeOnly)
                        assertTrue(request.toolTitle.contains("agnes-image-2.1-flash"))
                        val expected = checkNotNull(BitmapFactory.decodeByteArray(expectedBytes, 0, expectedBytes.size))
                        try { assertTrue(request.referencePreviews.single().sameAs(expected)) }
                        finally { expected.recycle() }
                        compose.onNodeWithContentDescription(context.getString(R.string.nm_reference_edit_preview) + " #1").assertIsDisplayed()
                        return request.requestId
                    }
                    val queuedScene = "Pode editar a última imagem para pôr a modelo em um café?"
                    evidence.step("REOPENED_IMAGE_EDIT_WITHOUT_PICKER") {
                        compose.runOnIdle { continued.nmReferenceEditorFixture = ReferenceImageEditor(context, images = parkReference) }
                        val picks = pickerLaunches
                        server.replyImage(ReferenceEmulatorEvidence.portrait(ReferenceEmulatorEvidence.blueShirt))
                        submit(continued, settingCaption)
                        val requestId = assertPreview(originalOutput)
                        assertEquals(4, server.imagePosts.size)
                        allowOnce()
                        compose.waitUntil(8_000) { parked.get() && permission.pendingRequest.value == null }
                        submit(continued, queuedScene)
                        val queued = continued.promptQueue.value.single()
                        assertEquals(queuedScene, queued.referenceEdit?.prompt)
                        assertEquals(sid, queued.attachments.single().referenceFrom?.sessionId)
                        assertEquals(picks, pickerLaunches)
                        releaseEdit.complete(Unit)
                        assertNotEquals(requestId, assertPreview(originalOutput))
                        assertEquals(5, server.imagePosts.size)
                        assertStudioPost(server.imagePosts.last(), settingCaption, originalOutput)
                        val nextOutput = checkNotNull(continued.messages.value.last { it.savedLocalImage != null }.savedLocalImage)
                        assertNotEquals(previousOutput, nextOutput)
                        val nextFile = File(context.filesDir, "minis-sessions/$sid/attachments/$nextOutput")
                        assertFalse(originalOutput.contentEquals(nextFile.readBytes()))
                    }
                    evidence.step("PINNED_QUEUE_DENIAL_AND_STOP_NO_POST") {
                        compose.onNodeWithText(context.getString(R.string.offload_perm_deny_session)).performClick()
                        compose.waitUntil(20_000) { !continued.isStreaming.value && permission.pendingRequest.value == null }
                        assertEquals(DiagnosticReport.ImageOutcome.OPERATION_NOT_APPROVED, continued.nmImageDiagnostic.value?.outcome)
                        assertEquals(5, server.imagePosts.size)
                        compose.runOnIdle { permission.clearSessionGrants(sid) }
                        submit(continued, queuedScene)
                        val pending = assertPreview(originalOutput)
                        compose.runOnIdle {
                            continued.cancelStream()
                            permission.respondToRequest(pending, OffloadPermissionManager.Response.ALLOW_ONCE)
                        }
                        compose.waitUntil(20_000) { !continued.isStreaming.value && permission.pendingRequest.value == null }
                        assertEquals(5, server.requests.count { it.startsWith("POST ") })
                        assertTrue(server.posts.isEmpty())
                    }
                } finally { providers.removeInstance(text.id) }
            }
        } finally {
            ImageGen.nmAgnesWireFixture = null
            compose.runOnUiThread { shown = false }
            sessionId?.let { sid ->
                compose.runOnIdle { ChatViewModelStore.release(sid) }
                permission.clearSessionGrants(sid)
                runBlocking { chats.deleteSession(sid) }
                MediaStore(context).deleteSessionMedia(sid)
                File(context.filesDir, "minis-sessions/$sid").deleteRecursively()
            }
            photo.delete()
            queueScene.delete()
            providers.removeInstance(editor.id)
            permission.setLevel("image_generation", previousLevel)
            AutoModelStore.setEnabled(context, previousMode)
        }
    }
}
