package dev.icode.mobile.domain.news

import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.GitRemoteRules
import dev.icode.mobile.domain.GitStatusCodes
import dev.icode.mobile.domain.GitTrouble
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.NoticeIntent
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.Severity
import dev.icode.mobile.domain.UpdateCheck
import dev.icode.mobile.domain.WebIntent
import dev.icode.mobile.domain.countOf
import dev.icode.mobile.domain.files.FileWords
import dev.icode.mobile.domain.files.FilesRules
import dev.icode.mobile.domain.files.TrashRules
import dev.icode.mobile.domain.jobs.JobKind
import dev.icode.mobile.domain.jobs.JobState
import dev.icode.mobile.domain.jobs.WorkJob
import dev.icode.mobile.domain.jobs.WorkJobs
import dev.icode.mobile.domain.notices.NoticeAction
import dev.icode.mobile.domain.setup.SetupRules
import dev.icode.mobile.domain.who

/**
 * The one line of news on Home and in Files (docs/design-and-navigation.md): of all there is to say the first by its
 * [NewsRank]. What else there is waits behind it; what happened stays on Notifications, and the jobs in Downloads.
 * What is put away stays away until it has ended and comes again.
 */
object News {
    /** How long Undo is offered here. Trash keeps what was deleted much longer. */
    const val UNDO_MILLIS = 10_000L

    /** What to say at [now]; [offers] only where there is room for them; [workspace] adds workspace conflicts and build errors. */
    fun of(snapshot: ICodeSnapshot, now: Long, offers: Boolean = true, workspace: String? = null): NewsLine? = all(snapshot, workspace)
        .filter { it.id !in snapshot.newsPutAway && (it.until == null || now < it.until) && (offers || it.rank != NewsRank.Offer) }
        .minByOrNull { it.rank }

    /** What there is, said or put away. */
    fun ids(snapshot: ICodeSnapshot, workspace: String? = null): Set<String> = all(snapshot, workspace).mapTo(mutableSetOf()) { it.id }

    private fun all(snapshot: ICodeSnapshot, workspace: String?): List<NewsLine> = buildList {
        undo(snapshot)?.let(::add)
        question(snapshot, workspace)?.let(::add)
        update(snapshot)?.let(::add)
        val activeWorkspace = workspace?.takeIf { snapshot.activeWorkspaceLocation == it }
        if (activeWorkspace != null) {
            conflict(snapshot, activeWorkspace)?.let(::add)
            buildErrors(snapshot, activeWorkspace)?.let(::add)
        }
        val setup = SetupRules.news(snapshot)
        setup?.let(::add)
        // What the setup fetches is said once, as the setup.
        val bySetup = if (setup?.rank == NewsRank.Failed || setup?.rank == NewsRank.Running) setupJobs(snapshot) else emptySet()
        WorkJobs.of(snapshot).filter { it.id !in bySetup }.sortedBy { it.state == JobState.Waiting }.mapNotNullTo(this) { job(it, snapshot) }
        if (snapshot.recoverableDrafts.isNotEmpty()) add(lostText(snapshot.recoverableDrafts.size))
        if (setup == null) linux(snapshot)?.let(::add)
    }

    private fun undo(snapshot: ICodeSnapshot): NewsLine? {
        val notice = snapshot.notices.firstOrNull { told -> told.actions.any { it is NoticeAction.Undo } } ?: return null
        val undo = notice.actions.firstNotNullOf { it as? NoticeAction.Undo }
        val items = snapshot.explorer.trash.filter { it.id in undo.trashed }
        if (items.isEmpty()) return null
        val id = "undo:${notice.id}"
        return NewsLine(
            id, NewsRank.Undo, NewsTone.Plain, NewsMark.Trash, FileWords.inTrash(items.map { it.name }, if (items.all { FilesRules.isWorkspace(it.path) }) "workspace" else "item"), "For ${TrashRules.KEEP_DAYS} days",
            step = NewsStep(undo.label, NewsWay.Ask(FilesIntent.Restore(items.map { it.id }))), leave = NoticeIntent.PutAway(id), until = notice.at + UNDO_MILLIS,
        )
    }

    private fun conflict(snapshot: ICodeSnapshot, workspace: String): NewsLine? {
        val conflicted = snapshot.gitChanges.filter { it.status == GitStatusCodes.CONFLICTED }.distinctBy { it.path }
        if (conflicted.isEmpty()) return null
        val title = if (conflicted.size == 1) "${conflicted.first().path.substringAfterLast('/')} is in conflict" else "${countOf(conflicted.size, "file")} in conflict"
        return NewsLine(
            "conflict:$workspace:${conflicted.size}", NewsRank.NeedsYou, NewsTone.Red, NewsMark.Problem, title, "Both sides changed it",
            step = NewsStep("Solve", NewsWay.Conflicts), opens = NewsWay.Conflicts,
        )
    }

