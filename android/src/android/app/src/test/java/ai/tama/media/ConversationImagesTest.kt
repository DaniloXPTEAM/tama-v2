package ai.tama.media

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class ConversationImagesTest {
    @get:Rule val files = TemporaryFolder()
    private val name = "nanomuse-20260102-030405-00000000-0000-4000-8000-000000000001.png"
    private val url = "minis://attachments/$name"
    private fun original(root: File, sid: String) = create(root, "media/2026/01/02/$sid/00000000-0000-4000-8000-000000000002.png")
    private fun output(root: File, sid: String) = create(root, "minis-sessions/$sid/attachments/$name")
    private fun create(root: File, path: String) = root.resolve(path).apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1)) }

    @Test fun newestOwnedReceiptWinsNotAnOlderPhotoOrText() {
        val root = files.newFolder()
        val attached = original(root, "chat")
        val edited = output(root, "chat")
        val older = ConversationImages.Row("upload", 1, attached)
        val generated = ConversationImages.Row("edit", assistantText = "![]($url)\n\n9:16", savedOutput = name)
        val question = ConversationImages.Row("text", assistantText = "An unrelated text reply")
        assertEquals(ConversationImages.Source("edit", edited), ConversationImages.latest(root, "chat", sequenceOf(question, generated, older)))
        assertEquals(ConversationImages.Source("upload", attached), ConversationImages.latest(root, "chat", sequenceOf(question, older)))
    }

    @Test fun legacyAndModelMarkupCanBlockAFallbackButNeverNominateAFile() {
        val root = files.newFolder()
        val older = ConversationImages.Row("upload", 1, original(root, "chat"))
        val image = output(root, "chat")
        // Even a real file with an app-shaped name doesn't make the text a receipt.
        for (text in listOf("![]($url)", "![](https://example.invalid/other.png)", "![x]($url)\n![y]($url)")) {
            val legacy = ConversationImages.Row("unverified", assistantText = text)
            assertNull(ConversationImages.latest(root, "chat", sequenceOf(legacy, older)))
        }
        val ambiguous = ConversationImages.Row("edit", assistantText = "![]($url)\n![](https://example.invalid/other.png)", savedOutput = name)
        assertNull(ConversationImages.latest(root, "chat", sequenceOf(ambiguous, older)))
        assertTrue(ConversationImages.displaysOutput("![portrait]($url)", name))
        assertEquals(image, ConversationImages.outputFile(root, "chat", url)) // Explicit gallery selection only.
        assertNull(ConversationImages.outputFile(root, "chat", "$url?other="))
        assertNull(ConversationImages.outputFile(root, "chat", "https://example.invalid/$name"))
    }

    @Test fun missingMultipleAndForeignImagesDoNotFallBack() {
        val root = files.newFolder()
        val older = ConversationImages.Row("older", 1, original(root, "chat"))
        val foreign = original(root, "other")
        output(root, "other")
        val bad = listOf(
            ConversationImages.Row("multi", 2, older.onlyAttachment),
            ConversationImages.Row("missing", 1),
            ConversationImages.Row("foreign", 1, foreign),
            ConversationImages.Row("missing-receipt-file", assistantText = "![]($url)", savedOutput = name),
            ConversationImages.Row("tool", hasToolImage = true),
        )
        bad.forEach { assertNull(it.id, ConversationImages.latest(root, "chat", sequenceOf(it, older))) }
        assertNull(ConversationImages.outputFile(root, "chat", url))
        assertNull(ConversationImages.outputFile(root, "../other", url))
        assertNull(ConversationImages.outputFile(root, "chat", "minis://attachments/../$name"))
    }

    @Test fun evenASameNamedFileMustNotBeAnAliasToAnotherChat() {
        val root = files.newFolder()
        val target = output(root, "other")
        val link = root.resolve("minis-sessions/chat/attachments/$name").apply { parentFile?.mkdirs() }
        Files.createSymbolicLink(link.toPath(), target.toPath())
        assertNull(ConversationImages.outputFile(root, "chat", url))
        assertNull(ConversationImages.ownedFile(root, "chat", link))
    }
}
