package dev.icode.mobile.domain

import dev.icode.mobile.domain.setup.SetupTools
import dev.icode.mobile.domain.setup.SetupWords
import dev.icode.mobile.domain.voice.LocalModelCatalog

// Background work (docs/runtime-and-terminal.md): everything iCode is doing that must outlive
// its screen, as the foreground service keeps it alive and its notifications carry it.

/** Where iCode shows a piece of background work: what a tap on its notification opens. */
sealed interface BackgroundPlace {
    /** The task's own sheet. */
    data class Task(val id: Long) : BackgroundPlace

    /** Clone progress. */
    data object Clone : BackgroundPlace

    /** Fetch, pull or push progress. */
    data object Sync : BackgroundPlace

    /** The runtime install, repair or reset. */
    data object Runtime : BackgroundPlace

    /** The tools' page: a tools install or removal, wherever it was asked for. */
    data object RuntimeTools : BackgroundPlace

    /** The unified Downloads page: active runtime, tools, updates, Git transfers and tasks. */
    data object Downloads : BackgroundPlace

    /** The Assistant page: its turn in hand. */
    data object Assistant : BackgroundPlace

    /** The Assistant page, where a workspace's managed processes are listed. */
    data object Processes : BackgroundPlace

    /** The assistant's providers: Manage Providers, from the floating panel (docs/voice-and-phone-control.md). */
    data object AssistantProviders : BackgroundPlace

    /** The assistant's settings: gear action in the floating panel's Chats drawer. */
    data object AssistantSettings : BackgroundPlace

    /** Phone Control's page: the steps that turn it on. */
    data object PhoneControl : BackgroundPlace

    /** Coding agents management page: active CLI installs/updates open here. */
    data object CodingAgents : BackgroundPlace

    /** Who listens and who speaks: a voice model coming to this phone. */
    data object Voice : BackgroundPlace

    /** The editor, showing a file opened from the floating panel's step details. */
    data object Editor : BackgroundPlace

    /** A Git diff opened from the floating panel's step details. */
    data object DiffView : BackgroundPlace

    /** gpg's question: its GnuPG sheet shows over whatever screen is open. */
    data object Gpg : BackgroundPlace

    /** As a notification carries it: `task:12`, `clone`, `sync`, `runtime`, `runtime-tools`, `assistant`, `processes`, `providers`, `gpg`. */
    fun encoded(): String = when (this) {
        is Task -> "$TASK$id"
        Clone -> "clone"
        Sync -> "sync"
        Runtime -> "runtime"
        RuntimeTools -> "runtime-tools"
        Downloads -> "downloads"
        Assistant -> "assistant"
        Processes -> "processes"
        AssistantProviders -> "providers"
        AssistantSettings -> "assistant-settings"
        PhoneControl -> "phone-control"
        CodingAgents -> "coding-agents"
        Voice -> "voice"
        Editor -> "editor"
        DiffView -> "diff"
        Gpg -> "gpg"
    }

    companion object {
        private const val TASK = "task:"

        /** Null for anything [encoded] does not write. */
        fun decode(value: String?): BackgroundPlace? = when {
            value == null -> null
            value.startsWith(TASK) -> value.removePrefix(TASK).toLongOrNull()?.let(::Task)
            value == "clone" -> Clone
            value == "sync" -> Sync
            value == "runtime" -> Runtime
            value == "runtime-tools" -> RuntimeTools
            value == "downloads" -> Downloads
            value == "assistant" -> Assistant
            value == "processes" -> Processes
            value == "providers" -> AssistantProviders
            value == "assistant-settings" -> AssistantSettings
            value == "phone-control" -> PhoneControl
            value == "coding-agents" -> CodingAgents
            value == "voice" -> Voice
            value == "editor" -> Editor
            value == "diff" -> DiffView
            value == "gpg" -> Gpg
            else -> null
        }
    }
}

