package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.data.assistant.AssistantInstructions
import dev.icode.mobile.data.assistant.AssistantPicture
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.tools.bounded
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantModel
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.phone.PhonePromptCompactor
import java.io.File
import org.json.JSONObject

/**
 * Converts iCode chat messages and tool replies to and from wire-neutral [EngineMessage]s.
 * Tool calls belonging to tools not offered in the current mode (Plan/Ask) serialize as text so
 * providers never reject orphaned or undeclared tool-call blocks.
 */
internal object EngineHistory {
    fun toEngineMessages(
        messages: List<AssistantMessage>,
        model: AssistantModel,
        offeredTools: Set<String>,
    ): List<EngineMessage> = buildList {
        PhonePromptCompactor.compactHistory(messages).forEach { message ->
            when (message) {
                is AssistantMessage.User -> add(
                    EngineMessage.User(
                        listOf(EnginePart.Text(AssistantInstructions.message(message))) +
                            message.attachments.mapNotNull { attachment(it, model) },
                    ),
                )
                is AssistantMessage.Reply -> {
                    val keptCalls = message.calls.filter { it.tool in offeredTools }
                    val missingCalls = message.calls.filterNot { it.tool in offeredTools }
                    val text = buildString {
                        if (message.text.isNotBlank()) append(message.text)
                        missingCalls.forEach { call ->
                            if (isNotEmpty()) append("\n\n")
                            append("[Tool call ${call.tool}: ${call.arguments}]")
                        }
                    }
                    if (text.isNotBlank() || keptCalls.isNotEmpty()) {
                        add(
                            EngineMessage.Assistant(
                                text = text,
                                calls = keptCalls.map { EngineToolCall(it.id, it.tool, EngineSchema.readable(it.arguments)) },
                            ),
                        )
                    }
                }
                is AssistantMessage.Results -> {
                    val kept = message.results.filter { it.tool in offeredTools }
                    val missing = message.results.filterNot { it.tool in offeredTools }
                    if (kept.isNotEmpty()) {
                        add(
                            EngineMessage.ToolResults(
                                kept.map { EngineToolResult(it.callId, it.tool, it.output, it.failed) },
                            ),
                        )
                    }
                    if (missing.isNotEmpty()) {
                        val notes = missing.joinToString("\n\n") { "[Tool result ${it.tool}: ${it.output}]" }
                        add(EngineMessage.User(listOf(EnginePart.Text(notes))))
                    }
                }
                is AssistantMessage.Compacted -> Unit
            }
        }
    }

    /** Converts a wire [EngineReply] into iCode's [AssistantMessage.Reply] with bounded reasoning and tool metadata. */
    fun toReply(
        reply: EngineReply,
        tools: Map<String, AssistantTool>,
        newId: () -> String,
    ): AssistantMessage.Reply {
        val (inlineThought, answer) = EngineSchema.thinking(reply.text.trim())
        val reasoning = listOf(reply.reasoning.trim(), inlineThought)
            .filter(String::isNotEmpty)
            .joinToString("\n\n")
        return AssistantMessage.Reply(
            text = answer,
            reasoning = bounded(reasoning, MAX_REASONING),
            calls = reply.calls.map { call ->
                val tool = tools[call.name]
                val unreadable = EngineSchema.unreadable(call.arguments)
                val parsedArgs = if (unreadable == null) runCatching { JSONObject(call.arguments) }.getOrNull() else null
                fun <T> describe(block: AssistantTool.(JSONObject) -> T): T? =
                    parsedArgs?.let { args -> tool?.let { runCatching { it.block(args) }.getOrNull() } }
                AssistantCall(
                    id = call.id?.takeIf(String::isNotBlank) ?: newId(),
                    tool = call.name,
                    arguments = unreadable ?: call.arguments,
                    summary = describe { summary(it) } ?: call.name,
                    file = describe { file(it) },
                    command = describe { command(it) },
                    kind = tool?.kind ?: AssistantToolKind.Read,
                )
            },
        )
    }

    /** Strips prior screen captures and compacts older `phone_*` screen dumps beyond [keepRecent]. */
    fun compactScreens(
        messages: List<EngineMessage>,
        dropScreens: Boolean,
        keepRecent: Int = PhonePromptCompactor.DEFAULT_KEEP_RECENT,
    ): List<EngineMessage> {
        val positions = ArrayList<Pair<Int, Int>>()
        messages.forEachIndexed { mi, msg ->
            if (msg is EngineMessage.ToolResults) {
                msg.results.forEachIndexed { ri, res ->
                    if (res.tool.startsWith("phone_") && PhonePromptCompactor.containsScreen(res.output)) {
                        positions += mi to ri
                    }
                }
            }
        }
        val toCompact = positions.size - keepRecent.coerceAtLeast(0)
        val targets = if (toCompact > 0) positions.take(toCompact).toHashSet() else emptySet()
        return messages.mapIndexed { mi, msg ->
            if (msg !is EngineMessage.ToolResults) return@mapIndexed msg
            val results = msg.results.mapIndexed { ri, res ->
                if ((mi to ri) in targets) res.copy(output = PhonePromptCompactor.compactOutput(res.output)) else res
            }
            val screen = if (dropScreens) null else msg.screen
            msg.copy(results = results, screen = screen)
        }
    }

    fun screenPart(picture: AssistantPicture) = EnginePart.Image(picture.bytes, picture.mimeType, SCREEN_NAME)

    fun withLastNote(messages: List<EngineMessage>, note: String): List<EngineMessage> {
        val last = messages.lastOrNull() ?: return messages
        return when (last) {
            is EngineMessage.ToolResults -> messages.dropLast(1) + last.copy(
                results = last.results.mapIndexed { i, r ->
                    if (i == last.results.lastIndex) r.copy(output = "${r.output}\n$note") else r
                },
                screen = null,
            )
            else -> messages
        }
    }

    private fun attachment(attachment: AssistantAttachment, model: AssistantModel): EnginePart? {
        val kept = attachment.file?.let(::File)?.takeIf { it.isFile }
        return when (attachment.kind) {
            AssistantAttachmentKind.Text -> null
            AssistantAttachmentKind.Image -> when {
                !model.images -> EnginePart.Text("[The user attached ${attachment.name}, not sent: this model cannot see images.]")
                kept == null -> EnginePart.Text("[The user attached ${attachment.name}, not sent: it is no longer kept.]")
                else -> EnginePart.Image(kept.readBytes(), attachment.mimeType, attachment.name)
            }
            AssistantAttachmentKind.Document -> when {
                !model.documents -> EnginePart.Text("[The user attached ${attachment.name}, not sent: this model cannot read PDFs.]")
                kept == null -> EnginePart.Text("[The user attached ${attachment.name}, not sent: it is no longer kept.]")
                else -> EnginePart.Document(kept.readBytes(), attachment.mimeType, attachment.name)
            }
        }
    }

    private const val SCREEN_NAME = "icode-screen.jpg"
    private const val MAX_REASONING = 32_000
}
