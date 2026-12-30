package dev.icode.mobile.domain

/** What a step's sheet says of its status. */
val AssistantStepStatus.word: String get() = when (this) {
    AssistantStepStatus.Asking -> "Waiting for your answer"
    AssistantStepStatus.Running -> "Running"
    AssistantStepStatus.Queued -> "Next"
    AssistantStepStatus.Done -> "Completed"
    AssistantStepStatus.Failed -> "Failed"
}

/** User-facing status label distinguishing interrupted/unanswered steps from real tool errors. */
fun AssistantEntry.Step.statusLabel(): String = when {
    status == AssistantStepStatus.Failed && output?.startsWith("[USER_INTERRUPTED]") == true -> "Interrupted"
    status == AssistantStepStatus.Failed && output == AssistantRules.STOPPED -> "Stopped"
    else -> status.word
}

/** How a run of steps is drawn and said (docs/assistant-and-mcp.md). */
object AssistantStepRules {
    /**
     * [entries] with each run of steps, one after another with nothing said between them, made one
     * [AssistantEntry.Steps], keyed by its first step.
     */
    fun rows(entries: List<AssistantEntry>): List<AssistantEntry> = buildList {
        var run = mutableListOf<AssistantEntry.Step>()
        fun close() {
            if (run.isNotEmpty()) add(AssistantEntry.Steps(run.first().key, run))
            run = mutableListOf()
        }
        entries.forEach { entry ->
            if (entry is AssistantEntry.Step) run += entry else {
                close()
                add(entry)
            }
        }
        close()
    }

    /**
     * What [steps] did, as their row says it: one step's own summary; for more, each tool's phrase in
     * the order first used, counted — "Read 2 files, listed a folder, ran a command".
     */
    fun summary(steps: List<AssistantEntry.Step>): String {
        steps.singleOrNull()?.let { return it.call.summary }
        val counts = steps.groupingBy { it.call.known }.eachCount()
        return counts.entries.joinToString(", ") { (tool, count) ->
            AssistantToolName.canonical(tool)?.did(count) ?: if (count == 1) "used $tool" else "used $tool $count times"
        }.replaceFirstChar(Char::uppercaseChar)
    }

    /** A run's status label, distinguishing "Interrupted" and "Stopped" from tool errors. */
    fun statusLabel(steps: List<AssistantEntry.Step>): String {
        val st = status(steps)
        if (st != AssistantStepStatus.Failed) return st.word
        val failed = steps.filter { it.status == AssistantStepStatus.Failed }
        return when {
            failed.isNotEmpty() && failed.all { it.output?.startsWith("[USER_INTERRUPTED]") == true } -> "Interrupted"
            failed.isNotEmpty() && failed.all { it.output == AssistantRules.STOPPED } -> "Stopped"
            else -> st.word
        }
    }

    /** Appends or updates a tool [call], grouping parallel calls with no prose between them in one [AssistantMessage.Reply]. */
    fun recordCall(messages: List<AssistantMessage>, text: String, reasoning: String, call: AssistantCall): List<AssistantMessage> {
        if (text.isBlank() && reasoning.isBlank()) {
            val last = messages.lastOrNull() as? AssistantMessage.Reply
            if (last != null && last.calls.isNotEmpty()) {
                val next = if (last.calls.any { it.id == call.id }) last.calls.map { if (it.id == call.id) call else it } else last.calls + call
                return messages.dropLast(1) + last.copy(calls = next)
            }
        }
        return messages + AssistantMessage.Reply(text, listOf(call), reasoning)
    }

    /** Places [result] immediately after its owning [AssistantMessage.Reply], preserving parallel and interleaved calls. */
    fun recordResult(messages: List<AssistantMessage>, result: AssistantResult): List<AssistantMessage> {
        var replyIdx = -1
        for (i in messages.lastIndex downTo 0) {
            val reply = messages[i] as? AssistantMessage.Reply ?: continue
            if (reply.calls.none { it.id == result.callId }) continue
            val next = messages.getOrNull(i + 1) as? AssistantMessage.Results
            if (next?.results?.any { it.callId == result.callId } != true) { replyIdx = i; break }
            if (replyIdx < 0) replyIdx = i
        }
        if (replyIdx >= 0) {
            val out = messages.toMutableList()
            val existing = out.getOrNull(replyIdx + 1) as? AssistantMessage.Results
            if (existing != null) out[replyIdx + 1] = AssistantMessage.Results(upsertResult(existing.results, result))
            else out.add(replyIdx + 1, AssistantMessage.Results(listOf(result)))
            return out
        }
        val last = messages.lastOrNull() as? AssistantMessage.Results
        return if (last != null) messages.dropLast(1) + AssistantMessage.Results(upsertResult(last.results, result))
        else messages + AssistantMessage.Results(listOf(result))
    }

