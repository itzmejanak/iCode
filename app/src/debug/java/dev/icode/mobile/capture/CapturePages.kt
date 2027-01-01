package dev.icode.mobile.capture

import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.GitGraph
import dev.icode.mobile.domain.GitHistory
import dev.icode.mobile.domain.GitHistoryCommit
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.GitProgress
import dev.icode.mobile.domain.GitRef
import dev.icode.mobile.domain.GitRefKind
import dev.icode.mobile.domain.GitTransfer
import dev.icode.mobile.domain.GitTransferLabel
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.McpServer
import dev.icode.mobile.domain.McpServerState
import dev.icode.mobile.domain.McpState
import dev.icode.mobile.domain.McpStatus
import dev.icode.mobile.domain.McpToolChoice
import dev.icode.mobile.domain.McpToolInfo
import dev.icode.mobile.domain.McpTransport
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.files.CategoryShare
import dev.icode.mobile.domain.files.FileCategory
import dev.icode.mobile.domain.files.ScanScope
import dev.icode.mobile.domain.files.StorageOverview
import dev.icode.mobile.domain.setup.SetupPage
import dev.icode.mobile.domain.setup.SetupWishes
import dev.icode.mobile.domain.voice.LocalModelCatalog

/** What a page needs beyond [CaptureFixtures] to have something to show, by the name `--es capture_case` gives. */
internal object CapturePages {
    private const val MIB = 1024L * 1024
    private const val MINUTE = 60_000L
    private const val AUTHOR = "Dev Android <dev@icode.com>"
    private val docs = McpServer("mcp-1", "GitHub", "github", McpTransport.Remote("https://mcp.example.com/github"), tools = mapOf("search_issues" to McpToolChoice.Runs))

    fun snapshot(of: ICodeSnapshot, name: String): ICodeSnapshot? = when (name) {
        "start-Assistant" -> of.at(SetupPage.Assistant)
        "start-Running" -> of.at(SetupPage.Running)
        "start-GettingReady" -> of.at(SetupPage.GettingReady).let {
            val wishes = SetupWishes(linux = true, tools = setOf("git", "ripgrep"), agent = CodingAgentKind.LarpCode, listening = LocalModelCatalog.ENGLISH_STT)
            it.copy(setup = it.setup.copy(wishes = wishes), runtime = RuntimeState.Downloading(19 * MIB, 30 * MIB, "Downloading Ubuntu"), runtimeTools = it.runtimeTools.copy(installed = null))
        }
        "no-file" -> of.copy(activeDocument = null, openDocuments = emptyList())
        "history" -> of.copy(gitHistory = GitHistory(checkNotNull(of.activeWorkspaceLocation), of.gitRepository?.lastCommit?.id, GitGraph.layout(commits), complete = true))
        "repositories" -> of.copy(gitRepositories = listOf("", "/packages/auth", "/packages/ui").map { of.activeWorkspaceLocation + it })
        "pulling" -> of.copy(gitTransfer = GitTransfer(of.activeWorkspace, of.activeWorkspaceLocation, ICodeIntent.PullRemote()), gitOperation = GitOperationState.Running(GitTransferLabel.PULLING, GitProgress("Receiving objects", 0.62f), listOf("remote: Enumerating objects: 48, done.", "Receiving objects:  62% (30/48)")))
        "mcp" -> of.copy(mcp = McpState(servers = listOf(docs), states = mapOf(docs.id to McpServerState(McpStatus.Ready, serverInfo = "github 1.4.0", tools = tools)), editing = docs))
        "storage" -> of.copy(explorer = of.explorer.copy(storage = storage()))
        else -> CaptureNews.snapshot(of, name) ?: CaptureFiles.snapshot(of, name)
    }

    private fun ICodeSnapshot.at(page: SetupPage) = copy(setup = setup.copy(loaded = true, answered = SetupPage.entries.take(page.ordinal).toSet()))

    private val commits: List<GitHistoryCommit>
        get() = listOf(
            commit("a9d2b1f8c7e923", listOf("71c0de55aa10f2", "3b90ce1172d4aa"), 5, "feat: implement secure auth flow on Android", GitRef("feature/auth", GitRefKind.Head), GitRef("origin/feature/auth", GitRefKind.Remote)),
            commit("3b90ce1172d4aa", listOf("5f11a0c9e8b7d6"), 48, "feat: keep the session in the keystore"),
            commit("71c0de55aa10f2", listOf("5f11a0c9e8b7d6"), 95, "fix: a token that ran out asks to sign in"),
            commit("5f11a0c9e8b7d6", listOf("09aa77c2b1e4f3"), 240, "chore: release 1.2.0", GitRef("main", GitRefKind.Branch), GitRef("v1.2.0", GitRefKind.Tag)),
            commit("09aa77c2b1e4f3", emptyList(), 1_500, "feat: first version"),
        )

    private fun commit(id: String, parents: List<String>, minutesAgo: Int, subject: String, vararg refs: GitRef) =
        GitHistoryCommit(id, parents, AUTHOR, System.currentTimeMillis() - minutesAgo * MINUTE, refs.toList(), subject, body = "")

    private val tools = listOf(
        McpToolInfo("search_issues", "Search issues", "Finds issues by words, labels and people", readOnly = true),
        McpToolInfo("create_issue", "Create issue", "Opens a new issue in a repository"),
        McpToolInfo("merge_pull_request", "Merge pull request", "Merges a pull request", destructive = true),
    )

    private fun storage() = StorageOverview(
        ScanScope.All,
        FileCategory.entries.mapIndexed { at, category -> CategoryShare(category, files = 320 / (at + 1), bytes = 640 * MIB / (at + 1)) },
        gitBytes = 96 * MIB, largestBytes = 780 * MIB, duplicateGroups = 4, duplicateBytes = 38 * MIB, scannedAt = System.currentTimeMillis() - 2 * MINUTE,
    )
}
