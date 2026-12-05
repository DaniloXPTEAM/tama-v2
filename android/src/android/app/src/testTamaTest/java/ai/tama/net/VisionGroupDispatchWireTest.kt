package ai.tama.net

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import ai.tama.media.ImageUploadApproval
import ai.tama.pricing.ModelCostGuard
import ai.tama.router.AutoModelStore
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderConfig
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.offload.OffloadPermissionManager
import com.openminis.app.tools.VisionGroupResolver
import io.github.nanomuse.pet.PetPrefsContext
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.QueueDispatcher
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.MockedStatic
import org.mockito.Mockito
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.mockito.Mockito.verifyNoInteractions

/** Real provider clients and one-time approval flow; network stays on loopback. */
class VisionGroupDispatchWireTest {
    private lateinit var context: Context
    private var bitmapFactory: MockedStatic<BitmapFactory>? = null

    @Before
    fun setUp() {
        val preferences = PetPrefsContext()
        context = Mockito.mock(Context::class.java) { invocation ->
            when (invocation.method.name) {
                "getApplicationContext" -> invocation.mock
                "getSharedPreferences" -> preferences.getSharedPreferences(
                    invocation.getArgument<String>(0),
                    invocation.getArgument<Int>(1),
                )
                "getString" -> "Allow this fixture image upload"
                else -> null
            }
        }
        AutoModelStore.setEnabled(context, false)
        ModelCostGuard.setAllowedForCurrentProcess(true)
        OffloadPermissionManager.init(context)
        OffloadPermissionManager.setLevel(
            "image_generation",
            OffloadPermissionManager.PermissionLevel.ASK_ONCE,
        )

        // The JVM unit-test Android stubs cannot decode a bitmap. Keep the actual
        // fresh-approval path, but supply a harmless thumbnail sentinel so this
        // wire test does not claim to test Android's image decoder or UI rendering.
        bitmapFactory = Mockito.mockStatic(BitmapFactory::class.java).also { mocked ->
            val preview = mock(Bitmap::class.java)
            mocked.`when`<Bitmap?> {
                BitmapFactory.decodeByteArray(
                    any(ByteArray::class.java),
                    anyInt(),
                    anyInt(),
                    any(BitmapFactory.Options::class.java),
                )
            }.thenAnswer { invocation ->
                invocation.getArgument<BitmapFactory.Options>(3).apply {
                    outWidth = 1
                    outHeight = 1
                }
                preview
            }
        }
        assertNotNull(ImageUploadApproval.preview(byteArrayOf(1, 2, 3, 4)))
    }

    @After
    fun resetFixtureState() {
        try {
            bitmapFactory?.close()
        } finally {
            AutoModelStore.setEnabled(context, false)
            OffloadPermissionManager.setLevel(
                "image_generation",
                OffloadPermissionManager.PermissionLevel.ASK_ONCE,
            )
            ModelCostGuard.setAllowedForCurrentProcess(false)
        }
    }

    private class Fixture(
        val server: MockWebServer,
        val context: Context,
        key: String? = "fixture-key",
    ) {
        val sessionId = "vision-group-${UUID.randomUUID()}"
        val config = ProviderConfig(visionGroupId = "fixture-group")
        private val model = LLMModel(
            "fixture-vision",
            "Fixture vision",
            "fixture",
            inputModalities = listOf("text", "image"),
        )
        val primary = ProviderInstance(
            "one",
            "Primary",
            ProviderType.openAI,
            ProviderCredential.apiKey,
            customBaseURL = server.url("/v1").toString(),
        )
        val second = primary.copy(id = "two", label = "Second")
        val repo: ProviderRepository = mock(ProviderRepository::class.java)

        init {
            `when`(repo.config).thenReturn(MutableStateFlow(config))
            `when`(repo.visionGroupId).thenAnswer { config.visionGroupId }
            val candidates = listOf(primary, second).map { instance ->
                `when`(repo.usableApiKey(instance)).thenReturn(key)
                `when`(repo.tamaAllowsChatModel(instance, model.id, false)).thenReturn(true)
                instance to ModelEntry(instance.id, model)
            }
            `when`(repo.resolveVisionCandidates(0)).thenReturn(candidates)
        }

        suspend fun describe(
            freeOnly: Boolean = false,
            onAttempt: (() -> Unit)? = null,
        ) = VisionGroupResolver.describe(
            repo,
            context,
            byteArrayOf(1, 2, 3, 4),
            "image/png",
            customPrompt = "What shape is shown?",
            onAttempt = { onAttempt?.invoke() },
            nmFreeOnly = { freeOnly },
            nmSessionId = sessionId,
        )
    }

    private fun server() = MockWebServer().apply {
        dispatcher = QueueDispatcher().apply { setFailFast(true) }
        start()
    }

    private suspend fun describeAfterFreshResponse(
        fixture: Fixture,
        response: OffloadPermissionManager.Response = OffloadPermissionManager.Response.ALLOW_ONCE,
    ): VisionGroupResolver.VisionResult = coroutineScope {
        val requestsBeforeApproval = fixture.server.requestCount
        val result = async(start = CoroutineStart.UNDISPATCHED) { fixture.describe() }
        val request = withTimeoutOrNull(2_000) {
            OffloadPermissionManager.pendingRequest.first { it?.sessionId == fixture.sessionId }
        } ?: run {
            val outcome = if (result.isCompleted) {
                runCatching { result.await().toString() }
                    .getOrElse { "failed with ${it::class.java.simpleName}" }
            } else {
                "still running without publishing approval"
            }
            result.cancel()
            error("The vision request did not ask for fresh, session-owned approval: $outcome")
        }
        assertEquals("image_generation", request.toolName)
        assertTrue(request.oneTimeOnly)
        assertTrue(request.ownerOnly)
        assertEquals(1, request.referencePreviews.size)
        assertEquals(requestsBeforeApproval, fixture.server.requestCount)
        OffloadPermissionManager.respondToRequest(request.requestId, response)
        result.await()
    }

