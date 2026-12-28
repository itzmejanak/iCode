package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantTurnException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Direct OpenAI Responses API adapter (`/v1/responses`) for Responses-only models (`*-codex*`,
 * `*-pro`), supporting real SSE streaming, reasoning summaries, and images inside tool outputs.
 */
internal class OpenAiResponsesProtocol(private val http: EngineHttp) {
    suspend fun send(
        request: EngineRequest,
        onLive: ((reasoning: String, text: String) -> Unit)?,
    ): EngineReply {
        val url = "${(request.connection.baseUrl ?: "https://api.openai.com/v1").trimEnd('/')}/responses"
        val headers = buildMap {
            request.connection.apiKey?.takeIf(String::isNotBlank)?.let { put("Authorization", "Bearer $it") }
        }
        val body = buildRequestBody(request).toString()
        val label = request.connection.kind.label
        if (!request.stream) {
            return parseResponse(EngineSchema.parseJsonObject(http.postText(label, url, headers, body))
                ?: throw SerializationException("Responses API returned non-JSON"))
        }
        return EngineHttp.withLiveThrottle(onLive) { notify ->
            val state = StreamState()
            var sawEvent = false
            try {
                http.streamSse(label, url, headers, body) { event, data ->
                    if (data.isBlank() || data == "[DONE]") return@streamSse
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
            if (state.finishReason == null) {
                throw IncompleteStreamException("The stream closed before the reply said how it ended")
            }
            state.toReply()
        }
    }

    private fun buildRequestBody(request: EngineRequest): JsonObject {
        val userLimit = request.model.maxOutput?.takeIf { !request.model.known }?.toInt()
        return buildJsonObject {
            put("model", request.model.id)
            put("instructions", request.instructions)
            put("input", encodeInput(request.messages))
            if (request.tools.isNotEmpty()) put("tools", buildTools(request.tools))
            if (request.stream) put("stream", true)
            userLimit?.let { put("max_output_tokens", it) }
            request.effort?.let { put("reasoning", buildJsonObject { put("effort", EngineSchema.effortLevel(it)) }) }
        }
    }

    private fun encodeInput(messages: List<EngineMessage>): JsonArray = buildJsonArray {
        messages.forEach { msg ->
            when (msg) {
                is EngineMessage.User -> add(buildJsonObject {
                    put("role", "user")
                    put("content", buildJsonArray {
                        msg.parts.forEach { part ->
                            when (part) {
                                is EnginePart.Text -> add(buildJsonObject { put("type", "input_text"); put("text", part.text) })
                                is EnginePart.Image -> add(buildJsonObject {
                                    put("type", "input_image")
                                    put("image_url", EngineSchema.dataUrl(part.mimeType, part.bytes))
                                })
                                is EnginePart.Document -> add(buildJsonObject {
                                    put("type", "input_file")
                                    put("filename", part.name)
                                    put("file_data", EngineSchema.dataUrl(part.mimeType, part.bytes))
                                })
                            }
                        }
                    })
                })
                is EngineMessage.Assistant -> {
                    if (msg.text.isNotEmpty()) {
                        add(buildJsonObject {
                            put("role", "assistant")
                            put("content", buildJsonArray {
                                add(buildJsonObject { put("type", "output_text"); put("text", msg.text) })
                            })
                        })
                    }
                    msg.calls.forEach { call ->
                        add(buildJsonObject {
                            put("type", "function_call")
                            call.id?.let { put("call_id", it) }
                            put("name", call.name)
                            put("arguments", EngineSchema.readable(call.arguments))
                        })
                    }
                }
                is EngineMessage.ToolResults -> {
                    msg.results.forEachIndexed { index, result ->
                        val attachScreen = msg.screen != null && index == msg.results.lastIndex
                        add(buildJsonObject {
                            put("type", "function_call_output")
                            put("call_id", result.callId)
                            if (attachScreen && msg.screen != null) {
                                put("output", buildJsonArray {
                                    add(buildJsonObject { put("type", "input_text"); put("text", result.output) })
                                    add(buildJsonObject {
                                        put("type", "input_image")
                                        put("image_url", EngineSchema.dataUrl(msg.screen.mimeType, msg.screen.bytes))
                                    })
                                })
                            } else {
                                put("output", result.output)
                            }
                        })
                    }
                }
            }
        }
    }

    private fun buildTools(tools: List<AssistantTool>): JsonArray = buildJsonArray {
        tools.forEach { tool ->
            add(buildJsonObject {
                put("type", "function")
                put("name", tool.name)
                put("description", tool.description)
                put("parameters", EngineSchema.schemaOf(tool.parameters))
            })
        }
    }

    private fun parseResponse(root: JsonObject): EngineReply {
        (root["error"] as? JsonObject)?.str("message")?.let {
            throw AssistantTurnException("The provider refused the request: $it")
        }
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val calls = mutableListOf<EngineToolCall>()
        (root["output"] as? JsonArray).orEmpty().forEach { el ->
            val item = el as? JsonObject ?: return@forEach
            when (item.str("type")) {
                "message" -> (item["content"] as? JsonArray).orEmpty().forEach { c ->
                    val part = c as? JsonObject ?: return@forEach
                    if (part.str("type") == "output_text") text.append(part.str("text").orEmpty())
                    if (part.str("type") == "refusal") text.append(part.str("refusal").orEmpty())
                }
                "reasoning" -> (item["summary"] as? JsonArray).orEmpty().forEach { s ->
                    val part = s as? JsonObject ?: return@forEach
                    reasoning.append(part.str("text").orEmpty())
                }
                "function_call" -> {
                    val name = item.str("name") ?: return@forEach
                    calls += EngineToolCall(
                        id = item.str("call_id") ?: item.str("id"),
                        name = name,
                        arguments = EngineSchema.readable(item.str("arguments").orEmpty()),
                    )
                }
            }
        }
        val status = root.str("status")
        val incompleteReason = (root["incomplete_details"] as? JsonObject)?.str("reason")
        val finishReason = when (status) {
            "incomplete" -> incompleteReason ?: "length"
            "failed" -> throw AssistantTurnException(EngineFailures.PROVIDER_FAILED)
            else -> if (calls.isNotEmpty()) "tool_calls" else "stop"
        }
        return EngineReply(text.toString(), reasoning.toString(), calls, parseUsage(root["usage"] as? JsonObject), finishReason)
    }

    private class StreamState {
        val text = StringBuilder()
        val reasoning = StringBuilder()
        private val calls = linkedMapOf<String, CallBuffer>()
        private var usage: EngineUsage? = null
        var finishReason: String? = null

        fun consume(type: String, root: JsonObject): Boolean = when (type) {
            "response.output_text.delta", "response.refusal.delta" -> append(text, root.str("delta"))
            "response.refusal.done" -> if (text.isEmpty()) append(text, root.str("refusal")) else false
            "response.reasoning_summary_text.delta", "response.reasoning_text.delta" -> append(reasoning, root.str("delta"))
            "response.output_item.added" -> {
                val item = root["item"] as? JsonObject
                if (item?.str("type") == "function_call") {
                    val key = item.str("id") ?: item.str("call_id") ?: return false
                    val buf = calls.getOrPut(key) { CallBuffer() }
                    buf.callId = item.str("call_id") ?: buf.callId
                    buf.name = item.str("name") ?: buf.name
                }
                false
            }
            "response.function_call_arguments.delta" -> {
                val key = root.str("item_id") ?: return false
                calls.getOrPut(key) { CallBuffer() }.args += root.str("delta").orEmpty()
                false
            }
            "response.function_call_arguments.done" -> {
                val key = root.str("item_id") ?: return false
                root.str("arguments")?.let { calls.getOrPut(key) { CallBuffer() }.args = it }
                false
            }
            "response.output_item.done" -> {
                val item = root["item"] as? JsonObject
                if (item?.str("type") == "function_call") {
                    val key = item.str("id") ?: item.str("call_id") ?: return false
                    val buf = calls.getOrPut(key) { CallBuffer() }
                    buf.callId = item.str("call_id") ?: buf.callId
                    buf.name = item.str("name") ?: buf.name
                    item.str("arguments")?.let { buf.args = it }
                }
                false
            }
            "response.completed" -> {
                val resp = root["response"] as? JsonObject
                usage = parseUsage(resp?.get("usage") as? JsonObject)
                finishReason = if (calls.isNotEmpty()) "tool_calls" else "stop"
                false
            }
            "response.incomplete" -> {
                val resp = root["response"] as? JsonObject
                usage = parseUsage(resp?.get("usage") as? JsonObject)
                finishReason = (resp?.get("incomplete_details") as? JsonObject)?.str("reason") ?: "length"
                false
            }
            "response.failed", "error" -> {
                val msg = ((root["response"] as? JsonObject)?.get("error") as? JsonObject)?.str("message")
                    ?: (root["error"] as? JsonObject)?.str("message")
                    ?: root.str("message")
                throw AssistantTurnException(msg?.let { "The model's provider failed while writing the reply: $it" } ?: EngineFailures.PROVIDER_FAILED)
            }
            else -> false
        }

        fun toReply(): EngineReply = EngineReply(
            text = text.toString(),
            reasoning = reasoning.toString(),
            calls = calls.values.mapNotNull { b ->
                if (b.name.isBlank()) null else EngineToolCall(b.callId, b.name, EngineSchema.readable(b.args))
            },
            usage = usage,
            finishReason = finishReason,
        )

        private fun append(target: StringBuilder, delta: String?): Boolean {
            if (delta.isNullOrEmpty()) return false
            target.append(delta)
            return true
        }

        private class CallBuffer(var callId: String? = null, var name: String = "", var args: String = "")
    }

    private companion object {
        fun parseUsage(obj: JsonObject?): EngineUsage? = obj?.let {
            EngineUsage(it.long("input_tokens"), it.long("output_tokens"), it.long("total_tokens"))
        }
    }
}
