package dev.icode.mobile.domain.jobs

import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.GitTransferLabel
import dev.icode.mobile.domain.GitTrouble
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.RuntimeInstallReason
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.RuntimeToolAction
import dev.icode.mobile.domain.RuntimeToolWork
import dev.icode.mobile.domain.RuntimeTools
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.UpdateCheck
import dev.icode.mobile.domain.WebIntent
import dev.icode.mobile.domain.WorkTask
import dev.icode.mobile.domain.countOf
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.domain.setup.SetupNetwork
import dev.icode.mobile.domain.setup.SetupPart
import dev.icode.mobile.domain.setup.SetupTools
import dev.icode.mobile.domain.setup.SetupWords
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState

/** Every job iCode has in hand, or that stopped short and was not put away, from the snapshot ([WorkJob]). */
object WorkJobs {
    const val LINUX = "runtime"
    const val TOOLS = "runtime-tools"
    const val GIT = "git"

    fun voiceId(modelId: String): String = "voice:$modelId"

    fun agentId(kind: CodingAgentKind): String = "coding-agent:${kind.id}"

    fun of(snapshot: ICodeSnapshot): List<WorkJob> = buildList {
        linux(snapshot)?.let(::add)
        SetupTools.work(snapshot)?.let { add(tools(it, snapshot)) }
        snapshot.codingAgents.statuses.values.mapNotNullTo(this, ::agent)
        snapshot.voice.localModels.downloads.mapNotNullTo(this, ::voice)
        update(snapshot.web.update)?.let(::add)
        git(snapshot)?.let(::add)
        snapshot.tasks.filterNot { it.quiet }.mapTo(this, ::files)
    }

    /** How many are at work or have their turn soon: the number on Downloads. */
    fun active(snapshot: ICodeSnapshot): Int = of(snapshot).count { it.state == JobState.Running || it.state == JobState.Waiting }

    private fun linux(snapshot: ICodeSnapshot): WorkJob? {
        val reason = snapshot.runtimeInstallReason
        val runtime = snapshot.runtime
        val title = when (reason) {
            RuntimeInstallReason.Initial -> "Setting up Linux"
            RuntimeInstallReason.Repair -> "Repairing Linux"
            RuntimeInstallReason.Reset -> "Starting fresh"
        }
        fun job(state: JobState, title: String, words: String, fraction: Float? = null, counts: String? = null, next: JobStep? = null) =
            WorkJob(LINUX, JobKind.Linux, state, title, words, fraction = fraction, counts = counts, output = linuxOutput(runtime), place = BackgroundPlace.Runtime, next = next)
        return when (runtime) {
            is RuntimeState.Downloading -> job(JobState.Running, title, runtime.transferred, runtime.fraction)
            is RuntimeState.Installing -> job(JobState.Running, title, runtime.label, runtime.fraction, runtime.counts)
            is RuntimeState.Failed -> job(
                JobState.Failed,
                if (reason == RuntimeInstallReason.Repair) "Linux was not repaired" else "Linux was not set up",
                SetupWords.short(runtime.reason),
                next = JobStep("Retry", reason.intent).takeIf { runtime.recoverable },
            )
            else -> null
        }
    }

    /** What installing Linux says, step by step. */
    fun linuxOutput(runtime: RuntimeState): List<String> = buildList {
        add("$ icode-runtime install --base ubuntu-24.04-arm64")
        when (runtime) {
            is RuntimeState.Downloading -> {
                add(runtime.label)
                add("Transferred: ${runtime.transferred}")
            }
            is RuntimeState.Installing -> {
                add("✓ archive SHA-256 verified")
                add(runtime.label)
                runtime.counts?.let { add("Progress: $it files") }
            }
            is RuntimeState.Failed -> add("Error: ${runtime.reason}")
            is RuntimeState.Ready -> add("✓ ${runtime.release}")
            is RuntimeState.NotInstalled -> add(runtime.reason)
            RuntimeState.Unknown -> add("Checking runtime state…")
        }
    }

