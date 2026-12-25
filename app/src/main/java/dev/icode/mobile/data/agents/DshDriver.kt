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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Native DeepSeek Harness (`dsh`) driver speaking JSON-RPC over `/api/dsh/rpc` and events over
 * `/api/dsh/ws`.
 */
internal class DshDriver(private val client: AgentdClient) : AgentSessionDriver {
    override val kind: CodingAgentKind = CodingAgentKind.DeepSeekHarness
    @Volatile private var lastSeq: Long = 0L

    override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String): List<AgentModelOption> {
        val res = client.getJson(endpoint, "/api/dsh/models")
        val models = res.arr("models") ?: res.obj("models")?.arr("models") ?: return emptyList()
        return models.mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            val efforts = obj.arr("efforts")?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty()
            AgentModelOption(
                id = id,
                name = obj.str("name") ?: id,
                provider = obj.str("provider") ?: "deepseek",
                variants = efforts,
                images = obj.bool("images") ?: false,
                reasoning = obj.bool("reasoning") == true || efforts.isNotEmpty(),
                contextWindow = obj.long("context"),
            )
        }
    }

    override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?): String {
        val sessionId = existingId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        runCatching {
            client.postJson(
                endpoint,
                "/api/dsh/rpc",
                buildJsonObject {
                    put("method", "session/working-directory/set")
                    put("params", buildJsonObject {
                        put("sessionId", sessionId)
                        put("path", cwd)
                    })
                },
            )
        }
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
            val slash = modelId.indexOf('/')
            val provider = if (slash > 0) modelId.substring(0, slash) else "deepseek"
            val model = if (slash > 0) modelId.substring(slash + 1) else modelId
            runCatching {
                client.postJson(
                    endpoint,
                    "/api/dsh/model",
                    buildJsonObject {
                        put("session_id", sessionId)
                        put("provider", provider)
                        put("model", model)
                    },
                )
            }
        }
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val finished = CompletableDeferred<String?>()

        coroutineScope {
            val wsJob = launch {
                try {
                    client.collectWebSocket(
                        endpoint = endpoint,
                        path = "/api/dsh/ws?since=$lastSeq",
                        onText = { frame ->
                            val msg = runCatching { AgentdJson.parseObject(frame) }.getOrNull() ?: return@collectWebSocket
                            msg.long("seq")?.let { if (it > lastSeq) lastSeq = it }
                            val data = msg.obj("event") ?: msg
                            val sid = data.str("sessionId") ?: msg.str("session_id")
                            if (sid != null && sid != sessionId) return@collectWebSocket

                            when (data.str("type")) {
                                "assistant/delta", "text/delta" -> {
                                    text.append(data.str("delta").orEmpty())
                                    listener.onTextDelta(text.toString())
                                }
                                "reasoning/delta", "thinking/delta" -> {
                                    reasoning.append(data.str("delta").orEmpty())
                                    listener.onReasoningDelta(reasoning.toString())
                                }
                                "assistant/message" -> {
                                    data.str("text")?.takeIf { it.isNotBlank() }?.let {
                                        text.setLength(0)
                                        text.append(it)
                                        listener.onTextDelta(it)
                                    }
                                }
                                "tool/call" -> {
                                    val id = data.str("toolCallId") ?: data.str("callId") ?: return@collectWebSocket
                                    val name = data.str("toolName") ?: "tool"
                                    listener.onStep("Running $name")
                                    listener.onToolCall(externalToolCall(id, name, data.obj("args")?.toString().orEmpty(), name))
                                }
                                "tool/result" -> {
                                    val id = data.str("toolCallId") ?: data.str("callId") ?: return@collectWebSocket
                                    val name = data.str("toolName") ?: "tool"
                                    val out = data.str("content") ?: data.str("text").orEmpty()
                                    listener.onToolResult(AssistantResult(id, name, out, failed = data.bool("isError") == true))
                                }
                                "approval/request" -> {
                                    val reqId = msg.str("key") ?: data.str("id") ?: return@collectWebSocket
                                    listener.onApprovalNeeded(
                                        AgentPendingAction(
                                            id = reqId,
                                            agent = kind,
                                            chatId = sessionId,
                                            kind = "approval",
                                            title = data.str("title") ?: "Approval needed",
                                            detail = data.str("detail") ?: data.str("command").orEmpty(),
                                        ),
                                    )
                                }
                                "turn/end" -> finished.complete(data.str("error")?.takeIf { it.isNotBlank() })
                            }
                        },
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Throwable) {
                    if (!finished.isCompleted) finished.complete(failed.message ?: "DeepSeek Harness stream failed")
                }
            }

            try {
                val blocks = buildJsonArray {
                    add(buildJsonObject {
                        put("type", "text")
                        put("text", prompt.ifBlank { "See the attached file." })
                    })
                }
                val res = client.postJson(
                    endpoint,
                    "/api/dsh/rpc",
                    buildJsonObject {
                        put("method", "session/query")
                        put("params", buildJsonObject {
                            put("sessionId", sessionId)
                            put("contentBlocks", blocks)
                        })
                    },
                )
                if (res.bool("success") == false) {
                    finished.complete(res.str("error") ?: "DeepSeek Harness did not accept prompt")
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
        runCatching { client.postJson(endpoint, "/api/dsh/cancel", buildJsonObject { put("session_id", sessionId) }) }
    }

    override suspend fun listRunningCommands(endpoint: AgentdEndpoint, sessionId: String): List<AgentRunningCommand> {
        val raw = runCatching { client.getJson(endpoint, "/api/dsh/jobs?session_id=${AgentdJson.encodeQuery(sessionId)}") }.getOrNull() ?: return emptyList()
        return raw.arr("jobs")?.mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            AgentRunningCommand(id = id, command = obj.str("command") ?: obj.str("label").orEmpty())
        }.orEmpty()
    }

    override suspend fun killCommand(endpoint: AgentdEndpoint, sessionId: String, commandId: String): Boolean =
        runCatching {
            val res = client.postJson(
                endpoint,
                "/api/dsh/kill-job",
                buildJsonObject {
                    put("session_id", sessionId)
                    put("job_id", commandId)
                },
            )
            res.bool("success") == true
        }.getOrDefault(false)
}
