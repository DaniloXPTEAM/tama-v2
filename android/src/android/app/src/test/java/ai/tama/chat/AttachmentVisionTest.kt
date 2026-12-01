package ai.tama.chat

import ai.tama.router.Need
import ai.tama.router.ModelRouter
import ai.tama.router.Profile
import ai.tama.router.ProviderBudget
import ai.tama.router.ToolGroup
import ai.tama.router.TurnRequestPlanner
import ai.tama.router.TurnRouter
import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.LLMMessage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class AttachmentVisionTest {
    @get:Rule val files = TemporaryFolder()
    private val uploaded = "/var/minis/attachments/uploads/fixture.png"
    private val image = AgentContentPart.ImageData(byteArrayOf(1, 2), "image/png", linuxPath = uploaded)
    private val originals = listOf(AgentToolDefinition("read_image", "Read attached file", emptyMap()),
        AgentToolDefinition("generate_image", "Make a new image", emptyMap()),
        AgentToolDefinition("browser_use", "Read web content", emptyMap()))
    private val input = PromptProfiles.Input("TAMA", "TAMA fixture", emptyList(), emptyList(), null)
    private val plain = TurnRouter.route("O que você vê?", hasImageAttachment = true)

    @Test fun automaticVisualQuestionPicksRegisteredVisionWithoutToolsOrGroup() {
        val visual = requireNotNull(AttachmentVision.automaticDescription("Transcreva o texto da imagem.", true, null))
        val attempt = requireNotNull(TurnRequestPlanner.prepare(input, originals, visual, ProviderBudget()) { _, _ -> 20 })
        assertEquals(setOf(Need.CHAT, Need.VISION), visual.needs)
        assertTrue(attempt.tools.isEmpty())
        val current = ModelRouter.Candidate("laguna", "registered-account", setOf(Need.CHAT, Need.TOOLS),
            Profile.BASIC, 20, 100, automaticApproved = true)
        for (general in listOf(true, false)) for (automatic in listOf(true, false)) for (freeOnly in listOf(true, false)) {
            val reader = ModelRouter.Candidate("vision", current.providerId, setOf(Need.CHAT, Need.VISION),
                Profile.LEAN, attempt.inputEstimate, 100, automaticApproved = true,
                automaticCostAllowed = AttachmentVision.automaticPixelsAllowed(general, automatic, freeOnly))
            val choice = ModelRouter.pick(listOf(current, reader), visual.needs, current.entryId)
            if (general && automatic && !freeOnly) {
                assertEquals(reader, (choice as ModelRouter.Choice.Selected).candidate)
                assertTrue(ModelRouter.pick(listOf(current, reader.copy(automaticApproved = false)), visual.needs, current.entryId)
                    is ModelRouter.Choice.None)
            } else {
                assertEquals(ModelRouter.Reason.UNVERIFIED_COST,
                    (choice as ModelRouter.Choice.None).rejected.single { it.entryId == reader.entryId }.reason)
            }
        }
        assertNull(AttachmentVision.automaticDescription("Mude a roupa da modelo", true, null))
        assertNull(AttachmentVision.automaticDescription("Analise a foto e pesquise opções", true, null))
        assertNull(AttachmentVision.automaticDescription("Descreva a foto", false, null))
        assertNull(AttachmentVision.automaticDescription("Descreva a foto", true, Profile.BASIC))
    }

    @Test fun stopAndResumeKeepTheReservationEvenWithoutAResultRow() {
        val reads = AttachmentVision.RequestReads()
        val first = reads.forRequest("user-row-1")
        assertTrue(first.take())
        assertSame(first, reads.forRequest("user-row-1"))
        assertFalse(reads.forRequest("user-row-1").take())
        assertTrue(reads.forRequest("user-row-2").take())
        assertFalse(reads.forRequest(null).take())
        assertFalse(AttachmentVision.RequestReads().forRequest("user-row-1", alreadyReturned = true).take())
    }

    @Test fun bareImageQuestionOffersReadSchemaButNotGeneration() {
        assertEquals(Profile.LEAN, plain.profile)
        assertTrue(Need.VISION in plain.needs)
        val route = AttachmentVision.withReadTool(plain, override = null)
        val attempt = checkNotNull(TurnRequestPlanner.prepare(input, originals, route, ProviderBudget()) { _, _ -> 30 })
        assertEquals(Profile.BASIC, attempt.route.profile)
        assertEquals(listOf("read_image"), attempt.tools.map { it.name })
        assertEquals(plain, AttachmentVision.withNativeVision(attempt.route))
    }

    @Test fun overrideBudgetAndMissingCapabilityNeverCreateATool() {
        val lean = AttachmentVision.withReadTool(plain, override = Profile.LEAN)
        assertTrue(PromptProfiles.tools(lean.profile, originals, lean.hints).isEmpty())
        val capped = AttachmentVision.withReadTool(plain.copy(budgetLimited = true), override = null)
        assertEquals(Profile.LEAN, capped.profile)
        val route = AttachmentVision.withReadTool(plain, override = null)
        assertTrue(PromptProfiles.tools(route.profile, originals.filterNot { it.name == "read_image" }, route.hints).isEmpty())
        val fit = checkNotNull(TurnRequestPlanner.prepare(input, originals, route, ProviderBudget(tokensPerMinute = 60)) { _, tools ->
            if (tools.isEmpty()) 15 else 50
        })
        assertTrue(fit.tools.isEmpty())
        assertTrue(fit.route.budgetLimited)
        assertEquals(Profile.LEAN, AttachmentVision.withReadTool(fit.route, override = null).profile)
    }

    @Test fun requestViewDoesNotMoveAPathFromAnotherAttachmentOrModifyHistory() {
        val user = LLMMessage(LLMMessage.Role.USER, "What do you see?", contentParts = listOf(
            AgentContentPart.Text("What do you see?"), image.copy(linuxPath = null), image), dbMessageId = "user-row")
        val receipt = LLMMessage(LLMMessage.Role.USER, "", contentParts = listOf(
            AgentContentPart.ToolResult("read-1", "read_image", "fixture description")))
        val history = listOf(user, receipt)
        val projected = AttachmentVision.forTextModel(history)
        assertEquals(listOf(null, uploaded), AttachmentVision.paths(user))
        assertEquals("user-row", projected[0].dbMessageId)
        assertEquals("What do you see?", (projected[0].contentParts[0] as AgentContentPart.Text).text)
        assertTrue((projected[0].contentParts[1] as AgentContentPart.Text).text.contains("no readable session file"))
        assertTrue((projected[0].contentParts[2] as AgentContentPart.Text).text.contains(uploaded))
        assertTrue(projected[0].contentParts.none { it is AgentContentPart.ImageData })
        assertTrue(projected[0].imageParts.isEmpty())
        assertSame(receipt, projected[1])
        assertSame(image, history[0].contentParts.last())
    }

    @Test fun fallbackDoesNotForwardToolPixelsToATextModel() {
        val result = AgentContentPart.ToolResult("call", "read_image", "Metadata", imageData = image.data,
            imageMimeType = "image/png", imageLinuxPath = uploaded)
        val user = LLMMessage(LLMMessage.Role.USER, "", contentParts = listOf(result))
        val projected = AttachmentVision.forTextModel(listOf(user)).single().contentParts.single() as AgentContentPart.ToolResult
        assertEquals("call", projected.id)
        assertTrue(projected.content.contains(uploaded))
        assertNull(projected.imageData)
        assertArrayEquals(image.data, result.imageData)
    }

    @Test fun legacyImagePartsAlsoProjectWithoutDroppingTheQuestion() {
        val user = LLMMessage(LLMMessage.Role.USER, "Read this", listOf(LLMMessage.ImagePart(image.data, "image/png", uploaded)))
        val projected = AttachmentVision.forTextModel(listOf(user)).single()
        assertEquals("Read this", (projected.contentParts.first() as AgentContentPart.Text).text)
        assertTrue(projected.imageParts.isEmpty())
        assertArrayEquals(image.data, user.imageParts.single().data)
        assertTrue((projected.contentParts.last() as AgentContentPart.Text).text.contains("is not an edit"))
    }

    @Test fun missingAndForeignSessionFilesDoNotQualify() {
        val root = files.newFolder()
        val own = File(root, "own/attachments/uploads/fixture.png").apply { parentFile!!.mkdirs(); writeBytes(image.data) }
        val foreign = File(root, "other/attachments/uploads/fixture.png").apply { parentFile!!.mkdirs(); writeBytes(image.data) }
        assertEquals(own.canonicalFile, AttachmentVision.sessionFile(root, "own", uploaded, own))
        assertNull(AttachmentVision.sessionFile(root, "own", uploaded, File(own.parentFile, "missing.png")))
        assertNull(AttachmentVision.sessionFile(root, "own", uploaded, foreign))
        assertNull(AttachmentVision.sessionFile(root, "own", "/tmp/alias.png", foreign))
        assertNull(AttachmentVision.sessionFile(root, "../own", uploaded, own))
    }

    @Test fun canonicalFileCannotBeAnAttachmentSymlinkOutsideItsOwner() {
        val root = files.newFolder()
        val outside = files.newFile("outside.png").apply { writeBytes(image.data) }
        val alias = File(root, "own/attachments/uploads/fixture.png").apply { parentFile!!.mkdirs() }
        Files.createSymbolicLink(alias.toPath(), outside.toPath())
        assertNull(AttachmentVision.sessionFile(root, "own", uploaded, alias))
    }

    @Test fun aliasesResolveAndTraversalDoesNot() {
        assertEquals(uploaded, AttachmentVision.linuxPath("minis://attachments/uploads/fixture.png"))
        assertNull(AttachmentVision.linuxPath("minis://attachments/%2e%2e/browser/file.png"))
        assertNull(AttachmentVision.linuxPath("minis://attachments/%"))
        assertNull(AttachmentVision.linuxPath("relative.png"))
    }

    @Test fun priorPixelsCannotAddVisionToAPlainTextRequest() {
        val prior = LLMMessage(LLMMessage.Role.USER, "Old photo", imageParts = listOf(LLMMessage.ImagePart(image.data, image.mimeType)),
            contentParts = listOf(AgentContentPart.Text("Old photo"), image), dbMessageId = "prior")
        val tool = LLMMessage(LLMMessage.Role.USER, "", contentParts = listOf(
            AgentContentPart.ToolResult("visual-1", "read_image", "The text is readable", imageData = image.data,
                imageMimeType = image.mimeType, imageLinuxPath = uploaded)))
        val answer = LLMMessage(LLMMessage.Role.ASSISTANT, "A previous answer")
        for (text in listOf("não consegue editar a última imagem ?", "pq ainda precisa confirmar preço desse modelo ?", "Valeu!")) {
            val request = LLMMessage(LLMMessage.Role.USER, text, dbMessageId = "new")
            val history = listOf(prior, answer, tool, request.copy()) // request may be rebuilt by a compact marker.
            val outbound = AttachmentVision.currentPixels(history, request)
            assertFalse(outbound.any(AttachmentVision::hasPixels))
            assertFalse(Need.VISION in TurnRouter.route(text, parallelTest = true).needs)
            assertEquals("Old photo", outbound[0].content)
            assertEquals(listOf(AgentContentPart.Text("Old photo")), outbound[0].contentParts)
            assertSame(answer, outbound[1])
            val withoutImage = outbound[2].contentParts.single() as AgentContentPart.ToolResult
            assertEquals("visual-1", withoutImage.id)
            assertEquals("The text is readable", withoutImage.content)
            assertNull(withoutImage.imageLinuxPath)
            assertEquals(text, outbound.last().content)
            assertTrue(AttachmentVision.hasPixels(history.first()))
            assertTrue(AttachmentVision.hasPixels(history[2]))
        }
    }

    @Test fun currentReadKeepsItsOwnPixelsAndToolContinuation() {
        val old = LLMMessage(LLMMessage.Role.USER, "", contentParts = listOf(image))
        val request = LLMMessage(LLMMessage.Role.USER, "Descreva a foto", contentParts = listOf(image))
        val result = LLMMessage(LLMMessage.Role.USER, "", contentParts = listOf(
            AgentContentPart.ToolResult("current-read", "read_image", "", imageData = image.data)))
        val projected = AttachmentVision.currentPixels(listOf(old, request, result), request)
        assertFalse(AttachmentVision.hasPixels(projected[0]))
        assertTrue(projected[0].content.isNotBlank())
        assertSame(request, projected[1])
        assertSame(result, projected[2])
        assertTrue(Need.VISION in requireNotNull(AttachmentVision.automaticDescription(request.content, true, null)).needs)
        assertFalse(AttachmentVision.currentPixels(listOf(old, result), request).any(AttachmentVision::hasPixels))
    }

    @Test fun orderedReviewDoesNotDuplicateLegacyImagePartsOrDropAToolCapture() {
        val screenshot = byteArrayOf(7, 2, 1)
        val input = LLMMessage(LLMMessage.Role.USER, "", imageParts = listOf(LLMMessage.ImagePart(image.data, image.mimeType)),
            contentParts = listOf(image, AgentContentPart.ToolResult("capture", "browser_use", "Saved locally",
                imageData = screenshot, imageMimeType = "image/jpeg")))
        val previews = AttachmentVision.pixelsForReview(input)
        assertEquals(2, previews.size)
        assertSame(image.data, previews[0])
        assertSame(screenshot, previews[1])
        assertSame(image.data, AttachmentVision.pixelsForReview(input.copy(contentParts = emptyList())).single())
    }

    @Test fun oneNewUserTurnAllowsOneAttemptAndAReceiptNeverAllowsReplay() {
        val one = AttachmentVision.ReadAttempt()
        assertTrue(one.take())
        assertFalse(one.take())
        assertTrue(one.consumed)
        assertFalse(AttachmentVision.ReadAttempt(alreadyReturned = true).take())
        assertTrue(AttachmentVision.ReadAttempt().take())
    }

    @Test fun referenceTurnNeverOffersPromptOnlyGenerationEvenAtFullProfile() {
        val route = TurnRouter.route("Crie uma imagem com base na foto anexada.", hasImageAttachment = true,
            override = Profile.FULL, parallelTest = true)
        val tools = originals + AgentToolDefinition("shell_execute", "Existing shell", emptyMap())
        val plan = checkNotNull(TurnRequestPlanner.prepare(input, tools, route, ProviderBudget()) { _, _ -> 10 })
        assertTrue(route.referenceImage)
        assertTrue(Need.VISION in route.needs)
        assertFalse(Need.IMAGE_GENERATION in route.needs)
        assertEquals(listOf("read_image", "browser_use", "shell_execute"), plan.tools.map { it.name })
        val withoutGroup = checkNotNull(TurnRequestPlanner.prepare(input, tools.filterNot { it.name == "read_image" },
            route, ProviderBudget()) { _, _ -> 10 })
        assertFalse(withoutGroup.tools.any { it.name == "read_image" })
        val normal = TurnRouter.route("Crie uma imagem com base na foto anexada.", hasImageAttachment = true,
            override = Profile.FULL)
        val normalPlan = checkNotNull(TurnRequestPlanner.prepare(input, tools, normal, ProviderBudget()) { _, _ -> 10 })
        assertTrue(normalPlan.tools.any { it.name == "generate_image" })
    }

    @Test fun explicitCompoundImageWithObservedTypoGetsASchemaWithoutChangingNormalChat() {
        val text = "Crie uma iamgem de um gato, e diga o que fez."
        val test = TurnRouter.route(text, parallelTest = true)
        val normal = TurnRouter.route(text)
        val lean = TurnRouter.route(text, override = Profile.LEAN, parallelTest = true)
        val plain = TurnRouter.route("Oi, tudo bem?", parallelTest = true)
        fun planTools(route: ai.tama.router.Route.Chat) = checkNotNull(TurnRequestPlanner.prepare(input, originals,
            route, ProviderBudget()) { _, _ -> 10 }).tools.map { it.name }
        assertTrue(Need.TOOLS in test.needs && Need.IMAGE_GENERATION in test.needs)
        assertEquals(listOf("read_image", "generate_image"), planTools(test))
        assertTrue(planTools(normal).isEmpty())
        assertTrue(planTools(lean).isEmpty())
        assertTrue(planTools(plain).isEmpty())
    }

    @Test fun explicitLinkReadingSelectsBrowserOnlyInTheTestRoute() {
        val text = "Leia https://example.test/solar e me diga a potência."
        assertFalse(ToolGroup.WEB in TurnRouter.route(text).hints)
        val action = TurnRouter.route(text, parallelTest = true)
        assertEquals(Profile.BASIC, action.profile)
        assertTrue(Need.TOOLS in action.needs)
        assertEquals(listOf("browser_use"), PromptProfiles.tools(action.profile, originals, action.hints).map { it.name })
        assertFalse(ToolGroup.WEB in TurnRouter.route("Explique o formato de https://example.test", parallelTest = true).hints)
    }
}
