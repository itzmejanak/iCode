package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantTurnException
import dev.icode.mobile.domain.AssistantEffort
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Direct Ollama API adapter (`/api/tags`, `/api/show`, `/api/chat`) with real NDJSON streaming,
 * full tool-call support while streaming, thinking toggle, and capability discovery.
 */
internal class OllamaProtocol(private val http: EngineHttp) : ProviderAdapter {
    override suspend fun listModels(connection: AssistantConnection): List<ListedModel> {
        val base = baseUrl(connection)
        val hdrs = headers(connection)
        val raw = http.getText(connection.kind.label, "$base/api/tags", hdrs)
        val models = EngineSchema.parseJsonObject(raw)?.get("models") as? JsonArray
            ?: throw AssistantTurnException(EngineFailures.notTheApi(connection))
        return models.mapNotNull { el ->
            val name = (el as? JsonObject)?.str("name")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val info = try {
                val showBody = buildJsonObject { put("model", name) }.toString()
                EngineSchema.parseJsonObject(http.postText(connection.kind.label, "$base/api/show", hdrs, showBody))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            val caps = (info?.get("capabilities") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val contextWindow = (info?.get("model_info") as? JsonObject)?.entries
                ?.firstOrNull { it.key.endsWith(".context_length") }
                ?.value?.let { (it as? JsonPrimitive)?.longOrNull }
            ListedModel(
                id = name,
                contextWindow = contextWindow,
                images = if (caps.isNotEmpty()) "vision" in caps else null,
                supportsTools = if (caps.isNotEmpty()) "tools" in caps else null,
                reasons = if (caps.isNotEmpty()) "thinking" in caps else null,
            )
        }
    }

    override suspend fun send(
        request: EngineRequest,
        onLive: ((reasoning: String, text: String) -> Unit)?,
    ): EngineReply {
        val url = "${baseUrl(request.connection)}/api/chat"
        val hdrs = headers(request.connection)
        val body = buildRequestBody(request).toString()
        val label = request.connection.kind.label
        if (!request.stream) {
            val root = EngineSchema.parseJsonObject(http.postText(label, url, hdrs, body))
                ?: throw SerializationException("Ollama response is not JSON")
            return StreamState().apply { consume(root) }.toReply()
        }
        return EngineHttp.withLiveThrottle(onLive) { notify ->
            val state = StreamState()
            var sawLine = false
            try {
                http.streamNdjson(label, url, hdrs, body) { line ->
                    request.onFrame()
                    sawLine = true
                    val root = EngineSchema.parseJsonObject(line) ?: return@streamNdjson
                    if (state.consume(root)) notify(state.reasoning.toString(), state.text.toString())
                }
            } catch (stopped: AssistantTurnException) {
                throw stopped
            } catch (failed: Exception) {
                if (failed !is kotlinx.coroutines.CancellationException && sawLine) EngineFailures.logStreamBreak(failed)
                throw failed
            }
            if (!state.done) {
                throw IncompleteStreamException("The stream closed before the reply said how it ended")
            }
            state.toReply()
        }
    }

    private fun buildRequestBody(request: EngineRequest): JsonObject {
        val userLimit = request.model.maxOutput?.takeIf { !request.model.known }?.toInt()
        return buildJsonObject {
            put("model", request.model.id)
            put("messages", encodeMessages(request.instructions, request.messages))
            if (request.tools.isNotEmpty()) put("tools", buildTools(request.tools))
            put("stream", request.stream)
            if (request.effort == AssistantEffort.On) put("think", true)
            userLimit?.let { put("options", buildJsonObject { put("num_predict", it) }) }
        }
    }

    private fun encodeMessages(instructions: String, messages: List<EngineMessage>): JsonArray = buildJsonArray {
        add(buildJsonObject { put("role", "system"); put("content", instructions) })
        messages.forEach { msg ->
            when (msg) {
                is EngineMessage.User -> add(encodeUser(msg.parts))
                is EngineMessage.Assistant -> add(buildJsonObject {
                    put("role", "assistant")
                    put("content", msg.text)
                    if (msg.calls.isNotEmpty()) {
                        put("tool_calls", buildJsonArray {
                            msg.calls.forEach { call ->
                                val argsObj = EngineSchema.parseJsonObject(EngineSchema.readable(call.arguments)) ?: JsonObject(emptyMap())
                                add(buildJsonObject {
                                    put("function", buildJsonObject {
                                        put("name", call.name)
                                        put("arguments", argsObj)
                                    })
                                })
                            }
                        })
                    }
                })
                is EngineMessage.ToolResults -> {
                    msg.results.forEach { result ->
                        add(buildJsonObject {
                            put("role", "tool")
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
        val text = parts.filterIsInstance<EnginePart.Text>().joinToString("\n") { it.text }
        put("content", text)
        val images = parts.filterIsInstance<EnginePart.Image>()
        if (images.isNotEmpty()) {
            put("images", buildJsonArray {
                images.forEach { add(JsonPrimitive(Base64.getEncoder().encodeToString(it.bytes))) }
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

    private class StreamState {
        val text = StringBuilder()
        val reasoning = StringBuilder()
        private val calls = mutableListOf<EngineToolCall>()
        private var nextCallId = 0
        private var inputTokens: Long? = null
        private var outputTokens: Long? = null
        private var doneReason: String? = null
        var done = false

        fun consume(root: JsonObject): Boolean {
            root.str("error")?.takeIf(String::isNotBlank)?.let {
                throw AssistantTurnException("The model's provider failed while writing the reply: $it")
            }
            var grew = false
            val message = root["message"] as? JsonObject
            message?.str("thinking")?.takeIf(String::isNotEmpty)?.let { reasoning.append(it); grew = true }
            message?.str("content")?.takeIf(String::isNotEmpty)?.let { text.append(it); grew = true }
            (message?.get("tool_calls") as? JsonArray).orEmpty().forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val fn = obj["function"] as? JsonObject ?: return@forEach
                val name = fn.str("name") ?: return@forEach
                val args = fn["arguments"]?.toString() ?: "{}"
                val callId = obj.str("id")?.takeIf(String::isNotBlank) ?: "ollama-${nextCallId++}"
                calls += EngineToolCall(id = callId, name = name, arguments = EngineSchema.readable(args))
            }
            if ((root["done"] as? JsonPrimitive)?.contentOrNull == "true") {
                done = true
                doneReason = root.str("done_reason")
                inputTokens = root.long("prompt_eval_count") ?: inputTokens
                outputTokens = root.long("eval_count") ?: outputTokens
            }
            return grew
        }

        fun toReply(): EngineReply {
            val usage = if (inputTokens != null || outputTokens != null) EngineUsage(inputTokens, outputTokens) else null
            return EngineReply(text.toString(), reasoning.toString(), calls, usage, doneReason)
        }
    }

    private fun headers(connection: AssistantConnection): Map<String, String> =
        connection.apiKey?.takeIf(String::isNotBlank)?.let { mapOf("Authorization" to "Bearer $it") }.orEmpty()

    private fun baseUrl(connection: AssistantConnection): String =
        (connection.baseUrl ?: connection.kind.defaultBaseUrl ?: "http://127.0.0.1:11434").trimEnd('/')
}
