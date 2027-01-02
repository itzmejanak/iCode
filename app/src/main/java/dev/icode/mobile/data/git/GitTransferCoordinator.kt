package dev.icode.mobile.data.git

import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.storage.WorkspacePaths
import dev.icode.mobile.data.storage.WorkspaceStaging
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.GitActionRules
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.GitOutcome
import dev.icode.mobile.domain.GitRemoteRules
import dev.icode.mobile.domain.GitSyncAction
import dev.icode.mobile.domain.GitTransfer
import dev.icode.mobile.domain.GitTransferLabel
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.notices.GitNotices
import dev.icode.mobile.domain.notices.NoticePlaces
import dev.icode.mobile.domain.WorkspaceRuntimePath
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Clone, fetch, pull and push: each contacts a network the app does not
 * control, so each shows Git's own progress and reports only what Git returned.
 *
 * One runs at a time, as its own job: the screen that asked may close, and
 * nothing else waits behind a slow remote. Each gets an operation number, and
 * only the current one may change what the screens show. Each is running from
 * the moment it is accepted and ends succeeded, failed or cancelled — so the
 * page opened with it never shows the one before.
 */
internal class GitTransferCoordinator(
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val git: GitTransferOperations,
    /** A clone goes into the workspaces, through iCode's staging; transfers are recorded by their runtime path. */
    private val workspaces: WorkspacePaths,
    private val activeRoot: () -> String?,
    /** Runs one transfer with the saved token handed to Git for that command alone. */
    private val withCredentials: suspend (block: suspend (config: List<String>) -> Unit) -> Unit,
    /** After a sync, what Git now says about the workspace. */
    private val refresh: suspend (workspace: String) -> Unit,
    /** After a clone: the lists and the tree it went into are read again. Nothing opens by itself. */
    private val cloned: suspend (location: String) -> Unit,
    /** Commit & Push's commit: null once made, else Git's words. */
    private val commit: suspend (message: String) -> String?,
    private val ledger: TransferLedger,
    clock: () -> Long = System::currentTimeMillis,
) {
    private val outcomes = GitTransferOutcomes(stateHolder, git, clock)
    private val operations = AtomicLong()
    private var job: Job? = null
    private var running = ""
    private val staging = WorkspaceStaging(workspaces.root)

    /** The transfer [intent] asks for; its job, when one started. */
    fun handle(intent: ICodeIntent.TransferIntent): Job? = when (intent) {
        is ICodeIntent.FetchRemote -> fetch(intent.automatic, intent.workspace)
        is ICodeIntent.PullRemote -> pull(intent.workspace)
        is ICodeIntent.PushRemote -> push(intent.workspace, intent.setUpstream, intent.branch)
        is ICodeIntent.CommitAndPush -> commitAndPush(intent.message)
        is ICodeIntent.CloneRepository -> clone(intent.url, intent.directoryName, intent.branch, intent.into)
        ICodeIntent.CancelGitTransfer -> cancel().let { null }
        ICodeIntent.DismissGitTransfer -> dismiss().let { null }
    }

    /** [automatic]: iCode's own, as a workspace opens or iCode comes back — it says nothing unless it fails, once. */
    fun fetch(automatic: Boolean = false, workspace: String? = null): Job? = start(GitTransferLabel.FETCHING, ICodeIntent.FetchRemote(automatic, workspace), workspace) { id, root ->
        if (refused(GitTransferLabel.FETCHING, GitSyncAction.Fetch, root)) return@start
        runRemote(id, GitTransferLabel.FETCHING, root, automatic) { w, config, onStderr -> git.fetch(w, config, onStderr) }
    }

    fun pull(workspace: String? = null): Job? = start(GitTransferLabel.PULLING, ICodeIntent.PullRemote(workspace), workspace) { id, root ->
        if (refused(GitTransferLabel.PULLING, GitSyncAction.Pull, root)) return@start
        runRemote(id, GitTransferLabel.PULLING, root) { w, config, onStderr -> git.pull(w, config, onStderr) }
    }

    fun push(workspace: String? = null, setUpstream: Boolean? = null, branch: String? = null): Job? =
        start(GitTransferLabel.PUSHING, ICodeIntent.PushRemote(workspace, setUpstream, branch), workspace) { id, root -> push(id, root, setUpstream, branch) }

    /** Commits what is staged, then pushes it — one transfer; a commit Git refuses is not pushed. */
    fun commitAndPush(message: String): Job? = start(GitTransferLabel.COMMITTING, ICodeIntent.CommitAndPush(message)) { id, root ->
        commit(message)?.let { failure ->
            outcomes.begin(root, GitTransferLabel.COMMITTING).failed(failure)
            return@start finish(GitOperationState.Failed(GitTransferLabel.COMMITTING, failure))
        }
        push(id, root)
    }

    /** Clones into [directoryName], a new workspace or a folder [into] one; [branch] blank means the remote's default. */
    fun clone(url: String, directoryName: String, branch: String = "", into: String? = null): Job? =
        start(GitTransferLabel.CLONING, ICodeIntent.CloneRepository(url, directoryName, branch, into)) { id, _ -> clone(id, url.trim(), directoryName.trim(), branch.trim(), into?.let(::File) ?: workspaces.root) }

    /** Starts [work] as the one transfer, or says which one is still running — unless iCode [asked] for it itself. */
    private fun start(label: String, asked: ICodeIntent.TransferIntent, workspace: String? = null, work: suspend (id: Long, root: String?) -> Unit): Job? = synchronized(this) {
        val clone = (asked as? ICodeIntent.CloneRepository)?.directoryName?.trim()
        val root = if (clone == null) workspace ?: activeRoot() else null
        val name = clone ?: if (root != null && root != activeRoot()) File(root).name else stateHolder.current.activeWorkspace
        val repo = root?.let(::repositoryFor); val push = asked as? ICodeIntent.PushRemote
        val transfer = GitTransfer(name, root, asked, repo?.let { it.upstream == null } ?: push?.setUpstream, repo?.branch ?: push?.branch)
        if (job?.isActive == true) {
            if (!transfer.automatic) GitNotices.busy(running, NoticePlaces.git(stateHolder.current)).let { scope.launch { stateHolder.tell(it) } }
            return null
        }
        val id = operations.incrementAndGet()
        running = label
        stateHolder.update { it.copy(gitOperation = GitOperationState.Running(label), gitTransfer = transfer) }
        scope.launch {
            try {
                work(id, root)
            } catch (cancelled: CancellationException) {
                // Stopped wherever it was — even installing Git first — it never stays "running".
                stateHolder.update { state ->
                    val stopped = state.gitOperation as? GitOperationState.Running
                    if (stopped == null || !isCurrent(id)) state
                    else state.copy(gitOperation = GitOperationState.Cancelled(stopped.label, stopped.output))
                }
                throw cancelled
            } finally {
                ledger.finished()
            }
        }.also { job = it }
    }

    /** Stops the running transfer; its job kills and reaps Git. */
    fun cancel() {
        synchronized(this) { job }?.cancel()
    }

    private fun dismiss() = stateHolder.update { if (it.gitOperation is GitOperationState.Failed || it.gitOperation is GitOperationState.Succeeded) it.copy(gitOperation = GitOperationState.Idle, gitTransfer = null) else it }
    private fun isCurrent(id: Long) = id == operations.get()
    private fun repositoryFor(workspace: String) = stateHolder.current.let { s ->
        s.gitRepository?.takeIf { s.activeWorkspaceLocation == workspace || (s.activeWorkspaceLocation == null && it.workTreePath == workspace) }
    }

    /**
     * Checked again as the job starts: the screen offered the action by the same
     * rule, but the repository may have changed since. Ends it failed, in its words.
     */
    private fun refused(label: String, action: GitSyncAction, workspace: String?): Boolean {
        val reason = workspace?.let(::repositoryFor)?.let { GitActionRules.syncBlocked(action, it) } ?: return false
        finish(GitOperationState.Failed(label, reason))
        return true
    }

    private fun finish(state: GitOperationState) = stateHolder.update { it.copy(gitOperation = state) }

    private suspend fun push(id: Long, target: String?, setUpstream: Boolean? = null, branch: String? = null) {
        if (refused(GitTransferLabel.PUSHING, GitSyncAction.Push, target)) return
        val repo = target?.let(::repositoryFor)
        val needsUpstream = repo?.let { it.upstream == null } ?: (setUpstream == true && !branch.isNullOrBlank())
        val pushBranch = repo?.branch ?: branch.orEmpty()
        runRemote(id, GitTransferLabel.PUSHING, target) { w, config, onStderr -> git.push(w, setUpstream = needsUpstream, branch = pushBranch, config = config, onStderr = onStderr) }
    }

    /**
     * Git writes into iCode's staging (docs/workspaces-and-files.md), renamed to
     * [directoryName] only when the clone is whole: a failed or cancelled one leaves nothing, and
     * no half repository is ever listed as a workspace.
     */
    private suspend fun clone(id: Long, url: String, directoryName: String, branch: String, into: File) {
        val label = GitTransferLabel.CLONING
        // Checked again here, just before Git runs: the form's view may be old.
        cloneProblem(url, directoryName, branch, into)?.let { problem ->
            stateHolder.update { it.copy(gitOperation = GitOperationState.Failed(label, problem)) }
            return
        }
        val told = outcomes.beginClone(directoryName, url)
        // A new install has no Git until something needs it, and a clone is
        // often the first thing that does: install it as part of this clone.
        if (!git.isAvailable()) {
            val installing = listOf("Installing Git…")
            stateHolder.update { it.copy(gitOperation = GitOperationState.Running(label, output = installing)) }
            val installed = runCatching { git.provision() }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            if (!git.isAvailable()) {
                val reason = (installed as? GitOutcome.Failure)?.message ?: "Git could not be installed"
                BackendLog.w("git", "Git install before clone failed: $reason")
                stateHolder.update { it.copy(gitOperation = GitOperationState.Failed(label, reason, installing)) }
                told.failed(reason, installing)
                return
            }
            stateHolder.update { it.copy(gitAvailable = true) }
        }
        stateHolder.update { it.copy(gitOperation = GitOperationState.Running(label)) }
        val folder = staging.reserve("clone")
        ledger.started(label, WorkspaceRuntimePath.of(directoryName))
        var transcript = emptyList<String>()
        val target = try {
            withCredentials { config ->
                git.clone(url, workspaces.root.path, folder.name, branch.ifEmpty { null }, config) { stderr ->
                    transcript = transcriptOf(stderr)
                    publishProgress(id, label, stderr, transcript)
                }
            }
            staging.complete(folder, directoryName, into)
        } catch (cancelled: CancellationException) {
            runCatching { staging.discard(folder) }
            stateHolder.update { it.copy(gitOperation = GitOperationState.Cancelled(label, transcript)) }
            throw cancelled
        } catch (error: Exception) {
            runCatching { staging.discard(folder) }
            val reason = stateHolder.failureText("git", "Clone failed", error)
            stateHolder.update { it.copy(gitOperation = GitOperationState.Failed(label, reason, transcript)) }
            told.failed(reason, transcript)
            return
        }
        // The clone is whole: what it made is shown before it says so, so the progress screen gives
        // way to it and never to the workspace open before; Cancel no longer applies.
        withContext(NonCancellable) { cloned(target.path) }
        stateHolder.update { it.copy(gitOperation = GitOperationState.Succeeded(label, transcript, target.path, branch.ifEmpty { GitLocator(workspaces).branchOf(target.path) }), projectDestination = null) }
        told.succeeded(target.path)
    }

    private fun cloneProblem(url: String, directoryName: String, branch: String, into: File): String? {
        GitRemoteRules.urlError(url)?.let { return it }
        if (branch.isNotEmpty()) GitRemoteRules.branchError(branch)?.let { return it }
        if (directoryName.isEmpty()) return "The address does not name a repository folder"
        return staging.nameProblem(directoryName, into)
    }

    /**
     * Runs a network operation, reporting only what Git actually returned.
     *
     * The UI never claims success while offline: failure carries Git's message.
     */
    private suspend fun runRemote(
        id: Long,
        label: String,
        target: String?,
        automatic: Boolean = false,
        operation: suspend (workspace: String, config: List<String>, onStderr: (String) -> Unit) -> Unit,
    ) {
        val workspace = target ?: return finish(GitOperationState.Failed(label, "Open a workspace first"))
        val outcome = outcomes.begin(workspace, label, automatic)
        synchronized(this) { running = label }
        stateHolder.update { it.copy(gitOperation = GitOperationState.Running(label)) }
        val repository = repositoryFor(workspace)?.takeUnless { it.detached }
        ledger.started(label, workspaces.guestOf(workspace) ?: workspace, repository?.branch, repository?.upstream)
        var transcript = emptyList<String>()
        try {
            withCredentials { config ->
                operation(workspace, config) { stderr ->
                    transcript = transcriptOf(stderr)
                    publishProgress(id, label, stderr, transcript)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val reason = stateHolder.failureText("git", "$label failed", error)
            stateHolder.update { it.copy(gitOperation = GitOperationState.Failed(label, reason, transcript)) }
            outcome.failed(reason, transcript)
            return
        }
        stateHolder.update { it.copy(gitOperation = GitOperationState.Succeeded(label, transcript)) }
        refresh(workspace)
        // The progress surface closes itself, so the outcome is told here or never at all.
        outcome.succeeded(transcript)
    }

    /**
     * Publishes whatever Git has printed so far.
     *
     * Only applied while this operation is the current one and still running,
     * so a late poll cannot push a finished operation back into a running state.
     */
    private fun publishProgress(id: Long, label: String, stderr: String, transcript: List<String>) {
        if (!isCurrent(id)) return
        stateHolder.update { state ->
            val running = state.gitOperation as? GitOperationState.Running ?: return@update state
            if (running.label != label) return@update state
            state.copy(
                gitOperation = running.copy(
                    progress = GitProgressParser.latest(stderr) ?: running.progress,
                    output = transcript,
                ),
            )
        }
    }

    /**
     * Git's output as the progress screen and Output show it. A remote's error
     * can echo its address with an account and token in it, so every line is
     * masked here, before it enters state; each is bounded as well.
     */
    private fun transcriptOf(stderr: String): List<String> =
        GitProgressParser.outputLines(stderr).map { line ->
            val safe = BackendLog.credentialSafe(line)
            if (safe.length > MAX_LINE_CHARS) safe.take(MAX_LINE_CHARS) + "…" else safe
        }

    private companion object {
        const val MAX_LINE_CHARS = 400
    }
}