/** One piece of background work, as its notification says it. */
data class BackgroundItem(
    /** Stable while the work lasts: `task:12`, `git`, `runtime`, `runtime-tools`. */
    val key: String,
    /** "Deleting…", "Cloning…", "Installing the Linux runtime". */
    val title: String,
    /** The item or step in hand: "node_modules/is-callable/.editorconfig", "icode · Receiving objects". */
    val detail: String,
    /** "1207 / 11813" when the work counts items. */
    val counts: String? = null,
    /** 0..1 when known; null while counting or when nothing is measured. */
    val fraction: Float? = null,
    /** What Cancel sends; null where stopping would leave things worse than finishing. */
    val cancel: ICodeIntent? = null,
    val place: BackgroundPlace,
    /** What it waits on the user for ("Run `npm test`?"); it pops up while iCode is out of view. */
    val question: String? = null,
    /** False for what runs until it is stopped — a server — which has no progress to show. */
    val progresses: Boolean = true,
    /** What [cancel]'s button says. */
    val cancelLabel: String = "Cancel",
) {
    /** The notification's title: "Deleting… (1207 / 11813)", "Cloning… 45%", or the title alone. */
    val heading: String get() = when {
        counts != null -> "$title ($counts)"
        fraction != null -> "$title ${percentOf(fraction)}"
        else -> title
    }
}

object BackgroundWorkRules {
    /**
     * Everything running in [snapshot]: each task, the Git transfer, the runtime install, the tools
     * apt is installing or removing, the assistant's turn, the managed processes that run, and gpg's
     * question waiting on its sheet. What stopped short is not carried: its page says why, and so
     * does its notice (docs/engineering-rules.md).
     */
    fun of(snapshot: ICodeSnapshot): List<BackgroundItem> = buildList {
        snapshot.tasks.filterNot { it.quiet || it.failure != null }.forEach { add(task(it)) }
        git(snapshot)?.let(::add)
        runtime(snapshot)?.let(::add)
        SetupTools.work(snapshot)?.takeIf { it.failure == null }?.let { add(runtimeTools(it)) }
        codingAgents(snapshot.codingAgents).forEach(::add)
        voice(snapshot)?.let(::add)
        appUpdate(snapshot)?.let(::add)
        snapshot.assistant.turn?.let { add(assistant(it, snapshot.assistant, snapshot.mcp.question)) }
        processes(snapshot.processes.filter { it.running })?.let(::add)
        snapshot.gpgPrompts.firstOrNull()?.let { add(gpg(it)) }
    }

    /**
     * gpg-agent asks through the GnuPG sheet, and the command that needed it — a commit, the
     * terminal's — waits: out of view, the question pops up, and Cancel answers it. Its text is
     * gpg's, a paragraph gpg wraps into lines.
     */
    private fun gpg(prompt: GpgPrompt): BackgroundItem = BackgroundItem(
        key = "gpg",
        title = "GnuPG is waiting…",
        detail = prompt.description.lines().map(String::trim).filter(String::isNotEmpty).joinToString(" ")
            .ifEmpty { prompt.prompt.orEmpty() },
        cancel = GpgIntent.Answer(prompt.id, GpgAnswer.Cancel),
        place = BackgroundPlace.Gpg,
        question = if (prompt.asksPassphrase) "Enter your GnuPG passphrase" else "Answer GnuPG",
        progresses = false,
    )

    /**
     * What runs beyond the command that started it — a server, a watcher — kept by the foreground
     * service until it is stopped: no progress, and Stop All. They show on the Assistant page.
     */
    private fun processes(running: List<ManagedProcess>): BackgroundItem? {
        if (running.isEmpty()) return null
        return BackgroundItem(
            key = "processes",
            title = if (running.size == 1) "1 process running" else "${running.size} processes running",
            detail = running.joinToString(" · ") { process -> process.name + process.ports.firstOrNull()?.let { " :$it" }.orEmpty() },
            cancel = ICodeIntent.StopAllProcesses,
            place = BackgroundPlace.Processes,
            progresses = false,
            cancelLabel = "Stop All",
        )
    }

    /**
     * Its progress shows on the Assistant page. A failure is said on the page, where the chat is,
     * so it is not carried here; a question is, as it stops the turn until it is answered. The one
     * notification of a turn, phone control's included: Stop, the assistant's word everywhere.
     */
    private fun assistant(turn: AssistantTurn, state: AssistantState, asked: McpQuestion?) = BackgroundItem(
        key = "assistant",
        title = "Assistant is working…",
        detail = "${turn.workspaceName} · ${turn.step}",
        cancel = ICodeIntent.StopAssistant,
        place = BackgroundPlace.Assistant,
        question = state.approval?.let { "${it.call.summary}?" } ?: state.pause?.kind?.question
            ?: state.clarification?.let { "${AssistantQuestionRules.TITLE}: ${AssistantQuestionRules.asked(it)}" }
            ?: asked?.let { "${it.server} asks: ${it.message.lineSequence().firstOrNull().orEmpty()}" },
        cancelLabel = "Stop",
    )

