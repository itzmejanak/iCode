package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.CodingAgentKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Native Codex `app-server` driver speaking JSON-RPC over `/api/codex/rpc` and sequenced events
 * over `/api/codex/ws`.
 */
internal class CodexDriver(private val client: AgentdClient) : AgentSessionDriver {
    override val kind: CodingAgentKind = CodingAgentKind.Codex
    @Volatile private var lastSeq: Long = 0L

    override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String): List<AgentModelOption> {
        val res = rpc(endpoint, "model/list", buildJsonObject { put("limit", 100) })
        val items = res.obj("result")?.arr("data") ?: res.arr("data") ?: return emptyList()
        return items.mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val id = obj.str("model") ?: obj.str("id") ?: return@mapNotNull null
            val efforts = obj.arr("supportedReasoningEfforts")?.mapNotNull { e ->
                e.asObj()?.str("reasoningEffort") ?: e.asObj()?.str("effort")
            }.orEmpty()
            AgentModelOption(
                id = id,
                name = obj.str("displayName") ?: obj.str("name") ?: id,
                provider = "codex",
                variants = efforts,
                images = true,
                reasoning = efforts.isNotEmpty(),
                contextWindow = obj.long("contextWindow"),
            )
        }
    }

    override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?): String {
        if (!existingId.isNullOrBlank()) return existingId
        val res = rpc(endpoint, "thread/start", buildJsonObject { put("cwd", cwd) })
        val threadId = res.obj("result")?.obj("thread")?.str("id")
            ?: res.obj("result")?.str("threadId")
            ?: error("Codex thread/start did not return a thread id")
        return threadId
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
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val finished = CompletableDeferred<String?>()
        val connected = CompletableDeferred<Unit>()

        coroutineScope {
            val wsJob = launch {
                try {
                    client.collectWebSocket(
                        endpoint = endpoint,
                        path = "/api/codex/ws?since=$lastSeq",
                        onText = { frame ->
                            if (!connected.isCompleted) connected.complete(Unit)
                            val msg = runCatching { AgentdJson.parseObject(frame) }.getOrNull() ?: return@collectWebSocket
                            msg.long("seq")?.let { if (it > lastSeq) lastSeq = it }
                            val method = msg.str("method") ?: return@collectWebSocket
                            val params = msg.obj("params") ?: JsonObject(emptyMap())
                            val threadId = params.str("threadId") ?: params.str("thread_id")
                            if (threadId != null && threadId != sessionId) return@collectWebSocket

                            when (method) {
                                "item/agentMessage/delta" -> {
                                    text.append(params.str("delta").orEmpty())
                                    listener.onTextDelta(text.toString())
                                }
                                "item/reasoning/summaryTextDelta", "item/reasoning/textDelta" -> {
                                    reasoning.append(params.str("delta").orEmpty())
                                    listener.onReasoningDelta(reasoning.toString())
                                }
                                "item/started" -> {
                                    val item = params.obj("item") ?: return@collectWebSocket
                                    val id = item.str("id") ?: return@collectWebSocket
                                    val type = item.str("type") ?: "tool"
                                    if (type != "agentMessage" && type != "reasoning" && type != "userMessage") {
                                        val cmd = item.str("command").orEmpty()
                                        listener.onStep("Running $type")
                                        listener.onToolCall(externalToolCall(id, type, item.toString(), cmd.ifBlank { type }, cmd.ifBlank { null }))
                                    }
                                }
                                "item/completed" -> {
                                    val item = params.obj("item") ?: return@collectWebSocket
                                    val id = item.str("id") ?: return@collectWebSocket
                                    val type = item.str("type") ?: return@collectWebSocket
                                    if (type != "agentMessage" && type != "reasoning" && type != "userMessage") {
                                        val failed = item.str("status") == "failed" || item.obj("error") != null
                                        val out = item.str("aggregatedOutput") ?: item.str("output") ?: item.str("status").orEmpty()
                                        listener.onToolResult(AssistantResult(id, type, out, failed = failed))
                                    }
                                }
                                "item/commandExecution/requestApproval",
                                "item/fileChange/requestApproval",
                                "item/permissions/requestApproval", -> {
                                    val reqKey = msg.str("key") ?: params.str("itemId") ?: return@collectWebSocket
                                    listener.onApprovalNeeded(
                                        AgentPendingAction(
                                            id = reqKey,
                                            agent = kind,
                                            chatId = sessionId,
                                            kind = "approval",
                                            title = params.str("reason") ?: "Approval needed",
                                            detail = params.str("command") ?: params.str("path").orEmpty(),
                                        ),
                                    )
                                }
                                "turn/completed" -> {
                                    val err = params.obj("turn")?.obj("error")?.str("message")
                                    finished.complete(err)
                                }
                            }
                        },
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Throwable) {
                    if (!connected.isCompleted) connected.complete(Unit)
                    if (!finished.isCompleted) finished.complete(failed.message ?: "Codex stream failed")
                }
            }

            try {
                val input = buildJsonArray {
                    if (prompt.isNotBlank()) add(buildJsonObject { put("type", "text"); put("text", prompt) })
                    attachments.forEach { file ->
                        val b64 = AgentAttachmentEncoder.readBase64Image(file) ?: return@forEach
                        add(buildJsonObject { put("type", "image"); put("url", "data:${file.mimeType};base64,$b64") })
                    }
                }
                val params = buildJsonObject {
                    put("threadId", sessionId)
                    put("input", input)
                    if (!modelId.isNullOrBlank()) put("model", modelId)
                    put("summary", "detailed")
                }
                val started = rpc(endpoint, "turn/start", params)
                if (started.bool("success") == false) {
                    finished.complete(started.str("error") ?: "Codex did not start turn")
                }
                val err = finished.await()
                wsJob.cancel()
                if (err != null) listener.onError(err)
                else listener.onComplete(text.toString(), reasoning.toString())
            } catch (cancelled: CancellationException) {
                wsJob.cancel()
                throw cancelled
            }
        }
    }

    override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) {
        runCatching {
            rpc(endpoint, "turn/interrupt", buildJsonObject { put("threadId", sessionId) })
        }
    }

    private suspend fun rpc(endpoint: AgentdEndpoint, method: String, params: JsonElement): JsonObject =
        client.postJson(endpoint, "/api/codex/rpc", buildJsonObject {
            put("method", method)
            put("params", params)
        })
}
