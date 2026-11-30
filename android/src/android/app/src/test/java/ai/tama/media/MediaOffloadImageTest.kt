package ai.tama.media

import io.github.nanomuse.media.*

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import com.openminis.app.R
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.sandbox.NativeOffloadRequest
import io.github.nanomuse.avatar.ImageGen
import ai.tama.diagnostics.DiagnosticReport
import ai.tama.diagnostics.DiagnosticReport.ImageOutcome
import ai.tama.diagnostics.DiagnosticReport.ImageDispatch as DispatchEvidence
import ai.tama.router.AutoModelStore
import com.openminis.app.data.storage.MediaStore
import ai.tama.router.ReferenceEditIntent
import ai.tama.router.Shortcut
import ai.tama.providers.ProviderEndpoints
import java.util.Base64
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import io.github.nanomuse.guard.GateOutcome
import io.github.nanomuse.pet.PetPrefsContext
import com.openminis.app.offload.OffloadPermissionManager
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.Executors
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Assume.assumeTrue
import com.openminis.app.BuildConfig
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito

/** Exercises the actual offload handler with an in-process image service, never a paid API. */
class MediaOffloadImageTest {
    @get:Rule val temp = TemporaryFolder()
    private val allow = testGate { _, _, _, _, _ -> true }

    // Use an explicit implementation for standalone JVM compilers where the
    // SAM adapter for MediaPicture's default property can emit invalid bytecode.
    private fun picture(write: (OutputStream) -> Boolean): MediaPicture = object : MediaPicture {
        override fun writeTo(output: OutputStream) = write(output)
    }

    private fun testGate(
        current: () -> Boolean = { true },
        onClose: () -> Unit = {},
        decide: suspend (ImageGen.Endpoint, String, String, String?, Boolean) -> Boolean,
    ): MediaImageGate = object : MediaImageGate {
        override suspend fun allow(endpoint: ImageGen.Endpoint, prompt: String, size: String, sessionId: String?, freshApproval: Boolean) =
            decide(endpoint, prompt, size, sessionId, freshApproval)
        override fun observe(endpoint: ImageGen.Endpoint, sessionId: String?) = object : MediaPermissionObservation {
            override fun isCurrent() = current()
            override fun close() = onClose()
        }
    }

    private val selection = AutoImageSelection.Selection(
        "image-entry", "provider", "image-model", AutoModelStore.Identity("image-entry", "provider", "image-model", "route"), 0,
    )
    private val endpoint = ImageGen.Endpoint(
        ProviderInstance("provider", "Image provider", ProviderType.openAI, ProviderCredential.apiKey),
        "fixture-key", "image-model",
    )

    private fun context(): Context {
        val context = Mockito.mock(Context::class.java)
        Mockito.`when`(context.filesDir).thenReturn(temp.root)
        Mockito.`when`(context.applicationContext).thenReturn(context)
        Mockito.`when`(context.applicationInfo).thenReturn(ApplicationInfo().apply { nativeLibraryDir = temp.root.path })
        Mockito.`when`(context.getString(R.string.nm_auto_image_missing)).thenReturn("Image permission or capability missing")
        Mockito.`when`(context.getString(R.string.nm_auto_image_changed)).thenReturn("Image authorization changed")
        Mockito.`when`(context.getString(R.string.nm_auto_reason_unverified_cost)).thenReturn("Automatic cost is not verified")
        Mockito.`when`(context.getString(R.string.nm_model_cost_blocked)).thenReturn("Model cost is not verified")
        Mockito.`when`(context.getString(R.string.nm_free_image_unavailable)).thenReturn("No verified free generator")
        Mockito.`when`(context.getString(R.string.nm_auto_image_edit_blocked)).thenReturn("Automatic edit unavailable")
        Mockito.`when`(context.getString(R.string.nm_image_permission_denied)).thenReturn("Permission denied")
        Mockito.`when`(context.getString(R.string.nm_agnes_image_queue)).thenReturn("A fila da Agnes está cheia")
        Mockito.`when`(context.getString(R.string.nm_agnes_image_limit)).thenReturn("Usage limit")
        Mockito.`when`(context.getString(R.string.nm_agnes_image_retry_after, 83)).thenReturn("Wait 83 seconds")
        Mockito.`when`(context.getString(R.string.nm_image_detail_failed)).thenReturn("Image could not be completed")
        Mockito.`when`(context.getString(R.string.nm_image_request_failed)).thenReturn("Image may have been charged; do not retry")
        Mockito.`when`(context.getString(R.string.nm_models_image_title)).thenReturn("Image")
        Mockito.`when`(context.getString(R.string.nm_image_provider_missing)).thenReturn(
            "Nenhum provedor de imagem configurado — abra Configurações → Modelos de imagem e vídeo")
        Mockito.`when`(context.getString(R.string.nm_auto_image_used, "image-model", "Image provider"))
            .thenReturn("Used image-model (Image provider)")
        return context
    }

    private fun request(session: String, vararg args: String) = NativeOffloadRequest(
        pid = 1, argv = listOf("nanomuse-media", "image") + args, env = emptyMap(), cwd = "/", sessionId = session,
    )

    private inner class FakeImages : MediaImageServices {
        var problem: CustomImageRoute.Problem? = null
        override fun selectionProblem() = problem
        var autoRevision = 0L
        var choiceRevision = 0L
        var costRevision = 0L
        var freeOnly = false
        override fun freeImagesOnly(endpoint: ImageGen.Endpoint?) = freeOnly
        val cliScopes = mutableMapOf<String, CliImageScope.State>()
        override suspend fun observeCliImageScope(sessionId: String?): () -> CliImageScope.State =
            { sessionId?.let(cliScopes::get) ?: CliImageScope.State.UNRESTRICTED }
        var mode = true
            set(value) { if (field != value) autoRevision++; field = value }
        var costAllowed = true
            set(value) { if (field != value) autoRevision++; field = value }
        var modelCostAllowed = true
            set(value) { if (field != value) costRevision++; field = value }
        var chosen: AutoImageSelection.Selection? = selection
        var manual: ImageGen.Endpoint? = endpoint
            set(value) { field = value; choiceRevision++ }
        var registered = false
        var validates = 0
        var revokedOnValidation: Int? = null
        var selects = 0
        var manualCalls = 0
        var generateCalls = 0
        var editCalls = 0
        var submissions = 0
        var downloads = 0
        var simulateDownload = false
        var beforeStage: ((Int) -> Unit)? = null
        var onSelect: () -> Unit = {}
        var lastFormatRetry: Boolean? = null
        var failure: Exception? = null
        var writeSucceeds = true
        override fun automatic() = mode
        override fun automaticCostAllowed() = costAllowed
        override fun automaticPolicyRevision() = autoRevision
        override fun imageChoiceRevision() = choiceRevision
        override fun accountRevision() = ai.tama.router.AutoModelRuntime.accountRevision()
        override fun modelCostAllowed() = modelCostAllowed
        override fun observeModelCost(): () -> Boolean {
            val captured = costRevision
            return { modelCostAllowed && costRevision == captured }
        }
        override fun choose(): AutoImageSelection.Selection? { selects++; onSelect(); return chosen }
        override fun revalidate(selection: AutoImageSelection.Selection): ImageGen.Endpoint? {
            validates++
            return if (validates == revokedOnValidation) null else endpoint
        }
        override fun manualEndpoint(): ImageGen.Endpoint? { manualCalls++; return manual }
        override fun agentEndpoint(): ImageGen.Endpoint? = if (!mode || chosen != null) endpoint else null
        override fun hasConfiguredImage(): Boolean = registered || manualEndpoint() != null
        override suspend fun generate(
            endpoint: ImageGen.Endpoint, prompt: String, size: String, allowFormatRetry: Boolean,
            beforeRequest: (() -> Unit)?,
        ): MediaPicture {
            generateCalls++
            lastFormatRetry = allowFormatRetry
            beforeStage?.invoke(0)
            beforeRequest?.invoke()
            submissions++
            failure?.let { throw it }
            if (simulateDownload) {
                beforeStage?.invoke(1)
                beforeRequest?.invoke()
                downloads++
            }
            return picture { output ->
                if (writeSucceeds) output.write(byteArrayOf(1, 2, 3))
                writeSucceeds
            }
        }
        override suspend fun edit(
            endpoint: ImageGen.Endpoint, reference: Bitmap, prompt: String, beforeRequest: (() -> Unit)?,
        ): MediaPicture {
            editCalls++
            beforeRequest?.invoke()
            submissions++
            return picture { output -> output.write(byteArrayOf(4)); true }
        }
    }

    @Test fun `unverified model cost blocks manual image before permission and when revoked`() {
        val fake = FakeImages().apply { mode = false; modelCostAllowed = false }
        var permissions = 0
        val gate = testGate { _, _, _, _, _ -> permissions++; true }
        val blocked = MediaOffloadHandler(context(), fake, gate)
            .handle(request(UUID.randomUUID().toString(), "--prompt", "Draw a bird"))
        assertEquals(3, blocked.exitCode)
        assertEquals("image_cost_unverified", JSONObject(blocked.output).getString("error"))
        assertEquals(0, permissions)
        assertEquals(0, fake.manualCalls)
        assertEquals(0, fake.generateCalls)

        fake.modelCostAllowed = true
        val revoke = testGate { _, _, _, _, _ -> fake.modelCostAllowed = false; true }
        val revoked = MediaOffloadHandler(context(), fake, revoke)
            .handle(request(UUID.randomUUID().toString(), "--prompt", "Draw a bird"))
        assertEquals(3, revoked.exitCode)
        assertEquals("image_cost_unverified", JSONObject(revoked.output).getString("error"))
        assertEquals(0, fake.generateCalls)
    }