    @Test
    fun eligibleManualGroupSendsOneDescriptionRequestWithAnImagePart() = runBlocking {
        server().use { server ->
            server.enqueue(
                MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                    "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"A blue square.\"}}]}\n\n" +
                        "data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n" +
                        "data: [DONE]\n\n",
                ),
            )
            val fixture = Fixture(server, context)
            assertEquals(
                VisionGroupResolver.Access.READY,
                VisionGroupResolver.attachmentAccess(fixture.repo, fixture.context, false),
            )
            val result = describeAfterFreshResponse(fixture) as VisionGroupResolver.VisionResult.Success
            assertEquals("A blue square.", result.description)
            assertTrue(result.modelName.contains("Primary"))
            assertEquals(1, server.requestCount)
            val request = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals("/v1/chat/completions", request.path)
            val json = JSONObject(request.body.readUtf8())
            val messages = json.getJSONArray("messages")
            val user = messages.getJSONObject(messages.length() - 1).getJSONArray("content").toString()
            assertTrue(user.contains("What shape is shown?"))
            assertTrue(user.contains("image_url"))
        }
    }

    @Test
    fun automaticFreeOnlyAndNoCostStopBeforeResolvingProviders() = runBlocking {
        val repo = mock(ProviderRepository::class.java)
        AutoModelStore.setEnabled(context, true)
        assertEquals(
            VisionGroupResolver.Access.AUTOMATIC_BLOCKED,
            VisionGroupResolver.attachmentAccess(repo, context, false),
        )
        assertTrue(
            VisionGroupResolver.describe(repo, context, byteArrayOf(1), "image/png") is
                VisionGroupResolver.VisionResult.Failure,
        )
        AutoModelStore.setEnabled(context, false)
        assertEquals(
            VisionGroupResolver.Access.COST_BLOCKED,
            VisionGroupResolver.attachmentAccess(repo, context, true),
        )
        assertTrue(
            VisionGroupResolver.describe(repo, context, byteArrayOf(1), "image/png", nmFreeOnly = { true }) is
                VisionGroupResolver.VisionResult.Failure,
        )
        ModelCostGuard.setAllowedForCurrentProcess(false)
        assertEquals(
            VisionGroupResolver.Access.COST_BLOCKED,
            VisionGroupResolver.attachmentAccess(repo, context, false),
        )
        assertTrue(
            VisionGroupResolver.describe(repo, context, byteArrayOf(1), "image/png") is
                VisionGroupResolver.VisionResult.Failure,
        )
        verifyNoInteractions(repo)
    }

    @Test
    fun missingCredentialAndUnreviewedRecipientSendNothing() = runBlocking {
        server().use { server ->
            for (key in listOf(null, "gsk_fixture_not_a_real_credential")) {
                val fixture = Fixture(server, context, key)
                assertEquals(
                    VisionGroupResolver.Access.NO_ELIGIBLE_MODEL,
                    VisionGroupResolver.attachmentAccess(fixture.repo, fixture.context, false),
                )
                assertTrue(fixture.describe() is VisionGroupResolver.VisionResult.Failure)
            }
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun modeCostGroupAndSessionAreRecheckedBeforeSendingPixels() = runBlocking {
        server().use { server ->
            val mode = Fixture(server, context)
            assertTrue(
                mode.describe {
                    AutoModelStore.setEnabled(mode.context, true)
                    AutoModelStore.setEnabled(mode.context, false)
                } is VisionGroupResolver.VisionResult.Failure,
            )
            val cost = Fixture(server, context)
            assertTrue(
                cost.describe {
                    ModelCostGuard.setAllowedForCurrentProcess(false)
                    ModelCostGuard.setAllowedForCurrentProcess(true)
                } is VisionGroupResolver.VisionResult.Failure,
            )
            val group = Fixture(server, context)
            assertTrue(
                group.describe { group.config.visionGroupId = "replacement" } is
                    VisionGroupResolver.VisionResult.Failure,
            )
            val session = Fixture(server, context)
            assertTrue(
                VisionGroupResolver.describe(
                    session.repo,
                    session.context,
                    byteArrayOf(1, 2, 3, 4),
                    "image/png",
                    nmSessionId = session.sessionId,
                    nmStillOwned = { false },
                ) is VisionGroupResolver.VisionResult.Failure,
            )
            assertNull(OffloadPermissionManager.pendingRequest.value)
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun oneTimeApprovalDenialSendsNoImageRequest() = runBlocking {
        server().use { server ->
            val fixture = Fixture(server, context)
            val result = describeAfterFreshResponse(
                fixture,
                OffloadPermissionManager.Response.DENY_SESSION,
            )
            assertTrue(result is VisionGroupResolver.VisionResult.Failure)
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun unavailableOrRedirectingProviderDoesNotReplayOrWalkGroup() = runBlocking {
        server().use { server ->
            val fixture = Fixture(server, context)
            server.enqueue(
                MockResponse().setResponseCode(503).setHeader("Retry-After", "0").setBody("unavailable"),
            )
            assertTrue(describeAfterFreshResponse(fixture) is VisionGroupResolver.VisionResult.Failure)
            assertEquals(1, server.requestCount)
            server.enqueue(
                MockResponse().setResponseCode(307).setHeader("Location", server.url("/other")),
            )
            assertTrue(describeAfterFreshResponse(fixture) is VisionGroupResolver.VisionResult.Failure)
            assertEquals(2, server.requestCount)
        }
    }
}
