package io.github.nanomuse.isolated

import ai.tama.diagnostics.DiagnosticReport
import ai.tama.media.AgnesImageConsent
import ai.tama.media.AgnesImages
import ai.tama.media.AndroidMediaImageServices
import ai.tama.media.MediaImageServices
import ai.tama.media.MediaPicture
import ai.tama.media.ReferenceImageEditor
import ai.tama.pricing.ModelCostGuard
import ai.tama.providers.ProviderEndpoints
import ai.tama.router.AutoModelStore
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.BuildConfig
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.offload.OffloadPermissionManager
import com.openminis.app.ui.chat.ChatScreen
import com.openminis.app.ui.chat.ChatViewModel
import com.openminis.app.ui.chat.ChatViewModelStore
import com.openminis.app.ui.chat.FlatChatItem
import com.openminis.app.ui.chat.InputAttachment
import com.openminis.app.ui.chat.buildFlatChatItems
import com.openminis.app.ui.chat.clearAttachments
import com.openminis.app.ui.chat.resolveMdMediaFile
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.avatar.ImageGen
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real composer, picker result contract, local editor and wire; Agnes replies are synthetic. */
@RunWith(AndroidJUnit4::class)
class MultiReferenceEditInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private enum class Case(val evidenceFile: String) {
        ORDER_REOPEN("multi-reference-steps.log"),
        REFUSALS("reference-refusals-steps.log"),
        GALLERY_FIFO("reference-gallery-steps.log"),
    }

    @Test fun orderedEditsRestoreOriginalPreviewsWithoutReplaying() = exercise(Case.ORDER_REOPEN)

    @Test fun incompleteAndDeniedDraftsDoNotPost() = exercise(Case.REFUSALS)

    @Test fun earlierChatPhotoAndQueuedEditsHaveSeparateApprovals() = exercise(Case.GALLERY_FIFO)

    private fun exercise(case: Case) {
        requireIsolatedEmulator()
        assertEquals("ai.tama.assistant.tamav2test", BuildConfig.APPLICATION_ID)
        val evidence = ReferenceEmulatorEvidence(context, case.evidenceFile)
        val app = context.applicationContext as MinisApp
        compose.waitUntil(45_000) { app.subsystemsReady() && app.providerRepositoryOrNull?.configLoaded?.value == true }
        val providers = app.providerRepository
        val chats = app.chatRepository
        val gate = OffloadPermissionManager
        assertTrue(providers.config.value.instances.isEmpty())
        assertFalse(ModelCostGuard.permits())
        assertFalse(AutoModelStore.allowUnverifiedAutomaticCost(context))
        val mode = AutoModelStore.enabled(context)
        val level = gate.getLevel("image_generation")
        val editor = ProviderInstance(UUID.randomUUID().toString(), "Synthetic edit fixture", ProviderType.openAI,
            ProviderCredential.apiKey, customBaseURL = ProviderEndpoints.AGNES_BASE)
        val subject = ReferenceEmulatorEvidence.portrait(ReferenceEmulatorEvidence.redShirt)
        val sceneryColor = Color.rgb(122, 176, 110)
        val scenery = Bitmap.createBitmap(240, 160, Bitmap.Config.ARGB_8888).let { bmp ->
            try {
                bmp.eraseColor(sceneryColor)
                ByteArrayOutputStream().also { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
            } finally { bmp.recycle() }
        }
        val dir = context.cacheDir.resolve("shared").apply { check(isDirectory || mkdirs()) }
        val originals = listOf(subject, scenery).map { bytes ->
            File.createTempFile("synthetic-ref-", ".png", dir).apply { writeBytes(bytes) }
        }
        val uris = originals.map { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it) }
        var chosen = uris.take(1)
        val picker = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                    input: I, options: ActivityOptionsCompat?) {
                    check(contract is ActivityResultContracts.PickMultipleVisualMedia)
                    val clip = ClipData.newUri(context.contentResolver, "synthetic refs", chosen.first())
                    for (uri in chosen.drop(1)) clip.addItem(ClipData.Item(uri))
                    Handler(Looper.getMainLooper()).post {
                        check(dispatchResult(requestCode, Activity.RESULT_OK, Intent().apply { clipData = clip }))
                    }
                }
            }
        }
        val pair = "Use a modelo da primeira imagem no cenário da segunda imagem"
        var sid: String? = null
        var mounted by mutableStateOf(false)
        LocalOpenAiFixture().use { server ->
            try {
                ImageGen.nmAgnesWireFixture = server.agnesClient()
                assertTrue(providers.addApiKeyInstanceChecked(editor, "fixture-editor-key"))
                val entry = providers.entriesFor(editor.id).single { it.model.id == AgnesImages.DEFAULT }
                val live = checkNotNull(providers.instance(editor.id))
                val review = checkNotNull(providers.nmBeginAutoReview(AutoModelStore.identity(entry, live)))
                assertTrue(providers.nmSaveAutoReview(review, chat = false, image = true, edits = emptyMap()))
                AutoModelStore.setEnabled(context, true)
                gate.setLevel("image_generation", OffloadPermissionManager.PermissionLevel.ASK_ONCE)
                val id = runBlocking { chats.createSession("", title = "Synthetic two references", memoryEnabled = false).id }
                sid = id
                fun model() = ViewModelProvider(ChatViewModelStore.ownerFor(id),
                    ChatViewModel.factory(id, chats, providers, context.applicationContext, null, null))[ChatViewModel::class.java]
                val vm = compose.runOnUiThread { model() }
                mounted = true
                compose.setContent {
                    MinisTheme {
                        CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                            if (mounted) ChatScreen(id, chats, providers, onBack = { mounted = false })
                        }
                    }
                }
                compose.waitUntil(15_000) { ChatViewModelStore.activeSessionId == id }
                var lastSubmit = 0L
                val originalsInOrder = listOf(subject, scenery)
                fun pick(count: Int, startAt: Int = 0) {
                    chosen = uris.drop(startAt).take(count)
                    assertEquals(count, chosen.size)
                    compose.onNodeWithContentDescription("Attach").assertIsDisplayed().performClick()
                    compose.onNodeWithText(context.getString(R.string.chat_attach_choose_photos_videos)).assertIsDisplayed().performClick()
                    compose.waitUntil(10_000) { vm.attachments.value.size == count }
                    assertEquals(chosen, vm.attachments.value.map { it.uri })
                }
                fun checkPositions() = listOf("#1", "#2").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
                fun checkPreviews(colors: List<Int>, nodes: () -> List<SemanticsNode>) {
                    compose.waitUntil(10_000) {
                        val previews = nodes()
                        val bounds = compose.runOnIdle {
                            previews.mapNotNull { node ->
                                val screen = node.positionOnScreen
                                if (screen == Offset.Unspecified) null else node.boundsInRoot.translate(screen - node.positionInRoot)
                            }
                        }
                        if (bounds.size != colors.size || bounds.any { it.isEmpty }) return@waitUntil false
                        val screenshot = instrumentation.uiAutomation.takeScreenshot() ?: return@waitUntil false
                        try {
                            bounds.zip(colors).all { (rect, color) ->
                                val x = ceil(rect.left).toInt().coerceAtLeast(0)
                                val y = ceil(rect.top).toInt().coerceAtLeast(0)
                                val width = floor(rect.right).toInt().coerceAtMost(screenshot.width) - x
                                val height = floor(rect.bottom).toInt().coerceAtMost(screenshot.height) - y
                                if (width < 8 || height < 8) false else {
                                    val crop = Bitmap.createBitmap(screenshot, x, y, width, height)
                                    try { ReferenceEmulatorEvidence.visibleColor(crop, color) }
                                    finally { if (crop !== screenshot) crop.recycle() }
                                }
                            }
                        } finally { screenshot.recycle() }
                    }
                }
                fun send(text: String) {
                    compose.waitUntil(4_000) { SystemClock.elapsedRealtime() - lastSubmit >= 350 }
                    compose.onNode(hasSetTextAction()).performTextInput(text)
                    compose.runOnIdle { assertEquals(text, vm.inputText.value) }
                    compose.onNodeWithContentDescription("Send").assertIsDisplayed().performClick()
                    lastSubmit = SystemClock.elapsedRealtime()
                }
                fun submit(text: String, count: Int) {
                    pick(count)
                    if (count == 2) checkPositions()
                    send(text)
                }
                fun checkOffer(expected: List<ByteArray>, before: Int): Long {
                    compose.waitUntil(20_000) { gate.pendingRequest.value?.sessionId == id }
                    val offer = checkNotNull(gate.pendingRequest.value)
                    assertTrue(offer.oneTimeOnly)
                    assertEquals(0, server.posts.size)
                    assertEquals(before, server.imagePosts.size)
                    assertEquals(expected.size, offer.referencePreviews.size)
                    expected.forEachIndexed { index, bytes ->
                        val bitmap = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                        try { assertTrue(offer.referencePreviews[index].sameAs(bitmap)) } finally { bitmap.recycle() }
                        val title = context.getString(R.string.nm_reference_edit_preview)
                        compose.onNodeWithContentDescription("$title #${index + 1}").assertIsDisplayed()
                    }
                    return offer.requestId
                }
                fun allowOnce() = compose.onNodeWithText(context.getString(R.string.offload_perm_allow_once)).performClick()
                fun waitSaved() {
                    compose.waitUntil(25_000) { !vm.isStreaming.value && gate.pendingRequest.value == null }
                    assertEquals(DiagnosticReport.ImageDispatch.IMAGE_SAVED, vm.nmImageDiagnostic.value?.dispatch)
                }
                fun assertPost(caption: String, expected: List<ByteArray>, index: Int) {
                    val body = server.imagePosts[index].body
                    assertEquals(caption, body.getString("prompt"))
                    assertEquals(AgnesImages.DEFAULT, body.getString("model"))
                    assertEquals(1, body.getInt("n"))
                    assertEquals("url", body.getJSONObject("extra_body").getString("response_format"))
                    val refs = body.getJSONArray("image")
                    assertEquals(expected.size, refs.length())
                    val row = vm.messages.value.last { it.isLocalReferenceEdit && !it.isQueued && it.content == caption }
                    assertEquals(expected.size, row.imageUris.size)
                    expected.forEachIndexed { slot, bytes ->
                        val encoded = refs.getString(slot)
                        assertTrue(encoded.startsWith("data:image/png;base64,"))
                        assertArrayEquals(bytes, Base64.getDecoder().decode(encoded.substringAfter(',')))
                        assertArrayEquals(bytes, File(checkNotNull(row.imageUris[slot].path)).readBytes())
                    }
                    assertEquals(0, server.posts.size)
                }
                fun showRow(rowKey: String) {
                    val list = compose.onNode(chatTranscriptMatcher, useUnmergedTree = true)
                    compose.waitUntil(10_000) {
                        val indexForKey = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
                        indexForKey(rowKey) >= 0
                    }
                    list.performScrollToKey(rowKey)
                }
                fun tryGalleryThenQueue() {
                    val earlier = vm.messages.value.single { it.isLocalReferenceEdit }
                    val oldUri = earlier.imageUris.single()
                    val earlierOriginal = File(checkNotNull(oldUri.path))
                    val mixed = "Faça uma composição usando as duas fotos"
                    val next = "Coloque a modelo da primeira foto no cenário da segunda foto"
                    val last = "duplique a modelo e faça uma identifca só lado dela"
                    val before = server.imagePosts.size
                    val parked = AtomicBoolean(false)
                    val releaseWire = CompletableDeferred<Unit>()
                    val service = AndroidMediaImageServices(context)
                    val heldService = object : MediaImageServices by service {
                        override suspend fun scopedAgnes(endpoint: ImageGen.Endpoint, references: List<ByteArray>,
                            prompt: String, size: String, consent: AgnesImageConsent, beforeRequest: (() -> Unit)?): MediaPicture {
                            if (prompt == mixed) {
                                parked.set(true)
                                releaseWire.await()
                            }
                            return service.scopedAgnes(endpoint, references, prompt, size, consent, beforeRequest)
                        }
                    }
                    // There is one earlier image attachment in the conversation, not a composer thumbnail.
                    val dialog = compose.onNode(isDialog(), useUnmergedTree = true)
                    evidence.step("GALLERY_OPEN_PREVIOUS_ATTACHMENT") {
                        pick(1, startAt = 1)
                        val key = FlatChatItem.UserBubble(earlier).key
                        showRow(key)
                        val photo = compose.onNode(hasContentDescription("Image attachment") and hasClickAction() and
                            hasAnyAncestor(hasTestTag(key)), useUnmergedTree = true)
                        compose.waitUntil(8_000) { photo.isDisplayed() }
                        photo.performClick()
                        compose.waitUntil(8_000) { dialog.isDisplayed() }
                    }
                    val use = compose.onNode(hasText(context.getString(R.string.nm_reference_edit_use_chat_photo)) and
                        hasClickAction() and hasAnyAncestor(isDialog()))
                    evidence.step("GALLERY_REFERENCE_ACTION_VISIBLE") {
                        compose.waitUntil(5_000) { use.isDisplayed() }
                    }
                    evidence.step("GALLERY_USE_AS_ORDERED_REFERENCE") {
                        use.performClick()
                        compose.waitUntil(10_000) { vm.attachments.value.size == 2 && !dialog.isDisplayed() }
                        assertEquals(uris[1], vm.attachments.value.first().uri)
                        assertEquals(earlierOriginal.canonicalFile, File(checkNotNull(vm.attachments.value.last().uri.path)).canonicalFile)
                        assertNull(vm.attachments.value.first().referenceFrom)
                        assertEquals(InputAttachment.ChatImageSource(id, earlier.id), vm.attachments.value.last().referenceFrom)
                    }
                    val mixedColors = listOf(sceneryColor, ReferenceEmulatorEvidence.redShirt)
                    evidence.step("GALLERY_COMPOSER_TWO_PREVIEWS") {
                        checkPositions()
                        val filenames = vm.attachments.value.map { it.fileName }
                        checkPreviews(mixedColors) {
                            filenames.flatMap { filename ->
                                compose.onAllNodes(hasContentDescription(filename), useUnmergedTree = true).fetchSemanticsNodes()
                            }
                        }
                    }
                    val mixedReferences = originalsInOrder.reversed()
                    evidence.step("GALLERY_DISTINCT_APPROVALS_FIFO") {
                        compose.runOnIdle { vm.nmReferenceEditorFixture = ReferenceImageEditor(context, images = heldService) }
                        val firstId = evidence.step("GALLERY_APPROVE_HELD_EDIT") {
                            send(mixed)
                            val offer = checkOffer(mixedReferences, before)
                            allowOnce()
                            compose.waitUntil(15_000) { parked.get() && gate.pendingRequest.value == null }
                            offer
                        }
                        // Hold the already-approved edit just before I/O while two distinct drafts queue.
                        evidence.step("GALLERY_ENQUEUE_SECOND") { submit(next, 2) }
                        evidence.step("GALLERY_ENQUEUE_THIRD") { submit(last, 1) }
                        assertEquals(listOf(next, last), vm.promptQueue.value.map { it.text })
                        assertEquals(before, server.imagePosts.size)
                        releaseWire.complete(Unit)
                        val nextId = evidence.step("GALLERY_APPROVE_SECOND") {
                            val offer = checkOffer(originalsInOrder, before + 1)
                            assertNotEquals(firstId, offer)
                            assertPost(mixed, mixedReferences, before)
                            assertEquals(listOf(last), vm.promptQueue.value.map { it.text })
                            allowOnce()
                            offer
                        }
                        evidence.step("GALLERY_APPROVE_THIRD") {
                            val lastId = checkOffer(originalsInOrder.take(1), before + 2)
                            assertEquals(3, setOf(firstId, nextId, lastId).size)
                            assertPost(next, originalsInOrder, before + 1)
                            assertTrue(vm.promptQueue.value.isEmpty())
                            allowOnce()
                            waitSaved()
                            assertEquals(before + 3, server.imagePosts.size)
                            assertPost(last, originalsInOrder.take(1), before + 2)
                        }
                        compose.runOnIdle { vm.nmReferenceEditorFixture = null }
                    }
                    evidence.step("GALLERY_REOPEN_TWO_PREVIEWS") {
                        val pairId = vm.messages.value.single { it.isLocalReferenceEdit && it.content == mixed }.id
                        compose.runOnIdle { mounted = false }
                        val reopened = compose.runOnIdle {
                            ChatViewModelStore.release(id)
                            model().also { mounted = true }
                        }
                        compose.waitUntil(20_000) { reopened.messages.value.any { it.id == pairId } }
                        val pair = reopened.messages.value.single { it.id == pairId }
                        assertEquals(2, pair.imageUris.size)
                        pair.imageUris.zip(mixedReferences).forEach { (uri, bytes) ->
                            assertArrayEquals(bytes, File(checkNotNull(uri.path)).readBytes())
                        }
                        val key = FlatChatItem.UserBubble(pair).key
                        showRow(key)
                        // Browse the restored transcript as a user would. Move
                        // this older row off the vignette just above the footer.
                        compose.onNode(chatTranscriptMatcher, useUnmergedTree = true).performTouchInput {
                            swipeUp(startY = height * 0.75f, endY = height * 0.53f, durationMillis = 600)
                        }
                        checkPreviews(mixedColors) {
                            compose.onAllNodes(hasContentDescription("Image attachment") and hasAnyAncestor(hasTestTag(key)),
                                useUnmergedTree = true).fetchSemanticsNodes().sortedBy { it.positionInRoot.x }
                        }
                        assertFalse(reopened.isStreaming.value)
                        assertEquals(before + 3, server.imagePosts.size)
                        assertArrayEquals(subject, earlierOriginal.readBytes())
                    }
                }
                fun approveEdit(caption: String, count: Int, color: Int): String {
                    val returned = ReferenceEmulatorEvidence.portrait(color)
                    server.replyImage(returned)
                    val before = server.imagePosts.size
                    submit(caption, count)
                    val expectedReferences = originalsInOrder.take(count)
                    checkOffer(expectedReferences, before)
                    allowOnce()
                    waitSaved()
                    assertEquals(before + 1, server.imagePosts.size)
                    assertPost(caption, expectedReferences, before)
                    val reply = vm.messages.value.last { it.role == "assistant" && it.content.startsWith("![](") }
                    val url = reply.content.substringAfter("](").substringBefore(')')
                    // Android re-encodes the output PNG. Compare pixels for the
                    // output, and exact bytes for each input in assertPost.
                    val saved = checkNotNull(resolveMdMediaFile(context, url, id))
                    val actual = checkNotNull(BitmapFactory.decodeFile(saved.path))
                    val expected = checkNotNull(BitmapFactory.decodeByteArray(returned, 0, returned.size))
                    try { assertTrue(actual.sameAs(expected)) } finally { actual.recycle(); expected.recycle() }
                    return reply.id
                }
                fun verifyResultVisible(replyId: String, color: Int) {
                    val row = buildFlatChatItems(vm.messages.value, showSteps = false).last {
                        (it is FlatChatItem.AssistantMarkdownBlock && it.messageId == replyId) ||
                            (it is FlatChatItem.AssistantLegacyContent && it.messageId == replyId)
                    }
                    showRow(row.key)
                    compose.waitUntil(10_000) {
                        val screenshot = instrumentation.uiAutomation.takeScreenshot() ?: return@waitUntil false
                        try { ReferenceEmulatorEvidence.visibleColor(screenshot, color) } finally { screenshot.recycle() }
                    }
                }
                val clone = "criar uma cone da modeo"
                when (case) {
                    Case.GALLERY_FIFO -> {
                        evidence.step("GALLERY_SEED_ONE_APPROVED_EDIT") { approveEdit(clone, 1, ReferenceEmulatorEvidence.blueShirt) }
                        evidence.step("GALLERY_SECOND_AND_FIFO", ::tryGalleryThenQueue)
                    }
                    Case.REFUSALS -> {
                        evidence.step("MISSING_SECOND_NO_POST") {
                            submit(pair, 1)
                            compose.runOnIdle {
                                assertEquals(pair, vm.inputText.value)
                                assertEquals(1, vm.attachments.value.size)
                                assertFalse(vm.isStreaming.value)
                                assertNull(gate.pendingRequest.value)
                                assertTrue(server.requests.none { it.startsWith("POST ") })
                                vm.setInputText("")
                                vm.clearAttachments()
                            }
                        }
                        evidence.step("INCOMPLETE_APPROVAL_NO_POST") {
                            submit(pair, 2)
                            checkOffer(originalsInOrder, 0)
                            compose.runOnIdle { vm.cancelStream() }
                            compose.waitUntil(20_000) { !vm.isStreaming.value && gate.pendingRequest.value == null }
                            assertTrue(server.requests.none { it.startsWith("POST ") })
                            compose.runOnIdle { vm.setInputText(""); vm.clearAttachments() }
                        }
                        evidence.step("DENIED_PAIR_NO_POST") {
                            submit(pair, 2)
                            checkOffer(originalsInOrder, 0)
                            compose.onNodeWithText(context.getString(R.string.offload_perm_deny_session)).performClick()
                            compose.waitUntil(20_000) { !vm.isStreaming.value && gate.pendingRequest.value == null }
                            assertTrue(server.requests.none { it.startsWith("POST ") })
                            assertTrue(server.imagePosts.isEmpty())
                        }
                    }
                    Case.ORDER_REOPEN -> {
                        evidence.step("CLONE") { approveEdit(clone, 1, ReferenceEmulatorEvidence.blueShirt) }
                        val resultColor = Color.rgb(24, 82, 220)
                        val twoReply = evidence.step("TWO_ORIGINALS_ORDERED") { approveEdit(pair, 2, resultColor) }
                        evidence.step("TWO_REFERENCE_RESULT_VISIBLE") { verifyResultVisible(twoReply, resultColor) }
                        evidence.step("REOPEN_TWO_REFERENCE_PREVIEWS") {
                            val sealed = vm.messages.value.filter { it.isLocalReferenceEdit && !it.isQueued }
                            val approvedPair = sealed.single { it.content == pair }
                            val posts = server.imagePosts.size
                            compose.runOnIdle { mounted = false }
                            val reopened = compose.runOnIdle {
                                ChatViewModelStore.release(id)
                                model().also { mounted = true }
                            }
                            compose.waitUntil(20_000) { reopened.messages.value.count { it.isLocalReferenceEdit } == sealed.size }
                            val restored = reopened.messages.value.single { it.id == approvedPair.id }
                            assertEquals(2, restored.imageUris.size)
                            restored.imageUris.forEachIndexed { index, uri ->
                                assertArrayEquals(originalsInOrder[index], File(checkNotNull(uri.path)).readBytes())
                            }
                            showRow(FlatChatItem.UserBubble(restored).key)
                            compose.waitUntil(10_000) {
                                val screenshot = instrumentation.uiAutomation.takeScreenshot() ?: return@waitUntil false
                                try {
                                    ReferenceEmulatorEvidence.visibleColor(screenshot, ReferenceEmulatorEvidence.redShirt) &&
                                        ReferenceEmulatorEvidence.visibleColor(screenshot, sceneryColor)
                                } finally { screenshot.recycle() }
                            }
                            compose.runOnIdle {
                                assertFalse(reopened.canResume.value)
                                reopened.resume()
                                reopened.retryLast()
                                assertNull(reopened.editMessage(restored.id))
                                reopened.retryFromMessage(restored.id)
                                assertFalse(reopened.isStreaming.value)
                            }
                            assertEquals(posts, server.imagePosts.size)
                        }
                    }
                }
                evidence.step("ORIGINALS_UNCHANGED") {
                    originals.zip(originalsInOrder).forEach { (file, bytes) -> assertArrayEquals(bytes, file.readBytes()) }
                }
                assertEquals(0, server.posts.size)
                assertTrue(server.errors.isEmpty())
                assertFalse(ModelCostGuard.permits())
                assertFalse(AutoModelStore.allowUnverifiedAutomaticCost(context))
            } finally {
                try {
                    sid?.let { id ->
                        compose.runOnIdle { mounted = false; ChatViewModelStore.release(id) }
                        gate.clearSessionGrants(id)
                        runBlocking { chats.deleteSession(id) }
                    }
                } finally {
                    ImageGen.nmAgnesWireFixture = null
                    AutoModelStore.setEnabled(context, mode)
                    gate.setLevel("image_generation", level)
                    providers.removeInstance(editor.id)
                    originals.forEach { it.delete() }
                }
            }
        }
    }
}
