package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.io.Sha256
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantToolKind
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A chat is kept whole however long it is, and a save costs the same (#95, docs/chat-memory.md). */
class AssistantChatStoreOlderTest {
    @get:Rule val temp = TemporaryFolder()

    private val folder by lazy { File(temp.root, "chats") }
    private val store by lazy { AssistantChatStore(folder) }
    private val home get() = File(folder, Sha256.hex(APP))
    private fun older(session: String = "s1") = File(home, "$session.files").listFiles { it -> it.name.startsWith("older-") }.orEmpty().sortedBy { it.name }

    private fun said(turns: IntRange) = turns.flatMap { listOf(AssistantMessage.User("q$it"), AssistantMessage.Reply("a$it")) }
    private fun save(messages: List<AssistantMessage>, session: String = "s1", by: AssistantChatStore = store) = by.save(APP, session, AssistantChat(messages), now = 1)
    private fun load(session: String = "s1", by: AssistantChatStore = AssistantChatStore(folder)) = by.load(APP, session).messages

    @Test fun `a chat past any number of messages comes back whole, its first one included`() {
        val long = said(1..1_500)
        save(long)
        assertEquals(long, load())
        assertEquals("q1", store.sessions(APP).single().title)
    }

    @Test fun `saving a long chat writes its newest messages and adds the older ones once`() {
        var chat = said(1..150)
        save(chat)
        assertTrue("a short chat is one file", older().isEmpty())
        var before = byteArrayOf()
        for (turn in 151..900) {
            chat = chat + said(turn..turn)
            save(chat)
            older().singleOrNull()?.readBytes()?.let { now ->
                assertTrue("only ever added to", now.size >= before.size && now.copyOf(before.size).contentEquals(before))
                before = now
            }
            assertTrue(JSONObject(File(home, "s1.json").readText()).getJSONArray("messages").length() <= 400)
        }
        assertEquals("older-1.jsonl", older().single().name)
        assertEquals(chat, load())
    }

    @Test fun `iCode started again goes on where the chat was`() {
        save(said(1..400))
        val again = AssistantChatStore(folder)
        val more = again.load(APP, "s1").messages + said(401..800)
        save(more, by = again)
        assertEquals(more, load())
        save(more + said(801..801), by = AssistantChatStore(folder))
        assertEquals("saved without having been read first", more + said(801..801), load())
        assertEquals(1, older().size)
    }

    @Test fun `an old message deleted is gone from the older ones too`() {
        val chat = said(1..500)
        save(chat)
        val less = AssistantRules.removeUserTurn(chat, 10)!!
        save(less)
        assertEquals(less, load())
        assertFalse("q6\"" in older().single().readText())
        val short = less.take(20)
        save(short)
        assertEquals(short, load())
        assertTrue("short again: one file", older().isEmpty())
    }

    @Test fun `what a save cut off had already added does not count`() {
        save(said(1..400))
        older().single().appendText("""{"role":"user","text":"never finished"}""" + "\n{\"role\"")
        assertEquals(said(1..400), load())
        val more = said(1..700)
        save(more, by = AssistantChatStore(folder))
        assertEquals(more, load())
    }

    @Test fun `of older messages that are damaged the others are read, and nothing of them is thrown away`() {
        val chat = said(1..400)
        save(chat)
        val file = older().single()
        val lines = file.readText().split('\n')
        file.writeText((listOf("#".repeat(lines[0].length)) + lines.drop(1)).joinToString("\n"))
        val again = AssistantChatStore(folder)
        val left = again.load(APP, "s1").messages
        assertEquals(chat.drop(1), left)
        save(left + said(401..401), by = again)
        assertEquals(left + said(401..401), load())
        assertTrue("the damaged file stays", file.isFile)
    }

    @Test fun `a long chat is copied, moved and deleted with all it holds`() {
        val kept = store.keep(APP, "s1", byteArrayOf(1, 2), "png")
        val photo = AssistantAttachment("a.png", AssistantAttachmentKind.Image, file = kept, mimeType = "image/png")
        val chat = listOf(AssistantMessage.User("first", listOf(photo)), AssistantMessage.Reply("seen")) + said(2..600)
        save(chat)
        store.duplicate(APP, "s1", "s2", now = 2)
        store.delete(APP, "s1")
        assertFalse(File(home, "s1.files").exists())
        val copy = load("s2")
        assertEquals(chat.size, copy.size)
        assertEquals(chat.drop(1), copy.drop(1))
        assertEquals("its own older messages alone", 1, older("s2").size)
        assertTrue(File((copy.first() as AssistantMessage.User).attachments.single().file!!).isFile)
        store.move(APP, "/w/renamed")
        val moved = AssistantChatStore(folder).load("/w/renamed", "s2").messages
        assertEquals(chat.size, moved.size)
        assertTrue(File((moved.first() as AssistantMessage.User).attachments.single().file!!).isFile)
        save(said(1..500), "s2")
        assertEquals("a new chat of the same name is not mixed with the one that moved", said(1..500), load("s2"))
    }

    @Test fun `a call between the older and the newer messages keeps its result`() {
        val steps = (1..450).flatMap {
            listOf(
                AssistantMessage.Reply("", listOf(AssistantCall("c$it", "read_file", "{}", "Read", AssistantToolKind.Read))),
                AssistantMessage.Results(listOf(AssistantResult("c$it", "read_file", "out $it", failed = false))),
            )
        }
        val chat = listOf<AssistantMessage>(AssistantMessage.User("go")) + steps
        save(chat)
        assertEquals(chat, load())
    }

    private companion object { const val APP = "/w/app" }
}
