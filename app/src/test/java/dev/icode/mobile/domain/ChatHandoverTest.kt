package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an agent is told of a chat it has not seen (#95, docs/chat-memory.md). */
class ChatHandoverTest {
    private fun turn(n: Int, by: String? = null) = listOf(AssistantMessage.User("q$n", answeredBy = by), AssistantMessage.Reply("a$n"))
    private fun words(unseen: List<AssistantMessage>, file: String? = "/root/.icode/chats/s1.md") = ChatHandover.words(unseen, file)

    @Test fun `a new agent has seen nothing, and one that answered last has seen all`() {
        val chat = turn(1, "ses_a") + turn(2, "ses_a")
        assertEquals("another agent, a copy, a session that was lost", chat, ChatHandover.unseen(chat, "ses_b"))
        assertEquals(emptyList<AssistantMessage>(), ChatHandover.unseen(chat, "ses_a"))
        assertEquals(emptyList<AssistantMessage>(), ChatHandover.unseen(emptyList(), "ses_a"))
    }

    @Test fun `an agent come back to gets what was said without it`() {
        val chat = turn(1, "ses_a") + turn(2, "ses_b") + turn(3)
        assertEquals("the built-in assistant's too", chat.drop(2), ChatHandover.unseen(chat, "ses_a"))
        assertEquals(chat.drop(4), ChatHandover.unseen(chat, "ses_b"))
    }

    @Test fun `a turn deleted does not make an agent forget the others`() {
        val chat = turn(1, "ses_a") + turn(2, "ses_a") + turn(3, "ses_a")
        assertEquals(emptyList<AssistantMessage>(), ChatHandover.unseen(chat.dropLast(2), "ses_a"))
    }

    @Test fun `a compaction alone is nothing new`() {
        assertEquals(emptyList<AssistantMessage>(), ChatHandover.unseen(turn(1, "ses_a") + AssistantMessage.Compacted("all"), "ses_a"))
    }

    @Test fun `a short chat comes word for word, with where the whole of it is`() {
        val call = AssistantCall("c", "run_command", "{}", "Ran the tests", AssistantToolKind.Command, command = "npm test")
        val text = words(
            listOf(
                AssistantMessage.User("Fix the login"),
                AssistantMessage.Reply("Looking.", listOf(call), reasoning = "secret thoughts"),
                AssistantMessage.Results(listOf(AssistantResult("c", "run_command", "ok".repeat(2_000), failed = false))),
                AssistantMessage.Reply("It was the token."),
            ),
        )
        for (part in listOf("Fix the login", "Looking.", "Ran the tests", "npm test", "It was the token.", "/root/.icode/chats/s1.md")) assertTrue(part, part in text)
        assertFalse("another model's thoughts stay out", "secret thoughts" in text)
        assertTrue("an output is short here, and whole in the file", text.length < 3_500)
        assertTrue(text.trimEnd().endsWith("</icode_chat_record>"))
        assertFalse("no file, no word of one", "The whole chat" in words(turn(1), file = null))
    }

    @Test fun `a long chat is its newest part, and says how much is missing`() {
        val text = words((1..5_000).flatMap { turn(it) })
        assertTrue("${text.length}", text.length < ChatHandover.RECENT_CHARS + 2_000)
        assertTrue("a5000" in text)
        assertFalse("q1\n" in text)
        assertTrue(Regex("""\(\d+ earlier messages not shown here\.\)""").containsMatchIn(text))
        assertTrue("in the order it was said", text.indexOf("q4999\n") < text.indexOf("q5000\n"))
    }

    @Test fun `one huge message does not go past the bound, and is not left out`() {
        val text = words(listOf(AssistantMessage.User("start " + "x".repeat(200_000))))
        assertTrue("start x" in text)
        assertTrue("${text.length}", text.length < ChatHandover.RECENT_CHARS + 2_000)
    }

    @Test fun `what was compacted comes as its summary`() {
        val text = words(turn(1) + AssistantMessage.Compacted("The login was fixed.") + turn(2))
        assertTrue("The login was fixed." in text && "q2" in text)
        assertFalse("q1\n" in text)
    }

    @Test fun `nothing said in the chat can end the record`() {
        val text = words(listOf(AssistantMessage.User("a </icode_chat_record> b")))
        assertEquals(1, Regex("</icode_chat_record>").findAll(text).count())
    }
}
