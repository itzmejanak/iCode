package dev.icode.mobile.domain.news

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantClarification
import dev.icode.mobile.domain.AssistantPause
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantTurn
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.Diagnostic
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.GitChange
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.GitStatusCodes
import dev.icode.mobile.domain.GitTransfer
import dev.icode.mobile.domain.GitTransferLabel
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.McpQuestion
import dev.icode.mobile.domain.McpState
import dev.icode.mobile.domain.NoticeIntent
import dev.icode.mobile.domain.RecoverableDraft
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.Severity
import dev.icode.mobile.domain.UpdateCheck
import dev.icode.mobile.domain.WebIntent
import dev.icode.mobile.domain.WebState
import dev.icode.mobile.domain.files.ExplorerState
import dev.icode.mobile.domain.files.FileStep
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.domain.files.TrashedItem
import dev.icode.mobile.domain.notices.FileNotices
import dev.icode.mobile.domain.setup.SetupNews
import dev.icode.mobile.domain.setup.SetupState
import dev.icode.mobile.domain.setup.SetupWishes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewsTest {
    private val empty = ICodeStateHolder.emptySnapshot()
    private val pull = GitTransfer("app", "/w/app", ICodeIntent.PullRemote())
    private val release = UpdateCheck.Available("1.6.0", "https://example.invalid/a.apk", "abc", required = false)
    private val draft = RecoverableDraft("/w/app/a.kt", "a.kt", 3, 1)

    private fun ICodeSnapshot.news(now: Long = 0, offers: Boolean = true) = News.of(this, now, offers)
    private fun trashed(id: String, name: String) = TrashedItem(id, name, "/w/$name", "/workspace/$name", "/trash/$id", StoragePlace.Private, 0, folder = true, bytes = null, workspace = true)

    /** Everything at once; what stands before the rest is taken away one by one. */
    private val all = empty.copy(
        runtime = RuntimeState.NotInstalled("No Linux"),
        notices = listOf(FileNotices.changed("Moved old to Trash", null, listOf(FileStep.Trashed("t1", "/w/old"))).copy(id = "n1", at = 1_000)),
        explorer = ExplorerState(trash = listOf(trashed("t1", "old"))),
        assistant = empty.assistant.copy(turn = AssistantTurn("/w/app", "app", "s1", "Waiting"), pause = AssistantPause(AssistantPause.Kind.HandOver, "Sign in")),
        codingAgents = CodingAgentsState(activeAgent = CodingAgentKind.Claude, statuses = mapOf(CodingAgentKind.Codex to CodingAgentStatus(CodingAgentKind.Codex, installJob = AgentInstallJob("install", running = false, exitCode = 1, logLines = listOf("no such host"))))),
        recoverableDrafts = listOf(draft, draft.copy(location = "/w/app/b.kt")),
        gitTransfer = pull, gitOperation = GitOperationState.Running(GitTransferLabel.PULLING),
        web = WebState(update = release),
    )

    @Test fun `nothing to say says nothing`() = assertNull(empty.news())

    @Test fun `the first by rank stands there, and the next once it is over`() {
        val seen = mutableListOf<String>()
        var left = all
        while (true) {
            val news = left.news(now = 2_000) ?: break
            seen += news.title
            left = left.copy(newsPutAway = left.newsPutAway + news.id)
        }
        assertEquals(
            listOf("old is in Trash", "Claude Code has a question", "Codex was not installed", "2 files were not saved", "Pulling app", "iCode 1.6.0 is there", "Linux is not set up"),
            seen,
        )
        assertEquals("the same ids for what was put away", left.newsPutAway, News.ids(all))
    }

    @Test fun `Undo is offered for its seconds, and only while Trash has it`() {
        val news = all.news(now = 10_999)
        assertEquals(NewsWay.Ask(FilesIntent.Restore(listOf("t1"))), news?.step?.way)
        assertEquals("For 30 days", news?.words)
        assertEquals(NewsRank.NeedsYou, all.news(now = 11_000)?.rank)
        assertEquals(NewsRank.NeedsYou, all.copy(explorer = ExplorerState()).news(now = 2_000)?.rank)
        val two = all.copy(
            notices = listOf(FileNotices.changed("Moved 2 items to Trash", null, listOf(FileStep.Trashed("t1", "/w/old"), FileStep.Trashed("t2", "/w/older"))).copy(id = "n2")),
            explorer = ExplorerState(trash = listOf(trashed("t1", "old"), trashed("t2", "older"))),
        )
        assertEquals("2 workspaces are in Trash", two.news()?.title)
    }

    @Test fun `a question names who asks and where`() {
        val turn = AssistantTurn(null, "Home", "s1", "Waiting")
        fun asked(state: ICodeSnapshot) = state.news()?.let { it.title to it.words }
        val asks = empty.copy(assistant = empty.assistant.copy(turn = turn, clarification = AssistantClarification(AssistantCall("c1", "ask_user", "{}", "Ask", AssistantToolKind.Read), emptyList())))
        assertEquals("The assistant has a question" to "It waits for you", asked(asks))
        assertEquals(NewsWay.Question(null), asks.news()?.opens)
        assertEquals("Claude Code has a question" to "In app", asked(all.copy(notices = emptyList())))
        assertEquals(NewsWay.Question("/w/app"), all.copy(notices = emptyList()).news()?.opens)
        assertNull("one that only works is no news", asked(asks.copy(assistant = empty.assistant.copy(turn = turn))))
    }

    @Test fun `coding-agent pending actions and MCP questions surface with their workspace`() {
        val action = AgentPendingAction("a1", CodingAgentKind.Codex, "r1", "approval", "Run ls?", "ls", localSessionId = "s1", workspace = "/w/app")
        val noTurn = empty.copy(codingAgents = CodingAgentsState(pendingActions = listOf(action)))
        val line = checkNotNull(noTurn.news())
        assertEquals("Codex has a question" to "In app", line.title to line.words)
        assertEquals(NewsWay.Question("/w/app"), line.opens)
        assertEquals(NewsStep("Answer", NewsWay.Question("/w/app")), line.step)

        val homeAction = action.copy(workspace = null)
        val duringTurn = empty.copy(
            assistant = empty.assistant.copy(turn = AssistantTurn(null, "~", "s1", "Working…")),
            codingAgents = CodingAgentsState(pendingActions = listOf(homeAction)),
        )
        assertEquals("It waits for you", duringTurn.news()?.words)
        assertEquals(NewsWay.Question(null), duringTurn.news()?.opens)

        val mcpOnly = empty.copy(
            assistant = empty.assistant.copy(opened = true, workspace = "/w/app"),
            codingAgents = CodingAgentsState(activeAgent = CodingAgentKind.Claude, runningCommands = listOf(AgentRunningCommand("cmd1", "npm test"))),
            mcp = McpState(question = McpQuestion(1L, "github", "Continue?")),
        )
        val mcpLine = checkNotNull(mcpOnly.news())
        assertEquals("Claude Code has a question" to "In app", mcpLine.title to mcpLine.words)
        assertEquals(NewsWay.Question("/w/app"), mcpLine.opens)
    }

    @Test fun `what iCode fetches by itself is no news`() {
        val own = pull.copy(asked = ICodeIntent.FetchRemote(automatic = true))
        assertNull(empty.copy(gitTransfer = own, gitOperation = GitOperationState.Running(GitTransferLabel.FETCHING)).news())
        assertEquals("Fetching app", empty.copy(gitTransfer = pull.copy(asked = ICodeIntent.FetchRemote()), gitOperation = GitOperationState.Running(GitTransferLabel.FETCHING)).news()?.title)
    }

    @Test fun `a failure offers Retry, and can be put away while Downloads keeps it`() {
        val failed = empty.copy(gitTransfer = pull, gitOperation = GitOperationState.Failed(GitTransferLabel.PULLING, "rejected"))
        val news = checkNotNull(failed.news())
        assertEquals(NewsStep("Retry", NewsWay.Ask(ICodeIntent.PullRemote("/w/app"))), news.step)
        assertEquals(NoticeIntent.PutAway(news.id), news.leave)
        assertNull(failed.copy(newsPutAway = setOf(news.id)).news())
        // Running again it is another piece of news: the next failure of the same pull is new.
        assertTrue(news.id !in News.ids(failed.copy(gitOperation = GitOperationState.Running(GitTransferLabel.PULLING))))
    }

    @Test fun `an update is offered once for each version, and one that has to be stands above the rest`() {
        val offered = empty.copy(web = WebState(update = release))
        assertEquals(WebIntent.DismissUpdate("1.6.0"), offered.news()?.leave)
        assertNull(offered.copy(web = WebState(update = release, dismissedUpdateVersion = "1.6.0")).news())
        assertNull("Files has no room for offers", offered.news(offers = false))
        val must = all.copy(notices = emptyList(), assistant = empty.assistant, web = WebState(update = release.copy(required = true), dismissedUpdateVersion = "1.6.0"))
        assertEquals("iCode needs an update" to NewsRank.NeedsYou, must.news()?.let { it.title to it.rank })
        val stopped = empty.copy(web = WebState(update = UpdateCheck.Failed("Unable to resolve host", release)))
        assertEquals(listOf("iCode 1.6.0 was not downloaded", "No internet"), stopped.news()?.let { listOf(it.title, it.words) })
        assertEquals(NewsWay.Ask(WebIntent.DownloadUpdate), stopped.news()?.step?.way)
        assertNull("a check that failed is said where it was asked for", empty.copy(web = WebState(update = UpdateCheck.Failed("offline"))).news())
    }

    @Test fun `what the setup fetches is said once, as the setup`() {
        val coming = empty.copy(runtime = RuntimeState.Downloading(1, 2, ""), setup = SetupState(loaded = true, wishes = SetupWishes(linux = true)))
        assertEquals(setOf("setup:coming"), News.ids(coming))
        assertEquals("Setting up Linux", coming.copy(setup = SetupState(loaded = true)).news()?.title)
    }

    @Test fun `Linux that is missing is said last, and not twice`() {
        val missing = empty.copy(runtime = RuntimeState.NotInstalled("No Linux"), setup = SetupState(loaded = true))
        assertEquals(NewsWay.Ask(ICodeIntent.InstallRuntime), missing.news()?.step?.way)
        assertNull("it stays until it is there", missing.news()?.leave)
        assertEquals(setOf("setup:offer"), News.ids(missing.copy(setup = SetupState(loaded = true, news = SetupNews.Offer))))
    }

    @Test fun `state holder prunes put-away ids synchronously across Failed to Running to Failed`() {
        val holder = ICodeStateHolder()
        val failed = GitOperationState.Failed(GitTransferLabel.PULLING, "offline")
        holder.update { it.copy(gitTransfer = pull, gitOperation = failed, newsPutAway = setOf("git:Failed")) }
        assertNull(holder.current.news())
        holder.update { it.copy(gitOperation = GitOperationState.Running(GitTransferLabel.PULLING)) }
        assertTrue(holder.current.newsPutAway.isEmpty())
        holder.update { it.copy(gitOperation = failed) }
        assertEquals("git:Failed", holder.current.news()?.id)
    }

    @Test fun `workspace news surfaces conflicts, build errors, and active-workspace question copy`() {
        val conflicted = empty.copy(
            activeWorkspaceLocation = "/w/app",
            gitChanges = listOf(GitChange(GitStatusCodes.CONFLICTED, "package.json", "package.json", staged = false)),
        )
        assertNull("global Home news hides workspace conflicts", News.of(conflicted, 0))
        val wsConflict = checkNotNull(News.of(conflicted, 0, offers = false, workspace = "/w/app"))
        assertEquals("package.json is in conflict", wsConflict.title)
        assertEquals("Both sides changed it", wsConflict.words)
        assertEquals(NewsWay.Conflicts, wsConflict.step?.way)
        assertNull(wsConflict.leave)

        val twoConflicts = conflicted.copy(
            gitChanges = listOf(
                GitChange(GitStatusCodes.CONFLICTED, "a.kt", "a.kt", staged = false),
                GitChange(GitStatusCodes.CONFLICTED, "b.kt", "b.kt", staged = false),
            ),
        )
        assertEquals("2 files in conflict", News.of(twoConflicts, 0, offers = false, workspace = "/w/app")?.title)

        val errored = empty.copy(
            activeWorkspaceLocation = "/w/app",
            diagnostics = listOf(
                Diagnostic(Severity.Error, "main.ts", "bad type", "1:1", "npm run build"),
                Diagnostic(Severity.Error, "app.ts", "missing", "2:1", "npm run build"),
            ),
        )
        assertNull(News.of(errored, 0))
        val wsError = checkNotNull(News.of(errored, 0, offers = false, workspace = "/w/app"))
        assertEquals("The build has 2 errors", wsError.title)
        assertEquals("npm run build", wsError.words)
        assertEquals(NewsWay.Problems, wsError.step?.way)
        assertNull(News.of(errored.copy(newsPutAway = setOf(wsError.id)), 0, offers = false, workspace = "/w/app"))

        val lspOnly = empty.copy(
            activeWorkspaceLocation = "/w/app",
            languageDiagnostics = listOf(Diagnostic(Severity.Error, "main.py", "undefined name", "1:1", "pylsp")),
        )
        assertNull("global Home news hides workspace LSP errors", News.of(lspOnly, 0))
        val wsLsp = checkNotNull(News.of(lspOnly, 0, offers = false, workspace = "/w/app"))
        assertEquals("1 error in the code", wsLsp.title)
        assertEquals("pylsp", wsLsp.words)
        assertEquals(NewsWay.Problems, wsLsp.step?.way)

        val mixed = empty.copy(
            activeWorkspaceLocation = "/w/app",
            diagnostics = listOf(Diagnostic(Severity.Error, "app.ts", "compile error", "1:1", "npm run build")),
            languageDiagnostics = listOf(
                Diagnostic(Severity.Error, "a.py", "undefined a", "1:1", "pylsp"),
                Diagnostic(Severity.Error, "b.py", "undefined b", "2:1", "pylsp"),
            ),
        )
        val wsMixed = checkNotNull(News.of(mixed, 0, offers = false, workspace = "/w/app"))
        assertEquals("The build has 1 error", wsMixed.title)
        assertEquals("npm run build", wsMixed.words)

        val activeQuestion = empty.copy(
            activeWorkspaceLocation = "/w/app",
            assistant = empty.assistant.copy(
                turn = AssistantTurn("/w/app", "app", "s1", "Waiting"),
                pause = AssistantPause(AssistantPause.Kind.HandOver, "Sign in"),
            ),
        )
        assertEquals("It waits for your answer", News.of(activeQuestion, 0, offers = false, workspace = "/w/app")?.words)
        assertEquals("In app", News.of(activeQuestion, 0, offers = false)?.words)
    }
}
