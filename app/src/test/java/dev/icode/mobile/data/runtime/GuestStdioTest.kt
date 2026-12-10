package dev.icode.mobile.data.runtime

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestStdioTest {
    @Test
    fun `readTailLines returns exact trailing lines without reading past the byte budget`() {
        val file = Files.createTempFile("guest-stdio", ".log").toFile()
        try {
            val content = (1..200).joinToString("\n", postfix = "\n") { "entry-$it-${"x".repeat(40)}" }
            file.writeText(content)

            val tail = GuestStdio.readTailLines(file, lines = 5, maxBytes = 512)
            assertEquals(5, tail.size)
            assertEquals((196..200).map { "entry-$it-${"x".repeat(40)}" }, tail)
        } finally {
            file.delete()
        }
    }

    @Test
    fun `readTailLines handles missing, empty, and small files cleanly`() {
        val file = Files.createTempFile("guest-stdio-empty", ".log").toFile()
        try {
            assertTrue(GuestStdio.readTailLines(file, lines = 10).isEmpty())
            file.writeText("alpha\nbeta\n")
            assertEquals(listOf("alpha", "beta"), GuestStdio.readTailLines(file, lines = 10))
            assertEquals(listOf("beta"), GuestStdio.readTailLines(file, lines = 1))
            assertTrue(GuestStdio.readTailLines(file, lines = 0).isEmpty())
        } finally {
            file.delete()
        }
        assertTrue(GuestStdio.readTailLines(file, lines = 10).isEmpty())
    }
}
