package dev.icode.mobile.data.runtime

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalClipboardTest {
    @Test fun `shouldStageAsFile stages images, non-text files, and bare URIs while keeping web links as text`() {
        assertTrue(TerminalClipboard.shouldStageAsFile("image/png", "content", null))
        assertTrue(TerminalClipboard.shouldStageAsFile("image/jpeg", "content", "Screenshot.jpg"))
        assertTrue(TerminalClipboard.shouldStageAsFile("application/pdf", "content", "spec.pdf"))
        assertTrue(TerminalClipboard.shouldStageAsFile(null, "content", null))
        assertTrue(TerminalClipboard.shouldStageAsFile("image/webp", "file", null))
        assertFalse(TerminalClipboard.shouldStageAsFile("text/plain", "https", "https://example.com"))
        assertFalse(TerminalClipboard.shouldStageAsFile("text/plain", "content", "plain text"))
        assertFalse(TerminalClipboard.shouldStageAsFile("text/html", "http", "https://example.com"))
    }

    @Test fun `extensionFor resolves common image MIME types and falls back to safe filename extensions`() {
        assertEquals("png", TerminalClipboard.extensionFor("image/png", null, null))
        assertEquals("jpg", TerminalClipboard.extensionFor("image/jpeg", null, null))
        assertEquals("webp", TerminalClipboard.extensionFor("image/webp; charset=binary", null, null))
        assertEquals("pdf", TerminalClipboard.extensionFor("application/pdf", null, null))
        assertEquals("gif", TerminalClipboard.extensionFor(null, "clip.GIF", null))
        assertEquals("tar", TerminalClipboard.extensionFor("application/octet-stream", null, "archive.tar"))
        assertEquals("png", TerminalClipboard.extensionFor("image/x-unknown", "noext", null))
        assertEquals("bin", TerminalClipboard.extensionFor("application/octet-stream", "weird.ex!t", null))
    }

    @Test fun `stageStream copies bytes safely, rejects empty or oversized payloads, and prunes old files`() {
        val dir = Files.createTempDirectory("icode-paste-test").toFile()
        try {
            val payload = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 1, 2, 3, 4)
            val target = File(dir, "paste-1.png")
            assertTrue(TerminalClipboard.stageStream(ByteArrayInputStream(payload), target, maxBytes = 1024L))
            assertArrayEquals(payload, target.readBytes())

            val empty = File(dir, "empty.png")
            assertFalse(TerminalClipboard.stageStream(ByteArrayInputStream(ByteArray(0)), empty, maxBytes = 1024L))
            assertFalse(empty.exists())

            val tooBig = File(dir, "big.png")
            assertFalse(TerminalClipboard.stageStream(ByteArrayInputStream(ByteArray(64)), tooBig, maxBytes = 32L))
            assertFalse(tooBig.exists())

            repeat(5) { idx ->
                val f = File(dir, "old-$idx.png").apply { writeBytes(payload) }
                f.setLastModified(1_000L * (idx + 1))
            }
            target.setLastModified(10_000L)
            TerminalClipboard.pruneOldFiles(dir, keepCount = 3)
            val remaining = dir.listFiles()?.map { it.name }?.toSet().orEmpty()
            assertEquals(setOf("paste-1.png", "old-4.png", "old-3.png"), remaining)
        } finally {
            dir.deleteRecursively()
        }
    }
}
