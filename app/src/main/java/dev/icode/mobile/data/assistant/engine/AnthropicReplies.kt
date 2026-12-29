package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.data.assistant.AssistantTurnException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What Claude's Messages API answers, whole or streamed ([AnthropicStream]), as the engine reads it. */
internal object AnthropicReplies {
    /** The tokens a request read. Claude counts those its cache held apart from `input_tokens`: they fill the context all the same. */
    fun read(usage: JsonObject): Long? =
        listOf("input_tokens", "cache_creation_input_tokens", "cache_read_input_tokens").mapNotNull(usage::long).takeIf { it.isNotEmpty() }?.sum()

    fun whole(root: JsonObject): EngineReply {
        (root["error"] as? JsonObject)?.str("message")?.let {
            throw AssistantTurnException("The provider refused the request: $it")
        }
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val calls = mutableListOf<EngineToolCall>()
        val raw = (root["content"] as? JsonArray).orEmpty().toList()
        raw.forEach { el ->
            val block = el as? JsonObject ?: return@forEach
            when (block.str("type")) {
                "text" -> text.append(block.str("text").orEmpty())
                "thinking" -> reasoning.append(block.str("thinking").orEmpty())
                "tool_use" -> {
                    val name = block.str("name") ?: return@forEach
                    val input = block["input"]?.toString() ?: "{}"
                    calls += EngineToolCall(block.str("id"), name, EngineSchema.readable(input))
                }
            }
        }
        val usage = root["usage"] as? JsonObject
        return EngineReply(
            text = text.toString(),
            reasoning = reasoning.toString(),
            calls = calls,
            usage = usage?.let { EngineUsage(read(it), it.long("output_tokens")) },
            finishReason = root.str("stop_reason"),
            rawParts = raw.takeIf { it.isNotEmpty() },
        )
    }
}

/** A streamed reply, put together from its events. */
internal class AnthropicStream {
    val text = StringBuilder()
    val reasoning = StringBuilder()
    private val blocks = linkedMapOf<Int, Block>()
    private var inputTokens: Long? = null
    private var outputTokens: Long? = null
    private var stopReason: String? = null
    var completed = false

    fun consume(type: String, root: JsonObject): Boolean {
        when (type) {
            "message_start" -> {
                val usage = (root["message"] as? JsonObject)?.get("usage") as? JsonObject
                usage?.let(AnthropicReplies::read)?.let { inputTokens = it }
                usage?.long("output_tokens")?.let { outputTokens = it }
            }
            "content_block_start" -> {
                val idx = root.int("index") ?: return false
                val cb = root["content_block"] as? JsonObject ?: return false
                val kind = cb.str("type").orEmpty()
                val b = Block(kind, id = cb.str("id"), name = cb.str("name").orEmpty(), data = cb.str("data"))
                if (kind == "text") cb.str("text")?.let { b.buf.append(it); text.append(it); blocks[idx] = b; return it.isNotEmpty() }
                if (kind == "thinking") {
                    cb.str("thinking")?.let { b.buf.append(it); reasoning.append(it) }
                    cb.str("signature")?.let { b.sig.append(it) }
                    blocks[idx] = b
                    return !cb.str("thinking").isNullOrEmpty()
                }
                blocks[idx] = b
            }
            "content_block_delta" -> {
                val idx = root.int("index") ?: return false
                val delta = root["delta"] as? JsonObject ?: return false
                val b = blocks.getOrPut(idx) { Block(delta.str("type").orEmpty()) }
                return when (delta.str("type")) {
                    "text_delta" -> delta.str("text")?.also { b.buf.append(it); text.append(it) }?.isNotEmpty() == true
                    "thinking_delta" -> delta.str("thinking")?.also { b.buf.append(it); reasoning.append(it) }?.isNotEmpty() == true
                    "signature_delta" -> { delta.str("signature")?.let { b.sig.append(it) }; false }
                    "input_json_delta" -> { delta.str("partial_json")?.let { b.buf.append(it) }; false }
                    else -> false
                }
            }
            "message_delta" -> {
                (root["usage"] as? JsonObject)?.long("output_tokens")?.let { outputTokens = it }
                (root["delta"] as? JsonObject)?.str("stop_reason")?.let { stopReason = it }
                completed = true
            }
            "message_stop" -> completed = true
            "error" -> {
                val msg = (root["error"] as? JsonObject)?.str("message") ?: root.str("message")
                throw AssistantTurnException(msg?.let { "The model's provider failed while writing the reply: $it" } ?: EngineFailures.PROVIDER_FAILED)
            }
        }
        return false
    }

    private fun blockJson(b: Block): JsonObject = when (b.kind) {
        "text" -> buildJsonObject { put("type", "text"); put("text", b.buf.toString()) }
        "thinking" -> buildJsonObject {
            put("type", "thinking"); put("thinking", b.buf.toString())
            if (b.sig.isNotEmpty()) put("signature", b.sig.toString())
        }
        "redacted_thinking" -> buildJsonObject { put("type", "redacted_thinking"); b.data?.let { put("data", it) } }
        else -> buildJsonObject {
            put("type", "tool_use"); b.id?.let { put("id", it) }; put("name", b.name)
            put("input", EngineSchema.parseJsonObject(EngineSchema.readable(b.buf.toString())) ?: JsonObject(emptyMap()))
        }
    }

    fun toReply(): EngineReply {
        val ordered = blocks.entries.sortedBy { it.key }.map { it.value }
        val calls = ordered.filter { it.kind == "tool_use" }.map { EngineToolCall(it.id, it.name, EngineSchema.readable(it.buf.toString())) }
        val raw = ordered.filter { it.kind in setOf("text", "thinking", "redacted_thinking", "tool_use") }.map(::blockJson)
        val usage = if (inputTokens != null || outputTokens != null) EngineUsage(inputTokens, outputTokens) else null
        return EngineReply(text.toString(), reasoning.toString(), calls, usage, stopReason, raw.takeIf { it.isNotEmpty() })
    }

    private class Block(val kind: String, var id: String? = null, var name: String = "", val buf: StringBuilder = StringBuilder(), val sig: StringBuilder = StringBuilder(), val data: String? = null)
}