    private fun tools(work: RuntimeToolWork, snapshot: ICodeSnapshot): WorkJob {
        val failure = work.failure
        val done = if (work.action == RuntimeToolAction.Install) "installed" else "removed"
        return WorkJob(
            id = TOOLS,
            kind = JobKind.Tools,
            state = if (failure != null) JobState.Failed else JobState.Running,
            title = if (failure != null) "${work.activeTool?.name ?: "A tool"} was not $done" else work.headline,
            words = failure?.let(SetupWords::short) ?: work.step.ifEmpty { "Working…" },
            item = work.item.takeIf { failure == null },
            fraction = work.overallFraction,
            counts = work.counts.takeIf { work.tools.size == 1 },
            output = work.log.ifEmpty { listOf(failure ?: work.step) },
            place = BackgroundPlace.RuntimeTools,
            stop = ICodeIntent.CancelRuntimeTools.takeIf { work.cancellable },
            next = failure?.let { JobStep("Retry", again(work, snapshot)) },
            putAway = failure?.let { ICodeIntent.DismissRuntimeTools },
        )
    }

    /** The same again: the setup's part where it asked for them, else what is here with [work]'s tools, or without. */
    private fun again(work: RuntimeToolWork, snapshot: ICodeSnapshot): ICodeIntent {
        val these = work.tools.mapTo(linkedSetOf()) { it.id }
        if (snapshot.setup.wishes.tools.orEmpty().any(these::contains)) return SetupIntent.Retry(SetupPart.Tools)
        val here = RuntimeTools.all.filter(snapshot.runtimeTools::isInstalled).mapTo(linkedSetOf()) { it.id }
        return ICodeIntent.ApplyRuntimeTools(if (work.action == RuntimeToolAction.Install) here + these else here - these, work.accepted)
    }

    private fun agent(status: CodingAgentStatus): WorkJob? {
        val job = status.installJob ?: return null
        val failed = !job.running && job.exitCode != null && job.exitCode != 0
        if (!job.running && !failed) return null
        val (now, done) = when (job.kind) {
            "update" -> "Updating" to "updated"
            "uninstall", "remove" -> "Removing" to "removed"
            else -> "Installing" to "installed"
        }
        val name = status.kind.displayName
        val comes = done != "removed"
        return WorkJob(
            id = agentId(status.kind),
            kind = JobKind.Agent,
            state = if (failed) JobState.Failed else JobState.Running,
            title = if (failed) "$name was not $done" else "$now $name",
            words = if (failed || !comes) SetupWords.job(job) else SetupWords.download(job, status.kind),
            fraction = SetupWords.share(job, status.kind),
            output = job.logLines.ifEmpty { listOf(job.phase.ifBlank { SetupWords.job(job) }) },
            place = BackgroundPlace.CodingAgents,
            next = JobStep("Retry", CodingAgentIntent.InstallAgent(status.kind, update = job.kind == "update")).takeIf { failed && comes },
            putAway = CodingAgentIntent.DismissInstallJob(status.kind).takeIf { failed },
        )
    }

    private fun voice(download: LocalModelDownloadState): WorkJob? {
        val spec = LocalModelCatalog.byId(download.modelId) ?: return null
        val failure = download.error
        return WorkJob(
            id = voiceId(spec.id),
            kind = JobKind.Voice,
            state = if (failure != null) JobState.Failed else if (download.waiting) JobState.Waiting else JobState.Running,
            title = if (failure != null) "${spec.name} was not downloaded" else "Downloading ${spec.name}",
            words = failure?.let(SetupWords::short) ?: download.words,
            fraction = download.progress,
            output = LocalModelCatalog.partsOf(spec).map { "${it.name}, ${ByteSize.fromMegabytes(it.sizeMb)}" } + (failure?.let { "Error: $it" } ?: download.words),
            place = BackgroundPlace.Voice,
            stop = LocalModelIntent.CancelDownload(spec.id).takeIf { failure == null },
            next = failure?.let { JobStep("Retry", LocalModelIntent.Download(spec.id)) },
            putAway = failure?.let { LocalModelIntent.CancelDownload(spec.id) },
        )
    }

    private fun update(update: UpdateCheck): WorkJob? {
        fun job(state: JobState, title: String, words: String, fraction: Float?, stop: ICodeIntent? = null, next: JobStep? = null, putAway: ICodeIntent? = null) =
            WorkJob("app-update", JobKind.Update, state, title, words, fraction = fraction, output = listOf(title, words), place = BackgroundPlace.Downloads, stop = stop, next = next, putAway = putAway)
        return when (update) {
            is UpdateCheck.Downloading ->
                job(JobState.Running, "Downloading iCode ${update.versionName}", update.transferred, update.fraction, stop = WebIntent.CancelUpdateDownload)
            is UpdateCheck.ReadyToInstall ->
                job(JobState.Ready, "iCode ${update.versionName} is ready", "iCode closes for a moment", 1f, next = JobStep("Install", WebIntent.InstallDownloadedUpdate))
            is UpdateCheck.Failed -> update.offer?.let { job(JobState.Failed, "iCode ${it.versionName} was not downloaded", SetupWords.short(update.reason), null, next = JobStep("Retry", WebIntent.DownloadUpdate), putAway = WebIntent.DismissUpdateFailure) }
            else -> null
        }
    }

