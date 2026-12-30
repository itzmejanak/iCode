package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** docs/design-and-navigation.md: each turn's end is said once, with whether it changed a file. */
class AssistantTurnEndTest {
    private val turn = AssistantTurn("/w", "w", "chat", "Thinking…")

    @Test
    fun `a turn's end clears what it waited on and is counted`() {
        val asking = AssistantState(turn = turn, pause = AssistantPause(AssistantPause.Kind.StepLimit, ""))
        val first = asking.turnEnded()
        assertNull(first.turn)
        assertNull(first.pause)
        assertEquals(AssistantTurnEnd("/w", 1, changedFiles = false, session = "chat"), first.ended)
        val second = first.copy(turn = turn.copy(changedFiles = true)).turnEnded()
        assertEquals(AssistantTurnEnd("/w", 2, changedFiles = true, session = "chat"), second.ended)
    }

    @Test
    fun `a turn's end says how it ended, and a stop is no failure`() {
        val failed = AssistantState(turn = turn).turnEnded(failure = "No network").ended!!
        assertEquals("No network", failed.failure)
        assertTrue(failed.failed)
        val stopped = AssistantState(turn = turn).turnEnded(failure = "aborted", stopped = true).ended!!
        assertTrue(stopped.stopped)
        assertFalse(stopped.failed)
    }

    @Test
    fun `a chat opened after its turn failed out of sight says why, until something is done about it`() {
        val ended = AssistantState(turn = turn, opened = true, workspace = "/w", session = "other").turnEnded(failure = "No network")
        assertEquals("No network", ended.failureOf("/w", "chat"))
        assertNull(ended.failureOf("/w", "other"))
        assertNull(ended.failureOf("/v", "chat"))
        assertNull(ended.copy(turn = turn).failureOf("/w", "chat"))
        assertNull(ended.withoutFailure().failureOf("/w", "chat"))
    }

    @Test
    fun `with no turn in hand nothing ended`() {
        val ended = AssistantTurnEnd("/w", 3, changedFiles = true)
        assertEquals(ended, AssistantState(ended = ended).turnEnded().ended)
    }
}
