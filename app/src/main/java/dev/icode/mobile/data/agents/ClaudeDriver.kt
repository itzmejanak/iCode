package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.CodingAgentKind
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Native Claude Code driver speaking `stream-json` NDJSON over `/api/claude/session` WebSocket.
 */
internal class ClaudeDriver(private val client: AgentdClient) : AgentSessionDriver {
    override val kind: CodingAgentKind = CodingAgentKind.Claude

    override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String): List<AgentModelOption> {
        val raw = client.getJson(endpoint, "/api/claude/info")
        val models = raw.obj("response")?.arr("models") ?: raw.arr("models") ?: return emptyList()
        return models.mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val id = obj.str("value") ?: obj.str("id") ?: return@mapNotNull null
            val efforts = obj.arr("supportedEffortLevels")?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty()
            AgentModelOption(
                id = id,
                name = obj.str("displayName") ?: obj.str("name") ?: id,
                provider = "anthropic",
                variants = efforts,
                images = true,
                reasoning = efforts.isNotEmpty(),
                contextWindow = obj.long("contextWindow"),
            )
        }
    }

    override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?): String =
        existingId?.takeIf { UUID_RE.matches(it) } ?: UUID.randomUUID().toString()

    override suspend fun runTurn(
        endpoint: AgentdEndpoint,
        sessionId: String,
        cwd: String,
        prompt: String,
        modelId: String?,
        attachments: List<AssistantAttachment>,
        listener: AgentTurnListener,
    ) {
        val outgoing = MutableSharedFlow<String>(replay = 8, extraBufferCapacity = 8)
        val finished = CompletableDeferred<String?>()
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val toolNames = HashMap<String, String>()

        val query = buildString {
            append("/api/claude/session?id=").append(AgentdJson.encodeQuery(sessionId))
            append("&preview=1&cwd=").append(AgentdJson.encodeQuery(cwd))
            if (!modelId.isNullOrBlank()) append("&model=").append(AgentdJson.encodeQuery(modelId))
        }

        coroutineScope {
            val wsJob = launch {
                try {
                    client.collectWebSocket(
                        endpoint = endpoint,
                        path = query,
                        outgoing = outgoing,
                        onText = { frame ->
                            val msg = runCatching { AgentdJson.parseObject(frame) }.getOrNull() ?: return@collectWebSocket
                            when (msg.str("type")) {
                                "state" -> {
                                    if (msg.str("event") == "attached") {
                                        outgoing.tryEmit(buildPromptFrame(prompt, attachments))
                                    }
                                }
                                "stream_event" -> {
                                    val event = msg.obj("event") ?: return@collectWebSocket
                                    if (event.str("type") == "content_block_delta") {
                                        val delta = event.obj("delta") ?: return@collectWebSocket
                                        when (delta.str("type")) {
                                            "text_delta" -> {
                                                text.append(delta.str("text").orEmpty())
                                                listener.onTextDelta(text.toString())
                                            }
                                            "thinking_delta" -> {
                                                reasoning.append(delta.str("thinking").orEmpty())
                                                listener.onReasoningDelta(reasoning.toString())
                                            }
                                        }
                                    }
                                }
                                "assistant" -> {
                                    val content = msg.obj("message")?.arr("content") ?: return@collectWebSocket
                                    content.forEach { blockEl ->
                                        val block = blockEl.asObj() ?: return@forEach
                                        if (block.str("type") == "tool_use") {
                                            val id = block.str("id") ?: return@forEach
                                            val name = block.str("name") ?: "tool"
                                            toolNames[id] = name
                                            listener.onStep("Running $name")
                                            listener.onToolCall(externalToolCall(id, name, block.obj("input")?.toString().orEmpty(), name))
                                        }
                                    }
                                }
                                "user" -> {
                                    val content = msg.obj("message")?.arr("content") ?: return@collectWebSocket
                                    content.forEach { blockEl ->
                                        val block = blockEl.asObj() ?: return@forEach
                                        if (block.str("type") == "tool_result") {
                                            val id = block.str("tool_use_id") ?: return@forEach
                                            val name = toolNames[id] ?: "tool"
                                            val out = resultText(block)
                                            listener.onToolResult(AssistantResult(id, name, out, failed = block.bool("is_error") == true))
                                        }
                                    }
                                }
                                "control_request" -> {
                                    val req = msg.obj("request") ?: return@collectWebSocket
                                    val id = msg.str("request_id") ?: req.str("tool_use_id") ?: return@collectWebSocket
                                    val tool = req.str("tool_name") ?: "permission"
                                    listener.onApprovalNeeded(
                                        AgentPendingAction(
                                            id = id,
                                            agent = kind,
                                            chatId = sessionId,
                                            kind = "approval",
                                            title = "Allow $tool?",
                                            detail = req.obj("input")?.toString().orEmpty(),
                                        ),
                                    )
                                }
                                "result" -> {
                                    val isErr = msg.bool("is_error") == true
                                    finished.complete(if (isErr) msg.str("result") ?: "Claude turn failed" else null)
                                }
                                "error" -> finished.complete(msg.str("error") ?: "Claude session error")
                            }
                        },
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Throwable) {
                    if (!finished.isCompleted) finished.complete(failed.message ?: "Claude stream failed")
                }
            }

            val err = try {
                finished.await()
            } finally {
                wsJob.cancel()
            }
            if (err != null) listener.onError(err)
            else listener.onComplete(text.toString(), reasoning.toString())
        }
    }

    override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) {
        runCatching { client.postJson(endpoint, "/api/claude/sessions/$sessionId/kill") }
    }

    override suspend fun fetchToolDetail(endpoint: AgentdEndpoint, sessionId: String, callId: String): String? {
        val encoded = AgentdJson.encodeQuery(callId)
        return runCatching {
            client.getJson(endpoint, "/api/claude/sessions/$sessionId/tool-result?media=refs&tool_use_id=$encoded").obj("entry")?.toString()
        }.getOrNull()
    }

    private fun buildPromptFrame(prompt: String, attachments: List<AssistantAttachment>): String {
        val content = buildJsonArray {
            attachments.forEach { file ->
                val b64 = AgentAttachmentEncoder.readBase64Image(file) ?: return@forEach
                add(buildJsonObject {
                    put("type", "image")
                    put("source", buildJsonObject {
                        put("type", "base64")
                        put("media_type", file.mimeType)
                        put("data", b64)
                    })
                })
            }
            if (prompt.isNotBlank() || attachments.isEmpty()) {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", prompt.ifBlank { "See the attached file." })
                })
            }
        }
        return buildJsonObject {
            put("type", "user")
            put("uuid", UUID.randomUUID().toString())
            put("message", buildJsonObject {
                put("role", "user")
                put("content", content)
            })
        }.toString()
    }

    private fun resultText(block: JsonObject): String {
        val direct = block.str("content")
        if (direct != null) return direct
        val arr: JsonArray = block.arr("content") ?: return ""
        return arr.mapNotNull { it.asObj()?.str("text") }.joinToString("\n")
    }

    companion object {
        private val UUID_RE = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }
}