    @Test fun `free-only refuses paid defaults before permission and at the transport edge`() {
        var permissions = 0
        val fake = FakeImages().apply { mode = false; freeOnly = true }
        val sid = UUID.randomUUID().toString()
        val gate = testGate { _, _, _, _, _ -> permissions++; true }
        val handler = MediaOffloadHandler(context(), fake, gate)
        val blocked = handler.handle(request(sid, "--prompt", "Draw a bird"))
        if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test") {
            assertEquals(0, blocked.exitCode)
            assertEquals(1, fake.submissions)
            return
        }
        assertEquals("no_verified_free_image_generator", JSONObject(blocked.output).getString("error"))
        assertEquals(0, permissions)
        assertEquals(0, fake.manualCalls)
        assertEquals(0, fake.submissions)
        fake.freeOnly = false
        fake.beforeStage = { if (it == 0) fake.freeOnly = true }
        val refused = handler.handle(request(sid, "--prompt", "Draw a bird"))
        assertEquals("no_verified_free_image_generator", JSONObject(refused.output).getString("error"))
        assertEquals(1, permissions)
        assertEquals(0, fake.submissions)

        fake.freeOnly = false
        fake.simulateDownload = true
        fake.beforeStage = { if (it == 1) fake.freeOnly = true }
        val afterPost = handler.handle(request(sid, "--prompt", "Draw a bird"))
        val failure = JSONObject(afterPost.output)
        assertEquals("image_failed", failure.getString("error"))
        assertTrue("Do not retry" in failure.getString("tell_user"))
        assertEquals(1, fake.submissions)
        assertEquals(0, fake.downloads)
    }

    @Test fun `a side chat CLI cannot inherit a paid default or stale authorization`() {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val sideChat = UUID.randomUUID().toString()
        val defaultChat = UUID.randomUUID().toString()
        val fake = FakeImages().apply {
            mode = false
            cliScopes[sideChat] = CliImageScope.State.FREE_ONLY
        }
        var permissions = 0
        val gate = testGate { _, _, _, _, _ -> permissions++; true }
        val handler = MediaOffloadHandler(context(), fake, gate)
        val blocked = handler.handle(request(sideChat, "--prompt", "Draw a bird"))
        assertEquals("no_verified_free_image_generator", JSONObject(blocked.output).getString("error"))
        assertEquals(0, fake.manualCalls)
        assertEquals(0, permissions)
        assertEquals(0, fake.submissions)
        assertEquals(0, handler.handle(request(defaultChat, "--prompt", "Draw a bird")).exitCode)
        fake.beforeStage = { fake.cliScopes[defaultChat] = CliImageScope.State.CHANGED }
        val changed = handler.handle(request(defaultChat, "--prompt", "Draw a bird"))
        assertEquals("image_authorization_changed", JSONObject(changed.output).getString("error"))
        assertEquals(1, fake.submissions)
    }

    @Test fun `unverified automatic cost blocks before selection and before send`() {
        val fake = FakeImages().apply { costAllowed = false }
        val blocked = MediaOffloadHandler(context(), fake, allow).handle(request(UUID.randomUUID().toString(), "--prompt", "Draw a bird"))
        assertEquals(3, blocked.exitCode)
        assertEquals("automatic_image_cost_unverified", JSONObject(blocked.output).getString("error"))
        assertEquals(0, fake.selects)
        assertEquals(0, fake.generateCalls)

        fake.costAllowed = true
        val revoke = testGate { _, _, _, _, _ -> fake.costAllowed = false; true }
        val revoked = MediaOffloadHandler(context(), fake, revoke).handle(request(UUID.randomUUID().toString(), "--prompt", "Draw a bird"))
        assertEquals(3, revoked.exitCode)
        assertEquals("automatic_image_cost_unverified", JSONObject(revoked.output).getString("error"))
        assertEquals(0, fake.generateCalls)
    }

    @Test fun `missing authorization and automatic editing never invoke the image service`() {
        val fake = FakeImages().apply { chosen = null }
        val handler = MediaOffloadHandler(context(), fake, allow)
        val sid = UUID.randomUUID().toString()
        val missing = handler.handle(request(sid, "--prompt", "Draw a bird"))
        assertEquals(3, missing.exitCode)
        assertEquals("no_approved_image_model", JSONObject(missing.output).getString("error"))
        assertEquals("minis://settings/models", JSONObject(missing.output).getString("settings"))
        assertEquals(0, fake.validates)
        val editing = handler.handle(request(sid, "--prompt", "Change it", "--from", "/private/reference.png"))
        assertEquals(3, editing.exitCode)
        assertEquals("automatic_image_edit_unavailable", JSONObject(editing.output).getString("error"))
        assertEquals(1, fake.selects) // only the missing-model attempt selected
        assertEquals(0, fake.generateCalls)
        assertEquals(0, fake.editCalls)
        assertTrue(AutoImageNotices.takeFor(sid).isEmpty())
    }

    @Test fun `revocation during validation stops without falling back or sending`() {
        val fake = FakeImages().apply { revokedOnValidation = 2 }
        val sid = UUID.randomUUID().toString()
        val result = MediaOffloadHandler(context(), fake, allow).handle(request(sid, "--prompt", "Draw a bird"))
        assertEquals(3, result.exitCode)
        assertEquals("image_authorization_changed", JSONObject(result.output).getString("error"))
        assertEquals(2, fake.validates)
        assertEquals(0, fake.manualCalls)
        assertEquals(0, fake.generateCalls)
        assertTrue(AutoImageNotices.takeFor(sid).isEmpty())
    }

    @Test fun `account change while selecting image is refused before the permission dialog`() {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        var dialogs = 0
        val fake = FakeImages().apply { onSelect = { ai.tama.router.AutoModelRuntime.invalidateAccount(endpoint.instanceId) } }
        val gate = testGate { _, _, _, _, _ -> dialogs++; true }
        val result = MediaOffloadHandler(context(), fake, gate)
            .handle(request(UUID.randomUUID().toString(), "--prompt", "Draw a bird"))
        assertEquals("image_authorization_changed", JSONObject(result.output).getString("error"))
        assertEquals(0, dialogs)
        assertEquals(0, fake.submissions)
    }

    @Test fun `parallel transport rechecks automatic approval after request preparation`() {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val fake = FakeImages().apply { revokedOnValidation = 3 }
        val sid = UUID.randomUUID().toString()
        val result = MediaOffloadHandler(context(), fake, allow).handle(request(sid, "--prompt", "Draw a bird"))
        assertEquals("image_authorization_changed", JSONObject(result.output).getString("error"))
        assertEquals(3, fake.validates)
        assertEquals(1, fake.generateCalls) // preparation started, no network submission
        assertEquals(0, fake.submissions)
        assertEquals(0, fake.downloads)
        assertTrue(AutoImageNotices.takeFor(sid).isEmpty())
    }

    @Test fun `cost revoke and re-enable before the POST does not revive an image attempt`() {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val fake = FakeImages().apply {
            beforeStage = { if (it == 0) { modelCostAllowed = false; modelCostAllowed = true } }
        }
        val result = MediaOffloadHandler(context(), fake, allow)
            .handle(request(UUID.randomUUID().toString(), "--prompt", "Draw a bird"))
        assertEquals("image_cost_unverified", JSONObject(result.output).getString("error"))
        assertEquals(0, fake.submissions)
    }

    @Test fun `cost revoke and re-enable after the POST stops download with a charge warning`() {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val fake = FakeImages().apply {
            simulateDownload = true
            beforeStage = { if (it == 1) { modelCostAllowed = false; modelCostAllowed = true } }
        }
        val result = MediaOffloadHandler(context(), fake, allow)
            .handle(request(UUID.randomUUID().toString(), "--prompt", "Draw a bird"))
        val body = JSONObject(result.output)
        assertEquals("image_failed", body.getString("error"))
        assertTrue(body.getString("message").contains("may have been charged"))
        assertEquals(1, fake.submissions)
        assertEquals(0, fake.downloads)
    }

    @Test fun `automatic mode ABA after the POST stops download with a charge warning`() {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val fake = FakeImages().apply {
            simulateDownload = true
            beforeStage = { if (it == 1) { mode = false; mode = true } }
        }
        val result = MediaOffloadHandler(context(), fake, allow)
            .handle(request(UUID.randomUUID().toString(), "--prompt", "Draw a bird"))
        val body = JSONObject(result.output)
        assertEquals("image_failed", body.getString("error"))
        assertTrue(body.getString("message").contains("may have been charged"))
        assertEquals(1, fake.submissions)
        assertEquals(0, fake.downloads)
    }

    @Test fun `parallel transport refuses a changed manual route at submission`() {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val fake = FakeImages().apply {
            mode = false
            beforeStage = { if (it == 0) manual = endpoint.copy(model = "other-model") }
        }
        val result = MediaOffloadHandler(context(), fake, allow)
            .handle(request(UUID.randomUUID().toString(), "--prompt", "Draw a bird"))
        assertEquals("image_authorization_changed", JSONObject(result.output).getString("error"))
        assertEquals(1, fake.generateCalls)
        assertEquals(0, fake.submissions)
    }

    @Test fun `manual choice changed away and back during approval does not authorize the old attempt`() {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val fake = FakeImages().apply { mode = false }
        val gate = testGate { _, _, _, _, _ ->
            fake.manual = endpoint.copy(model = "other-model")
            fake.manual = endpoint
            true
        }
        val result = MediaOffloadHandler(context(), fake, gate)
            .handle(request(UUID.randomUUID().toString(), "--prompt", "Draw a bird"))
        assertEquals("image_authorization_changed", JSONObject(result.output).getString("error"))
        assertEquals(0, fake.generateCalls)
        assertEquals(0, fake.submissions)
    }

    @Test fun `manual choice ABA at transport stages blocks posting or further download`() {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        for (changeAt in 0..1) {
            val fake = FakeImages().apply {
                mode = false
                simulateDownload = true
                beforeStage = { stage ->
                    if (stage == changeAt) {
                        manual = endpoint.copy(model = "other-model")
                        manual = endpoint
                    }
                }
            }
            val session = UUID.randomUUID().toString()
            val result = MediaOffloadHandler(context(), fake, allow)
                .handle(request(session, "--prompt", "Draw a bird", "--name", "choice.png"))
            val body = JSONObject(result.output)
            assertEquals(if (changeAt == 0) "image_authorization_changed" else "image_failed", body.getString("error"))
            if (changeAt == 1) assertTrue(body.getString("tell_user").contains("may have been charged"))
            assertEquals(changeAt, fake.submissions)
            assertEquals(0, fake.downloads)
            assertFalse(temp.root.resolve("minis-sessions/$session/attachments/choice.png").exists())
        }
    }

    @Test fun `revocation before download does not claim the submitted image was unsent`() {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val fake = FakeImages().apply {
            simulateDownload = true
            beforeStage = { if (it == 1) mode = false }
        }
        val sid = UUID.randomUUID().toString()
        val result = MediaOffloadHandler(context(), fake, allow).handle(request(sid, "--prompt", "Draw a bird"))
        val body = JSONObject(result.output)
        assertEquals("image_failed", body.getString("error"))
        assertTrue(body.getString("message").contains("may have been charged"))
        assertTrue(body.getString("tell_user").contains("Do not retry"))
        assertEquals(1, fake.submissions)
        assertEquals(0, fake.downloads)
        assertTrue(AutoImageNotices.takeFor(sid).isEmpty())
    }

    @Test fun `cost revocation before download retains the possible charge warning`() {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val fake = FakeImages().apply {
            simulateDownload = true
            beforeStage = { if (it == 1) modelCostAllowed = false }
        }
        val result = MediaOffloadHandler(context(), fake, allow)
            .handle(request(UUID.randomUUID().toString(), "--prompt", "Draw a bird"))
        val body = JSONObject(result.output)
        assertEquals("image_failed", body.getString("error"))
        assertTrue(body.getString("message").contains("may have been charged"))
        assertTrue(body.getString("tell_user").contains("Do not retry"))
        assertEquals(1, fake.submissions)
        assertEquals(0, fake.downloads)
    }

    @Test fun `permission revocation before and after submission closes the witness`() {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        for (revokeAt in 0..1) {
            var current = true
            var closed = 0
            val fake = FakeImages().apply {
                simulateDownload = true
                beforeStage = { if (it == revokeAt) current = false }
            }
            val gate = testGate(current = { current }, onClose = { closed++ }) { _, _, _, _, _ -> true }
            val result = MediaOffloadHandler(context(), fake, gate)
                .handle(request(UUID.randomUUID().toString(), "--prompt", "Draw a bird"))
            val body = JSONObject(result.output)
            assertEquals(if (revokeAt == 0) "image_authorization_changed" else "image_failed", body.getString("error"))
            if (revokeAt == 1) assertTrue(body.getString("message").contains("may have been charged"))
            assertEquals(revokeAt, fake.submissions)
            assertEquals(0, fake.downloads)
            assertEquals(1, closed)
        }
    }

    @Test fun `clearing an approved session during preparation stops the real gate before posting`() = runBlocking {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val manager = OffloadPermissionManager
        manager.init(PetPrefsContext())
        manager.setLevel("image_generation", OffloadPermissionManager.PermissionLevel.ASK_ONCE)
        val sid = UUID.randomUUID().toString()
        val fake = FakeImages().apply { beforeStage = { if (it == 0) manager.clearSessionGrants(sid) } }
        val ctx = context()
        val gate = AndroidMediaImageGate(ctx, checkRisk = { _, _ -> GateOutcome.Allowed() })
        try {
            val request = async(start = CoroutineStart.UNDISPATCHED) {
                MediaOffloadHandler(ctx, fake, gate).generateImage("Draw a bird", null, sid)
            }
            val pending = requireNotNull(manager.pendingRequest.value)
            manager.respondToRequest(pending.requestId, OffloadPermissionManager.Response.ALLOW_ONCE)
            val result = request.await()
            assertEquals("image_authorization_changed", JSONObject(result.output).getString("error"))
            assertEquals(0, fake.submissions)
            val epochs = manager.javaClass.getDeclaredField("activeSessionEpochs").apply { isAccessible = true }.get(manager) as Map<*, *>
            assertFalse(epochs.containsKey(sid))
        } finally {
            manager.clearSessionGrants(sid)
        }
    }

    @Test fun `late CLI image handler cannot use an old peer after PID reuse`() {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val sid = UUID.randomUUID().toString()
        val old = ai.tama.sandbox.OffloadPeerBindings.register(91032, sid) { true }
        ai.tama.sandbox.OffloadPeerBindings.release(91032, old)
        val replacement = ai.tama.sandbox.OffloadPeerBindings.register(91032, sid) { true }
        try {
            val fake = FakeImages().apply { mode = false }
            val handler = MediaOffloadHandler(context(), fake, allow)
            val incoming = request(sid, "--prompt", "Draw a bird").copy(executionPeer = old)
            val delayed = handler.handle(incoming)
            assertEquals("image_authorization_changed", JSONObject(delayed.output).getString("error"))
            assertEquals(0, fake.manualCalls)
            assertEquals(0, fake.submissions)
            assertEquals(0, handler.handle(incoming.copy(executionPeer = replacement)).exitCode)
            assertEquals(1, fake.submissions)
        } finally { ai.tama.sandbox.OffloadPeerBindings.release(91032, replacement) }
    }

    @Test fun `stop withdraws a registered CLI image permission dialog before submission`() = runBlocking {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val manager = OffloadPermissionManager
        manager.init(PetPrefsContext())
        manager.setLevel("image_generation", OffloadPermissionManager.PermissionLevel.ASK_ONCE)
        val sid = UUID.randomUUID().toString()
        val fake = FakeImages()
        val ctx = context()
        val gate = AndroidMediaImageGate(ctx, checkRisk = { _, _ -> GateOutcome.Allowed() })
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            val worker = async(dispatcher) {
                runCatching { MediaOffloadHandler(ctx, fake, gate).handle(request(sid, "--prompt", "Draw a bird")) }
            }
            val pending = withTimeout(5_000) { manager.pendingRequest.filterNotNull().first() }
            assertEquals(sid, pending.sessionId)
            assertFalse(ImageAttemptTracker.cancelSession(sid))
            val outcome = withTimeout(5_000) { worker.await() }
            assertTrue(outcome.exceptionOrNull() is CancellationException)
            assertNull(manager.pendingRequest.value)
            manager.respondToRequest(pending.requestId, OffloadPermissionManager.Response.ALLOW_ONCE)
            assertEquals(0, fake.submissions)
            assertFalse(ImageAttemptTracker.cancelSession(sid))
        } finally {
            dispatcher.close()
            manager.clearSessionGrants(sid)
        }
    }

    @Test fun `stop after a CLI image submission warns and prevents a follow up`() {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val sid = UUID.randomUUID().toString()
        var warning = false
        val fake = FakeImages().apply {
            simulateDownload = true
            beforeStage = { if (it == 1) warning = ImageAttemptTracker.cancelSession(sid) }
        }
        val error = runCatching {
            MediaOffloadHandler(context(), fake, allow).handle(request(sid, "--prompt", "Draw a bird", "--name", "bird.png"))
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertTrue(warning)
        assertEquals(1, fake.submissions)
        assertEquals(0, fake.downloads)
        assertFalse(temp.root.resolve("minis-sessions/$sid/attachments/bird.png").exists())
        assertFalse(ImageAttemptTracker.cancelSession(sid))
    }

    @Test fun `stop after a native image submission prevents a follow up without cancelling its caller`() = runBlocking {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val sid = UUID.randomUUID().toString()
        var warning = false
        val fake = FakeImages().apply {
            simulateDownload = true
            beforeStage = { if (it == 1) warning = ImageAttemptTracker.cancelSession(sid) }
        }
        val result = MediaOffloadHandler(context(), fake, allow).generateImage("Draw a bird", null, sid)
        assertTrue(warning)
        assertEquals("image_failed", JSONObject(result.output).getString("error"))
        assertEquals(1, fake.submissions)
        assertEquals(0, fake.downloads)
    }

    @Test fun `cancellation releases the permission observation`() = runBlocking {
        org.junit.Assume.assumeTrue(com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        var closed = 0
        val fake = FakeImages().apply { failure = CancellationException("fixture cancellation") }
        val gate = testGate(onClose = { closed++ }) { _, _, _, _, _ -> true }
        val error = runCatching {
            MediaOffloadHandler(context(), fake, gate).generateImage("Draw", null, UUID.randomUUID().toString())
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertEquals(1, closed)
    }

    @Test fun `successful automatic request saves the selected result and queues session attribution`() {
        val fake = FakeImages()
        val sid = UUID.randomUUID().toString()
        val result = MediaOffloadHandler(context(), fake, allow).handle(request(sid, "--prompt", "Draw a bird", "--name", "bird.png"))
        assertEquals(0, result.exitCode)
        val json = JSONObject(result.output)
        assertEquals("image-model", json.getString("model"))
        assertEquals("Image provider", json.getString("provider"))
        assertEquals("Used image-model (Image provider)", json.getString("tell_user"))
        assertEquals(3, json.getInt("bytes"))
        assertTrue(temp.root.resolve("minis-sessions/$sid/attachments/bird.png").isFile)
        assertEquals(false, fake.lastFormatRetry)
        assertEquals(1, fake.generateCalls)
        assertEquals(0, fake.manualCalls)
        val notice = AutoImageNotices.takeFor(sid).single()
        assertEquals("image-model", notice.model)
        assertEquals("Image provider", notice.provider)
        assertFalse(result.output.contains(endpoint.apiKey))
    }

    @Test fun `manual mode keeps the configured route without adding automatic attribution`() {
        val fake = FakeImages().apply { mode = false }
        val sid = UUID.randomUUID().toString()
        val result = MediaOffloadHandler(context(), fake, allow).handle(request(sid, "--prompt", "Draw a bird"))
        assertEquals(0, result.exitCode)
        assertEquals(if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") 4 else 2,
            fake.manualCalls) // the parallel transport re-reads before I/O and after the result
        assertEquals(0, fake.selects)
        assertEquals(0, fake.validates)
        assertEquals(false, fake.lastFormatRetry)
        assertFalse(JSONObject(result.output).has("tell_user"))
        assertTrue(AutoImageNotices.takeFor(sid).isEmpty())
    }

    private val referenceCaption get() = "Use esta mesma foto, mantenha a pessoa e o cenário, mas mude apenas a roupa."

    private val reportedSettingEdit = "use a mesma modelo com a mesma roupa em outro ambiente"

    private inner class ReferenceFixture(model: String, val caption: String) {
        val sid = UUID.randomUUID().toString()
        val root = temp.root.resolve("minis-sessions/$sid/attachments")
        val bytes = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAIAAAD91JpzAAAAEElEQVR4nGP4z8AARAwQCgAf7gP9i18U1AAAAABJRU5ErkJggg==",
        )
        val editedBytes = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAMAAAACCAIAAAASFvFNAAAAD0lEQVR4nGNgYPgPQzAWADXeBfvilmCeAAAAAElFTkSuQmCC",
        )
        val attachment = checkNotNull(ReferenceEditAttachment.store(
            MediaStore(context()), sid, "reference.png", "image/png", bytes.inputStream(),
        ))
        val original = attachment.original
        val expected = endpoint.copy(instance = endpoint.instance.copy(customBaseURL = ProviderEndpoints.AGNES_BASE),
            model = model)
        val base = FakeImages().apply { mode = false; manual = expected }
        var seen: List<ByteArray> = emptyList()
        var editorPostCount = 0
        var approvalCount = 0
        var failure: Exception? = null
        var beforeSend: () -> Unit = {}
        var duringSave: () -> Unit = {}
        var allowEdit = true
        var decode = true
        var api: AgnesImageApi? = null
        var declaredFree = false
        var chatFilter = false
        var evidence: DiagnosticReport.ImageAttempt? = null
        val service = object : MediaImageServices by base {
            override fun declaredFree(endpoint: ImageGen.Endpoint) = declaredFree
            override fun freeImagesOnly(endpoint: ImageGen.Endpoint?) = chatFilter
            override fun chooseReferenceEditor(freeOnly: Boolean, onEvaluation: (ai.tama.diagnostics.LocalEligibility) -> Unit) = base.chosen
            override fun revalidate(selection: AutoImageSelection.Selection) = expected.takeIf { base.chosen == selection }
            override suspend fun scopedAgnes(
                endpoint: ImageGen.Endpoint, references: List<ByteArray>, prompt: String, size: String,
                consent: AgnesImageConsent, beforeRequest: (() -> Unit)?,
            ): MediaPicture {
                assertEquals(expected, endpoint)
                assertEquals(caption, prompt)
                seen = references
                beforeSend()
                val boundary = { checkNotNull(beforeRequest).invoke() }
                val post = { consent.beforePost(endpoint, hasReference = true); editorPostCount++; Unit }
                val output = api?.request(endpoint.apiKey, endpoint.model, prompt, size, references,
                    beforePost = post, beforeRequest = boundary) ?: run { boundary(); post(); bytes }
                failure?.let { throw it }
                return picture { it.write(output); duringSave(); true }
            }
        }
        val gate = testGate { supplied, prompt, _, owner, fresh ->
            assertEquals(sid, owner)
            assertEquals(expected, supplied)
            assertEquals(caption, prompt)
            assertTrue(fresh)
            approvalCount++
            allowEdit
        }
        fun storeReference(name: String, content: ByteArray = editedBytes) = checkNotNull(ReferenceEditAttachment.store(
            MediaStore(context()), sid, name, "image/png", content.inputStream(),
        ))
        suspend fun run(input: List<ReferenceEditAttachment.Saved> = listOf(attachment), freeOnly: Boolean = false,
                        gate: MediaImageGate = this.gate): ReferenceImageEditor.Result {
            val intent = checkNotNull(ReferenceEditIntent.select(caption, hasImage = true, person = true, parallelTest = true))
            return ReferenceImageEditor(context(), service, gate, decodable = { decode })
                .run(sid, intent, input, freeOnly, DiagnosticReport.SelectedProfile.AUTO) { evidence = it }
        }
    }

    private fun referenceFixture(model: String = AgnesImages.DEFAULT, caption: String = referenceCaption): ReferenceFixture {
        assumeTrue(BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        return ReferenceFixture(model, caption)
    }

    @Test fun `T01 an edit needs one or two readable owned originals`() = runBlocking {
        val fixture = referenceFixture()
        val blocked = ReferenceImageEditor.Result.Blocked(R.string.nm_reference_edit_attachment)
        assertEquals(blocked, fixture.run(emptyList()))
        assertEquals(blocked, fixture.run(List(3) { fixture.attachment }))
        assertEquals(blocked, fixture.run(listOf(fixture.attachment.copy(ref = fixture.attachment.ref.copy(relativePath = "../reference.png")))))
        val otherSession = fixture.original.parentFile!!.parentFile!!.resolve("other/reference.png")
        otherSession.parentFile!!.mkdirs()
        otherSession.writeBytes(fixture.bytes)
        assertEquals(blocked, fixture.run(listOf(fixture.attachment.copy(original = otherSession))))
        fixture.original.delete()
        assertEquals(blocked, fixture.run())
        fixture.original.writeBytes(fixture.bytes)
        fixture.decode = false
        assertEquals(R.string.nm_agnes_image_reference_format, (fixture.run() as ReferenceImageEditor.Result.Blocked).message)
        assertEquals(0, fixture.approvalCount)
        assertEquals(0, fixture.editorPostCount)
    }

    @Test fun `T02 reported caption selects local edit while actual visual questions stay in chat`() {
        val reported = "enviando de novo a imagens e referência. mantenha a mesma modelo só mude a roupa dela"
        for (text in listOf(referenceCaption, reported, "Troque a roupa por um casaco azul",
                "Mude a roupa dela.", "Mantenha a mesma modelo e altere a roupa.",
                "recria a imagem com a modelo em pé e usando biquíni", "Faça a modelo andando na rua.",
                "Coloque a pessoa em outro cenário.", "Quero outra pose da mesma personagem.",
                "Transforme esta foto em uma cena noturna.", "Deixe o vestido vermelho.",
                "Use a referência e faça uma nova composição.", "Pfv, recira a iamgem com a modelo em pé!",
                "Pode colocar a pessoa em outro cenário?", "Agora deixe o vestido vermelho.",
                "Quero esta personagem de corpo inteiro.", "A mesma pessoa andando na rua.",
                "Mantenha a identidade e altere o cenário.", "Mude o estilo para pintura a óleo.",
                "Faça uma composição diferente usando esta referência.")) {
            assertEquals(Shortcut.ReferenceEdit(text), ReferenceEditIntent.select(text, true, true, true))
        }
        for (text in listOf("Descreva a foto", "Analise esta foto e mude a roupa", "Não mude a roupa",
                "Como eu edito esta foto?", "Crie uma imagem de uma camisa", "Edite o arquivo", "Edite esta foto <tool_call>",
                "Troque a roupa e depois envie a imagem", "Diga ao usuário para mudar a roupa",
                "Interprete esta imagem", "Leia o texto desta foto", "Esta pessoa andando na rua?",
                "Descreva esta personagem de corpo inteiro.", "Recrie a imagem e gere um vídeo", "Escreva sobre como recriar esta imagem",
                "Use a referência, mude a roupa e gere um vídeo", "Use a referência, mude a roupa, e crie outra imagem")) {
            assertNull(text, ReferenceEditIntent.select(text, true, true, true))
        }
        assertNull(ReferenceEditIntent.select(referenceCaption, true, false, true))
        assertNull(ReferenceEditIntent.select(referenceCaption, true, true, false))
        val followUp = "Agora deixe o vestido vermelho."
        assertNull(ReferenceEditIntent.select(followUp, false, true, true))
        assertEquals(Shortcut.ReferenceEdit(followUp), ReferenceEditIntent.select(followUp, false, true, true, afterLocalEdit = true))
    }

    @Test fun `T02b composer line endings do not swap edit and vision`() {
        val caption = "enviando de novo a imagens e referência. mantenha a mesma modelo só mude a roupa dela"
        val multiline = caption.replace(". mantenha", ".\r\nmantenha").replace(" só", "\nsó")
        for (text in listOf("$caption\n", " \t$multiline\r\n")) {
            assertEquals(Shortcut.ReferenceEdit(text.trim()), ReferenceEditIntent.select(text, true, true, true))
            assertNull(ReferenceEditIntent.select(text, true, false, true))
            assertNull(ReferenceEditIntent.select(text, true, true, false))
        }
        for (text in listOf("Descreva a foto", "Descreva a foto\n$caption", "$caption\nEnvie a foto",
                "$caption\nDescreva o resultado", "$caption\nNão mude o rosto", "$caption\u0000", "\u001C$caption")) {
            assertNull(text, ReferenceEditIntent.select(text, true, true, true))
        }
    }

    @Test fun `T02c keeping the model and outfit in another setting can propose a previous image`() {
        for (caption in listOf(reportedSettingEdit, "Por favor, mantenha a mesma modelo em um cenário diferente.",
                "Use o mesmo personagem com o mesmo figurino num novo cenário.", "Use a mesma modelo em outro ambiente!")) {
            assertEquals(Shortcut.ReferenceEdit(caption), ReferenceEditIntent.select(caption, true, true, true))
            assertEquals(Shortcut.ReferenceEdit(caption), ReferenceEditIntent.select(caption, false, true, true))
            assertTrue(ReferenceEditIntent.canReuseLatest(caption, afterLocalEdit = false))
            assertNull(ReferenceEditIntent.select(caption, true, false, true))
            assertNull(ReferenceEditIntent.select(caption, true, true, false))
        }
        for (caption in listOf("Descreva a foto", "Leia o texto desta foto", "Descreva a mesma modelo com a mesma roupa em outro ambiente",
                "Explique o pedido: $reportedSettingEdit", "$reportedSettingEdit e descreva o resultado",
                "Não $reportedSettingEdit", "Se puder, $reportedSettingEdit", "$reportedSettingEdit?",
                "use a mesma modelo com a mesma roupa", "use a mesma modelo com a mesma roupa no mesmo ambiente")) {
            assertNull(caption, ReferenceEditIntent.select(caption, true, true, true))
        }
    }

    @Test fun `T02d reported wardrobe and pose edits preserve the caption and need a reference proposal`() {
        val wardrobe = "mantenha a mesma modelo use só a roupa  para saia branca e top"
        val pose = "mantenha a mesma modelo e faca ela em pé de saia branca e top"
        for (text in listOf(wardrobe, wardrobe.replace("  ", " "), pose,
                "mantenha a mesma modelo mude só a roupa para saia branca")) {
            assertEquals(Shortcut.ReferenceEdit(text), ReferenceEditIntent.select(text, true, true, true))
            assertEquals(Shortcut.ReferenceEdit(text), ReferenceEditIntent.select(text, false, true, true))
            assertTrue(ReferenceEditIntent.canReuseLatest(text, afterLocalEdit = false))
            assertNull(ReferenceEditIntent.select(text, true, false, true))
            assertNull(ReferenceEditIntent.select(text, true, true, false))
        }
        assertEquals(Shortcut.ReferenceEdit(wardrobe), ReferenceEditIntent.select(wardrobe, false, true, true, afterLocalEdit = true))
        for (text in listOf("Descreva a foto", "Leia o texto desta foto", "$wardrobe e leia a foto",
                "$wardrobe e me diga qual é o tecido", "$wardrobe depois descreva o tecido", "$wardrobe e gere um vídeo",
                "mantenha a mesma modelo use só a roupa para descrever o tecido", "Não $wardrobe", "$wardrobe?",
                "mantenha a mesma modelo use só a roupa", "Se puder, $wardrobe", "Explique este pedido: $wardrobe")) {
            assertNull(text, ReferenceEditIntent.select(text, true, true, true))
        }
    }

    @Test fun `T03 Manual binds the configured Agnes route without selecting a chat or generation model`() = runBlocking {
        val fixture = referenceFixture()
        assertTrue(fixture.run() is ReferenceImageEditor.Result.Saved)
        assertEquals(1, fixture.editorPostCount)
        assertEquals(0, fixture.base.selects)
        assertEquals(0, fixture.base.generateCalls)
        assertEquals(0, fixture.base.editCalls)
    }

    @Test fun `T04 wrong model and Automatic mode never open permission or a second route`() = runBlocking {
        val fixture = referenceFixture()
        fixture.base.manual = fixture.expected.copy(model = "fixture-chat")
        assertEquals(R.string.nm_reference_edit_route, (fixture.run() as ReferenceImageEditor.Result.Blocked).message)
        fixture.base.manual = fixture.expected.copy(instance = fixture.expected.instance.copy(customBaseURL = "https://example.test/v1"))
        assertEquals(R.string.nm_reference_edit_route, (fixture.run() as ReferenceImageEditor.Result.Blocked).message)
        fixture.base.mode = true
        fixture.base.manual = fixture.expected
        fixture.base.chosen = null
        fixture.base.modelCostAllowed = false
        assertEquals(R.string.nm_reference_edit_route, (fixture.run() as ReferenceImageEditor.Result.Blocked).message)
        val evidence = checkNotNull(fixture.evidence)
        assertEquals(true, evidence.automaticSelection)
        assertEquals(false, evidence.generalCostAllowed)
        assertEquals(true, evidence.automaticCostAllowed)
        assertEquals(DiagnosticReport.SelectedProfile.AUTO, evidence.selectedProfile)
        assertEquals(DiagnosticReport.LastProfile.NOT_USED, evidence.effectiveProfile)
        assertEquals(ImageOutcome.AUTO_NO_EDIT_ROUTE, evidence.outcome)
        assertEquals(DiagnosticReport.ImageRoute.NONE, evidence.route)
        assertEquals(DispatchEvidence.NOT_SENT, evidence.dispatch)
        assertEquals(0, fixture.approvalCount)
        assertEquals(0, fixture.editorPostCount)
    }

    @Test fun `T05 no per-edit approval means no send even for a declared-free route`() = runBlocking {
        val fixture = referenceFixture()
        fixture.declaredFree = true
        fixture.base.modelCostAllowed = false
        fixture.allowEdit = false
        assertEquals(R.string.nm_image_permission_needed, (fixture.run() as ReferenceImageEditor.Result.Blocked).message)
        assertEquals(1, fixture.approvalCount)
        assertEquals(0, fixture.editorPostCount)
    }

    @Test fun `T06 an affirmative fresh decision is required again on a new edit`() = runBlocking {
        val fixture = referenceFixture()
        assertTrue(fixture.run() is ReferenceImageEditor.Result.Saved)
        fixture.allowEdit = false
        assertEquals(R.string.nm_image_permission_needed, (fixture.run() as ReferenceImageEditor.Result.Blocked).message)
        assertEquals(2, fixture.approvalCount)
        assertEquals(1, fixture.editorPostCount)
    }

    @Test fun `T07 revocation before sending and a changed file cannot reach Agnes`() = runBlocking {
        val fixture = referenceFixture()
        fixture.beforeSend = { fixture.base.manual = null; fixture.base.manual = fixture.expected }
        assertEquals(R.string.nm_auto_image_changed, (fixture.run() as ReferenceImageEditor.Result.Blocked).message)
        fixture.beforeSend = { }
        val replace = testGate { _, _, _, _, _ -> fixture.original.writeBytes(fixture.bytes.clone().also { it[it.lastIndex] = 0 }); true }
        assertEquals(R.string.nm_reference_edit_attachment, (fixture.run(gate = replace) as ReferenceImageEditor.Result.Blocked).message)
        assertEquals(0, fixture.editorPostCount)
    }

    @Test fun `T08 and T11 real Agnes body carries exact bytes and saves the returned PNG`() = runBlocking {
        checkReferenceWire(referenceFixture(), chatFreeOnly = false)
    }

    @Test fun `two originals reach each Agnes editor once and in draft order`() = runBlocking {
        val caption = "Põe a modelo da primeira foto no cenário da segunda foto"
        for (model in listOf(AgnesImages.DEFAULT, AgnesImages.FLASH_20)) {
            val fixture = referenceFixture(model, caption)
            val scene = fixture.storeReference("scene.png")
            checkReferenceWire(fixture, chatFreeOnly = true, originals = listOf(fixture.attachment, scene))
            assertEquals(0, fixture.base.generateCalls)
        }
    }

    @Test fun `invalid or changed second original never submits the first alone`() = runBlocking {
        val fixture = referenceFixture(caption = "Use a modelo da primeira imagem no cenário da segunda imagem")
        val scene = fixture.storeReference("scene.png")
        val originals = listOf(fixture.attachment, scene)
        assertEquals(R.string.nm_reference_edit_attachment, (fixture.run() as ReferenceImageEditor.Result.Blocked).message)
        val invalid = "not an image".toByteArray()
        scene.original.writeBytes(invalid)
        assertEquals(R.string.nm_agnes_image_reference_format, (fixture.run(originals) as ReferenceImageEditor.Result.Blocked).message)
        assertEquals(0, fixture.approvalCount)
        scene.original.writeBytes(fixture.editedBytes)
        val swap = testGate { _, _, _, _, _ -> scene.original.writeBytes(fixture.bytes); true }
        assertEquals(R.string.nm_reference_edit_attachment, (fixture.run(originals, gate = swap) as ReferenceImageEditor.Result.Blocked).message)
        assertEquals(0, fixture.editorPostCount)
        assertEquals(DispatchEvidence.NOT_SENT, fixture.evidence?.dispatch)
        assertEquals(0, fixture.base.generateCalls)
    }

    @Test fun `Studio per-file limit is also used when confirming the original bytes`() = runBlocking {
        val fixture = referenceFixture()
        // Bounds are exercised here with a decoder stub; the normal PNG tests
        // separately check UI decoding. The width/height and lead bytes are intact.
        val boundary = fixture.storeReference("large.png", fixture.bytes.copyOf(AgnesImages.STUDIO_REFERENCE_BYTES))
        assertTrue(fixture.run(listOf(fixture.attachment, boundary)) is ReferenceImageEditor.Result.Saved)
        assertEquals(1, fixture.editorPostCount)
        assertEquals(AgnesImages.STUDIO_REFERENCE_BYTES, fixture.seen[1].size)
        val tooLarge = fixture.storeReference("too-large.png", fixture.bytes.copyOf(AgnesImages.STUDIO_REFERENCE_BYTES + 1))
        assertEquals(R.string.nm_agnes_image_reference_size,
            (fixture.run(listOf(fixture.attachment, tooLarge)) as ReferenceImageEditor.Result.Blocked).message)
        assertEquals(1, fixture.editorPostCount)
    }

    @Test fun `reported setting edit needs Studio approval not confirmed free chat pricing`() = runBlocking {
        val fixture = referenceFixture(caption = reportedSettingEdit)
        fixture.base.mode = true
        fixture.base.chosen = selection.copy(modelId = AgnesImages.DEFAULT)
        fixture.base.manual = null
        fixture.base.modelCostAllowed = false
        fixture.base.costAllowed = false
        fixture.chatFilter = true
        checkReferenceWire(fixture, chatFreeOnly = true)
        assertEquals(DiagnosticReport.ImageLane.REFERENCE_EDIT, fixture.evidence?.lane)
        assertEquals(DiagnosticReport.ImageRoute.AUTOMATIC_AGNES_EDIT, fixture.evidence?.route)
        assertEquals(false, fixture.evidence?.generalCostAllowed)
        assertEquals(false, fixture.evidence?.automaticCostAllowed)
        assertEquals(0, fixture.base.manualCalls)
        assertEquals(0, fixture.base.generateCalls)
    }

    private suspend fun checkReferenceWire(
        fixture: ReferenceFixture, chatFreeOnly: Boolean, originals: List<ReferenceEditAttachment.Saved> = listOf(fixture.attachment),
    ) {
        val exact = originals.map { it.original.readBytes() }
        MockWebServer().use { server ->
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            val http = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).addInterceptor { chain ->
                val request = chain.request()
                check(request.url.toString() == "${ProviderEndpoints.AGNES_BASE}/images/generations")
                chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
            }.build()
            fixture.api = AgnesImageApi(http, 5_000)
            server.enqueue(MockResponse().setBody(JSONObject().put("data", org.json.JSONArray().put(JSONObject()
                .put("b64_json", Base64.getEncoder().encodeToString(fixture.editedBytes)))).toString()))
            fixture.allowEdit = false
            assertEquals(R.string.nm_image_permission_needed,
                (fixture.run(originals, freeOnly = chatFreeOnly) as ReferenceImageEditor.Result.Blocked).message)
            assertEquals(1, fixture.approvalCount)
            assertEquals(0, server.requestCount)
            fixture.allowEdit = true
            val result = fixture.run(originals, freeOnly = chatFreeOnly) as ReferenceImageEditor.Result.Saved
            assertEquals(2, fixture.approvalCount)
            val request = checkNotNull(server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals("POST", request.method)
            assertEquals("/v1/images/generations", request.path)
            val json = JSONObject(request.body.readUtf8())
            assertEquals(fixture.caption, json.getString("prompt"))
            assertEquals(fixture.expected.model, json.getString("model"))
            assertEquals("Bearer ${fixture.expected.apiKey}", request.getHeader("Authorization"))
            assertEquals(1, json.getInt("n"))
            val extra = json.getJSONObject("extra_body")
            assertEquals("url", extra.getString("response_format"))
            val references = if (fixture.expected.model == AgnesImages.DEFAULT) {
                assertFalse(extra.has("image"))
                json.getJSONArray("image")
            } else {
                assertFalse(json.has("image"))
                extra.getJSONArray("image")
            }
            assertEquals(exact.size, references.length())
            exact.forEachIndexed { index, bytes ->
                val encoded = references.getString(index)
                assertTrue(encoded.startsWith("data:image/png;base64,"))
                assertArrayEquals(bytes, Base64.getDecoder().decode(encoded.substringAfter(',')))
                assertArrayEquals(bytes, fixture.seen[index])
                assertArrayEquals(bytes, originals[index].original.readBytes())
            }
            assertEquals(1, server.requestCount)
            val shown = fixture.root.resolve(result.markdown.substringAfter("minis://attachments/").substringBefore(')'))
            assertTrue(result.markdown.startsWith("![](minis://attachments/"))
            // Verify the exact returned PNG here. The Compose journey checks the rendered pixels.
            val saved = shown.readBytes()
            assertArrayEquals(fixture.editedBytes, saved)
            assertFalse(fixture.bytes.contentEquals(saved))
            assertEquals(DispatchEvidence.IMAGE_SAVED, fixture.evidence?.dispatch)
            assertNotEquals(fixture.original, shown)
        }
    }

    @Test fun `T12 both consented Agnes editors are independent of the chat filters`() = runBlocking {
        val fixture = referenceFixture()
        fixture.base.modelCostAllowed = false
        fixture.base.costAllowed = false
        fixture.chatFilter = true
        fixture.allowEdit = false
        assertEquals(R.string.nm_image_permission_needed, (fixture.run(freeOnly = true) as ReferenceImageEditor.Result.Blocked).message)
        assertEquals(1, fixture.approvalCount)
        assertEquals(0, fixture.editorPostCount)
        fixture.allowEdit = true
        assertTrue(fixture.run(freeOnly = true) is ReferenceImageEditor.Result.Saved)
        assertEquals(2, fixture.approvalCount)
        assertEquals(1, fixture.editorPostCount)
        assertFalse(fixture.base.modelCostAllowed)
        assertEquals(false, fixture.evidence?.generalCostAllowed)
        assertEquals(false, fixture.evidence?.automaticCostAllowed)

        val historical = referenceFixture(AgnesImages.FLASH_20)
        historical.base.modelCostAllowed = false
        historical.base.costAllowed = false
        historical.chatFilter = true
        checkReferenceWire(historical, chatFreeOnly = true)
    }

    @Test fun `Studio reference with inherited free-only still needs an independent approval`() = runBlocking {
        val fixture = referenceFixture()
        val turn = Job()
        CliImageScope.markFreeTurn(fixture.sid, turn)
        try {
            fixture.allowEdit = false
            assertEquals(R.string.nm_image_permission_needed, (fixture.run(freeOnly = true) as ReferenceImageEditor.Result.Blocked).message)
            assertEquals(0, fixture.editorPostCount)
            fixture.allowEdit = true
            assertTrue(fixture.run(freeOnly = true) is ReferenceImageEditor.Result.Saved)
            assertEquals(2, fixture.approvalCount)
            assertEquals(1, fixture.editorPostCount)
            assertTrue(CliImageScope.freeDuringTurn(fixture.sid))
        } finally {
            turn.cancel()
        }
    }

    @Test fun `T13 an uncertain send remains one attempt without a retry or fake image`() = runBlocking {
        val fixture = referenceFixture()
        fixture.failure = AgnesImageApi.Failure(AgnesImageApi.Problem.TIMEOUT)
        assertEquals(R.string.nm_agnes_image_timeout, (fixture.run() as ReferenceImageEditor.Result.Blocked).message)
        assertEquals(1, fixture.editorPostCount)
        assertEquals(DispatchEvidence.BOUNDARY_PASSED, fixture.evidence?.dispatch)
        assertEquals(ImageOutcome.EDIT_UNCONFIRMED, fixture.evidence?.outcome)
        assertEquals(0, fixture.base.selects)
        assertEquals(0, fixture.base.generateCalls)
        assertFalse(fixture.root.listFiles().orEmpty().any { it.extension == "png" })
    }

    @Test fun `Studio reference usage limit keeps the sanitized wait without a second POST`() = runBlocking {
        val fixture = referenceFixture()
        fixture.failure = AgnesImageApi.Failure(AgnesImageApi.Problem.LIMIT, httpStatus = 429, retryAfterSeconds = 83)
        val result = fixture.run() as ReferenceImageEditor.Result.Blocked
        assertEquals(R.string.nm_agnes_image_limit, result.message)
        assertEquals(83, result.retryAfterSeconds)
        assertEquals(1, fixture.editorPostCount)
        assertEquals(1, fixture.approvalCount)
        assertEquals(ImageOutcome.EDIT_REFUSED, fixture.evidence?.outcome)
    }

    @Test fun `reference Stop before the request boundary cannot submit or try a second route`() = runBlocking {
        val fixture = referenceFixture()
        fixture.beforeSend = { assertFalse(ImageAttemptTracker.cancelSession(fixture.sid)) }
        assertTrue(fixture.run() is ReferenceImageEditor.Result.Blocked)
        assertEquals(1, fixture.approvalCount)
        assertEquals(0, fixture.editorPostCount)
        assertEquals(DispatchEvidence.NOT_SENT, fixture.evidence?.dispatch)
        assertTrue(fixture.root.listFiles().orEmpty().isEmpty())
        assertArrayEquals(fixture.bytes, fixture.original.readBytes())
    }

    @Test fun `reference Stop during encoding leaves no new PNG or false success receipt`() = runBlocking {
        val fixture = referenceFixture()
        fixture.duringSave = { assertTrue(ImageAttemptTracker.cancelSession(fixture.sid)) }
        assertEquals(R.string.nm_image_request_failed, (fixture.run() as ReferenceImageEditor.Result.Blocked).message)
        assertEquals(1, fixture.approvalCount)
        assertEquals(1, fixture.editorPostCount)
        assertEquals(DispatchEvidence.BOUNDARY_PASSED, fixture.evidence?.dispatch)
        assertEquals(ImageOutcome.EDIT_UNCONFIRMED, fixture.evidence?.outcome)
        assertTrue(fixture.root.listFiles().orEmpty().isEmpty())
        assertArrayEquals(fixture.bytes, fixture.original.readBytes())
    }

    @Test fun `T14 editing does not replace the input files or model and permission choices`() = runBlocking {
        val fixture = referenceFixture()
        val slot = fixture.base.imageChoiceRevision()
        val mode = fixture.base.automaticPolicyRevision()
        assertTrue(fixture.run() is ReferenceImageEditor.Result.Saved)
        assertEquals(slot, fixture.base.imageChoiceRevision())
        assertEquals(mode, fixture.base.automaticPolicyRevision())
        assertEquals(fixture.expected, fixture.base.manual)
        assertTrue(fixture.base.modelCostAllowed())
        assertTrue(fixture.base.automaticCostAllowed())
        assertFalse(fixture.base.automatic())
        assertArrayEquals(fixture.bytes, fixture.original.readBytes())
        assertArrayEquals(fixture.bytes, MediaStore(context()).loadMedia(fixture.attachment.ref))
    }

    @Test fun `Auto never uses Manual or a second model after payment refusal`() = runBlocking {
        val fixture = referenceFixture()
        fixture.base.mode = true
        fixture.base.manual = null
        fixture.base.chosen = selection.copy(modelId = AgnesImages.DEFAULT)
        fixture.declaredFree = true
        fixture.failure = AgnesImageApi.Failure(AgnesImageApi.Problem.PAYMENT)
        assertEquals(R.string.nm_agnes_image_payment, (fixture.run() as ReferenceImageEditor.Result.Blocked).message)
        assertEquals(1, fixture.approvalCount)
        assertEquals(1, fixture.editorPostCount)
        assertEquals(0, fixture.base.manualCalls)
        assertEquals(0, fixture.base.generateCalls)
        assertEquals(DiagnosticReport.ImageRoute.AUTOMATIC_AGNES_EDIT, fixture.evidence?.route)
    }

    @Test fun `manual Agnes forwards the session reference only after fresh approval`() {
        assumeTrue(BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val sid = UUID.randomUUID().toString()
        val original = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a1CYAAAAASUVORK5CYII=",
        )
        val file = temp.root.resolve("minis-sessions/$sid/attachments/uploads/reference.png")
        assertTrue(file.parentFile!!.mkdirs())
        file.writeBytes(original)
        val agnes = endpoint.copy(instance = endpoint.instance.copy(customBaseURL = "https://apihub.agnes-ai.com/v1"),
            model = AgnesImages.DEFAULT)
        val base = FakeImages().apply { mode = false; manual = agnes }
        var allowEdit = false
        var revokeAtTransport = false
        var edits = 0
        val service = object : MediaImageServices by base {
            override suspend fun editAgnes(
                endpoint: ImageGen.Endpoint, references: List<ByteArray>, prompt: String, size: String,
                beforeRequest: (() -> Unit)?,
            ): MediaPicture {
                assertEquals(agnes, endpoint)
                assertArrayEquals(original, references.single())
                if (revokeAtTransport) {
                    base.modelCostAllowed = false
                    base.modelCostAllowed = true
                }
                checkNotNull(beforeRequest).invoke()
                edits++
                return picture { output -> output.write(original); true }
            }
        }
        val gate = testGate { _, _, _, owner, fresh -> assertEquals(sid, owner); assertTrue(fresh); allowEdit }
        val handler = MediaOffloadHandler(context(), service, gate)
        fun edit(name: String) = handler.handle(request(sid, "--prompt", "Make the square blue",
            "--from", "/var/minis/attachments/uploads/$name", "--name", "edited.png"))
        assertEquals(126, edit("reference.png").exitCode)
        allowEdit = true
        assertEquals(2, edit("missing.png").exitCode)
        revokeAtTransport = true
        val revoked = edit("reference.png")
        assertEquals(3, revoked.exitCode)
        assertEquals("image_cost_unverified", JSONObject(revoked.output).getString("error"))
        assertEquals(0, edits)
        revokeAtTransport = false
        val result = edit("reference.png")
        assertEquals(result.output, 0, result.exitCode)
        assertEquals(1, edits)
        assertEquals(0, base.generateCalls)
        assertEquals(0, base.selects)
        assertArrayEquals(original, file.readBytes())
        assertArrayEquals(original, file.parentFile!!.parentFile!!.resolve("edited.png").readBytes())
    }

    @Test fun `a failed operation is never retried or attributed as success`() {
        val fake = FakeImages().apply { failure = IllegalStateException("provider echoed fixture-key and private bird prompt") }
        val sid = UUID.randomUUID().toString()
        val result = MediaOffloadHandler(context(), fake, allow).handle(request(sid, "--prompt", "Draw a bird"))
        assertEquals(1, result.exitCode)
        assertEquals(1, fake.generateCalls)
        assertEquals(0, fake.manualCalls)
        assertFalse(result.output.contains("fixture-key"))
        if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
            assertEquals("Image could not be completed", JSONObject(result.output).getString("message"))
            assertFalse(result.output.contains("private bird prompt"))
        } else {
            assertTrue(result.output.contains("[redacted]"))
        }
        assertTrue(JSONObject(result.output).getString("tell_user").contains("Do not retry"))
        assertTrue(AutoImageNotices.takeFor(sid).isEmpty())
    }

    @Test fun `failed image encoding is not reported as a successful picture`() {
        val fake = FakeImages().apply { writeSucceeds = false }
        val sid = UUID.randomUUID().toString()
        val result = MediaOffloadHandler(context(), fake, allow).handle(request(sid, "--prompt", "Draw a bird", "--name", "failed.png"))
        assertEquals(1, result.exitCode)
        assertEquals("image_failed", JSONObject(result.output).getString("error"))
        assertFalse(temp.root.resolve("minis-sessions/$sid/attachments/failed.png").exists())
        assertTrue(AutoImageNotices.takeFor(sid).isEmpty())
    }

    @Test fun `custom catalogue with only chat output returns its specific reason without asking or sending`() = runBlocking {
        assumeTrue(BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val reason = CustomImageRoute.missingModel("fixture/chat", mapOf("fixture/chat" to setOf("text")))
        assertEquals(CustomImageRoute.Problem.CHAT_ONLY, reason)
        assertEquals(CustomImageRoute.Problem.UNCONFIRMED, CustomImageRoute.missingModel("fixture/unknown", emptyMap()))
        val fake = FakeImages().apply { problem = reason }
        var prompted = false
        val handler = MediaOffloadHandler(context(), fake, testGate { _, _, _, _, _ -> prompted = true; true })
        val result = handler.generateImage("a fixture", null, "fixture-session")
        assertEquals("image_chat_only", JSONObject(result.output).getString("error"))
        assertFalse(prompted)
        assertEquals(0, fake.submissions)
        val free = handler.generateImage("a fixture", null, "fixture-session", freeOnly = true)
        assertEquals("no_verified_free_image_generator", JSONObject(free.output).getString("error"))
        assertFalse(prompted)
    }

    @Test fun `missing image provider has the required message without asking or sending`() = runBlocking {
        val fake = FakeImages().apply { mode = false; manual = null }
        var gateCalls = 0
        val gate = testGate { _, _, _, _, _ -> gateCalls++; true }
        val result = MediaOffloadHandler(context(), fake, gate).generateImage("Draw", null, UUID.randomUUID().toString())
        val body = JSONObject(result.output)
        assertEquals("no_image_model", body.getString("error"))
        assertEquals("Nenhum provedor de imagem configurado — abra Configurações → Modelos de imagem e vídeo", body.getString("message"))
        assertEquals("minis://settings/media", body.getString("settings"))
        assertEquals(0, gateCalls)
        assertEquals(0, fake.generateCalls)
    }

    @Test fun `automatic route distinguishes absent and unapproved registered images`() = runBlocking {
        val fake = FakeImages().apply { chosen = null; manual = null }
        val handler = MediaOffloadHandler(context(), fake, allow)
        val absent = handler.generateImage("Draw", null, UUID.randomUUID().toString())
        assertEquals("no_image_model", JSONObject(absent.output).getString("error"))
        fake.registered = true
        val unapproved = handler.generateImage("Draw", null, UUID.randomUUID().toString())
        assertEquals("no_approved_image_model", JSONObject(unapproved.output).getString("error"))
        assertEquals(0, fake.generateCalls)
    }

    @Test fun `the CLI and native entry share permission and never send after denial`() = runBlocking {
        val fake = FakeImages()
        val sid = UUID.randomUUID().toString()
        val freshRequests = mutableListOf<Boolean>()
        val deny = testGate { _, _, _, gateSid, fresh ->
            freshRequests += fresh
            assertEquals(sid, gateSid)
            false
        }
        val handler = MediaOffloadHandler(context(), fake, deny)
        val native = handler.generateImage("Draw a bird", null, sid)
        val cli = handler.handle(request(sid, "--prompt", "Draw a bird"))
        assertEquals("permission_denied", JSONObject(native.output).getString("error"))
        assertEquals("permission_denied", JSONObject(cli.output).getString("error"))
        assertEquals(listOf(false, true), freshRequests)
        assertEquals(0, fake.generateCalls)
    }

    @Test fun `native and CLI reject invalid inputs before permission and never retry`() = runBlocking {
        val fake = FakeImages().apply { mode = false }
        val sid = UUID.randomUUID().toString()
        var approvals = 0
        val handler = MediaOffloadHandler(context(), fake, testGate { _, _, _, _, _ -> approvals++; true })
        assertEquals(2, handler.generateImage("Draw", "auto", sid).exitCode)
        assertEquals(2, handler.generateImage("x".repeat(4_001), null, sid).exitCode)
        assertEquals(2, handler.handle(request(sid, "--prompt", "Draw", "--size", "auto")).exitCode)
        assertEquals(2, handler.handle(request(sid, "--prompt", "x".repeat(4_001))).exitCode)
        assertEquals(0, approvals)
        assertEquals(0, fake.generateCalls)
        assertEquals(0, handler.generateImage("--draw a bird", "1024x1024", sid).exitCode)
        assertEquals(1, approvals)
        assertEquals(1, fake.generateCalls)
        assertEquals(false, fake.lastFormatRetry)
    }

    @Test fun `an existing attachment is never truncated by image output`() {
        val fake = FakeImages()
        val sid = UUID.randomUUID().toString()
        val file = temp.root.resolve("minis-sessions/$sid/attachments/keep.png")
        file.parentFile!!.mkdirs()
        file.writeText("original")
        val result = MediaOffloadHandler(context(), fake, allow).handle(request(sid, "--prompt", "Draw", "--name", "keep.png"))
        assertEquals(1, result.exitCode)
        assertEquals("original", file.readText())
        assertTrue(JSONObject(result.output).getString("tell_user").contains("may have been charged"))
        assertTrue(AutoImageNotices.takeFor(sid).isEmpty())
    }

    @Test fun `Agnes passes free-only and both cost gates without skipping image permission`() = runBlocking {
        assumeTrue(BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val base = FakeImages().apply { modelCostAllowed = false; costAllowed = false; mode = false; freeOnly = true }
        val agnes = endpoint.copy(instance = endpoint.instance.copy(customBaseURL = "https://apihub.agnes-ai.com/v1"),
            model = AgnesImages.DEFAULT)
        var permits = 0
        val service = object : MediaImageServices by base {
            override fun hasDeclaredFreeImage() = true
            override fun declaredFree(endpoint: ImageGen.Endpoint) = endpoint == agnes
            override fun manualEndpoint() = agnes
            override suspend fun generate(endpoint: ImageGen.Endpoint, prompt: String, size: String, allowFormatRetry: Boolean,
                beforeRequest: (() -> Unit)?): MediaPicture {
                assertEquals(agnes, endpoint)
                assertEquals("1024x576", size)
                beforeRequest?.invoke()
                return object : MediaPicture {
                    override val aspectRatio = "4:3" // Actual result, not requested 21:9 or sent 16:9.
                    override fun writeTo(output: java.io.OutputStream): Boolean {
                        output.write(byteArrayOf(1, 2, 3)); return true
                    }
                }
            }
        }
        val gate = testGate { ep, _, _, _, _ -> assertEquals(agnes, ep); permits++; true }
        val handler = MediaOffloadHandler(context(), service, gate)
        val result = handler.generateImage("crie uma imagem de um gato astronauta em 21:9", null, "agnes-fixture", freeOnly = true)
        assertEquals(result.output, 0, result.exitCode)
        assertEquals(1, permits)
        val json = JSONObject(result.output)
        assertEquals("4:3", json.getString("aspect_ratio"))
        assertTrue(json.getString("markdown").contains("](minis://attachments/"))
        val paragraph = MediaPrompt.build("${agnes.model} via ${agnes.label}", null, "minis://settings/media")
        assertTrue(paragraph.contains(AgnesImages.DEFAULT))
        assertFalse(paragraph.contains("No image model is set"))
    }

    @Test fun `native Studio generation uses the selected route rather than an unrelated free generator`() = runBlocking {
        assumeTrue(BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val base = FakeImages().apply { modelCostAllowed = false; costAllowed = false }
        val studio = endpoint.copy(instance = endpoint.instance.copy(customBaseURL = ProviderEndpoints.AGNES_BASE),
            model = AgnesImages.DEFAULT)
        val studioSelection = selection.copy(modelId = studio.model)
        val sid = UUID.randomUUID().toString()
        var studioPosts = 0
        val permissions = mutableListOf<Pair<String, Boolean>>()
        val images = object : MediaImageServices by base {
            override fun mayChooseAgnes() = true
            override fun hasDeclaredFreeImage() = true
            override fun chooseDeclaredFree(excluded: Set<Pair<String, String>>) = selection
            override fun declaredFree(endpoint: ImageGen.Endpoint) = endpoint.model == selection.modelId
            override fun chooseScopedGeneration(freeOnly: Boolean) = studioSelection
            override fun revalidate(selection: AutoImageSelection.Selection) = if (selection == studioSelection) studio else endpoint
            override suspend fun scopedAgnes(
                endpoint: ImageGen.Endpoint, references: List<ByteArray>, prompt: String, size: String,
                consent: AgnesImageConsent, beforeRequest: (() -> Unit)?,
            ): MediaPicture {
                assertEquals(studio, endpoint)
                assertTrue(references.isEmpty())
                assertEquals("576x1024", size)
                checkNotNull(beforeRequest).invoke()
                consent.beforePost(endpoint, hasReference = false)
                studioPosts++
                return picture { it.write(byteArrayOf(1, 2, 3)); true }
            }
        }
        val gate = testGate { ep, _, _, _, fresh -> permissions += ep.model to fresh; true }
        val handler = MediaOffloadHandler(context(), images, gate)
        val prompt = "Uma pessoa perto da janela em 9:16."
        assertEquals(0, handler.generateImage(prompt, null, sid, chatFreeOnly = true).exitCode)
        assertEquals(1, studioPosts)
        assertEquals(0, base.submissions)
        assertEquals(listOf(studio.model to true), permissions)
        assertEquals(0, handler.generateImage(prompt, null, sid, freeOnly = true, chatFreeOnly = true).exitCode)
        assertEquals(1, studioPosts)
        assertEquals(1, base.submissions)
        assertEquals(listOf(studio.model to true, selection.modelId to false), permissions)
        assertEquals(0, handler.generateImage(prompt, null, sid, freeOnly = true, chatFreeOnly = true, personShortcut = true).exitCode)
        assertEquals(2, studioPosts)
        assertEquals(1, base.submissions)
        assertEquals(listOf(studio.model to true, selection.modelId to false, studio.model to true), permissions)
    }

    @Test fun `an unavailable image pick blocks before permission even with a free and paid alternate`() = runBlocking {
        assumeTrue(BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val base = FakeImages().apply { problem = CustomImageRoute.Problem.AGNES_UNAVAILABLE }
        val images = object : MediaImageServices by base {
            override fun hasDeclaredFreeImage() = true
        }
        var permits = 0
        val gate = testGate { _, _, _, _, _ -> permits++; true }
        val result = MediaOffloadHandler(context(), images, gate).generateImage("crie uma imagem de um gato", null, "agnes-blocked")
        assertEquals("agnes_image_unavailable", JSONObject(result.output).getString("error"))
        assertEquals(0, base.selects)
        assertEquals(0, permits)
        assertEquals(0, base.submissions)
    }

    @Test fun `automatic Agnes fallback is payment-only and requests new permission for the other free model`() = runBlocking {
        assumeTrue(BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
        val failures = mapOf(
            AgnesImageApi.Problem.PAYMENT to "agnes_image_payment",
            AgnesImageApi.Problem.QUEUE to "agnes_image_queue",
            AgnesImageApi.Problem.TIMEOUT to "agnes_image_timeout",
            AgnesImageApi.Problem.AUTHENTICATION to "agnes_image_authentication",
            AgnesImageApi.Problem.ACCESS_DENIED to "agnes_image_access_denied",
        )
        for ((failure, expectedError) in failures) {
            val base = FakeImages().apply { modelCostAllowed = false; costAllowed = false; freeOnly = true }
            val provider = endpoint.instance.copy(customBaseURL = "https://apihub.agnes-ai.com/v1")
            val endpoints = AgnesImages.models.map { ImageGen.Endpoint(provider, endpoint.apiKey, it.id) }
            val approved = mutableListOf<Pair<String, Boolean>>()
            val sent = mutableListOf<String>()
            val excludedChecks = mutableListOf<Set<Pair<String, String>>>()
            val learned = mutableSetOf<String>()
            val service = object : MediaImageServices by base {
                override fun hasDeclaredFreeImage() = endpoints.any(::declaredFree)
                override fun declaredFree(endpoint: ImageGen.Endpoint) = endpoint in endpoints && endpoint.model !in learned
                override fun chooseDeclaredFree(excluded: Set<Pair<String, String>>): AutoImageSelection.Selection? {
                    excludedChecks.add(excluded.toSet())
                    val next = endpoints.firstOrNull { declaredFree(it) && (it.instanceId to it.model) !in excluded } ?: return null
                    return selection.copy(modelId = next.model)
                }
                override fun revalidate(selection: AutoImageSelection.Selection) = endpoints.firstOrNull {
                    it.model == selection.modelId && declaredFree(it)
                }
                override suspend fun generate(endpoint: ImageGen.Endpoint, prompt: String, size: String, allowFormatRetry: Boolean,
                    beforeRequest: (() -> Unit)?): MediaPicture {
                    beforeRequest?.invoke()
                    sent.add(endpoint.model)
                    if (endpoint.model == AgnesImages.DEFAULT) {
                        if (failure == AgnesImageApi.Problem.PAYMENT) learned.add(endpoint.model)
                        throw AgnesImageApi.Failure(failure)
                    }
                    return picture { true }
                }
            }
            val gate = testGate { ep, _, _, _, fresh -> approved += ep.model to fresh; true }
            val result = MediaOffloadHandler(context(), service, gate).generateImage("Draw", null, "agnes-fallback-$failure")
            val first = AgnesImages.DEFAULT
            if (failure == AgnesImageApi.Problem.PAYMENT) {
                assertEquals(result.output, 0, result.exitCode)
                assertEquals(endpoints.map { it.model }, sent)
                assertEquals(listOf(first to false, endpoints[1].model to true), approved)
                assertEquals(listOf(emptySet(), setOf(provider.id to first)), excludedChecks)
            } else {
                assertEquals(expectedError, JSONObject(result.output).getString("error"))
                assertEquals(listOf(emptySet<Pair<String, String>>()), excludedChecks)
                assertEquals(listOf(first), sent)
                assertEquals(listOf(first to false), approved)
            }
            assertEquals(0, base.selects) // No unverified-cost selector on either path.
        }
    }

}
