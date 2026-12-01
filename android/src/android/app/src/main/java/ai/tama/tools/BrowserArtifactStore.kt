// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.tools

import ai.tama.net.NativeOffloadSession
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** A Test chat only receives a link for a completed write in its own browser directory. */
internal object BrowserArtifactStore {
    private const val MAX_BYTES = 25 * 1024 * 1024

    @Synchronized
    fun publish(filesDir: File, owner: String, filename: String, data: ByteArray): File? {
        if (!NativeOffloadSession.valid(true, owner) || data.isEmpty() || data.size > MAX_BYTES) return null
        if (filename.isBlank() || filename.startsWith('.') || filename.toByteArray(Charsets.UTF_8).size > 230 ||
            filename.any { it == '/' || it == '\\' || it.isISOControl() }) return null
        return try {
            val dir = File(filesDir.canonicalFile, "minis-sessions/$owner/browser")
            if (dir.canonicalFile != dir) return null
            Files.createDirectories(dir.toPath())
            if (dir.canonicalFile != dir) return null
            val stem = filename.substringBeforeLast('.', filename)
            val extension = if (stem == filename) "" else filename.removePrefix(stem)
            val target = (1..1_000).asSequence().map { number ->
                dir.resolve(if (number == 1) filename else "$stem ($number)$extension").toPath()
            }.firstOrNull { !Files.exists(it, NOFOLLOW_LINKS) } ?: return null
            val pending = Files.createTempFile(dir.toPath(), ".tama-browser-", ".part")
            try {
                Files.write(pending, data)
                // Same directory, no REPLACE_EXISTING: preserve earlier attachments.
                Files.move(pending, target).toFile()
            } finally {
                Files.deleteIfExists(pending)
            }
        } catch (_: IOException) {
            null
        } catch (_: InvalidPathException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }
}
