package ai.tama.tools

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BrowserArtifactStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun sameFilenameKeepsEarlierResultAndUsesTheOwningChat() {
        val root = tmp.root
        fun save(chat: String, text: String) = checkNotNull(BrowserArtifactStore.publish(root, chat, "relatório final.pdf", text.toByteArray()))
        val first = save("chat-a", "earlier")
        val repeat = save("chat-a", "later")
        val other = save("chat-b", "separate")
        assertEquals(File(root, "minis-sessions/chat-a/browser/relatório final.pdf"), first)
        assertEquals("relatório final (2).pdf", repeat.name)
        assertEquals("earlier", first.readText())
        assertEquals("later", repeat.readText())
        assertEquals("separate", other.readText())
        assertNotEquals(first.parentFile, other.parentFile)
        assertEquals(2, first.parentFile!!.listFiles()!!.size)
    }

    @Test fun missingWriteReturnsNoReceiptAndLeavesThePriorState() {
        val root = tmp.root
        val owner = File(root, "minis-sessions/chat-a").apply { parentFile!!.mkdir(); writeText("existing file") }
        assertNull(BrowserArtifactStore.publish(root, "chat-a", "page.txt", byteArrayOf(1)))
        assertEquals("existing file", owner.readText())
        assertNull(BrowserArtifactStore.publish(root, "chat-b", "page.txt", byteArrayOf()))
        assertFalse(File(root, "minis-sessions/chat-b").exists())
    }

    @Test fun existingLinkedBrowserDirectoryIsNotAnOwnedDestination() {
        val root = tmp.root
        val other = tmp.newFolder("other-chat")
        val dir = File(root, "minis-sessions/chat-a/browser").apply { parentFile!!.mkdirs() }
        Files.createSymbolicLink(dir.toPath(), other.toPath())
        assertNull(BrowserArtifactStore.publish(root, "chat-a", "page.txt", byteArrayOf(1)))
        assertTrue(other.listFiles()!!.isEmpty())
    }
}
