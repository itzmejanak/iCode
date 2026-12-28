package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantTurnException
import dev.icode.mobile.domain.AssistantProviderKind
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Direct OpenAI Chat Completions wire adapter serving OpenAI, DeepSeek, OpenRouter, and
 * user-configured OpenAI-compatible servers — with lax SSE tolerance and safe cut-argument reading.
 */
internal class OpenAiChatProtocol(private val http: EngineHttp) : ProviderAdapter {
    override suspend fun listModels(connection: AssistantConnection): List<ListedModel> {
        val base = baseUrl(connection)
        val raw = http.getText(connection.kind.label, "$base/models", headers(connection))
        val data = EngineSchema.parseJsonObject(raw)?.get("data") as? JsonArray
            ?: throw AssistantTurnException(EngineFailures.notTheApi(connection))
        return data.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val modalities = (obj["architecture"] as? JsonObject)?.get("input_modalities") as? JsonArray
            val supported = obj["supported_parameters"] as? JsonArray
            ListedModel(
                id = id,
                contextWindow = obj.long("context_length")?.takeIf { it > 0L },
                images = modalities?.any { (it as? JsonPrimitive)?.contentOrNull == "image" },
                supportsTools = supported?.any { (it as? JsonPrimitive)?.contentOrNull == "tools" },
                reasons = supported?.any { (it as? JsonPrimitive)?.contentOrNull == "reasoning" },
            )
        }
    }

    override suspend fun send(
        request: EngineRequest,
        onLive: ((reasoning: String, text: String) -> Unit)?,
    ): EngineReply {
        val kind = request.connection.kind
        val url = "${baseUrl(request.connection)}/chat/completions"
        val body = buildRequestBody(request).toString()
        val hdrs = headers(request.connection)
        if (!request.stream) {
            return parseWhole(http.postText(kind.label, url, hdrs, body))
        }
        return EngineHttp.withLiveThrottle(onLive) { notify ->
            val state = StreamState()
            try {
                http.streamSse(kind.label, url, hdrs, body) { _, data ->
                    if (data.isBlank() || data == "[DONE]") return@streamSse
                    request.onFrame()
                    val root = EngineSchema.parseJsonObject(data) ?: return@streamSse
                    chunkFailure(root)?.let { throw AssistantTurnException(it) }
                    if (state.consume(root)) notify(state.reasoning.toString(), state.text.toString())
                }
            } catch (stopped: AssistantTurnException) {
                throw stopped
            } catch (failed: Exception) {
                if (failed !is kotlinx.coroutines.CancellationException && state.sawChunk) {
                    EngineFailures.logStreamBreak(failed)
                }
                throw failed
            }
            val reply = state.toReply()
            when {
                reply.finishReason == UPSTREAM_FAILED -> throw AssistantTurnException(EngineFailures.PROVIDER_FAILED)
                reply.finishReason == null && kind != AssistantProviderKind.OpenAICompatible ->
                    throw IncompleteStreamException("The stream closed before the reply said how it ended")
            }
            reply
        }
    }

    private fun buildRequestBody(request: EngineRequest): JsonObject {
        val kind = request.connection.kind
        val userLimit = request.model.maxOutput?.takeIf { !request.model.known }?.toInt()
        return buildJsonObject {
            put("model", request.model.id)
            put("messages", buildMessages(kind, request.instructions, request.messages))
            if (request.tools.isNotEmpty()) put("tools", buildTools(request.tools))
            if (request.stream) {
                put("stream", true)
                put("stream_options", buildJsonObject { put("include_usage", true) })
            }
            if (userLimit != null) {
                put("max_completion_tokens", userLimit)
                if (kind == AssistantProviderKind.OpenAICompatible || kind == AssistantProviderKind.DeepSeek) {
                    put("max_tokens", userLimit)
                }
            }
            request.effort?.let { effort ->
                val level = EngineSchema.effortLevel(effort)
                if (kind == AssistantProviderKind.OpenRouter) {
                    put("reasoning", buildJsonObject { put("effort", level) })
                } else {
                    put("reasoning_effort", level)
                }
            }
        }
    }

    private fun buildMessages(kind: AssistantProviderKind, instructions: String, messages: List<EngineMessage>): JsonArray = buildJsonArray {
        add(buildJsonObject { put("role", "system"); put("content", instructions) })
        messages.forEach { msg ->
            when (msg) {
                is EngineMessage.User -> add(encodeUser(msg.parts))
                is EngineMessage.Assistant -> add(encodeAssistant(kind, msg))
                is EngineMessage.ToolResults -> {
                    msg.results.forEach { result ->
                        add(buildJsonObject {
                            put("role", "tool")
                            put("tool_call_id", result.callId)
                            put("content", result.output)
                        })
                    }
                    msg.screen?.let { add(encodeUser(listOf(it))) }
                }
            }
        }
    }

    private fun encodeUser(parts: List<EnginePart>): JsonObject = buildJsonObject {
        put("role", "user")
        val singleText = parts.singleOrNull() as? EnginePart.Text
        if (singleText != null) {
            put("content", singleText.text)
        } else {
            put("content", buildJsonArray {
                parts.forEach { part ->
                    when (part) {
                        is EnginePart.Text -> add(buildJsonObject { put("type", "text"); put("text", part.text) })
                        is EnginePart.Image -> add(buildJsonObject { put("type", "image_url"); put("image_url", buildJsonObject { put("url", EngineSchema.dataUrl(part.mimeType, part.bytes)) }) })
                        is EnginePart.Document -> add(buildJsonObject { put("type", "file"); put("file", buildJsonObject { put("filename", part.name); put("file_data", EngineSchema.dataUrl(part.mimeType, part.bytes)) }) })
                    }
                }
            })
        }
    }

    private fun encodeAssistant(kind: AssistantProviderKind, msg: EngineMessage.Assistant): JsonObject = buildJsonObject {
        put("role", "assistant")
        if (msg.text.isNotEmpty()) put("content", msg.text) else if (msg.calls.isNotEmpty()) put("content", JsonNull)
        if (kind == AssistantProviderKind.DeepSeek && msg.calls.isNotEmpty() && msg.reasoning.isNotEmpty()) {
            put("reasoning_content", msg.reasoning)
        }
        if (msg.calls.isNotEmpty()) {
            put("tool_calls", buildJsonArray {
                msg.calls.forEach { call ->
                    add(buildJsonObject {
                        call.id?.let { put("id", it) }
                        put("type", "function")
                        put("function", buildJsonObject {
                            put("name", call.name)
                            put("arguments", EngineSchema.readable(call.arguments))
                        })
                    })
                }
            })
        }
    }

    private fun buildTools(tools: List<AssistantTool>): JsonArray = buildJsonArray {
        tools.forEach { tool ->
            add(buildJsonObject {
                put("type", "function")
                put("function", buildJsonObject {
                    put("name", tool.name)
                    put("description", tool.description)
                    put("parameters", EngineSchema.schemaOf(tool.parameters))
                })
            })
        }
    }

    private fun parseWhole(body: String): EngineReply {
        val root = EngineSchema.parseJsonObject(body) ?: throw SerializationException("Completion response is not JSON")
        chunkFailure(root)?.let { throw AssistantTurnException(it) }
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        val message = choice?.get("message") as? JsonObject ?: JsonObject(emptyMap())
        val calls = (message["tool_calls"] as? JsonArray).orEmpty().mapNotNull { el ->
            val call = el as? JsonObject ?: return@mapNotNull null
            val fn = call["function"] as? JsonObject ?: return@mapNotNull null
            val name = fn.str("name") ?: return@mapNotNull null
            val args = fn.str("arguments").orEmpty()
            EngineToolCall(id = call.str("id"), name = name, arguments = EngineSchema.readable(args))
        }
        val reasoning = message.str("reasoning_content") ?: message.str("reasoning").orEmpty()
        return EngineReply(
            text = message.str("content").orEmpty(),
            reasoning = reasoning,
            calls = calls,
            usage = parseUsage(root["usage"] as? JsonObject),
            finishReason = choice?.str("finish_reason"),
        )
    }

    private class StreamState {
        val text = StringBuilder()
        val reasoning = StringBuilder()
        private val calls = mutableListOf<CallBuffer>()
        private val byId = mutableMapOf<String, CallBuffer>()
        private val byIndex = mutableMapOf<Int, CallBuffer>()
        private var lastCall: CallBuffer? = null
        private var finishReason: String? = null
        private var usage: EngineUsage? = null
        var sawChunk = false

        fun consume(root: JsonObject): Boolean {
            sawChunk = true
            var grew = false
            (root["usage"] as? JsonObject)?.let { usage = parseUsage(it) }
            val choices = root["choices"] as? JsonArray ?: return false
            val choice = choices.firstOrNull() as? JsonObject ?: return false
            choice.str("finish_reason")?.let { finishReason = it }
            val delta = choice["delta"] as? JsonObject ?: return false
            val r = delta.str("reasoning_content") ?: delta.str("reasoning")
            if (!r.isNullOrEmpty()) { reasoning.append(r); grew = true }
            val c = delta.str("content")
            if (!c.isNullOrEmpty()) { text.append(c); grew = true }
            val rawCalls = delta["tool_calls"]
            if (rawCalls != null && rawCalls !is JsonNull) {
                if (rawCalls !is JsonArray) throw SerializationException("tool_calls delta is not an array")
                rawCalls.forEach { el ->
                    val obj = el as? JsonObject ?: throw SerializationException("tool_call entry is not an object")
                    val rawIdx = obj.int("index")
                    val id = obj.str("id")?.takeIf(String::isNotBlank)
                    val buf = when {
                        id != null -> byId[id] ?: byIndex[rawIdx]?.takeIf { it.id == null } ?: CallBuffer(rawIdx ?: calls.size).also { calls += it }
                        rawIdx != null -> byIndex[rawIdx] ?: CallBuffer(rawIdx).also { calls += it }
                        else -> lastCall ?: CallBuffer(calls.size).also { calls += it }
                    }
                    if (id != null) { buf.id = id; byId[id] = buf }
                    if (rawIdx != null) byIndex[rawIdx] = buf
                    lastCall = buf
                    val fn = obj["function"] as? JsonObject
                    fn?.str("name")?.takeIf(String::isNotBlank)?.let { buf.name += it }
                    fn?.str("arguments")?.let { buf.args += it }
                }
            }
            return grew
        }

        fun toReply(): EngineReply = EngineReply(
            text = text.toString(),
            reasoning = reasoning.toString(),
            calls = calls.sortedBy { it.order }.mapNotNull { b ->
                if (b.name.isBlank()) null else EngineToolCall(id = b.id, name = b.name, arguments = EngineSchema.readable(b.args))
            },
            usage = usage,
            finishReason = finishReason,
        )

        private class CallBuffer(val order: Int, var id: String? = null, var name: String = "", var args: String = "")
    }

    private fun headers(connection: AssistantConnection): Map<String, String> = buildMap {
        connection.apiKey?.takeIf(String::isNotBlank)?.let { put("Authorization", "Bearer $it") }
    }

    private fun baseUrl(connection: AssistantConnection): String = when (connection.kind) {
        AssistantProviderKind.OpenAI -> (connection.baseUrl ?: "https://api.openai.com/v1").trimEnd('/')
        AssistantProviderKind.DeepSeek -> (connection.baseUrl ?: "https://api.deepseek.com/v1").trimEnd('/')
        AssistantProviderKind.OpenRouter -> (connection.baseUrl ?: "https://openrouter.ai/api/v1").trimEnd('/')
        AssistantProviderKind.OpenAICompatible ->
            connection.baseUrl?.trimEnd('/') ?: throw AssistantTurnException("Enter the server's address in Assistant settings")
        else -> throw AssistantTurnException("Unsupported provider for OpenAI chat protocol: ${connection.kind.label}")
    }

    private fun chunkFailure(root: JsonObject): String? {
        if ((root["choices"] as? JsonArray)?.isNotEmpty() == true) return null
        val said = when (val error = root["error"]) {
            is JsonObject -> error.str("message")
            is JsonPrimitive -> error.takeIf { it.isString && it.content.isNotBlank() }?.content ?: return null
            else -> return null
        }?.trim()?.take(300)?.ifEmpty { null }
        return said?.let { "The model's provider failed while writing the reply: $it" } ?: EngineFailures.PROVIDER_FAILED
    }

    private companion object {
        const val UPSTREAM_FAILED = "error"

        fun parseUsage(obj: JsonObject?): EngineUsage? = obj?.let {
            EngineUsage(it.long("prompt_tokens"), it.long("completion_tokens"), it.long("total_tokens"))
        }
    }
}