    private fun buildErrors(snapshot: ICodeSnapshot, workspace: String): NewsLine? {
        val buildErrors = snapshot.diagnostics.filter { it.severity == Severity.Error }
        val fromBuild = buildErrors.isNotEmpty()
        val errors = if (fromBuild) buildErrors else snapshot.languageDiagnostics.filter { it.severity == Severity.Error }
        if (errors.isEmpty()) return null
        val title = if (fromBuild) "The build has ${countOf(errors.size, "error")}" else "${countOf(errors.size, "error")} in the code"
        val id = "build-errors:$workspace:${if (fromBuild) "build" else "lsp"}:${errors.size}"
        return NewsLine(
            id, NewsRank.Failed, NewsTone.Red, NewsMark.Problem, title,
            errors.first().source.ifBlank { if (fromBuild) "Build" else "Language server" },
            step = NewsStep("Show", NewsWay.Problems), opens = NewsWay.Problems, leave = NoticeIntent.PutAway(id),
        )
    }

    private fun question(snapshot: ICodeSnapshot, currentWorkspace: String?): NewsLine? {
        val turn = snapshot.assistant.turn
        if (turn != null && (snapshot.assistant.asking || snapshot.mcp.question != null)) {
            val who = snapshot.codingAgents.who
            return NewsLine(
                "question", NewsRank.NeedsYou, NewsTone.Amber, NewsMark.Asking, "$who has a question",
                questionPlace(turn.workspace, turn.workspaceName, currentWorkspace),
                step = NewsStep("Answer", NewsWay.Question(turn.workspace)), opens = NewsWay.Question(turn.workspace),
            )
        }
        if (snapshot.mcp.question != null && snapshot.codingAgents.runningCommands.isNotEmpty()) {
            val workspace = snapshot.assistant.workspace.takeIf { snapshot.assistant.opened }
            val who = snapshot.codingAgents.who
            return NewsLine(
                "question", NewsRank.NeedsYou, NewsTone.Amber, NewsMark.Asking, "$who has a question",
                questionPlace(workspace, workspace?.let(AssistantPlace::name), currentWorkspace),
                step = NewsStep("Answer", NewsWay.Question(workspace)), opens = NewsWay.Question(workspace),
            )
        }
        val pending = snapshot.codingAgents.pendingActions
        if (pending.isEmpty()) return null
        val session = turn?.session ?: snapshot.assistant.session
        val action = pending.firstOrNull { it.localSessionId == null || session == null || it.localSessionId == session } ?: pending.first()
        val workspace = action.workspace ?: turn?.takeIf { action.localSessionId == null || it.session == action.localSessionId }?.workspace
        return NewsLine(
            "question", NewsRank.NeedsYou, NewsTone.Amber, NewsMark.Asking, "${action.agent.displayName} has a question",
            questionPlace(workspace, workspace?.let(AssistantPlace::name), currentWorkspace),
            step = NewsStep("Answer", NewsWay.Question(workspace)), opens = NewsWay.Question(workspace),
        )
    }

    private fun questionPlace(workspace: String?, name: String?, currentWorkspace: String?): String = when {
        workspace == null -> "It waits for you"
        workspace == currentWorkspace -> "It waits for your answer"
        else -> "In ${name ?: AssistantPlace.name(workspace)}"
    }

    private fun update(snapshot: ICodeSnapshot): NewsLine? {
        val update = snapshot.web.update as? UpdateCheck.Available ?: return null
        val step = NewsStep("Update", NewsWay.Ask(WebIntent.DownloadUpdate))
        val id = "update:${update.versionName}"
        return if (update.required) {
            NewsLine(id, NewsRank.NeedsYou, NewsTone.Amber, NewsMark.Problem, "iCode needs an update", "To ${update.versionName}", step = step, leave = NoticeIntent.PutAway(id))
        } else {
            NewsLine(id, NewsRank.Offer, NewsTone.Accent, NewsMark.Update, "iCode ${update.versionName} is there", "A new version", step = step, leave = WebIntent.DismissUpdate(update.versionName))
                .takeIf { snapshot.web.dismissedUpdateVersion != update.versionName }
        }
    }

