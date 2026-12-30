package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/** Where a tap on the chat page's pear leads. */
class PearTapTest {
    private val turn = AssistantTurn("w", "app", "s1", "Running")
    private val chats = listOf(AssistantSession("s1", "One", 2), AssistantSession("s2", "Two", 1))
    private val quiet = AssistantState(opened = true, workspace = "w", session = "s1", sessions = chats)
    private val works = quiet.copy(turn = turn)

    private fun call(id: String) = AssistantCall(id, "tool", "{}", "Run it", AssistantToolKind.Command)
    private fun step(id: String, status: AssistantStepStatus) = AssistantEntry.Step("k$id", call(id), status)
    private fun action(session: String?) = AgentPendingAction("a", CodingAgentKind.entries.first(), "c", "approval", "Run?", "", localSessionId = session)

    private val rows = listOf(
        AssistantEntry.Said("m0", "hi", emptyList()),
        AssistantEntry.Steps("r1", listOf(step("c1", AssistantStepStatus.Done), step("c2", AssistantStepStatus.Running))),
        AssistantEntry.Steps("r2", listOf(step("c3", AssistantStepStatus.Running), step("c4", AssistantStepStatus.Asking))),
    )

    private fun tap(shown: PearState, state: AssistantState, asked: List<AgentPendingAction> = emptyList()) = PearTap.of(shown, state, asked, rows)

    @Test fun `reading aloud stops, whatever else goes on`() {
        assertEquals(PearTap.Silence, tap(PearState.Speaking, works))
        assertEquals(PearTap.Silence, tap(PearState.Speaking, quiet))
    }

    @Test fun `a question leads to its step, and one on a card to the end of the chat`() {
        assertEquals(PearTap.Step("r2", "kc4"), tap(PearState.Asking, works.copy(approval = AssistantApproval(call("c4"), "ls"))))
        assertEquals(PearTap.Newest, tap(PearState.Asking, works.copy(clarification = AssistantClarification(call("c4"), emptyList()))))
    }

    @Test fun `work leads to the newest step that runs, and without one to the newest message`() {
        assertEquals(PearTap.Step("r2", "kc3"), tap(PearState.Working, works))
        assertEquals(PearTap.Newest, PearTap.of(PearState.Thinking, works, emptyList(), rows.take(1)))
        assertEquals(PearTap.Newest, tap(PearState.Idle, quiet))
    }

    @Test fun `what another chat does leads there`() {
        val elsewhere = quiet.copy(turn = turn.copy(session = "s2"))
        assertEquals(PearTap.Chat("s2"), tap(PearState.Thinking, elsewhere))
        assertEquals("not a chat of this place", PearTap.Newest, tap(PearState.Thinking, quiet.copy(turn = turn.copy(session = "s9"))))
        assertEquals(PearTap.Chat("s2"), tap(PearState.Asking, quiet, listOf(action("s2"))))
        assertEquals("its card is here", PearTap.Newest, tap(PearState.Asking, quiet, listOf(action("s2"), action("s1"))))
        assertEquals("its card is in every chat", PearTap.Newest, tap(PearState.Asking, quiet, listOf(action(null))))
    }

    @Test fun `how a turn ended leads to its chat, but an old end does not`() {
        val over = quiet.copy(ended = AssistantTurnEnd("w", 1, changedFiles = false, session = "s2"))
        assertEquals(PearTap.Chat("s2"), tap(PearState.Done, over))
        assertEquals(PearTap.Chat("s2"), tap(PearState.Error, over))
        assertEquals(PearTap.Newest, tap(PearState.Idle, over))
        assertEquals(PearTap.Newest, tap(PearState.Done, over.copy(session = "s2")))
    }
}
