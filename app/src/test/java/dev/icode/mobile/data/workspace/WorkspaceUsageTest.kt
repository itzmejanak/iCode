package dev.icode.mobile.data.workspace

import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.tasks.TaskRunner
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.GitTransferLabel
import dev.icode.mobile.domain.LineEnding
import dev.icode.mobile.domain.ManagedProcess
import dev.icode.mobile.domain.ManagedProcessState
import dev.icode.mobile.domain.OpenDocument
import dev.icode.mobile.domain.RecoverableDraft
import dev.icode.mobile.domain.TerminalSessionState
import dev.icode.mobile.domain.TerminalSnapshot
import dev.icode.mobile.domain.TerminalStatus
import dev.icode.mobile.domain.TextEncoding
import dev.icode.mobile.domain.isAtOrUnder
import dev.icode.mobile.domain.notices.Notice
import dev.icode.mobile.domain.notices.NoticeSource
import dev.icode.mobile.domain.notices.NoticeTone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** One answer to "may this change now?", for a whole workspace and for an item in one. */
class WorkspaceUsageTest {
    private val originalWriter = BackendLog.writer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateHolder = ICodeStateHolder()
    private val tasks = TaskRunner(stateHolder, scope)
    private val app = "/w/app"
    private var unsaved: String? = null
    private val usage = WorkspaceUsage(
        stateHolder,
        blockingEdits = { location -> unsaved?.takeIf { it.isAtOrUnder(location) }?.let { document(it) } },
    )

    @Before fun quietLog() {
        BackendLog.writer = { _, _, _ -> }
    }

    @After fun stop() {
        scope.cancel()
        BackendLog.writer = originalWriter
    }

    private fun document(location: String) = OpenDocument(
        name = location.substringAfterLast('/'),
        location = location,
        text = "",
        encoding = TextEncoding.Utf8,
        lineEnding = LineEnding.Lf,
        dirty = true,
        readOnly = false,
    )

    @Test fun `nothing holding it, it may change`() = runBlocking {
        assertNull(usage.holding(app, whole = true))
        assertNull(usage.holding("$app/src", whole = false))
    }

    @Test fun `a terminal, a process and Git hold a whole workspace, not an item in it`() = runBlocking {
        val terminal = TerminalSessionState("t1", "bash", TerminalStatus.Running, workspace = app)
        stateHolder.update { it.copy(activeWorkspaceLocation = app, terminal = TerminalSnapshot(listOf(terminal))) }
        assertEquals("A terminal is open in app. End it to rename, move or delete", usage.holding(app, whole = true))
        assertNull(usage.holding("$app/src", whole = false))

        val process = ManagedProcess("p1", app, "vite", "vite", "/workspace/app", 1L, ManagedProcessState.Running)
        stateHolder.update { it.copy(terminal = TerminalSnapshot(), processes = listOf(process)) }
        assertEquals("vite runs in app. Stop it to rename, move or delete", usage.holding(app, whole = true))
        assertNull(usage.holding("$app/src", whole = false))

        stateHolder.update { it.copy(processes = emptyList(), gitOperation = GitOperationState.Running(GitTransferLabel.PULLING)) }
        assertEquals("Git works in app. Wait until it is done", usage.holding(app, whole = true))
        assertNull(usage.holding("$app/src", whole = false))
    }

    @Test fun `unsaved edits and recovery drafts under it hold it, whole or not`() = runBlocking {
        unsaved = "$app/src/a.kt"
        assertEquals("a.kt is not saved. First save it, or close it", usage.holding("$app/src", whole = false))
        assertEquals("a.kt is not saved. First save it, or close it", usage.holding(app, whole = true))
        unsaved = null
        stateHolder.update { it.copy(recoverableDrafts = listOf(RecoverableDraft("$app/b.kt", "b.kt", 10, 0))) }
        assertEquals("b.kt was not saved. First say what to keep", usage.holding(app, whole = true))
        assertEquals("b.kt was not saved. First say what to keep", usage.holding("$app/b.kt", whole = false))
        assertNull(usage.holding("$app/src", whole = false))
    }

    @Test fun `a task holding it says what it does`() = runBlocking {
        val release = CountDownLatch(1)
        tasks.start(
            "Deleting…", "src", listOf("$app/src"), cancellable = false, failed = Notice(NoticeTone.Problem, NoticeSource.Files, "Couldn't delete src"),
            work = { release.await(5, TimeUnit.SECONDS) }, finished = {},
        )
        val deadline = System.currentTimeMillis() + 5_000
        while (stateHolder.current.tasks.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertEquals("Deleting src. It ends by itself", usage.holding("$app/src/a.kt", whole = false))
        release.countDown()
    }
}
