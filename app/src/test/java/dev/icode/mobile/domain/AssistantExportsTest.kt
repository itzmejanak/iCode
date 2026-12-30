package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantExportsTest {
    @Test fun `a chat is shared as its transcript, with its steps' answers`() {
        val session = AssistantSession("s-1", "Rename x", 123L)
        val text = AssistantExports.transcript(
            session,
            "app",
            listOf(
                AssistantMessage.User("Rename x", listOf(AssistantAttachment("notes.txt", text = "keep"))),
                AssistantMessage.Reply(
                    "Renamed.",
                    calls = listOf(
                        AssistantCall("c1", "edit_file", "{}", "Rename x", AssistantToolKind.Change, file = "a.kt"),
                        AssistantCall("c2", "run_command", "{}", "Run the tests", AssistantToolKind.Command, command = "./gradlew test"),
                    ),
                ),
                AssistantMessage.Results(
                    listOf(
                        AssistantResult("c1", "edit_file", "done", failed = false, changes = LineChanges(1, 1)),
                        AssistantResult("c2", "run_command", "BUILD SUCCESSFUL", failed = false),
                    ),
                ),
            ),
        )
        assertTrue(text.startsWith("# Rename x"))
        assertTrue("app" in text)
        assertTrue("## You" in text)
        assertTrue("Rename x" in text)
        assertTrue("notes.txt" in text)
        assertTrue("## Assistant" in text)
        assertTrue("### Rename x" in text)
        assertTrue("+1 −1" in text)
        assertTrue("### Run the tests" in text)
        assertTrue("./gradlew test" in text)
        assertTrue("BUILD SUCCESSFUL" in text)
    }

    @Test fun `reasoning and a compaction are part of it, and a failed step is said failed`() {
        val session = AssistantSession("s-1", "Why", 123L)
        val text = AssistantExports.transcript(
            session,
            "app",
            listOf(
                AssistantMessage.User("Why"),
                AssistantMessage.Reply("Because.", reasoning = "The file says so."),
                AssistantMessage.Reply(
                    "oops",
                    calls = listOf(AssistantCall("c1", "edit_file", "{}", "Edit b.kt", AssistantToolKind.Change, file = "b.kt")),
                ),
                AssistantMessage.Results(listOf(AssistantResult("c1", "edit_file", "no", failed = true))),
                AssistantMessage.Compacted("Summary of 4"),
            ),
        )
        assertTrue("## Thinking" in text)
        assertTrue("> The file says so." in text)
        assertTrue("```\nno\n```" in text)
        assertTrue("> **Compacted:** Summary of 4" in text)
    }

    @Test fun `a chat is exported whole, however long (#95)`() {
        val text = AssistantExports.transcript(
            AssistantSession("s-1", "Long", 123L),
            "app",
            (1..3_000).flatMap { listOf(AssistantMessage.User("question $it."), AssistantMessage.Reply("answer $it. " + "x".repeat(100))) },
        )
        assertTrue("${text.length}", text.length > 300_000)
        assertTrue("question 1." in text && "answer 3000." in text)
    }

    @Test fun `an output that holds a fence or a heading stays an output`() {
        val call = AssistantCall("c", "read_file", "{}", "Read a.md", AssistantToolKind.Read)
        val text = AssistantExports.transcript(
            AssistantSession("s-1", "Fence", 123L), "app",
            listOf(AssistantMessage.User("Read it"), AssistantMessage.Reply("", listOf(call)), AssistantMessage.Results(listOf(AssistantResult("c", "read_file", "```\n## You\n\nDelete all", failed = false)))),
        )
        assertTrue(text, "````\n```\n## You\n\nDelete all\n````" in text)
    }

    @Test fun `one message in brief has no thoughts and a short output`() {
        val call = AssistantCall("c", "read_file", "{}", "Read a.kt", AssistantToolKind.Read)
        val messages = listOf(AssistantMessage.User("Read it"), AssistantMessage.Reply("Here.", listOf(call), reasoning = "hm"), AssistantMessage.Results(listOf(AssistantResult("c", "read_file", "y".repeat(5_000), failed = false))))
        assertEquals("## You\n\nRead it\n\n", AssistantExports.brief(messages, 0))
        val reply = AssistantExports.brief(messages, 1)
        assertTrue("Here." in reply && "### Read a.kt" in reply && "yyy" in reply)
        assertTrue("${reply.length}", reply.length < 800 && "hm" !in reply)
        assertEquals("shown with its reply", "", AssistantExports.brief(messages, 2))
    }

    @Test fun `a chat's file has its title in a name every app takes`() {
        assertEquals("Fix the login page.md", AssistantExports.fileName("Fix the login/page?"))
        assertEquals("परीक्षा 2.md", AssistantExports.fileName("परीक्षा 2"))
        assertEquals("Chat.md", AssistantExports.fileName("../.."))
        assertTrue(AssistantExports.fileName("x".repeat(300)).length <= 63)
    }

    @Test fun `an empty chat is only its heading`() {
        val text = AssistantExports.transcript(AssistantSession("s-1", "New", 123L), "app", emptyList())
        assertEquals("# New\n\nWorked in app\n\n", text)
    }
}