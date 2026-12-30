package dev.icode.mobile.domain

/**
 * A chat as text, mirroring the page itself — what was said, what the assistant answered, and each step with what it
 * did and the output that followed. One export, always whole, for the user who shares it and for an agent that goes on
 * with the chat (docs/chat-memory.md); [brief] is one message of it, short, for the agent's own prompt.
 */
object AssistantExports {
    private const val BRIEF_TEXT = 12_000
    private const val BRIEF_OUTPUT = 600

    /** A session's transcript, as the page shows it: said, thinking, answered, each step and the compaction its read starts at. */
    fun transcript(session: AssistantSession, workspace: String, messages: List<AssistantMessage>): String {
        val builder = StringBuilder()
        builder.appendLine("# ${session.title}")
        builder.appendLine()
        builder.appendLine("Worked in $workspace")
        builder.appendLine()
        messages.indices.forEach { said(builder, messages, it) }
        return builder.toString()
    }

    /** The file a chat called [title] is shared as, in a name every app takes. */
    fun fileName(title: String): String =
        title.replace(Regex("""[^\p{L}\p{M}\p{N} ._-]"""), " ").replace(Regex(" +"), " ").trim(' ', '.').take(60).trim().ifEmpty { "Chat" } + ".md"

    /** The message at [index] without what the model thought, its text and its steps' outputs cut short. */
    fun brief(messages: List<AssistantMessage>, index: Int): String = buildString {
        val short = when (val message = messages[index]) {
            is AssistantMessage.User -> message.copy(text = cut(message.text, BRIEF_TEXT))
            is AssistantMessage.Reply -> message.copy(text = cut(message.text, BRIEF_TEXT), reasoning = "", calls = message.calls.map { it.copy(command = it.command?.let { line -> cut(line, BRIEF_OUTPUT) }) })
            else -> message
        }
        val results = resultsOf(messages, index).map { it.copy(output = cut(it.output.trim(), BRIEF_OUTPUT)) }
        said(this, listOf(short, AssistantMessage.Results(results)), 0)
    }

    private fun cut(text: String, most: Int): String = if (text.length <= most) text else text.take(most).trimEnd() + " …"

    private fun said(out: StringBuilder, messages: List<AssistantMessage>, index: Int) = when (val message = messages[index]) {
        is AssistantMessage.User -> user(out, message)
        is AssistantMessage.Reply -> reply(out, message, resultsOf(messages, index))
        is AssistantMessage.Results -> Unit
        is AssistantMessage.Compacted -> compacted(out, message)
    }

    private fun user(out: StringBuilder, message: AssistantMessage.User) {
        out.appendLine("## You")
        out.appendLine()
        if (message.text.isNotBlank()) out.appendLine(message.text.trim())
        message.attachments.takeIf { it.isNotEmpty() }?.let { attachments ->
            if (message.text.isNotBlank()) out.appendLine()
            out.appendLine("_Attached:_ " + attachments.joinToString(", ") { it.name })
        }
        out.appendLine()
    }

    private fun reply(out: StringBuilder, message: AssistantMessage.Reply, results: List<AssistantResult>) {
        if (message.reasoning.isNotBlank()) {
            out.appendLine("## Thinking")
            out.appendLine()
            message.reasoning.trim().lineSequence().forEach { out.appendLine("> $it") }
            out.appendLine()
        }
        if (message.text.isNotBlank()) {
            out.appendLine("## Assistant")
            out.appendLine()
            out.appendLine(message.text.trim())
            out.appendLine()
        }
        message.calls.forEach { call -> step(out, call, results.firstOrNull { it.callId == call.id }) }
    }

    /** One step: what it did, the command line where it ran one, the output that came back, the lines it changed. */
    private fun step(out: StringBuilder, call: AssistantCall, result: AssistantResult?) {
        out.appendLine("### ${call.summary}")
        out.appendLine()
        call.command?.takeIf { it.isNotBlank() }?.let {
            fenced(out, "sh", it)
        }
        result?.let { answered ->
            answered.output.takeIf { it.isNotBlank() }?.let { output ->
                fenced(out, "", trimmed(output))
            }
            answered.changes?.let { changes ->
                out.appendLine("_${changes.label}_")
                out.appendLine()
            }
        }
    }

    /** [text] between fences longer than any in it: an output that holds a fence, or a heading, stays an output. */
    private fun fenced(out: StringBuilder, kind: String, text: String) {
        val fence = "`".repeat(maxOf(3, (Regex("`{3,}").findAll(text).maxOfOrNull { it.value.length } ?: 0) + 1))
        out.append(fence).appendLine(kind).appendLine(text).appendLine(fence).appendLine()
    }

    private fun compacted(out: StringBuilder, message: AssistantMessage.Compacted) {
        out.appendLine("> **Compacted:** ${message.summary.trim()}")
        out.appendLine()
    }

    /** A tool's output, trimmed around: a trailing blank line is its printing, not its words. */
    private fun trimmed(output: String): String = output.trim('\n')

    /** The results of the reply at [index]: those right after it, matched there as the page does. */
    private fun resultsOf(messages: List<AssistantMessage>, index: Int): List<AssistantResult> =
        (messages.getOrNull(index + 1) as? AssistantMessage.Results)?.results.orEmpty()
}