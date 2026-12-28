package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantTurnException
import dev.icode.mobile.domain.AssistantEffort
import java.util.Base64
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Direct Anthropic Messages API adapter (`/v1/messages`, `/v1/models`): supports any Claude model
 * ID (no hardcoded version map), real SSE streaming, and signed thinking blocks across tool calls.
 */
internal class AnthropicProtocol(private val http: EngineHttp) : ProviderAdapter {
    override suspend fun listModels(connection: AssistantConnection): List<ListedModel> {
        val raw = http.getText(connection.kind.label, "${baseUrl(connection)}/v1/models", headers(connection))
        val data = EngineSchema.parseJsonObject(raw)?.get("data") as? JsonArray
            ?: throw AssistantTurnException(EngineFailures.notTheApi(connection))
        return data.mapNotNull { el ->
            val id = (el as? JsonObject)?.str("id")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            ListedModel(id = id)
        }
    }

    override suspend fun send(
        request: EngineRequest,
        onLive: ((reasoning: String, text: String) -> Unit)?,
    ): EngineReply {
        val url = "${baseUrl(request.connection)}/v1/messages"
        val hdrs = headers(request.connection)
        val body = buildRequestBody(request).toString()
        val label = request.connection.kind.label
        if (!request.stream) {
            return parseWhole(EngineSchema.parseJsonObject(http.postText(label, url, hdrs, body))
                ?: throw SerializationException("Anthropic response is not JSON"))
        }
        return EngineHttp.withLiveThrottle(onLive) { notify ->
            val state = StreamState()
            var sawEvent = false
            try {
                http.streamSse(label, url, hdrs, body) { event, data ->
                    if (data.isBlank()) return@streamSse
                    request.onFrame()
                    sawEvent = true
                    val root = EngineSchema.parseJsonObject(data) ?: return@streamSse
                    if (state.consume(event ?: root.str("type").orEmpty(), root)) {
                        notify(state.reasoning.toString(), state.text.toString())
                    }
                }
            } catch (stopped: AssistantTurnException) {
                throw stopped
            } catch (failed: Exception) {
                if (failed !is kotlinx.coroutines.CancellationException && sawEvent) EngineFailures.logStreamBreak(failed)
                throw failed
            }
            if (!state.completed) {
                throw IncompleteStreamException("The stream closed before the reply said how it ended")
            }
            state.toReply()
        }
    }

    private fun buildRequestBody(request: EngineRequest): JsonObject {
        val output = (request.model.maxOutput ?: DEFAULT_OUTPUT).coerceAtMost(OUTPUT_CAP).toInt()
        val room = output - ANSWER_ROOM
        val budget = when (request.effort) {
            AssistantEffort.Low -> 4_000
            AssistantEffort.Medium -> 12_000
            AssistantEffort.High -> 24_000
            AssistantEffort.Max -> room
            else -> null
        }?.coerceAtMost(room)?.takeIf { it >= MIN_THINKING_BUDGET }
        return buildJsonObject {
            put("model", request.model.id)
            put("max_tokens", output)
            put("system", request.instructions)
            put("messages", encodeMessages(request.messages))
            if (request.tools.isNotEmpty()) put("tools", buildTools(request.tools))
            if (request.stream) put("stream", true)
            budget?.let {
                put("thinking", buildJsonObject { put("type", "enabled"); put("budget_tokens", it) })
            }
        }
    }

    private fun encodeMessages(messages: List<EngineMessage>): JsonArray {
        // Anthropic requires strictly alternating roles with tool_result blocks leading a user turn.
        val merged = mutableListOf<Pair<String, MutableList<JsonElement>>>()
        fun push(role: String, blocks: List<JsonElement>, prepend: Boolean = false) {
            if (blocks.isEmpty()) return
            val last = merged.lastOrNull()
            if (last != null && last.first == role) {
                if (prepend) last.second.addAll(0, blocks) else last.second.addAll(blocks)
            } else {
                merged += role to blocks.toMutableList()
            }
        }
        messages.forEach { msg ->
            when (msg) {
                is EngineMessage.User -> push("user", msg.parts.map(::encodePart))
                is EngineMessage.Assistant -> {
                    val blocks = msg.rawParts ?: buildList<JsonElement> {
                        if (msg.text.isNotEmpty()) add(buildJsonObject { put("type", "text"); put("text", msg.text) })
                        msg.calls.forEach { call ->
                            val inputObj = EngineSchema.parseJsonObject(EngineSchema.readable(call.arguments)) ?: JsonObject(emptyMap())
                            add(buildJsonObject {
                                put("type", "tool_use")
                                call.id?.let { put("id", it) }
                                put("name", call.name)
                                put("input", inputObj)
                            })
                        }
                    }
                    push("assistant", blocks)
                }
                is EngineMessage.ToolResults -> {
                    val toolBlocks = msg.results.map { result ->
                        buildJsonObject {
                            put("type", "tool_result")
                            put("tool_use_id", result.callId)
                            put("content", result.output)
                            if (result.failed) put("is_error", true)
                        }
                    }
                    push("user", toolBlocks, prepend = true)
                    msg.screen?.let { push("user", listOf(encodePart(it))) }
                }
            }
        }
        return buildJsonArray {
            merged.forEach { (role, content) ->
                add(buildJsonObject { put("role", role); put("content", JsonArray(content)) })
            }
        }
    }

    private fun encodePart(part: EnginePart): JsonObject = when (part) {
        is EnginePart.Text -> buildJsonObject { put("type", "text"); put("text", part.text) }
        is EnginePart.Image -> buildJsonObject {
            put("type", "image")
            put("source", base64Source(part.mimeType, part.bytes))
        }
        is EnginePart.Document -> buildJsonObject {
            put("type", "document")
            put("source", base64Source(part.mimeType, part.bytes))
        }
    }

    private fun base64Source(mime: String, bytes: ByteArray): JsonObject = buildJsonObject {
        put("type", "base64")
        put("media_type", mime)
        put("data", Base64.getEncoder().encodeToString(bytes))
    }

    private fun buildTools(tools: List<AssistantTool>): JsonArray = buildJsonArray {
        tools.forEach { tool ->
            add(buildJsonObject {
                put("name", tool.name)
                put("description", tool.description)
                put("input_schema", EngineSchema.schemaOf(tool.parameters))
            })
        }
    }

    private fun parseWhole(root: JsonObject): EngineReply {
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
        val inputTokens = usage?.long("input_tokens")
        val outputTokens = usage?.long("output_tokens")
        return EngineReply(
            text = text.toString(),
            reasoning = reasoning.toString(),
            calls = calls,
            usage = usage?.let { EngineUsage(inputTokens, outputTokens) },
            finishReason = root.str("stop_reason"),
            rawParts = raw.takeIf { it.isNotEmpty() },
        )
    }

    private class StreamState {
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
                    usage?.long("input_tokens")?.let { inputTokens = it }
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

    private fun headers(connection: AssistantConnection): Map<String, String> {
        val key = connection.apiKey?.takeIf(String::isNotBlank)
            ?: throw AssistantTurnException("Enter the API key in Assistant settings")
        return mapOf("x-api-key" to key, "anthropic-version" to API_VERSION)
    }

    private fun baseUrl(connection: AssistantConnection): String = (connection.baseUrl ?: "https://api.anthropic.com").trimEnd('/')

    private companion object {
        const val API_VERSION = "2023-06-01"
        const val DEFAULT_OUTPUT = 8_192L
        const val OUTPUT_CAP = 64_000L
        const val ANSWER_ROOM = 4_096
        const val MIN_THINKING_BUDGET = 1_024
    }
}