    /** Its progress shows on the tools' page, in Downloads, and on a button waiting for it. */
    private fun runtimeTools(work: RuntimeToolWork) = BackgroundItem(
        key = "runtime-tools",
        title = work.headline,
        detail = listOfNotNull(work.step, work.item).joinToString(" · "),
        counts = work.counts.takeIf { work.tools.size == 1 },
        fraction = work.overallFraction,
        cancel = ICodeIntent.CancelRuntimeTools.takeIf { work.cancellable },
        place = BackgroundPlace.RuntimeTools,
    )

    private fun codingAgents(state: CodingAgentsState): List<BackgroundItem> =
        state.statuses.values.mapNotNull { status ->
            val job = status.installJob?.takeIf { it.running } ?: return@mapNotNull null
            val verb = when (job.kind) {
                "update" -> "Updating"
                "uninstall", "remove" -> "Removing"
                else -> "Installing"
            }
            BackgroundItem(
                key = "coding-agent:${status.kind.id}",
                title = "$verb ${status.kind.displayName}",
                detail = SetupWords.job(job),
                fraction = job.fraction,
                place = BackgroundPlace.CodingAgents,
            )
        }

    private fun voice(snapshot: ICodeSnapshot): BackgroundItem? {
        val download = snapshot.voice.localModels.downloading?.takeIf { it.running } ?: return null
        val title = "Downloading ${LocalModelCatalog.byId(download.modelId)?.name ?: "a voice model"}"
        return BackgroundItem("voice", title, download.words, fraction = download.progress, cancel = LocalModelIntent.CancelDownload, place = BackgroundPlace.Voice)
    }

    private fun appUpdate(snapshot: ICodeSnapshot): BackgroundItem? {
        val dl = snapshot.web.update as? UpdateCheck.Downloading ?: return null
        return BackgroundItem(
            key = "app-update",
            title = "Downloading iCode ${dl.versionName}",
            detail = dl.transferred,
            fraction = dl.fraction,
            cancel = WebIntent.CancelUpdateDownload,
            place = BackgroundPlace.Downloads,
        )
    }

    private fun task(task: WorkTask) = BackgroundItem(
        key = "task:${task.id}",
        title = task.title,
        detail = task.currentItem ?: if (task.total == null) "Counting ${task.subject}" else task.subject,
        counts = task.counts,
        fraction = task.fraction,
        cancel = ICodeIntent.CancelTask(task.id).takeIf { task.cancellable },
        place = BackgroundPlace.Task(task.id),
    )

    private fun git(snapshot: ICodeSnapshot): BackgroundItem? {
        val operation = snapshot.gitOperation as? GitOperationState.Running ?: return null
        val label = operation.label
        // Installing Git is the tools' run, carried as theirs.
        if (label !in GitTransferLabel.ALL) return null
        val clone = label == GitTransferLabel.CLONING
        val subject = if (clone) snapshot.cloneName else snapshot.activeWorkspace
        val progress = operation.progress
        return BackgroundItem(
            key = "git",
            title = "$label…",
            detail = listOfNotNull(subject.ifEmpty { null }, progress?.phase).joinToString(" · ").ifEmpty { label },
            fraction = progress?.fraction,
            cancel = ICodeIntent.CancelGitTransfer,
            place = if (clone) BackgroundPlace.Clone else BackgroundPlace.Sync,
        )
    }

    private fun runtime(snapshot: ICodeSnapshot): BackgroundItem? {
        val title = when (snapshot.runtimeInstallReason) {
            RuntimeInstallReason.Initial -> "Installing the Linux runtime"
            RuntimeInstallReason.Repair -> "Repairing the Linux runtime"
            RuntimeInstallReason.Reset -> "Resetting the Linux runtime"
        }
        return when (val state = snapshot.runtime) {
            is RuntimeState.Downloading -> BackgroundItem(
                "runtime", title, "${state.label} · ${state.transferred}", fraction = state.fraction,
                place = BackgroundPlace.Runtime,
            )
            is RuntimeState.Installing -> BackgroundItem(
                "runtime", title, state.label, counts = state.counts, fraction = state.fraction,
                place = BackgroundPlace.Runtime,
            )
            else -> null
        }
    }
}
