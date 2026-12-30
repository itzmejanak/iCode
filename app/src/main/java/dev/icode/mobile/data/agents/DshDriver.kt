package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentModeOption
import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.AgentSlashKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ContextUsageSnapshot
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Native DeepSeek Harness (`dsh`) driver speaking JSON-RPC over `/api/dsh/rpc` and
 * `bridge_state` / `bridge_line` / `bridge_live` events over `/api/dsh/ws`.
 */
internal class DshDriver(private val client: AgentdClient) : AgentSessionDriver {
    override val kind: CodingAgentKind = CodingAgentKind.DeepSeekHarness

    override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String): List<AgentModelOption> {
        val res = client.getJson(endpoint, "/api/dsh/models?start=1", timeoutMs = START_TIMEOUT_MS)
        val models = res.arr("models") ?: res.obj("models")?.arr("models") ?: return emptyList()
        return models.mapNotNull { el ->
            val obj = el.asObj()?.takeIf { it.str("error") == null } ?: return@mapNotNull null
            val rawId = obj.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val providerId = obj.str("provider")?.ifBlank { null } ?: DEFAULT_PROVIDER
            val efforts = obj.arr("efforts")?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
            val images = obj.bool("images") == true || obj.arr("input")?.any { (it as? JsonPrimitive)?.content == "image" } == true
            AgentModelOption("$providerId/$rawId", obj.str("name")?.ifBlank { null } ?: rawId, obj.str("providerName")?.ifBlank { null } ?: providerId, efforts, images, obj.bool("reasoning") == true || efforts.isNotEmpty(), obj.long("contextWindow") ?: obj.long("context"))
        }
    }
    override suspend fun listModes(endpoint: AgentdEndpoint, cwd: String): List<AgentModeOption> =
        listOf(AgentModeOption("build", "Build", "Edit files and run tools"), AgentModeOption("plan", "Plan", "Plan and ask before editing"))
    override suspend fun listSlashCommands(endpoint: AgentdEndpoint, cwd: String, forceRefresh: Boolean): List<AgentSlashCommand> {
        val q = if (cwd.isNotBlank()) "?cwd=${AgentdJson.encodeQuery(cwd)}" else ""
        val res = runCatching { client.getJson(endpoint, "/api/dsh/commands$q", timeoutMs = COMMANDS_TIMEOUT_MS) }.getOrNull()
        val ok = res?.bool("success") == true
        val cmds = if (ok) res.arr("commands").orEmpty().mapNotNull { el ->
            val o = el.asObj() ?: return@mapNotNull null
            val n = o.str("name")?.trim()?.removePrefix("/")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            AgentSlashCommand(n, o.str("description").orEmpty(), o.str("argumentHint").orEmpty(), AgentSlashKind.Command)
        } else emptyList()
        val base = cmds.ifEmpty { FALLBACK_COMMANDS }
        val cmdNames = base.map { it.name.lowercase() }.toSet()
        val skills = if (ok) res.arr("skills").orEmpty().mapNotNull { el ->
            val o = el.asObj() ?: return@mapNotNull null
            val n = o.str("name")?.trim()?.removePrefix("/")?.takeIf { it.isNotBlank() && it.lowercase() !in cmdNames } ?: return@mapNotNull null
            AgentSlashCommand(n, o.str("description").orEmpty(), "what to do", AgentSlashKind.Skill)
        }.sortedBy { it.name.lowercase() } else emptyList()
        return (base + skills).distinctBy { it.name.lowercase() }
    }

    override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?): String {
        val sessionId = existingId?.takeIf { it.isNotBlank() && !AgentSessionLookup(client, endpoint).goneFromDsh(it) } ?: UUID.randomUUID().toString()
        runCatching {
            client.postJson(endpoint, "/api/dsh/rpc", buildJsonObject {
                put("method", "session/working-directory/set")
                put("params", buildJsonObject { put("sessionId", sessionId); put("path", cwd) })
            }, timeoutMs = START_TIMEOUT_MS)
        }
        return sessionId
    }

    private suspend fun resolveProviderAndModel(endpoint: AgentdEndpoint, cwd: String, modelId: String): Pair<String, String> {
        val slash = modelId.indexOf('/')
        if (slash > 0) return modelId.substring(0, slash) to modelId.substring(slash + 1)
        val matched = runCatching { listModels(endpoint, cwd) }.getOrNull()?.firstOrNull { it.id.substringAfter('/') == modelId }
        val idx = matched?.id?.indexOf('/') ?: -1
        return if (matched != null && idx > 0) matched.id.substring(0, idx) to matched.id.substring(idx + 1)
        else DEFAULT_PROVIDER to modelId
    }

    override suspend fun runTurn(endpoint: AgentdEndpoint, request: TurnRequest, listener: AgentTurnListener) {
        val sessionId = request.sessionId
        val slash = request.slashCommand
        if (slash?.kind == AgentSlashKind.Command && slash.name.lowercase() !in SDK_QUERY_COMMANDS) {
            val res = client.postJson(endpoint, "/api/dsh/command", buildJsonObject { put("session_id", sessionId); put("line", request.prompt) }, timeoutMs = START_TIMEOUT_MS)
            if (res.bool("success") == false) { listener.onError(res.str("error") ?: "DeepSeek Harness command failed"); return }
            val r = res.obj("execution")?.obj("result"); val text = r?.str("text").orEmpty()
            if (r?.str("kind") == "error") listener.onError(text.ifBlank { "DeepSeek Harness command failed" }) else listener.onComplete(text, "")
            return
        }
        if (!request.modelId.isNullOrBlank()) {
            val (provider, model) = resolveProviderAndModel(endpoint, request.cwd, request.modelId)
            val modelRes = client.postJson(endpoint, "/api/dsh/model", buildJsonObject {
                put("session_id", sessionId); put("provider", provider); put("model", model)
                if (!request.effort.isNullOrBlank()) put("reasoning_effort", request.effort.lowercase())
            }, timeoutMs = START_TIMEOUT_MS)
            if (modelRes.bool("success") == false) {
                listener.onError(modelRes.str("error") ?: "DeepSeek Harness could not select $provider/$model")
                return
            }
        }
        val approvalMode = AgentExecutionPolicy.dshApprovalMode(request.mode, request.permission, request.slashCommand?.name)
        runCatching { client.postJson(endpoint, "/api/dsh/approvals", buildJsonObject { put("session_id", sessionId); put("mode", approvalMode); put("workspace", request.workspaceGuestPath.orEmpty()); put("reset_allow", approvalMode != "full") }) }
        val acc = AgentTurnAccumulator(request.cwd, listener, request.toolLookup)
        val wsReady = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<String?>()
        var turnStarted = false

        fun handleLive(type: String?, item: JsonObject) {
            when (type) {
                "text" -> item.str("text")?.let(acc::appendText)
                "reasoning" -> item.str("text")?.let(acc::appendReasoning)
                "tool" -> item.str("name")?.takeIf { it.isNotBlank() }?.let { listener.onStep(AgentEventParser.humanToolStep(it, toolLookup = request.toolLookup)) }
            }
        }

        fun handleEvent(type: String?, data: JsonObject, reqKey: String?) {
            when (type) {
                "step/start" -> acc.startStep()
                "llm/retry" -> data.obj("failure").let { why -> listener.retries(why?.int("status"), why?.str("code"), data.int("retry"), data.int("maxRetries"), data.long("delayMs")) }
                "assistant/delta", "text/delta" -> acc.appendText(data.str("delta").orEmpty())
                "reasoning/delta", "thinking/delta" -> acc.appendReasoning(data.str("delta").orEmpty())
                "assistant/message" -> {
                    val blocks = data.obj("message")?.arr("content")
                    if (blocks != null) {
                        val nextText = StringBuilder(); val nextReasoning = StringBuilder()
                        blocks.forEach { el ->
                            val b = el.asObj() ?: return@forEach
                            when (b.str("type")) { "text" -> nextText.append(b.str("text").orEmpty()); "reasoning" -> nextReasoning.append(b.str("text").orEmpty()) }
                        }
                        acc.finalizeStep(nextText.toString(), nextReasoning.toString())
                    } else data.str("text")?.takeIf { it.isNotBlank() }?.let { acc.finalizeStep(it, acc.currentReasoning()) }
                    dshUsage(data.obj("usage") ?: data.obj("message")?.obj("usage"))?.let { listener.onUsage(ContextUsageSnapshot(contextTokens = it)) }
                }
                "request/context" -> (data.long("contextWindow") ?: data.long("context") ?: data.long("window"))?.takeIf { it > 0L }?.let { listener.onUsage(ContextUsageSnapshot(contextWindow = it)) }
                "context/pressure", "contextPressure" -> {
                    val fill = (data.long("pressureTokens") ?: data.long("tokens") ?: data.long("used"))?.takeIf { it > 0L }
                    val win = (data.long("contextWindow") ?: data.long("window") ?: data.long("limit"))?.takeIf { it > 0L }
                    if (fill != null || win != null) listener.onUsage(ContextUsageSnapshot(contextTokens = fill, contextWindow = win))
                }
                "tool/call" -> {
                    val id = data.str("callId") ?: data.str("toolCallId") ?: data.str("id") ?: return
                    val name = data.str("name") ?: data.str("toolName") ?: "tool"
                    val args = data.obj("args") ?: data.obj("arguments") ?: data.str("arguments")?.let { runCatching { AgentdJson.parseObject(it) }.getOrNull() }
                    acc.recordToolCall(id, name, args)
                }
                "tool/result" -> {
                    val msg = data.obj("message")
                    val id = data.str("callId") ?: data.str("toolCallId") ?: data.str("id") ?: msg?.str("toolCallId") ?: msg?.obj("source")?.str("callId") ?: return
                    val name = data.str("name") ?: data.str("toolName") ?: msg?.str("toolName") ?: acc.toolName(id) ?: "tool"
                    val out = data.str("text") ?: data.str("content") ?: data.str("output")
                        ?: msg?.arr("content")?.mapNotNull { it.asObj()?.str("text") }?.joinToString("\n")
                        ?: msg?.str("content").orEmpty()
                    val failed = AgentEventParser.isFailedToolStatus(data.str("status")) || data.bool("isError") == true || data.bool("is_error") == true ||
                        msg?.bool("isError") == true || msg?.bool("is_error") == true || data.obj("error") != null || !data.str("error").isNullOrBlank()
                    acc.recordToolResult(id, name, out, failed, status = data.str("status"))
                }
                "approval/request" -> (reqKey ?: data.str("id"))?.let { listener.onPermissionRequest(AgentPermissionBridge.fromDsh(it, sessionId, data, request.toolLookup)) }
                "approval/decided", "user-question.cancelled" -> (reqKey ?: data.str("id") ?: data.str("requestId"))?.let(listener::onApprovalResolved)
                "turn/end" -> {
                    val reason = data.obj("reason")
                    if (reason?.str("kind") == "aborted") listener.onStopped()
                    val err = when (reason?.str("kind")) { "error" -> reason.obj("error")?.str("message") ?: reason.str("message") ?: "DeepSeek Harness error"; "completed", "aborted" -> null; else -> reason?.obj("error")?.str("message") ?: reason?.str("message") ?: data.str("error") }
                    finished.complete(err?.takeIf { it.isNotBlank() })
                }
            }
        }

        coroutineScope {
            val wsJob = launch {
                try {
                    client.collectSequencedWebSocket(
                        endpoint = endpoint,
                        pathBuilder = { since -> "/api/dsh/ws?since=$since" },
                        isDone = { finished.isCompleted },
                        onSeq = request.onSeq,
                        onConnected = { wsReady.complete(Unit) },
                        onText = { frame ->
                            val msg = runCatching { AgentdJson.parseObject(frame) }.getOrNull() ?: return@collectSequencedWebSocket
                            when (msg.str("type")) {
                                "bridge_state" -> if (msg.str("event") == "exited" && turnStarted && !finished.isCompleted) {
                                    finished.complete(msg.str("error")?.ifBlank { null } ?: "DeepSeek Harness stopped")
                                }
                                "bridge_live" -> msg.obj("data")?.obj("params")?.arr("items")?.forEach { el ->
                                    val item = el.asObj() ?: return@forEach
                                    if (item.str("sessionId") == sessionId) handleLive(item.str("type"), item)
                                }
                                "bridge_line" -> {
                                    val data = msg.obj("data") ?: return@collectSequencedWebSocket
                                    val reqKey = msg.str("key")
                                    val method = data.str("method")
                                    val params = data.obj("params")
                                    if (data.containsKey("id") && reqKey != null) {
                                        if (params?.str("sessionId") == null || params.str("sessionId") == sessionId) {
                                            val isQ = method == "user-question/ask"
                                            if (isQ && params != null) {
                                                AgentQuestionBridge.fromDsh(reqKey, sessionId, params)?.let { listener.onQuestionNeeded(it); return@collectSequencedWebSocket }
                                            }
                                            if (!isQ) {
                                                listener.onPermissionRequest(AgentPermissionBridge.fromDsh(reqKey, sessionId, params, request.toolLookup))
                                            } else {
                                                val q0 = params?.arr("questions")?.firstOrNull()?.asObj()
                                                listener.onApprovalNeeded(AgentPendingAction(reqKey, kind, sessionId, "question", q0?.str("question") ?: q0?.str("header") ?: "Question", q0?.str("detail").orEmpty()))
                                            }
                                        }
                                        return@collectSequencedWebSocket
                                    }
                                    when (method) {
                                        "session.status" -> if (params?.str("sessionId") == sessionId && params.str("status") == "running") turnStarted = true
                                        "session.query.completed" -> if (params?.str("sessionId") == sessionId) {
                                            val text = params.str("finalResponse").orEmpty(); val reason = params.str("finishReason").orEmpty()
                                            if (text.isNotBlank() && acc.currentText().isBlank()) acc.finalizeStep(text)
                                            if (!finished.isCompleted) finished.complete(if (reason == "error") text.ifBlank { "Command failed" } else null)
                                        }
                                        "session.event" -> if (params?.str("sessionId") == sessionId) {
                                            val ev = params.obj("event") ?: return@collectSequencedWebSocket
                                            handleEvent(ev.str("type"), ev.obj("data") ?: ev, reqKey)
                                        }
                                    }
                                }
                                else -> {
                                    val data = msg.obj("event") ?: msg
                                    val sid = data.str("sessionId") ?: msg.str("session_id")
                                    if (sid == null || sid == sessionId) handleEvent(data.str("type"), data, msg.str("key"))
                                }
                            }
                        },
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Throwable) {
                    if (!finished.isCompleted) finished.complete(failed.message ?: "DeepSeek Harness stream failed")
                }
            }

            withTimeoutOrNull(WS_CONNECT_TIMEOUT_MS) { wsReady.await() }
            val blocks = buildJsonArray {
                request.attachments.forEach { file ->
                    val b64 = AgentAttachmentEncoder.readBase64Image(file) ?: return@forEach
                    add(buildJsonObject { put("type", "image"); put("mimeType", file.mimeType); put("data", b64) })
                }
                add(buildJsonObject { put("type", "text"); put("text", request.prompt.ifBlank { "See the attached file." }) })
            }
            val queryJob = launch {
                val res = runCatching {
                    client.postJson(endpoint, "/api/dsh/rpc", buildJsonObject {
                        put("method", "session/query"); put("timeout_ms", TURN_TIMEOUT_MS)
                        put("params", buildJsonObject { put("sessionId", sessionId); put("contentBlocks", blocks) })
                    }, timeoutMs = TURN_TIMEOUT_MS)
                }
                res.onFailure { failed ->
                    if (failed is CancellationException) throw failed
                    if (!finished.isCompleted) finished.complete(failed.message ?: "DeepSeek Harness request failed")
                }.onSuccess { body ->
                    if (body.bool("success") == false && !finished.isCompleted) finished.complete(body.str("error") ?: "DeepSeek Harness did not accept prompt")
                    else if (body.obj("result")?.str("kind") == "command") {
                        val r = body.obj("result")?.obj("execution")?.obj("result")
                        if (r?.str("kind") == "error" && !finished.isCompleted) finished.complete(r.str("text") ?: "Command failed")
                    }
                }
            }
            try {
                val err = finished.await(); queryJob.cancel(); wsJob.cancel()
                if (err != null) listener.onError(err) else listener.onComplete(acc.currentText(), acc.currentReasoning())
            } catch (cancelled: CancellationException) {
                queryJob.cancel(); wsJob.cancel(); throw cancelled
            }
        }
    }

    private fun dshUsage(u: JsonObject?): Long? = u?.let {
        val inp = it.long("uncachedInputTokens") ?: it.long("inputTokens") ?: 0L
        (inp + (it.long("cacheReadTokens") ?: 0L) + (it.long("cacheWriteTokens") ?: 0L) + (it.long("outputTokens") ?: 0L)).takeIf { v -> v > 0L }
            ?: it.long("totalTokens")?.takeIf { v -> v > 0L }
    }

    override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) { runCatching { client.postJson(endpoint, "/api/dsh/cancel", buildJsonObject { put("session_id", sessionId) }) } }
    override suspend fun listRunningCommands(endpoint: AgentdEndpoint, sessionId: String): List<AgentRunningCommand> {
        val raw = runCatching { client.getJson(endpoint, "/api/dsh/jobs?session_id=${AgentdJson.encodeQuery(sessionId)}") }.getOrNull() ?: return emptyList()
        return raw.arr("jobs")?.mapNotNull { el -> val obj = el.asObj() ?: return@mapNotNull null; AgentRunningCommand(obj.str("id") ?: return@mapNotNull null, obj.str("command") ?: obj.str("label").orEmpty()) }.orEmpty()
    }
    override suspend fun killCommand(endpoint: AgentdEndpoint, sessionId: String, commandId: String): Boolean = runCatching { client.postJson(endpoint, "/api/dsh/kill-job", buildJsonObject { put("session_id", sessionId); put("job_id", commandId) }).bool("success") == true }.getOrDefault(false)

    companion object {
        private const val DEFAULT_PROVIDER = "deepseek-official"
        private const val WS_CONNECT_TIMEOUT_MS = 4_000L
        private const val COMMANDS_TIMEOUT_MS = 15_000L
        private const val START_TIMEOUT_MS = 180_000L
        private const val TURN_TIMEOUT_MS = 600_000L
        private val SDK_QUERY_COMMANDS = setOf("compact", "plan", "goal", "permission")
        private val FALLBACK_COMMANDS = listOf(
            AgentSlashCommand("compact", "Summarize the chat so far", kind = AgentSlashKind.Command),
            AgentSlashCommand("plan", "Plan and ask before editing", kind = AgentSlashKind.Command),
            AgentSlashCommand("goal", "Set the chat's goal", argumentHint = "what to achieve", kind = AgentSlashKind.Command),
        )
    }
}