    private fun upsertResult(list: List<AssistantResult>, result: AssistantResult): List<AssistantResult> =
        if (list.any { it.callId == result.callId }) list.map { if (it.callId == result.callId) result else it } else list + result

    /** A run's status, what matters first: a question waiting, then one running, one next, one failed; else done. */
    fun status(steps: List<AssistantEntry.Step>): AssistantStepStatus = STATUS_ORDER.first { status ->
        status == AssistantStepStatus.Done || steps.any { it.status == status }
    }

    /** The lines a run's changes added and removed, together; null when none of them changed a file. */
    fun changes(steps: List<AssistantEntry.Step>): LineChanges? {
        val changed = steps.filter { it.status == AssistantStepStatus.Done }.mapNotNull { it.changes }
        if (changed.isEmpty()) return null
        return LineChanges(changed.sumOf { it.added }, changed.sumOf { it.removed })
    }

    private val STATUS_ORDER = listOf(
        AssistantStepStatus.Asking,
        AssistantStepStatus.Running,
        AssistantStepStatus.Queued,
        AssistantStepStatus.Failed,
        AssistantStepStatus.Done,
    )
}

/** What a tool does to the workspace: reads never ask; changes and commands do. */
enum class AssistantToolKind { Read, Change, Command }

/** One request for a tool, as the model made it. */
data class AssistantCall(
    /** The provider's ID for it, or iCode's for a call that came without one: its result names it. */
    val id: String,
    val tool: String,
    /** Its arguments as the model wrote them: JSON text. */
    val arguments: String,
    /** "Read src/App.kt": what its step says, written when the call arrived. */
    val summary: String,
    val kind: AssistantToolKind,
    /** The workspace file it reads or changes, relative to its top; null for a call that touches none. */
    val file: String? = null,
    /** The command line it runs, whole, for a call that runs one. */
    val command: String? = null,
    /** The tool that did it, for one that [tool] only handed on. */
    val doneBy: String? = null,
) {
    /** The tool whose words say what it did. */
    val known: String get() = doneBy ?: tool
}

/** A tool's answer, as the model reads it, and for a change to a file, by how many lines it changed it. */
data class AssistantResult(
    val callId: String,
    val tool: String,
    val output: String,
    val failed: Boolean,
    val changes: LineChanges? = null,
    /** What a command printed, as printed — colours and all, bounded: its step replays it as a terminal (docs/assistant-and-mcp.md). */
    val printed: String? = null,
)

/** The turn while [call] runs. */
fun AssistantTurn.calling(call: AssistantCall): AssistantTurn =
    copy(calls = calls + (call.id to call), step = call.summary, commands = commands + if (call.kind == AssistantToolKind.Command) 1 else 0)

/** The turn once [callId] has its answer: what still runs is what it does, and after the last one the model is [thinking] again. */
fun AssistantTurn.answered(callId: String, thinking: String): AssistantTurn = (calls - callId).let { left ->
    copy(calls = left, terminal = terminal?.takeIf { it.callId != callId }, step = left.values.lastOrNull()?.summary ?: thinking)
}

/** The turn as the model writes: with nothing running it is [thinking], whatever it waited for before, such as a new try. */
fun AssistantTurn.writing(thinking: String): AssistantTurn = if (calls.isNotEmpty() || step == thinking) this else copy(step = thinking)

/** Text a change writes, under [label]: what write_file writes, what edit_file replaces and with what. */
data class AssistantCode(val label: String, val text: String)

/**
 * read_file's answer as the model reads it, each line after its number and a tab, written and read in
 * this one place: a step's page shows the numbers apart from the file's lines, which it colours as the
 * file is (docs/editor-and-language-services.md).
 */
object NumberedLines {
    fun write(start: Int, lines: List<String>): String = lines.mapIndexed { index, line -> "${start + index}\t$line" }.joinToString("\n")

    /** [text]'s lines, each with its number; null for a line with none, such as the note after part of a file. */
    fun read(text: String): List<Pair<Int?, String>> = text.split('\n').map { line ->
        val tab = line.indexOf('\t')
        val number = if (tab > 0) line.substring(0, tab).toIntOrNull() else null
        if (number != null) number to line.substring(tab + 1) else null to line
    }
}

/** A call's command running in a terminal tab: [session] is the tab's ID. */
data class AssistantTerminal(val callId: String, val session: String)