    private fun job(job: WorkJob, snapshot: ICodeSnapshot): NewsLine? {
        // Nobody asked for what iCode fetches by itself.
        if (job.kind == JobKind.Git && snapshot.gitTransfer?.automatic == true) return null
        val id = "${job.id}:${job.state}"
        val step = job.next?.let { NewsStep(it.label, NewsWay.Ask(it.intent)) }
        if (job.kind == JobKind.Git && job.state == JobState.Failed) {
            val clone = snapshot.gitTransfer?.asked as? ICodeIntent.CloneRepository
            val failed = snapshot.gitOperation as? GitOperationState.Failed
            val trouble = failed?.let { GitTrouble.of((it.output + it.reason).joinToString("\n")) }
            if (clone != null && trouble == GitTrouble.Account) {
                val host = GitRemoteRules.parseAddress(clone.url)?.host ?: "Git"
                return NewsLine(
                    id, NewsRank.NeedsYou, NewsTone.Amber, NewsMark.Account, "An account is needed", "For ${snapshot.gitTransfer.name}",
                    step = NewsStep("Sign In", NewsWay.GitSignIn(host, clone)), opens = NewsWay.Output(job.id), leave = job.putAway,
                )
            }
            if (clone != null && trouble == GitTrouble.Missing) {
                return NewsLine(
                    id, NewsRank.Failed, NewsTone.Red, NewsMark.Problem, "${snapshot.gitTransfer.name} was not found", "Or your account may not see it",
                    step = NewsStep("Fix", NewsWay.FixClone), opens = NewsWay.Output(job.id), leave = job.putAway,
                )
            }
        }
        if (job.state == JobState.Done && job.skipped != null) {
            return NewsLine(
                id, NewsRank.Done, NewsTone.Amber, NewsMark.LeftOut, job.title, job.skipped.summary(),
                step = NewsStep("Show", NewsWay.Skipped(job.id)), opens = NewsWay.Skipped(job.id), leave = job.putAway,
            )
        }
        return when (job.state) {
            JobState.Running, JobState.Waiting -> NewsLine(id, NewsRank.Running, NewsTone.Accent, job.kind.mark, job.title, job.words, job.fraction, opens = NewsWay.Output(job.id))
            JobState.Ready -> NewsLine(id, NewsRank.Done, NewsTone.Accent, job.kind.mark, job.title, job.words, step = step, leave = NoticeIntent.PutAway(id))
            JobState.Done -> NewsLine(id, NewsRank.Done, NewsTone.Accent, NewsMark.Done, job.title, job.words, step = step, leave = job.putAway, passing = true)
            JobState.Failed -> NewsLine(id, NewsRank.Failed, NewsTone.Red, NewsMark.Problem, job.title, job.words, step = step, opens = NewsWay.Output(job.id), leave = NoticeIntent.PutAway(id))
        }
    }

    private fun lostText(files: Int) = NewsLine(
        "lost-text", NewsRank.LostText, NewsTone.Amber, NewsMark.Text, "${countOf(files, "file")} ${if (files == 1) "was" else "were"} not saved", "iCode was closed before",
        step = NewsStep("Show", NewsWay.LostText), opens = NewsWay.LostText, leave = NoticeIntent.PutAway("lost-text"),
    )

    /** Last of all, as it stays: whoever does without Linux still sees the rest. */
    private fun linux(snapshot: ICodeSnapshot): NewsLine? {
        if (snapshot.runtime !is RuntimeState.NotInstalled) return null
        return NewsLine(
            "linux", NewsRank.Offer, NewsTone.Amber, NewsMark.Linux, "Linux is not set up", "For the terminal, Git and tools",
            step = NewsStep("Set Up", NewsWay.Ask(ICodeIntent.InstallRuntime)),
        )
    }

    private fun setupJobs(snapshot: ICodeSnapshot): Set<String> = with(snapshot.setup.wishes) {
        buildSet {
            if (needsLinux) add(WorkJobs.LINUX)
            if (tools != null) add(WorkJobs.TOOLS)
            agent?.let { add(WorkJobs.agentId(it)) }
            listening?.let { add(WorkJobs.voiceId(it)) }
        }
    }

    private val JobKind.mark: NewsMark
        get() = when (this) {
            JobKind.Linux -> NewsMark.Linux
            JobKind.Tools -> NewsMark.Tools
            JobKind.Agent -> NewsMark.Agent
            JobKind.Voice -> NewsMark.Voice
            JobKind.Update -> NewsMark.Update
            JobKind.Git -> NewsMark.Git
            JobKind.Files -> NewsMark.Files
        }
}
