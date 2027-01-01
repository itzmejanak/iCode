package dev.icode.mobile.domain

import dev.icode.mobile.data.workspace.ICodeStateHolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkspaceNowTest {
    private val app = "/w/app"
    private val empty = ICodeStateHolder.emptySnapshot()

    private fun document(name: String, dirty: Boolean) = OpenDocument(name, "$app/$name", "", TextEncoding.entries.first(), LineEnding.entries.first(), dirty, readOnly = false)

    private fun words(snapshot: ICodeSnapshot, location: String = app) = WorkspaceNow.of(location, snapshot)?.words

    @Test fun `the most important of what goes on is said`() {
        val serving = empty.copy(
            activeWorkspaceLocation = app,
            processes = listOf(ManagedProcess("p1", app, "vite", "npm run dev", "/workspace/app", 1, ManagedProcessState.Running, listOf(5173))),
        )
        assertEquals("port 5173", words(serving))
        val unsaved = serving.copy(openDocuments = listOf(document("a.kt", dirty = true), document("b.kt", dirty = false)))
        assertEquals("1 unsaved", words(unsaved))
        assertEquals("1 file is not saved", WorkspaceNow.of(app, unsaved)?.line)
        val pulling = unsaved.copy(gitTransfer = GitTransfer("app", app, ICodeIntent.PullRemote()), gitOperation = GitOperationState.Running(GitTransferLabel.PULLING))
        assertEquals("pulling", words(pulling))
        assertEquals("Pulling", WorkspaceNow.of(app, pulling)?.line)
        val working = pulling.copy(assistant = empty.assistant.copy(turn = AssistantTurn(app, "app", "s1", "Thinking…")))
        assertEquals("working", words(working))
        assertEquals("asks you", words(working.copy(assistant = working.assistant.copy(pause = AssistantPause(AssistantPause.Kind.StepLimit, "")))))
    }

    @Test fun `another workspace has only what goes on in it`() {
        val busy = empty.copy(
            activeWorkspaceLocation = app,
            assistant = empty.assistant.copy(turn = AssistantTurn(app, "app", "s1", "Thinking…")),
            gitTransfer = GitTransfer("notes", "/w/notes", ICodeIntent.FetchRemote(automatic = true)), gitOperation = GitOperationState.Running(GitTransferLabel.FETCHING),
        )
        assertNull("what iCode fetches by itself is not said", words(busy, "/w/notes"))
        assertEquals("open", words(empty.copy(activeWorkspaceLocation = app)))
        assertNull(words(empty))
    }

    @Test fun `several servers are counted, and one that ended is not`() {
        fun process(id: String, state: ManagedProcessState, vararg ports: Int) = ManagedProcess(id, app, id, id, "/workspace/app", 1, state, ports.toList())
        val two = listOf(process("a", ManagedProcessState.Running, 3000), process("b", ManagedProcessState.Running, 8000), process("c", ManagedProcessState.Ended(0, 2, false), 9000))
        assertEquals("2 running", words(empty.copy(processes = two)))
        assertNull(words(empty.copy(processes = two.takeLast(1))))
    }

    @Test fun `a coding-agent question marks its workspace as asking, without leaking to another`() {
        val action = AgentPendingAction("a1", CodingAgentKind.Claude, "r1", "approval", "Edit?", "a.kt", localSessionId = "s1", workspace = app)
        assertEquals("asks you", words(empty.copy(codingAgents = CodingAgentsState(pendingActions = listOf(action)))))
        assertNull(words(empty.copy(codingAgents = CodingAgentsState(pendingActions = listOf(action))), "/w/other"))
        val working = empty.copy(
            assistant = empty.assistant.copy(turn = AssistantTurn(app, "app", "s1", "Thinking…")),
            codingAgents = CodingAgentsState(pendingActions = listOf(action.copy(workspace = null))),
        )
        assertEquals("asks you", words(working))
    }
}
