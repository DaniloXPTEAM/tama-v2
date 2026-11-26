package io.github.nanomuse.isolated

import ai.tama.diagnostics.DiagnosticReport
import ai.tama.media.AgnesImages
import ai.tama.pricing.ModelCostGuard
import ai.tama.providers.ProviderEndpoints
import ai.tama.router.AutoModelStore
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.BuildConfig
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.data.storage.MediaStore
import com.openminis.app.offload.OffloadPermissionManager
import com.openminis.app.ui.chat.ChatViewModel
import com.openminis.app.ui.chat.InputAttachment
import com.openminis.app.ui.chat.LocalMarkdownSessionId
import com.openminis.app.ui.chat.OffloadPermissionDialog
import com.openminis.app.ui.chat.StreamingMarkdownText
import com.openminis.app.ui.chat.addAttachment
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.avatar.ImageGen
import java.io.File
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Chat ViewModel, Room, one-time dialog and Coil using the production client on loopback. */
@RunWith(AndroidJUnit4::class)
class ReferenceEditJourneyInstrumentedTest {
    companion object {
        @BeforeClass @JvmStatic fun checkIsolation() {
            requireIsolatedEmulator()
            assertEquals("ai.tama.assistant.tamav2test", BuildConfig.APPLICATION_ID)
        }
    }

    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun composerSavesAndRendersTheEditWithAutoOnAndNeverReplaysAStoppedEdit() {
        val app = context.applicationContext as MinisApp
        compose.waitUntil(30_000) { app.chatRepositoryOrNull != null && app.providerRepositoryOrNull != null }
        val chats = checkNotNull(app.chatRepositoryOrNull)
        val providers = checkNotNull(app.providerRepositoryOrNull)
        val photo = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAIAAAD91JpzAAAAEElEQVR4nGP4z8AARAwQCgAf7gP9i18U1AAAAABJRU5ErkJggg==")
        val blue = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAMAAAACCAIAAAASFvFNAAAAD0lEQVR4nGNgYPgPQzAWADXeBfvilmCeAAAAAElFTkSuQmCC")
        val localPhoto = File.createTempFile("ref-fixture-", ".png", context.cacheDir).apply { writeBytes(photo) }
        val caption = "Quero esta personagem de corpo inteiro. Mantenha a identidade e altere o cenário, em 576×1024."
        val agnes = ProviderInstance(UUID.randomUUID().toString(), "Agnes fixture", ProviderType.openAI,
            ProviderCredential.apiKey, customBaseURL = ProviderEndpoints.AGNES_BASE)
        val approvals = OffloadPermissionManager
        val level = approvals.getLevel("image_generation")
        val wasAutomatic = AutoModelStore.enabled(context)
        val wasAutomaticCost = AutoModelStore.allowUnverifiedAutomaticCost(context)
        val wasCost = ModelCostGuard.permits()
        var vm by mutableStateOf<ChatViewModel?>(null)
        var sid: String? = null
        try {
            LocalOpenAiFixture().use { chatServer ->
                chatServer.replyImage(blue)
                ImageGen.nmAgnesWireFixture = chatServer.agnesClient()
                val chat = ProviderInstance(UUID.randomUUID().toString(), "Text fixture", ProviderType.openAI,
                    ProviderCredential.apiKey, customBaseURL = chatServer.baseUrl + "/v1")
                try {
                    assertTrue(providers.addApiKeyInstanceChecked(agnes, "fixture-agnes-key"))
                    assertTrue(providers.addApiKeyInstanceChecked(chat, "fixture-chat-key"))
                    val reader = ModelEntry(chat.id, LLMModel("poolside/laguna-xs-2.1", "Laguna XS 2.1", "text-fixture",
                        inputModalities = listOf("text"), outputModalities = listOf("text")))
                    providers.addEntry(reader)
                    val editor = providers.entriesFor(agnes.id).single { it.model.id == AgnesImages.DEFAULT }
                    val identity = AutoModelStore.identity(editor, agnes)
                    AutoModelStore.setImageApproved(context, identity, true)
                    AutoModelStore.setEnabled(context, true)
                    AutoModelStore.setAllowUnverifiedAutomaticCost(context, false)
                    ModelCostGuard.setAllowedForCurrentProcess(false)
                    approvals.setLevel("image_generation", OffloadPermissionManager.PermissionLevel.ASK_ONCE)
                    val session = runBlocking {
                        chats.createSession(reader.model.id, title = "Reference fixture", memoryEnabled = false).also {
                            chats.updateSessionBinding(it.id, """{"type":"entry","entryId":"${reader.id}"}""", reader.model.id)
                        }
                    }.id
                    sid = session
                    fun createVm() = ChatViewModel(session, chats, providers, context).also {
                        it.nmSetProfileOverride(null)
                    }
                    fun send(text: String = caption) {
                        val model = checkNotNull(vm)
                        model.addAttachment(InputAttachment(fileName = "reference.png", uri = Uri.fromFile(localPhoto),
                            mimeType = "image/png", kind = InputAttachment.Kind.IMAGE))
                        model.sendMessage(text)
                    }
                    compose.runOnUiThread { vm = createVm(); send() }
                    compose.setContent {
                        MinisTheme {
                            CompositionLocalProvider(LocalMarkdownSessionId provides session) {
                                val instance = vm
                                val rows = instance?.messages?.collectAsState()?.value.orEmpty()
                                val answer = rows.lastOrNull { it.role == "assistant" && it.content.startsWith("![](") }
                                if (answer != null) Box(Modifier.width(120.dp).testTag("reference-result")) {
                                    StreamingMarkdownText(answer.content, isStreaming = false)
                                }
                                OffloadPermissionDialog(chatSessionId = session)
                            }
                        }
                    }
                    compose.waitUntil(15_000) { approvals.pendingRequest.value?.sessionId == session }
                    assertEquals(0, chatServer.imagePosts.size)
                    assertTrue(checkNotNull(approvals.pendingRequest.value).oneTimeOnly)
                    compose.onNodeWithText(context.getString(R.string.offload_perm_allow_once)).performClick()
                    compose.waitUntil(15_000) { vm?.nmImageDiagnostic?.value?.dispatch == DiagnosticReport.ImageDispatch.IMAGE_SAVED && vm?.isStreaming?.value == false }
                    fun checkBlueDisplayed() {
                        val node = compose.onNodeWithTag("reference-result")
                        compose.waitUntil(10_000) {
                            runCatching {
                                val image = node.assertIsDisplayed().captureToImage().asAndroidBitmap()
                                image.width > 12 && image.height > 12 &&
                                    image.getPixel(image.width / 2, image.height / 2) == android.graphics.Color.BLUE
                            }.getOrDefault(false)
                        }
                    }
                    checkBlueDisplayed()
                    val posted = chatServer.imagePosts.single()
                    assertEquals("Bearer fixture-agnes-key", posted.authorization)
                    assertEquals(AgnesImages.DEFAULT, posted.body.getString("model"))
                    assertEquals(caption, posted.body.getString("prompt"))
                    assertEquals("576x1024", posted.body.getString("size"))
                    val extra = posted.body.getJSONObject("extra_body")
                    assertEquals(setOf("response_format"), extra.keys().asSequence().toSet())
                    assertEquals("url", extra.getString("response_format"))
                    val reference = posted.body.getJSONArray("image").getString(0)
                    assertArrayEquals(photo, Base64.getDecoder().decode(reference.substringAfter(',')))
                    val user = checkNotNull(vm?.messages?.value?.firstOrNull { it.isLocalReferenceEdit })
                    assertArrayEquals(photo, File(checkNotNull(user.imageUris.single().path)).readBytes())
                    assertEquals(DiagnosticReport.ImageRoute.AUTOMATIC_AGNES_EDIT, vm?.nmImageDiagnostic?.value?.route)
                    // Stop the second edit before sending. Only the distinct queued edit may ask next.
                    compose.runOnIdle { send() }
                    compose.waitUntil(15_000) { approvals.pendingRequest.value?.sessionId == session }
                    val stoppedRequest = checkNotNull(approvals.pendingRequest.value)
                    val queuedCaption = "duplique a modelo e faça uma identifca só lado dela"
                    val draft = InputAttachment(fileName = "draft.png", uri = Uri.fromFile(localPhoto),
                        mimeType = "image/png", kind = InputAttachment.Kind.IMAGE)
                    val draftText = "Rascunho ainda não enviado"
                    compose.runOnIdle {
                        val model = checkNotNull(vm)
                        send(queuedCaption)
                        assertEquals(queuedCaption, model.promptQueue.value.single().text)
                        model.setInputText(draftText)
                        model.addAttachment(draft)
                        model.cancelStream()
                    }
                    compose.waitUntil(15_000) {
                        approvals.pendingRequest.value?.let { it.sessionId == session && it.requestId != stoppedRequest.requestId } == true
                    }
                    compose.runOnIdle {
                        val model = checkNotNull(vm)
                        assertTrue(checkNotNull(approvals.pendingRequest.value).oneTimeOnly)
                        assertEquals(1, chatServer.imagePosts.size)
                        assertTrue(model.promptQueue.value.isEmpty())
                        assertEquals(queuedCaption, model.messages.value.last { it.isLocalReferenceEdit }.content)
                        assertEquals(draftText, model.inputText.value)
                        assertEquals(listOf(draft), model.attachments.value)
                        model.cancelStream()
                    }
                    compose.waitUntil(10_000) { approvals.pendingRequest.value == null }
                    checkBlueDisplayed()
                    compose.runOnIdle { vm?.viewModelScope?.cancel(); vm = createVm() }
                    compose.waitUntil(15_000) { vm?.messages?.value?.count { it.isLocalReferenceEdit } == 3 }
                    checkBlueDisplayed()
                    compose.runOnIdle {
                        val restored = checkNotNull(vm)
                        assertFalse(restored.canResume.value)
                        restored.resume()
                        restored.retryLast()
                        val saved = restored.messages.value.filter { it.isLocalReferenceEdit }
                        assertEquals(listOf(caption, caption, queuedCaption), saved.map { it.content })
                        saved.forEach { assertArrayEquals(photo, File(checkNotNull(it.imageUris.single().path)).readBytes()) }
                        assertNull(restored.editMessage(saved.last().id))
                        restored.retryFromMessage(saved.last().id)
                        assertFalse(restored.isStreaming.value)
                    }
                    assertEquals(1, chatServer.imagePosts.size)
                    assertEquals(0, chatServer.posts.size)
                    assertTrue(AutoModelStore.enabled(context))
                    assertFalse(ModelCostGuard.permits())
                    assertFalse(AutoModelStore.allowUnverifiedAutomaticCost(context))
                } finally { providers.removeInstance(chat.id) }
            }
        } finally {
            ImageGen.nmAgnesWireFixture = null
            compose.runOnUiThread { vm?.viewModelScope?.cancel(); vm = null }
            sid?.let { id ->
                approvals.clearSessionGrants(id)
                runBlocking { chats.deleteSession(id) }
                MediaStore(context).deleteSessionMedia(id)
                File(context.filesDir, "minis-sessions/$id").deleteRecursively()
            }
            localPhoto.delete()
            providers.removeInstance(agnes.id)
            approvals.setLevel("image_generation", level)
            AutoModelStore.setEnabled(context, wasAutomatic)
            AutoModelStore.setAllowUnverifiedAutomaticCost(context, wasAutomaticCost)
            ModelCostGuard.setAllowedForCurrentProcess(wasCost)
        }
    }
}
