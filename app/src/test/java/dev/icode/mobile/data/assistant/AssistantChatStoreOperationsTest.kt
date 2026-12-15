package dev.icode.mobile.data.assistant

import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantToolKind
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AssistantChatStoreOperationsTest {
    @get:Rule val temp = TemporaryFolder()

    private val folder by lazy { File(temp.root, "chats") }
    private val store by lazy { AssistantChatStore(folder) }

    @Test fun `renaming a chat updates index and file while preserving updatedAt and messages`() {
        val messages = listOf(AssistantMessage.User("Initial prompt"), AssistantMessage.Reply("Answer"))
        store.save("/w/app", "s1", AssistantChat(messages, contextTokens = 512), now = 1_500L)

        val renamed = store.rename("/w/app", "s1", "  Release checklist  ")
        assertNotNull(renamed)
        assertEquals("Release checklist", renamed!!.title)
        assertEquals(1_500L, renamed.updatedAt)
        assertEquals("Release checklist", store.sessions("/w/app").single().title)
        assertEquals(messages, store.load("/w/app", "s1").messages)
        assertNull(store.rename("/w/app", "s1", "   "))
    }

    @Test fun `duplicating a chat deep-copies messages and attachment files independently`() {
        val kept = store.keep("/w/app", "s1", byteArrayOf(7, 8, 9), "png")
        val photo = AssistantAttachment("screen.png", AssistantAttachmentKind.Image, file = kept, mimeType = "image/png")
        val original = AssistantChat(
            messages = listOf(AssistantMessage.User("Look at this", listOf(photo)), AssistantMessage.Reply("Looks good.")),
            contextTokens = 2_048,
        )
        store.save("/w/app", "s1", original, now = 1_000L)

        val copiedSession = store.duplicate("/w/app", "s1", "s2", now = 2_000L)
        assertNotNull(copiedSession)
        assertEquals("Look at this (copy)", copiedSession!!.title)
        assertEquals(listOf("s2", "s1"), store.sessions("/w/app").map { it.id })

        val duplicated = store.load("/w/app", "s2")
        assertEquals(2, duplicated.messages.size)
        assertEquals(2_048L, duplicated.contextTokens)
        val copiedFile = (duplicated.messages.first() as AssistantMessage.User).attachments.single().file!!
        assertTrue(copiedFile != kept)
        assertTrue(File(copiedFile).isFile)

        // Deleting original chat must leave duplicate's attachment intact.
        store.delete("/w/app", "s1")
        assertFalse(File(kept).exists())
        assertTrue(File(copiedFile).isFile)
        assertEquals(listOf<Byte>(7, 8, 9), File(copiedFile).readBytes().toList())
    }

    @Test fun `chats takeBack works even with attachments and deleteMessage removes targeted turns cleanly`() {
        var now = 1_000L
        val chats = AssistantChats(store, clock = { now += 100L; now })
        val kept = chats.keep("/w/app", "s1", byteArrayOf(1, 2), "jpg")
        val photo = AssistantAttachment("p.jpg", AssistantAttachmentKind.Image, file = kept, mimeType = "image/jpeg")

        chats.append("/w/app", "s1", AssistantMessage.User("First", listOf(photo)))
        val taken = chats.takeBack("/w/app", "s1")
        assertNotNull(taken)
        assertEquals("First", taken!!.text)
        assertEquals(1, taken.attachments.size)
        assertTrue(chats.sessions("/w/app").isEmpty())

        // Multi-turn chat: deleting turn 0 leaves turn 1 intact; deleting turn 1 removes chat.
        val call = AssistantCall("c1", "read_file", """{"path":"a.kt"}""", "Read a.kt", AssistantToolKind.Read)
        chats.append("/w/app", "s2", AssistantMessage.User("Turn 1"))
        chats.append("/w/app", "s2", AssistantMessage.Reply("Checking", listOf(call)))
        chats.append("/w/app", "s2", AssistantMessage.Results(listOf(AssistantResult("c1", "read_file", "ok", false))))
        chats.append("/w/app", "s2", AssistantMessage.User("Turn 2"))
        chats.append("/w/app", "s2", AssistantMessage.Reply("Done"))

        assertTrue(chats.deleteMessage("/w/app", "s2", "m0"))
        val afterFirst = chats.of("/w/app", "s2").messages
        assertEquals(2, afterFirst.size)
        assertEquals("Turn 2", (afterFirst.first() as AssistantMessage.User).text)

        assertTrue(chats.deleteMessage("/w/app", "s2", "m0"))
        assertTrue(chats.sessions("/w/app").none { it.id == "s2" })
        assertFalse(chats.deleteMessage("/w/app", "s2", "not-a-key"))
    }
}
