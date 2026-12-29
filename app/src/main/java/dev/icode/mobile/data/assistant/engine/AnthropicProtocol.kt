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
            val able = el["capabilities"] as? JsonObject
            ListedModel(
                id = id,
                contextWindow = el.long("max_input_tokens"),
                maxOutput = el.long("max_tokens"),
                images = (able?.get("image_input") as? JsonObject)?.bool("supported"),
                reasons = (able?.get("thinking") as? JsonObject)?.bool("supported"),
            )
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
            return AnthropicReplies.whole(EngineSchema.parseJsonObject(http.postText(label, url, hdrs, body))
                ?: throw SerializationException("Anthropic response is not JSON"))
        }
        return EngineHttp.withLiveThrottle(onLive) { notify ->
            val state = AnthropicStream()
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
        val budgeted = ProviderCatalogue.claudeTakesBudget(request.model.id)
        // A model that decides itself how long to think counts that as output: it needs the room.
        val output = (request.model.maxOutput ?: if (budgeted) DEFAULT_OUTPUT else OUTPUT_CAP).coerceAtMost(OUTPUT_CAP).toInt()
        // Only a turn with tools asks again with the same start: keeping one that is asked once costs more than it saves.
        val cached = request.tools.isNotEmpty()
        return buildJsonObject {
            put("model", request.model.id)
            put("max_tokens", output)
            if (request.instructions.isNotBlank()) put("system", buildJsonArray { add(text(request.instructions).keptIf(cached)) })
            put("messages", encodeMessages(request.messages, budgeted, cached))
            if (request.tools.isNotEmpty()) put("tools", buildTools(request.tools))
            if (request.stream) put("stream", true)
            if (budgeted) {
                budget(request.effort, room = output - ANSWER_ROOM)?.let {
                    put("thinking", buildJsonObject { put("type", "enabled"); put("budget_tokens", it) })
                }
            } else {
                effort(request.effort)?.let {
                    put("thinking", buildJsonObject { put("type", "adaptive"); put("display", "summarized") })
                    put("output_config", buildJsonObject { put("effort", it) })
                }
            }
        }
    }

    private fun budget(effort: AssistantEffort?, room: Int): Int? = when (effort) {
        AssistantEffort.Low -> 4_000
        AssistantEffort.Medium -> 12_000
        AssistantEffort.High -> 24_000
        AssistantEffort.Max -> room
        else -> null
    }?.coerceAtMost(room)?.takeIf { it >= MIN_THINKING_BUDGET }

    private fun effort(effort: AssistantEffort?): String? = when (effort) {
        AssistantEffort.Low -> "low"
        AssistantEffort.Medium -> "medium"
        AssistantEffort.High -> "high"
        AssistantEffort.Max -> "max"
        else -> null
    }

    private fun encodeMessages(messages: List<EngineMessage>, budgeted: Boolean, cached: Boolean): JsonArray {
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
                    // Claude refuses reasoning whose earlier messages changed, all but the budgeted models, which need it back.
                    val raw = if (msg.outdated && !budgeted) msg.rawParts?.filterNot(::isReasoning) else msg.rawParts
                    val blocks = raw ?: buildList<JsonElement> {
                        if (msg.text.isNotEmpty()) add(text(msg.text))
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
        // The next step repeats everything up to here: Claude keeps it, and reads only what is new.
        merged.lastOrNull()?.takeIf { it.first == "user" }?.second?.let { last -> last[last.lastIndex] = (last.last() as JsonObject).keptIf(cached) }
        return buildJsonArray {
            merged.forEach { (role, content) ->
                add(buildJsonObject { put("role", role); put("content", JsonArray(content)) })
            }
        }
    }

    private fun isReasoning(block: JsonElement): Boolean = (block as? JsonObject)?.str("type") in REASONING

    private fun text(text: String): JsonObject = buildJsonObject { put("type", "text"); put("text", text) }

    /** This block, with all before it, kept by Claude for the next request when [kept]. */
    private fun JsonObject.keptIf(kept: Boolean): JsonObject = if (kept) JsonObject(this + ("cache_control" to CACHE)) else this

    private fun encodePart(part: EnginePart): JsonObject = when (part) {
        is EnginePart.Text -> text(part.text)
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
        val REASONING = setOf("thinking", "redacted_thinking")

        /** Five minutes, begun again by each use: longer than a step of a turn takes. */
        val CACHE = buildJsonObject { put("type", "ephemeral") }
    }
}
