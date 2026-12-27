package dev.icode.mobile.data.assistant.koog

import ai.koog.prompt.Prompt
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.AttachmentContent
import ai.koog.prompt.message.AttachmentSource
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.params.LLMParams
import dev.icode.mobile.data.assistant.AssistantInstructions
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.tools.bounded
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.phone.PhonePromptCompactor
import java.io.File
import org.json.JSONObject

/**
 * The chat in iCode's words ↔ Koog's messages. Tool-call IDs pass through exactly: a provider
 * matches a result to its call by ID. Reasoning stays within the turn it was given in.
 */
internal object KoogHistory {
    /**
     * The prompt a request starts from: the system instructions, then [messages] — every call
     * answered, the new message last — for [model]: an image or a PDF goes as itself to a model
     * that reads it, and as a line of text to one that does not.
     */
    fun prompt(instructions: String, messages: List<AssistantMessage>, params: LLMParams, model: LLModel): Prompt = prompt(PROMPT_ID, params) {
        system(instructions)
        PhonePromptCompactor.compactHistory(messages).forEach { message ->
            when (message) {
                is AssistantMessage.User -> user(listOf(MessagePart.Text(AssistantInstructions.message(message))) + message.attachments.mapNotNull { attachment(it, model) })
                is AssistantMessage.Reply -> if (message.text.isNotBlank() || message.calls.isNotEmpty()) {
                    message(
                        Message.Assistant(
                            parts = buildList {
                                if (message.text.isNotBlank()) add(MessagePart.Text(message.text))
                                // Arguments that were not an object go carried in one: no provider takes broken JSON.
                                message.calls.forEach { add(MessagePart.Tool.Call(id = it.id, tool = it.tool, args = KoogArguments.readable(it.arguments))) }
                            },
                            metaInfo = ResponseMetaInfo.Empty,
                        ),
                    )
                }
                is AssistantMessage.Results -> user(
                    message.results.map { MessagePart.Tool.Result(id = it.callId, tool = it.tool, output = it.output, isError = it.failed) },
                )
                // What a summary covers is never sent: the summary is in the instructions.
                is AssistantMessage.Compacted -> Unit
            }
        }
    }

    /**
     * [attachment] as a part of its message: an image or a PDF as itself where [model] reads it,
     * else as a line saying it is there; a text file is already in the message's text.
     */
    private fun attachment(attachment: AssistantAttachment, model: LLModel): MessagePart.RequestPart? {
        val kept = attachment.file?.let(::File)?.takeIf { it.isFile }
        return when (attachment.kind) {
            AssistantAttachmentKind.Text -> null
            AssistantAttachmentKind.Image -> when {
                !model.supports(LLMCapability.Vision.Image) -> note(attachment, "this model cannot see images")
                kept == null -> note(attachment, "it is no longer kept")
                else -> MessagePart.Attachment(
                    AttachmentSource.Image(AttachmentContent.Binary.Bytes(kept.readBytes()), FORMAT_JPEG, attachment.mimeType, attachment.name),
                )
            }
            AssistantAttachmentKind.Document -> when {
                !model.supports(LLMCapability.Document) -> note(attachment, "this model cannot read PDFs")
                kept == null -> note(attachment, "it is no longer kept")
                else -> MessagePart.Attachment(
                    AttachmentSource.File(AttachmentContent.Binary.Bytes(kept.readBytes()), FORMAT_PDF, attachment.mimeType, attachment.name),
                )
            }
        }
    }

    private fun note(attachment: AssistantAttachment, why: String) =
        MessagePart.Text("[The user attached ${attachment.name}, not sent: $why.]")

    /**
     * [reply] as iCode keeps it: its text, each call described by the tool it calls, with an ID from
     * [newId] where the provider gave none, and its reasoning. A call's arguments are not checked
     * here — a malformed one reaches Koog's tool runner, and one that was not an object [KoogTool],
     * which answer the model about them.
     *
     * Reasoning is what the provider sent as such — Anthropic's thinking, Gemini's thoughts,
     * Ollama's thinking, an OpenAI-compatible server's `reasoning_content` — or a leading
     * `<think>` block some models write into their text instead ([thinking]). Encrypted reasoning
     * has no text to show and is left out.
     */
    fun reply(reply: Message.Assistant, tools: Map<String, AssistantTool>, newId: () -> String): AssistantMessage.Reply {
        val (thought, text) = thinking(reply.parts.filterIsInstance<MessagePart.Text>().joinToString("\n") { it.text }.trim())
        val reasoning = reply.parts.filterIsInstance<MessagePart.Reasoning>()
            .map { part -> part.content.ifEmpty { part.summary.orEmpty() }.joinToString("\n") }
            .plus(thought)
            .map(String::trim)
            .filter(String::isNotEmpty)
            .joinToString("\n\n")
        return AssistantMessage.Reply(
            text = text,
            reasoning = bounded(reasoning, MAX_REASONING),
            calls = reply.parts.filterIsInstance<MessagePart.Tool.Call>().map { call ->
                val tool = tools[call.tool]
                // What the model wrote, as it wrote it, where it was carried ([KoogArguments]).
                val unreadable = KoogArguments.unreadable(call.args)
                // Arguments that could not be read say nothing of what the call would do: its tool's name does.
                val arguments = if (unreadable == null) runCatching { JSONObject(call.args) }.getOrNull() else null
                fun <T> said(what: AssistantTool.(JSONObject) -> T): T? = arguments?.let { read -> tool?.let { runCatching { it.what(read) }.getOrNull() } }
                AssistantCall(
                    id = call.id?.takeIf { it.isNotBlank() } ?: newId(),
                    tool = call.tool,
                    arguments = unreadable ?: call.args,
                    summary = said { summary(it) } ?: call.tool,
                    file = said { file(it) },
                    command = said { command(it) },
                    // A tool that does not exist is answered by the runner without running anything.
                    kind = tool?.kind ?: AssistantToolKind.Read,
                )
            },
        )
    }

