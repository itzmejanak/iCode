package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.CodingAgentKind
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Native OpenCode v2 driver speaking the shared `opencode serve` daemon proxied at `/api/opencode/x/`.
 */
internal class OpenCodeDriver(private val client: AgentdClient) : AgentSessionDriver {
    override val kind: CodingAgentKind = CodingAgentKind.OpenCode

    override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String): List<AgentModelOption> {
        val raw = client.getJson(endpoint, "/api/opencode/x/model")
        val data = raw.arr("data") ?: return emptyList()
        return data.mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val provider = obj.str("providerID") ?: obj.str("provider").orEmpty()
            val modelId = obj.str("modelID") ?: obj.str("id") ?: return@mapNotNull null
            val fullId = if (provider.isNotBlank() && !modelId.contains('/')) "$provider/$modelId" else modelId
            val variants = obj.arr("variants")?.mapNotNull { it.asObj()?.str("id") ?: (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty()
            val caps = obj.obj("capabilities")
            AgentModelOption(
                id = fullId,
                name = obj.str("name") ?: modelId,
                provider = provider,
                variants = variants,
                images = caps?.bool("image") ?: caps?.bool("images") ?: true,
                reasoning = caps?.bool("reasoning") == true || variants.isNotEmpty(),
                contextWindow = obj.obj("limit")?.long("context") ?: obj.long("contextWindow"),
            )
        }
    }

    override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?): String {
        if (!existingId.isNullOrBlank()) return existingId
        val sessionId = UUID.randomUUID().toString()
        val body = buildJsonObject {
            put("id", sessionId)
            put("location", buildJsonObject { put("directory", cwd) })
        }
        client.postJson(endpoint, "/api/opencode/x/session", body)
        return sessionId
    }

    override suspend fun runTurn(
        endpoint: AgentdEndpoint,
        sessionId: String,
        cwd: String,
        prompt: String,
        modelId: String?,
        attachments: List<AssistantAttachment>,
        listener: AgentTurnListener,
    ) {
        if (!modelId.isNullOrBlank()) {
            modelRefJson(modelId)?.let { ref ->
                runCatching {
                    client.postJson(endpoint, "/api/opencode/x/session/$sessionId/model", buildJsonObject { put("model", ref) })
                }
            }
        }
        val textParts = LinkedHashMap<String, StringBuilder>()
        val reasoningParts = LinkedHashMap<String, StringBuilder>()
        val toolNames = HashMap<String, String>()
        var done = false
        var failedMessage: String? = null

        coroutineScope {
            val streamJob = launch {
                client.collectSse(endpoint, "/api/opencode/x/event") { eventName, data ->
                    if (done) return@collectSse
                    val envelope = runCatching { AgentdJson.parseObject(data) }.getOrNull() ?: return@collectSse
                    val type = envelope.str("type") ?: eventName ?: return@collectSse
                    val payload = envelope.obj("properties") ?: envelope.obj("data") ?: envelope
                    val targetSession = payload.str("sessionID") ?: payload.str("session_id")
                    if (targetSession != null && targetSession != sessionId) return@collectSse

                    when {
                        type == "session.text.delta" -> {
                            val key = (payload.long("ordinal") ?: 0L).toString()
                            textParts.getOrPut(key) { StringBuilder() }.append(payload.str("delta").orEmpty())
                            listener.onTextDelta(joinParts(textParts))
                        }
                        type == "session.text.ended" -> {
                            val key = (payload.long("ordinal") ?: 0L).toString()
                            payload.str("text")?.let { textParts[key] = StringBuilder(it) }
                            listener.onTextDelta(joinParts(textParts))
                        }
                        type == "session.reasoning.delta" -> {
                            val key = (payload.long("ordinal") ?: 0L).toString()
                            reasoningParts.getOrPut(key) { StringBuilder() }.append(payload.str("delta").orEmpty())
                            listener.onReasoningDelta(joinParts(reasoningParts))
                        }
                        type == "session.tool.input.started" || type == "session.tool.called" -> {
                            val id = payload.str("id") ?: return@collectSse
                            val name = payload.str("name") ?: toolNames[id] ?: "tool"
                            toolNames[id] = name
                            val input = payload.obj("input")?.toString().orEmpty()
                            listener.onStep("Running $name")
                            listener.onToolCall(externalToolCall(id = id, tool = name, arguments = input, summary = name))
                        }
                        type == "session.tool.success" -> {
                            val id = payload.str("id") ?: return@collectSse
                            val name = payload.str("name") ?: toolNames[id] ?: "tool"
                            val out = contentText(payload.arr("content"))
                            listener.onToolResult(AssistantResult(callId = id, tool = name, output = out, failed = false))
                        }
                        type == "session.tool.failed" -> {
                            val id = payload.str("id") ?: return@collectSse
                            val name = payload.str("name") ?: toolNames[id] ?: "tool"
                            val out = payload.obj("error")?.str("message") ?: contentText(payload.arr("content"))
                            listener.onToolResult(AssistantResult(callId = id, tool = name, output = out, failed = true))
                        }
                        type == "permission.asked" || type == "permission.updated" -> {
                            val reqId = payload.str("id") ?: return@collectSse
                            listener.onApprovalNeeded(
                                AgentPendingAction(
                                    id = reqId,
                                    agent = kind,
                                    chatId = sessionId,
                                    kind = "approval",
                                    title = payload.str("title") ?: "Permission needed",
                                    detail = payload.str("description") ?: payload.str("pattern").orEmpty(),
                                ),
                            )
                        }
                        type == "session.execution.failed" -> {
                            failedMessage = payload.obj("error")?.str("message") ?: "OpenCode turn failed"
                            done = true
                        }
                        type == "session.execution.succeeded" || type == "session.execution.interrupted" || type == "session.idle" -> {
                            done = true
                        }
                    }
                    if (done) throw TurnFinishedSignal()
                }
            }

            try {
                val files = buildJsonArray {
                    attachments.forEach { file ->
                        val b64 = AgentAttachmentEncoder.readBase64Image(file) ?: return@forEach
                        add(buildJsonObject {
                            put("uri", "data:${file.mimeType};base64,$b64")
                            put("name", file.name)
                            put("source", buildJsonObject { put("type", "inline") })
                        })
                    }
                }
                val promptBody = buildJsonObject {
                    put("id", UUID.randomUUID().toString())
                    put("text", prompt.ifBlank { "See the attached file." })
                    if (files.isNotEmpty()) put("files", files)
                }
                client.postJson(endpoint, "/api/opencode/x/session/$sessionId/prompt", promptBody)
                streamJob.join()
            } catch (_: TurnFinishedSignal) {
                streamJob.cancel()
            } catch (cancelled: CancellationException) {
                streamJob.cancel()
                throw cancelled
            } catch (failed: Throwable) {
                streamJob.cancel()
                listener.onError(failed.message ?: "OpenCode turn failed")
                return@coroutineScope
            }
        }

        val err = failedMessage
        if (err != null) listener.onError(err)
        else listener.onComplete(joinParts(textParts), joinParts(reasoningParts))
    }

    override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) {
        runCatching { client.postJson(endpoint, "/api/opencode/x/session/$sessionId/interrupt") }
    }

    override suspend fun listRunningCommands(endpoint: AgentdEndpoint, sessionId: String): List<AgentRunningCommand> {
        val raw = runCatching { client.getJson(endpoint, "/api/opencode/commands?session_id=$sessionId") }.getOrNull() ?: return emptyList()
        val list = raw.arr("commands") ?: return emptyList()
        return list.mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            AgentRunningCommand(id = id, command = obj.str("command") ?: obj.str("title").orEmpty(), startedAt = obj.long("started_at") ?: 0L)
        }
    }

    override suspend fun fetchToolDetail(endpoint: AgentdEndpoint, sessionId: String, callId: String): String? =
        runCatching { client.getJson(endpoint, "/api/opencode/x/session/$sessionId/message?limit=40&order=desc").toString() }.getOrNull()

    private fun joinParts(parts: Map<String, StringBuilder>): String =
        parts.values.joinToString("\n\n") { it.toString() }.trim()

    private fun contentText(content: JsonArray?): String =
        content?.mapNotNull { it.asObj()?.str("text") }?.joinToString("\n").orEmpty()

    private fun modelRefJson(modelId: String): JsonObject? {
        val slash = modelId.indexOf('/')
        if (slash <= 0 || slash == modelId.lastIndex) return null
        return buildJsonObject {
            put("providerID", modelId.substring(0, slash))
            put("modelID", modelId.substring(slash + 1))
        }
    }

    private class TurnFinishedSignal : CancellationException("turn finished")
}
