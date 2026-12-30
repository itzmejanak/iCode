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
import dev.icode.mobile.domain.AssistantProviderKind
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
                    kind = describe { kindOf(it) } ?: tool?.kind ?: AssistantToolKind.Read,
                    doneBy = describe { handsOn(it)?.tool?.name },
                )
            },
        )
    }

    /**
     * [results] as the model gets them after [messages]: a screen that is still the newest one it has whole
     * is said to be the same, not sent again. The newest ones are never shortened ([lightened]), so what the
     * line points at is there. Asked for once more after that, the screen is sent whole.
     */
    fun unrepeated(messages: List<EngineMessage>, results: List<EngineToolResult>): List<EngineToolResult> {
        val earlier = messages.flatMap { (it as? EngineMessage.ToolResults)?.results.orEmpty() }.filter { it.tool.startsWith(PHONE) }.toMutableList()
        return results.map { result ->
            if (!result.tool.startsWith(PHONE)) return@map result
            val last = earlier.lastOrNull { PhonePromptCompactor.containsScreen(it.output) }
            val again = result.tool in SCREEN_READS && earlier.lastOrNull()?.let { PhonePromptCompactor.saysSame(it.output) } == true
            (if (last == null || again) result else result.copy(output = PhonePromptCompactor.unrepeated(result.output, last.output))).also { earlier += it }
        }
    }

    /**
     * [messages] as a turn's next step sends them. While they weigh little they only grow: the provider reads
     * an unchanged start again at little cost, and Claude refuses reasoning once a message before it changed.
     * Once older screens and pictures weigh [spare] tokens they are shortened, all at once: the newest
     * [PhonePromptCompactor.DEFAULT_KEEP_RECENT] screens and the newest picture stay.
     */
    fun lightened(messages: List<EngineMessage>, spare: Long): List<EngineMessage> {
        val screens = messages.flatMapIndexed { mi, msg ->
            (msg as? EngineMessage.ToolResults)?.results.orEmpty().mapIndexedNotNull { ri, res ->
                (mi to ri).takeIf { res.tool.startsWith("phone_") && PhonePromptCompactor.containsScreen(res.output) }
            }
        }
        val shortened = screens.dropLast(PhonePromptCompactor.DEFAULT_KEEP_RECENT).mapNotNull { at ->
            val output = (messages[at.first] as EngineMessage.ToolResults).results[at.second].output
            PhonePromptCompactor.compactOutput(output).takeIf { it.length < output.length }?.let { at to (it to output.length - it.length) }
        }.toMap()
        val pictures = messages.indices.filter { (messages[it] as? EngineMessage.ToolResults)?.screen != null }.dropLast(1).toSet()
        val weight = shortened.values.sumOf { it.second.toLong() } / CHARS_A_TOKEN + pictures.size * PICTURE_TOKENS
        if ((shortened.isEmpty() && pictures.isEmpty()) || weight < spare) return messages
        return messages.mapIndexed { mi, msg ->
            when (msg) {
                is EngineMessage.ToolResults -> msg.copy(
                    results = msg.results.mapIndexed { ri, res -> shortened[mi to ri]?.let { res.copy(output = it.first) } ?: res },
                    screen = msg.screen.takeIf { mi !in pictures },
                )
                is EngineMessage.Assistant -> msg.copy(outdated = true)
                is EngineMessage.User -> msg
            }
        }
    }

    /**
     * The tokens of older screens a turn may carry before they are shortened: with the providers known to
     * reuse a chat's unchanged start, up to a quarter of the [window]. None with the others: a server of the
     * user's own may read less than its model could, and one picture at a time.
     */
    fun spare(kind: AssistantProviderKind, window: Long?): Long =
        if (kind in REUSES) minOf((window ?: UNKNOWN_WINDOW) / 4, MAX_SPARE) else 0L

    fun screenPart(picture: AssistantPicture) = EnginePart.Image(picture.bytes, picture.mimeType, SCREEN_NAME)

    /** [messages] with no picture of the screen, and [note] after the last result: for a model that turns out not to see them. */
    fun withoutPictures(messages: List<EngineMessage>, note: String): List<EngineMessage> {
        val last = messages.lastIndex
        val changesEarlier = messages.dropLast(1).any { it is EngineMessage.ToolResults && it.screen != null }
        return messages.mapIndexed { mi, msg ->
            when {
                msg is EngineMessage.ToolResults -> msg.copy(
                    results = msg.results.mapIndexed { ri, r -> if (mi == last && ri == msg.results.lastIndex) r.copy(output = "${r.output}\n$note") else r },
                    screen = null,
                )
                msg is EngineMessage.Assistant && changesEarlier -> msg.copy(outdated = true)
                else -> msg
            }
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
    private const val PHONE = "phone_"

    /** The tools that only read the screen. */
    private val SCREEN_READS = setOf("phone_see", "phone_screen", "phone_look")
    private const val CHARS_A_TOKEN = 4L

    /** A 1280-pixel screen, at a token for some 750 pixels, rounded up. */
    private const val PICTURE_TOKENS = 1_500L
    private const val UNKNOWN_WINDOW = 128_000L

    /**
     * Some ten steps of the phone, where the two costs meet: shortening makes the provider read the turn's
     * messages anew, some 7,000 tokens, and a screen carried on costs a tenth of its 2,500 at every step.
     */
    private const val MAX_SPARE = 24_000L
    private val REUSES = setOf(AssistantProviderKind.Anthropic, AssistantProviderKind.OpenAI, AssistantProviderKind.Google, AssistantProviderKind.DeepSeek)
}