    /**
     * [text]'s leading `<think>…</think>` — how some models (DeepSeek's R1, QwQ, MiniMax) write
     * their reasoning when the server does not take it apart — and the answer after it. A block
     * never closed, as in a reply cut short, is all reasoning.
     */
    fun thinking(text: String): Pair<String, String> {
        if (!text.startsWith(THINK_OPEN)) return "" to text
        val end = text.indexOf(THINK_CLOSE)
        if (end < 0) return text.removePrefix(THINK_OPEN).trim() to ""
        return text.substring(THINK_OPEN.length, end).trim() to text.substring(end + THINK_CLOSE.length).trim()
    }

    /** The tokens [reply]'s request read and wrote — the context it filled — when the provider said. */
    fun tokens(reply: Message.Assistant): Long? = with(reply.metaInfo) {
        val summed = (inputTokensCount?.toLong() ?: 0L) + (outputTokensCount?.toLong() ?: 0L)
        maxOf(totalTokensCount?.toLong() ?: 0L, summed).takeIf { it > 0L }
    }

    /**
     * [reply] ended at its request's output limit, as its provider said: `length` for OpenAI,
     * OpenRouter and OpenAI-compatible servers, `max_tokens` for Anthropic, `MAX_TOKENS` for Gemini.
     * Koog's Ollama client gives no reason, so a cut-short Ollama reply is not recognized.
     */
    fun cutShort(reply: Message.Assistant): Boolean = reply.finishReason?.lowercase() in OUTPUT_LIMIT_REASONS

    /**
     * [reply] was stopped by its provider's content rules, as it said: `content_filter` for OpenAI,
     * OpenRouter and OpenAI-compatible servers, `refusal` for Anthropic, `SAFETY` and its kin for Gemini.
     */
    fun filtered(reply: Message.Assistant): Boolean = reply.finishReason?.lowercase() in FILTER_REASONS

    /** Compacts older phone screen text dumps in an active Koog turn prompt, keeping the newest [keepRecent] full. */
    fun compactScreens(messages: List<Message>, keepRecent: Int = PhonePromptCompactor.DEFAULT_KEEP_RECENT): List<Message> {
        val positions = ArrayList<Pair<Int, Int>>()
        messages.forEachIndexed { mi, msg ->
            if (msg is Message.User) {
                msg.parts.forEachIndexed { pi, part ->
                    if (part is MessagePart.Tool.Result && part.tool.startsWith("phone_") && PhonePromptCompactor.containsScreen(part.output)) {
                        positions += mi to pi
                    }
                }
            }
        }
        val toCompact = positions.size - keepRecent.coerceAtLeast(0)
        if (toCompact <= 0) return messages
        val targets = positions.take(toCompact).toHashSet()
        return messages.mapIndexed { mi, msg ->
            if (msg !is Message.User) return@mapIndexed msg
            var changed = false
            val parts = msg.parts.mapIndexed { pi, part ->
                if ((mi to pi) in targets && part is MessagePart.Tool.Result) {
                    val shorter = PhonePromptCompactor.compactOutput(part.output)
                    if (shorter != part.output) {
                        changed = true
                        part.copy(parts = listOf(MessagePart.Text(shorter)))
                    } else {
                        part
                    }
                } else {
                    part
                }
            }
            if (changed) msg.copy(parts = parts) else msg
        }
    }

    private const val PROMPT_ID = "icode-assistant"
    private const val THINK_OPEN = "<think>"
    private const val THINK_CLOSE = "</think>"

    /** Reasoning kept for the page: its start and its end past this many characters. */
    private const val MAX_REASONING = 32_000
    private val OUTPUT_LIMIT_REASONS = setOf("length", "max_tokens")
    private val FILTER_REASONS = setOf("content_filter", "refusal", "safety", "recitation", "blocklist", "prohibited_content", "spii", "image_safety")

    /** Every image is sent as JPEG ([dev.icode.mobile.data.assistant.AssistantImages]). */
    const val FORMAT_JPEG = "jpeg"
    private const val FORMAT_PDF = "pdf"
}
