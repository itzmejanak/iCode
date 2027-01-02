package dev.icode.mobile.domain

import dev.icode.mobile.domain.jobs.JobState
import dev.icode.mobile.domain.jobs.WorkJob
import dev.icode.mobile.domain.jobs.WorkJobs

// Background work (docs/runtime-and-terminal.md): everything iCode is doing that must outlive
// its screen, as the foreground service keeps it alive and its notifications carry it.

/** One piece of background work, as its notification says it. */
data class BackgroundItem(
    /** Stable while the work lasts: `task:12`, `git`, `runtime`, `runtime-tools`. */
    val key: String,
    /** "Cloning icode-web", "Setting up Linux". */
    val title: String,
    /** The item or step in hand: "node_modules/is-callable/.editorconfig", "Receiving objects". */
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
    val cancelLabel: String = "Stop",
) {
    /**
     * Whether the phone stays awake for it with the screen off, where Android would let it sleep and
     * the work stand still: while it works towards its end. A server runs on until it is stopped, and
     * a question waits for the user, however long either takes.
     */
    val keepsAwake: Boolean get() = progresses && question == null

    /** The notification's title: "Deleting photos (1207 / 11813)", "Cloning icode-web 45%", or the title alone. */
    val heading: String get() = when {
        counts != null -> "$title ($counts)"
        fraction != null -> "$title ${percentOf(fraction)}"
        else -> title
    }
}

object BackgroundWorkRules {
    /**
     * Everything running in [snapshot]: every job ([WorkJobs]), the assistant's turn, the managed
     * processes, and gpg's question waiting on its sheet. What stopped short is not carried: its page
     * says why, and so does its notice (docs/engineering-rules.md).
     */
    fun of(snapshot: ICodeSnapshot): List<BackgroundItem> = buildList {
        WorkJobs.of(snapshot).filter { it.state == JobState.Running }.mapTo(this, ::job)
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
    )

    private fun job(job: WorkJob) =
        BackgroundItem(job.id, job.title, job.detail, job.counts, job.fraction, job.stop, job.place)
}