    /** A transfer with its remote. Installing Git is the tools' job; what iCode fetched by itself and could not get, nobody asked for. */
    private fun git(snapshot: ICodeSnapshot): WorkJob? {
        val operation = snapshot.gitOperation
        val transfer = snapshot.gitTransfer ?: return null
        fun job(state: JobState, label: String, title: String, words: String, stop: ICodeIntent? = null, next: JobStep? = null, putAway: ICodeIntent? = null) =
            WorkJob(
                GIT, JobKind.Git, state, title, words, fraction = operation.fraction.takeIf { state == JobState.Running },
                output = operation.transcript.ifEmpty { listOf(words) },
                place = if (label == GitTransferLabel.CLONING) BackgroundPlace.Clone else BackgroundPlace.Sync,
                stop = stop, next = next, putAway = putAway,
            )
        return when (operation) {
            is GitOperationState.Running -> job(
                JobState.Running, operation.label, "${operation.label} ${transfer.name}".trim(), operation.progress?.phase ?: "Contacting remote…",
                stop = ICodeIntent.CancelGitTransfer,
            ).takeIf { operation.label in GitTransferLabel.ALL }
            is GitOperationState.Succeeded -> operation.location?.let { path ->
                val inside = (transfer.asked as? ICodeIntent.CloneRepository)?.into?.substringAfterLast('/')
                job(
                    JobState.Done, operation.label, "${transfer.name} is there",
                    listOfNotNull("In ${inside ?: StoragePlace.Private.label}".takeIf { inside != null || operation.branch == null }, operation.branch?.let { if (inside == null) "On $it" else "on $it" }).joinToString(", "),
                    next = if (inside == null) JobStep("Open", ICodeIntent.OpenWorkspace(path)) else JobStep("Show", ICodeIntent.ShowInFiles(path)),
                    putAway = ICodeIntent.DismissGitTransfer,
                )
            }.takeIf { operation.label == GitTransferLabel.CLONING }
            is GitOperationState.Failed -> job(
                JobState.Failed, operation.label, GitTransferLabel.stopped(operation.label, transfer.name), why(operation, snapshot),
                next = JobStep("Retry", transfer.again(operation.label)), putAway = ICodeIntent.DismissGitTransfer,
            ).takeIf { operation.label in GitTransferLabel.ALL && !transfer.automatic }
            else -> null
        }
    }

    private fun why(failed: GitOperationState.Failed, snapshot: ICodeSnapshot): String {
        val trouble = GitTrouble.of((failed.output + failed.reason).joinToString("\n")) ?: return SetupWords.short(failed.reason)
        return if (trouble == GitTrouble.Unreachable && snapshot.setup.network == SetupNetwork.None) "No internet" else trouble.words
    }

    private fun files(task: WorkTask): WorkJob {
        val failure = task.failure
        val ended = task.ended
        return WorkJob(
            id = "task:${task.id}",
            kind = JobKind.Files,
            state = if (failure != null) JobState.Failed else if (ended != null) JobState.Done else JobState.Running,
            title = ended?.title ?: if (failure != null) task.stopped else task.running,
            words = ended?.words ?: failure?.let(SetupWords::short) ?: task.total?.let { "${task.done} of ${countOf(it, "file")}" } ?: "Counting…",
            item = task.currentItem,
            fraction = task.fraction,
            counts = task.counts,
            output = listOfNotNull(task.running, task.currentItem, failure),
            place = BackgroundPlace.Task(task.id),
            stop = ICodeIntent.CancelTask(task.id).takeIf { failure == null && ended == null && task.cancellable },
            next = ended?.next ?: task.again?.takeIf { failure != null }?.let { JobStep("Retry", it) },
            putAway = ICodeIntent.DismissTask(task.id).takeIf { failure != null || ended != null },
            skipped = ended?.skipped,
        )
    }
}
