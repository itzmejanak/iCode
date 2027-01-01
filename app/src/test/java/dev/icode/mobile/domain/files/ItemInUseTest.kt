package dev.icode.mobile.domain.files

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantTurn
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.GitTransfer
import dev.icode.mobile.domain.GitTransferLabel
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.LineEnding
import dev.icode.mobile.domain.ManagedProcess
import dev.icode.mobile.domain.ManagedProcessState
import dev.icode.mobile.domain.OpenDocument
import dev.icode.mobile.domain.RecoverableDraft
import dev.icode.mobile.domain.TerminalSessionState
import dev.icode.mobile.domain.TerminalSnapshot
import dev.icode.mobile.domain.TerminalStatus
import dev.icode.mobile.domain.TextEncoding
import dev.icode.mobile.domain.WorkTask
import dev.icode.mobile.domain.news.NewsWay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ItemInUseTest {
    private val empty = ICodeStateHolder.emptySnapshot()
    private val app = "/w/app"
    private val file = "$app/a.kt"

    @Test fun `workspace blockers follow priority order and offer their matching help action`() {
        val process = ManagedProcess("p1", app, "vite", "vite", "/workspace/app", 1L, ManagedProcessState.Running)
        val withProcess = empty.copy(processes = listOf(process))
        assertEquals(ICodeIntent.StopProcess("p1"), (ItemInUse.of(withProcess, app, whole = true)?.helps?.way as? NewsWay.Ask)?.intent)

        val session = TerminalSessionState("t1", "bash", TerminalStatus.Running, workspace = app)
        val withTerminal = withProcess.copy(terminal = TerminalSnapshot(sessions = listOf(session)))
        assertEquals(ICodeIntent.ShowTerminalSession("t1"), (ItemInUse.of(withTerminal, app, whole = true)?.helps?.way as? NewsWay.Ask)?.intent)

        val withDraft = withTerminal.copy(recoverableDrafts = listOf(RecoverableDraft(file, "a.kt", 1, 1L)))
        assertEquals(NewsWay.LostText, ItemInUse.of(withDraft, app, whole = true)?.helps?.way)

        val dirty = OpenDocument("a.kt", file, "", TextEncoding.entries.first(), LineEnding.entries.first(), dirty = true, readOnly = false)
        val withDirty = withDraft.copy(openDocuments = listOf(dirty))
        assertEquals(ICodeIntent.OpenWorkspace(app), (ItemInUse.of(withDirty, app, whole = true)?.helps?.way as? NewsWay.Ask)?.intent)
        assertEquals(ICodeIntent.OpenFile(file), (ItemInUse.of(withDirty, file, whole = false)?.helps?.way as? NewsWay.Ask)?.intent)

        val task = WorkTask(9L, "Copying…", "app", cancellable = true, paths = listOf(app))
        val withTask = withDirty.copy(tasks = listOf(task))
        assertEquals(ICodeIntent.CancelTask(9L), (ItemInUse.of(withTask, app, whole = true)?.helps?.way as? NewsWay.Ask)?.intent)

        val withGit = withTask.copy(
            gitTransfer = GitTransfer("app", app, ICodeIntent.PullRemote()),
            gitOperation = GitOperationState.Running(GitTransferLabel.PULLING),
        )
        assertEquals(ICodeIntent.CancelGitTransfer, (ItemInUse.of(withGit, app, whole = true)?.helps?.way as? NewsWay.Ask)?.intent)

        val withAssistant = withGit.copy(assistant = empty.assistant.copy(turn = AssistantTurn(app, "app", "s1", "Working…")))
        assertEquals(ICodeIntent.StopAssistant, (ItemInUse.of(withAssistant, app, whole = true)?.helps?.way as? NewsWay.Ask)?.intent)
    }

    @Test fun `non-workspace items ignore workspace-only blockers but still respect tasks and unsaved files`() {
        val process = ManagedProcess("p1", app, "vite", "vite", "/workspace/app", 1L, ManagedProcessState.Running)
        val session = TerminalSessionState("t1", "bash", TerminalStatus.Running, workspace = app)
        val workspaceBusy = empty.copy(
            assistant = empty.assistant.copy(turn = AssistantTurn(app, "app", "s1", "Working…")),
            gitTransfer = GitTransfer("app", app, ICodeIntent.PullRemote()),
            gitOperation = GitOperationState.Running(GitTransferLabel.PULLING),
            terminal = TerminalSnapshot(sessions = listOf(session)),
            processes = listOf(process),
        )
        assertNull(ItemInUse.of(workspaceBusy, file, whole = false))

        val task = WorkTask(4L, "Moving…", "src", cancellable = false, paths = listOf("$app/src"))
        val held = ItemInUse.of(workspaceBusy.copy(tasks = listOf(task)), "$app/src/main.kt", whole = false)
        assertEquals("It ends by itself", held?.words)
        assertNull(held?.helps)
    }
}
