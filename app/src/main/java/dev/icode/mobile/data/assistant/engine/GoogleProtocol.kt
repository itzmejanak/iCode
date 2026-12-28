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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Direct Google Gemini v1beta adapter: key in `x-goog-api-key` header (never URL query params),
 * real SSE streaming, thought/thoughtSignature preservation across tool calls, and Gemini schemas.
 */
internal class GoogleProtocol(private val http: EngineHttp) : ProviderAdapter {
    override suspend fun listModels(connection: AssistantConnection): List<ListedModel> {
        val raw = http.getText(connection.kind.label, "${baseUrl(connection)}/v1beta/models", headers(connection))
        val models = EngineSchema.parseJsonObject(raw)?.get("models") as? JsonArray
            ?: throw AssistantTurnException(EngineFailures.notTheApi(connection))
        return models.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val methods = (obj["supportedGenerationMethods"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            if ("generateContent" !in methods) return@mapNotNull null
            val name = obj.str("name")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            ListedModel(id = name, contextWindow = obj.long("inputTokenLimit")?.takeIf { it > 0L })
        }
    }

    override suspend fun send(
        request: EngineRequest,
        onLive: ((reasoning: String, text: String) -> Unit)?,
    ): EngineReply {
        val base = baseUrl(request.connection)
        val hdrs = headers(request.connection)
        val body = buildRequestBody(request).toString()
        val label = request.connection.kind.label
        val model = modelName(request.model.id)
        if (!request.stream) {
            val url = "$base/v1beta/models/$model:generateContent"
            val root = EngineSchema.parseJsonObject(http.postText(label, url, hdrs, body))
                ?: throw SerializationException("Gemini response is not JSON")
            return parseState().apply { consume(root) }.toReply()
        }
        val url = "$base/v1beta/models/$model:streamGenerateContent?alt=sse"
        return EngineHttp.withLiveThrottle(onLive) { notify ->
            val state = parseState()
            var sawEvent = false
            try {
                http.streamSse(label, url, hdrs, body) { _, data ->
                    if (data.isBlank() || data == "[DONE]") return@streamSse
                    request.onFrame()
                    sawEvent = true
                    val root = EngineSchema.parseJsonObject(data) ?: return@streamSse
                    if (state.consume(root)) notify(state.reasoning.toString(), state.text.toString())
                }
            } catch (stopped: AssistantTurnException) {
                throw stopped
            } catch (failed: Exception) {
                if (failed !is kotlinx.coroutines.CancellationException && sawEvent) EngineFailures.logStreamBreak(failed)
                throw failed
            }
            if (state.finishReason == null) {
                throw IncompleteStreamException("The stream closed before the reply said how it ended")
            }
            state.toReply()
        }
    }

    private fun buildRequestBody(request: EngineRequest): JsonObject {
        val userLimit = request.model.maxOutput?.takeIf { !request.model.known }?.toInt()
        return buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray { add(buildJsonObject { put("text", request.instructions) }) })
            })
            put("contents", encodeContents(request.messages))
            if (request.tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    add(buildJsonObject { put("functionDeclarations", buildTools(request.tools)) })
                })
            }
            if (userLimit != null || request.effort != null) {
                put("generationConfig", buildJsonObject {
                    userLimit?.let { put("maxOutputTokens", it) }
                    request.effort?.let { put("thinkingConfig", thinkingConfig(it, modelName(request.model.id))) }
                })
            }
        }
    }

    private fun thinkingConfig(effort: AssistantEffort, modelId: String): JsonObject = buildJsonObject {
        put("includeThoughts", true)
        if (ProviderCatalogue.usesThinkingBudget(modelId)) {
            val budget = when (effort) {
                AssistantEffort.Minimal, AssistantEffort.Low -> 1_024
                AssistantEffort.Medium -> 8_192
                else -> 24_576
            }
            put("thinkingBudget", budget)
        } else {
            put("thinkingLevel", if (effort == AssistantEffort.Low || effort == AssistantEffort.Minimal) "LOW" else "HIGH")
        }
    }

    private fun encodeContents(messages: List<EngineMessage>): JsonArray = buildJsonArray {
        val emittedCallIds = mutableSetOf<String>()
        messages.forEach { msg ->
            when (msg) {
                is EngineMessage.User -> add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray { msg.parts.forEach { add(encodePart(it)) } })
                })
                is EngineMessage.Assistant -> add(buildJsonObject {
                    put("role", "model")
                    val parts = msg.rawParts?.also { raw ->
                        raw.forEach { part ->
                            ((part as? JsonObject)?.get("functionCall") as? JsonObject)?.str("id")
                                ?.takeIf(String::isNotBlank)?.let(emittedCallIds::add)
                        }
                    } ?: buildList<JsonElement> {
                        if (msg.text.isNotEmpty()) add(buildJsonObject { put("text", msg.text) })
                        msg.calls.forEach { call ->
                            val argsObj = EngineSchema.parseJsonObject(EngineSchema.readable(call.arguments)) ?: JsonObject(emptyMap())
                            add(buildJsonObject {
                                put("functionCall", buildJsonObject {
                                    call.id?.takeIf(String::isNotBlank)?.let {
                                        emittedCallIds += it
                                        put("id", it)
                                    }
                                    put("name", call.name)
                                    put("args", argsObj)
                                })
                                call.thoughtSignature?.let { put("thoughtSignature", it) }
                            })
                        }
                    }
                    put("parts", JsonArray(parts))
                })
                is EngineMessage.ToolResults -> add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        msg.results.forEach { result ->
                            val key = if (result.failed) "error" else "result"
                            add(buildJsonObject {
                                put("functionResponse", buildJsonObject {
                                    if (result.callId.isNotBlank() && result.callId in emittedCallIds) put("id", result.callId)
                                    put("name", result.tool)
                                    put("response", buildJsonObject { put(key, result.output) })
                                })
                            })
                        }
                        msg.screen?.let { add(encodePart(it)) }
                    })
                })
            }
        }
    }

    private fun encodePart(part: EnginePart): JsonObject = when (part) {
        is EnginePart.Text -> buildJsonObject { put("text", part.text) }
        is EnginePart.Image -> inlineData(part.mimeType, part.bytes)
        is EnginePart.Document -> inlineData(part.mimeType, part.bytes)
    }

    private fun inlineData(mime: String, bytes: ByteArray): JsonObject = buildJsonObject {
        put("inlineData", buildJsonObject {
            put("mimeType", mime)
            put("data", Base64.getEncoder().encodeToString(bytes))
        })
    }

    private fun buildTools(tools: List<AssistantTool>): JsonArray = buildJsonArray {
        tools.forEach { tool ->
            add(buildJsonObject {
                put("name", tool.name)
                put("description", tool.description)
                put("parameters", EngineSchema.geminiSchemaOf(tool.parameters))
            })
        }
    }

    private fun parseState() = StreamState()

    private class StreamState {
        val text = StringBuilder()
        val reasoning = StringBuilder()
        private val calls = mutableListOf<EngineToolCall>()
        private val rawParts = mutableListOf<JsonElement>()
        private var usage: EngineUsage? = null
        var finishReason: String? = null

        fun consume(root: JsonObject): Boolean {
            (root["error"] as? JsonObject)?.str("message")?.let {
                throw AssistantTurnException("The model's provider failed while writing the reply: $it")
            }
            (root["usageMetadata"] as? JsonObject)?.let { u ->
                val input = u.long("promptTokenCount")
                val candidates = u.long("candidatesTokenCount")
                val thoughts = u.long("thoughtsTokenCount") ?: 0L
                val total = u.long("totalTokenCount")
                val out = candidates?.let { it + thoughts }
                usage = EngineUsage(input, out, total)
            }
            (root["promptFeedback"] as? JsonObject)?.let { feedback ->
                val reason = feedback.str("blockReason")?.takeIf { it.isNotBlank() && !it.equals("BLOCK_REASON_UNSPECIFIED", ignoreCase = true) }
                if (reason != null) {
                    val detail = feedback.str("blockReasonMessage")?.trim()?.take(300)?.ifEmpty { null }
                    if (detail != null) throw AssistantTurnException("${EngineFailures.FILTERED}: $detail")
                    finishReason = if (EngineFailures.filteredReason(reason)) reason else "content_filter"
                }
            }
            var grew = false
            val candidate = (root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return false
            candidate.str("finishReason")?.let { finishReason = it }
            val parts = (candidate["content"] as? JsonObject)?.get("parts") as? JsonArray ?: return false
            parts.forEach { el ->
                val part = el as? JsonObject ?: return@forEach
                rawParts += part
                val isThought = part.bool("thought") == true
                part.str("text")?.let { piece ->
                    if (isThought) reasoning.append(piece) else text.append(piece)
                    if (piece.isNotEmpty()) grew = true
                }
                (part["functionCall"] as? JsonObject)?.let { fc ->
                    val name = fc.str("name") ?: return@forEach
                    val args = fc["args"]?.toString() ?: "{}"
                    calls += EngineToolCall(fc.str("id"), name, EngineSchema.readable(args), part.str("thoughtSignature"))
                }
            }
            return grew
        }

        fun toReply(): EngineReply = EngineReply(
            text = text.toString(),
            reasoning = reasoning.toString(),
            calls = calls,
            usage = usage,
            finishReason = finishReason,
            rawParts = rawParts.takeIf { it.isNotEmpty() },
        )
    }

    private fun headers(connection: AssistantConnection): Map<String, String> {
        val key = connection.apiKey?.takeIf(String::isNotBlank)
            ?: throw AssistantTurnException("Enter the API key in Assistant settings")
        return mapOf("x-goog-api-key" to key)
    }

    private fun modelName(id: String): String = id.removePrefix("models/")

    private fun baseUrl(connection: AssistantConnection): String =
        (connection.baseUrl ?: "https://generativelanguage.googleapis.com").trimEnd('/')
}
