package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The turn in hand says what it does now, and that it waits to try again only as long as it does. */
class AssistantTurnTest {
    private val turn = AssistantTurn("/w/app", "app", "s1", "Thinking…")
    private val waits = turn.copy(step = "Rate limited — retrying in 5s (1/5)…", waiting = true)
    private val command = AssistantCall("c1", "bash", "{}", "Run make", AssistantToolKind.Command)

    @Test fun `whatever comes ends the wait`() {
        assertEquals(turn, waits.at("Thinking…"))
        assertEquals(turn, waits.writing("Thinking…"))
        assertEquals(turn.calling(command), waits.calling(command))
        assertEquals(turn.copy(commands = 1), waits.calling(command).answered("c1", "Thinking…"))
    }

    @Test fun `what still runs beside the wait is what it does once the wait is over`() {
        val both = turn.calling(command).copy(step = "Reconnecting…", waiting = true)
        assertEquals(turn.calling(command), both.writing("Thinking…"))
    }

    @Test fun `one stopped while it waits to be allowed never began, also where an agent asks under another ID`() {
        val other = AssistantCall("c2", "bash", "{}", "Run ls", AssistantToolKind.Command, command = "ls")
        val both = turn.calling(command).calling(other)
        assertEquals(setOf("c2"), both.unallowed(command).calls.keys)
        assertEquals(setOf("c1"), both.unallowed(AssistantCall("ask-7", "Bash", "ls", "ls", AssistantToolKind.Command)).calls.keys)
        assertEquals("nothing is guessed", both, both.unallowed(AssistantCall("ask-8", "Bash", "make", "make", AssistantToolKind.Command)))
    }

    @Test fun `nothing is drawn anew for each word it writes`() = assertSame(turn, turn.writing("Thinking…"))

    @Test fun `its end says how long it took, and whether there was no internet`() {
        val end = AssistantState(turn = waits).turnEnded(failure = "Unable to reach the model", offline = true, took = 61_000).ended!!
        assertTrue(end.failed && end.offline)
        assertEquals(61_000L, end.took)
    }
}
