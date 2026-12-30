package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentModeOption
import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.AgentSlashKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ContextUsageSnapshot
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Native Codex `app-server` driver speaking JSON-RPC over `/api/codex/rpc` and sequenced
 * `bridge_state` / `bridge_line` events over `/api/codex/ws`.
 */
internal class CodexDriver(private val client: AgentdClient) : AgentSessionDriver {
    override val kind: CodingAgentKind = CodingAgentKind.Codex
    private val activeTurnIds = ConcurrentHashMap<String, String>()

    override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String): List<AgentModelOption> {
        val res = rpc(endpoint, "model/list", buildJsonObject { put("limit", 100) })
        val items = res.obj("result")?.arr("data") ?: res.arr("data") ?: return emptyList()
        return items.mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            if (obj.bool("hidden") == true || obj.str("hidden") == "true") return@mapNotNull null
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
                isDefault = obj.bool("isDefault") == true,
            )
        }
    }

    override suspend fun listModes(endpoint: AgentdEndpoint, cwd: String): List<AgentModeOption> = listOf(
        AgentModeOption("build", "Build", "Edit files and run workspace commands"),
        AgentModeOption("plan", "Plan", "Read-only planning before changing files"),
    )

    override suspend fun listSlashCommands(endpoint: AgentdEndpoint, cwd: String, forceRefresh: Boolean): List<AgentSlashCommand> {
        val builtins = DECLARED_COMMANDS
        val skillsRes = runCatching {
            rpc(endpoint, "skills/list", buildJsonObject {
                if (cwd.isNotBlank()) put("cwds", buildJsonArray { add(JsonPrimitive(cwd)) })
                put("forceReload", true)
            })
        }.getOrNull()
        val entries = (skillsRes?.obj("result")?.arr("data") ?: skillsRes?.arr("data")).orEmpty()
        val builtinNames = builtins.map { it.name.lowercase() }.toSet()
        val skills = entries.mapNotNull { it.asObj() }.flatMap { it.arr("skills").orEmpty().mapNotNull { s -> s.asObj() } }
            .filter { it.str("enabled") != "false" }
            .mapNotNull { sk ->
                val name = sk.str("name")?.trim()?.removePrefix("/")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                if (name.lowercase() in builtinNames) return@mapNotNull null
                AgentSlashCommand(name, sk.str("shortDescription")?.ifBlank { null } ?: sk.str("description").orEmpty(), "what to do", AgentSlashKind.Skill, sk.str("path").orEmpty())
            }.distinctBy { it.name.lowercase() }
        return builtins + skills.sortedBy { it.name.lowercase() }
    }

    override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?): String {
        if (!existingId.isNullOrBlank() && !AgentSessionLookup(client, endpoint).goneFromCodex(existingId)) return existingId
        val res = rpc(endpoint, "thread/start", buildJsonObject { put("cwd", cwd) })
        return res.obj("result")?.obj("thread")?.str("id")
            ?: res.obj("result")?.str("threadId")
            ?: error("Codex thread/start did not return a thread id")
    }

    override suspend fun runTurn(endpoint: AgentdEndpoint, request: TurnRequest, listener: AgentTurnListener) {
        val sessionId = request.sessionId
        val slash = request.slashCommand
        if (slash?.kind == AgentSlashKind.Command && slash.name.equals("stop", true)) {
            abortTurn(endpoint, sessionId)
            listener.onComplete("", "")
            return
        }
        val acc = AgentTurnAccumulator(request.cwd, listener, request.toolLookup)
        val wsReady = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<String?>()
        val activeTurnId = AtomicReference<String?>(null)
        val lastRpcError = AtomicReference<String?>(null)

        fun recordTurnId(id: String?) {
            if (!id.isNullOrBlank()) {
                activeTurnId.set(id)
                activeTurnIds[sessionId] = id
            }
        }

        coroutineScope {
            val wsJob = launch {
                try {
                    client.collectSequencedWebSocket(
                        endpoint = endpoint,
                        pathBuilder = { since -> "/api/codex/ws?since=$since" },
                        isDone = { finished.isCompleted },
                        onSeq = request.onSeq,
                        onConnected = { wsReady.complete(Unit) },
                        onText = { frame ->
                            val msg = runCatching { AgentdJson.parseObject(frame) }.getOrNull() ?: return@collectSequencedWebSocket
                            val (payload, reqKey) = when (msg.str("type")) {
                                "bridge_state" -> {
                                    if (msg.str("event") == "exited" && !finished.isCompleted) {
                                        finished.complete(msg.str("error")?.ifBlank { null } ?: "Codex stopped unexpectedly")
                                    }
                                    return@collectSequencedWebSocket
                                }
                                "bridge_line" -> (msg.obj("data") ?: return@collectSequencedWebSocket) to msg.str("key")
                                else -> msg to msg.str("key")
                            }
                            val method = payload.str("method") ?: return@collectSequencedWebSocket
                            val params = payload.obj("params") ?: JsonObject(emptyMap())
                            val threadId = params.str("threadId") ?: params.str("thread_id") ?: params.obj("thread")?.str("id")
                            if (threadId != null && threadId != sessionId) return@collectSequencedWebSocket

                            when (method) {
                                "turn/started" -> recordTurnId(params.obj("turn")?.str("id"))
                                "error" -> if (params.bool("willRetry") == true) {
                                    listener.onWaiting { "Reconnecting…" }
                                } else {
                                    val err = params.obj("error")?.str("message") ?: params.str("message")
                                    if (!err.isNullOrBlank()) {
                                        lastRpcError.set(err)
                                        listener.onStep(err.take(80))
                                    }
                                }
                                "thread/tokenUsage/updated" -> {
                                    val tu = params.obj("tokenUsage"); val last = tu?.obj("last")
                                    val fill = last?.let { ((it.long("inputTokens") ?: 0L) + (it.long("outputTokens") ?: 0L)).takeIf { v -> v > 0L } ?: it.long("totalTokens")?.takeIf { v -> v > 0L } }
                                    val snap = ContextUsageSnapshot(fill, tu?.long("modelContextWindow")?.takeIf { it > 0L }, sessionTotalTokens = tu?.obj("total")?.long("totalTokens")?.takeIf { it > 0L })
                                    if (snap.contextTokens != null || snap.contextWindow != null || snap.sessionTotalTokens != null) listener.onUsage(snap)
                                }
                                "item/agentMessage/delta" -> acc.appendText(params.str("delta").orEmpty())
                                "item/reasoning/summaryTextDelta", "item/reasoning/textDelta" -> acc.appendReasoning(params.str("delta").orEmpty())
                                "item/started" -> {
                                    val item = params.obj("item") ?: return@collectSequencedWebSocket
                                    val id = item.str("id") ?: return@collectSequencedWebSocket
                                    val type = item.str("type") ?: "tool"
                                    if (type !in NON_TOOL_ITEMS) acc.recordToolCall(id, type, item, AgentEventParser.extractCommand(item))
                                }
                                "item/completed" -> {
                                    val item = params.obj("item") ?: return@collectSequencedWebSocket
                                    val id = item.str("id") ?: return@collectSequencedWebSocket
                                    val type = item.str("type") ?: return@collectSequencedWebSocket
                                    if (type == "agentMessage") {
                                        if (acc.currentText().isEmpty()) item.str("text")?.takeIf { it.isNotBlank() }?.let { acc.finalizeStep(it, acc.currentReasoning()) }
                                    } else if (type == "contextCompaction") {
                                        listener.onCompacted(); if (acc.currentText().isEmpty()) acc.appendText("Conversation compacted.")
                                    } else if (type !in NON_TOOL_ITEMS) {
                                        acc.recordToolResult(id, type, AgentEventParser.extractMcpToolOutput(item), AgentEventParser.isMcpToolFailed(item), fallbackInput = item, explicitCommand = AgentEventParser.extractCommand(item), status = item.str("status"))
                                    }
                                }
                                "thread/compacted" -> {
                                    listener.onCompacted(); if (acc.currentText().isEmpty()) acc.appendText("Conversation compacted.")
                                    if (slash?.kind == AgentSlashKind.Command && slash.name.equals("compact", true) && !finished.isCompleted) finished.complete(null)
                                }
                                "serverRequest/resolved" -> {
                                    val resolvedId = params.str("requestId") ?: params.str("id")
                                    if (!resolvedId.isNullOrBlank()) listener.onApprovalResolved(resolvedId)
                                }
                                "item/commandExecution/requestApproval", "item/fileChange/requestApproval",
                                "item/permissions/requestApproval", "item/tool/requestUserInput",
                                "mcpServer/elicitation/request", "applyPatchApproval", "execCommandApproval", -> {
                                    val id = reqKey ?: params.str("itemId") ?: return@collectSequencedWebSocket
                                    if (method == "item/tool/requestUserInput") {
                                        AgentQuestionBridge.fromCodex(id, sessionId, params)?.let { listener.onQuestionNeeded(it); return@collectSequencedWebSocket }
                                        val q0 = params.arr("questions")?.firstOrNull()?.asObj()
                                        val opts = if (params.arr("questions")?.size == 1) q0?.arr("options")?.mapNotNull { it.asObj()?.str("label") }.orEmpty() else emptyList()
                                        listener.onApprovalNeeded(AgentPendingAction(id, kind, sessionId, "question", q0?.str("question") ?: params.str("message") ?: "Question needed", params.str("message").orEmpty(), opts))
                                    } else if (method == "mcpServer/elicitation/request" && params.obj("requestedSchema")?.obj("properties")?.isNotEmpty() == true) {
                                        listener.onApprovalNeeded(AgentPendingAction(id, kind, sessionId, "question", params.str("message") ?: "Question needed", params.str("serverName").orEmpty()))
                                    } else {
                                        listener.onPermissionRequest(AgentPermissionBridge.fromCodex(method, id, sessionId, params, request.toolLookup))
                                    }
                                }
                                "turn/completed" -> {
                                    val turn = params.obj("turn")
                                    val expectedTurn = activeTurnId.get()
                                    if (expectedTurn != null && turn?.str("id") != null && turn.str("id") != expectedTurn) return@collectSequencedWebSocket
                                    if (slash?.kind == AgentSlashKind.Command && slash.name.equals("compact", true) && acc.currentText().isEmpty() && turn?.str("status") != "failed") {
                                        acc.appendText("Conversation compacted.")
                                    }
                                    if (turn?.str("status") == "interrupted") listener.onStopped()
                                    finished.complete(turn?.obj("error")?.str("message") ?: if (turn?.str("status") == "failed") (lastRpcError.get() ?: "Codex turn failed") else null)
                                }
                            }
                        },
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Throwable) {
                    if (!finished.isCompleted) finished.complete(failed.message ?: "Codex stream failed")
                }
            }

            try {
                withTimeoutOrNull(WS_CONNECT_TIMEOUT_MS) { wsReady.await() }
                val started = dispatchCodexTurn(endpoint, sessionId, request)
                recordTurnId(started.obj("result")?.obj("turn")?.str("id"))
                if (started.bool("success") == false) finished.complete(started.str("error") ?: "Codex did not start turn")
                val err = finished.await()
                if (err != null) listener.onError(err)
                else listener.onComplete(acc.currentText(), acc.currentReasoning())
            } finally {
                activeTurnIds.remove(sessionId)
                wsJob.cancel()
            }
        }
    }

    override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) {
        val tid = activeTurnIds[sessionId]
        runCatching { rpc(endpoint, "turn/interrupt", buildJsonObject { put("threadId", sessionId); if (!tid.isNullOrBlank()) put("turnId", tid) }) }
    }

    override suspend fun killCommand(endpoint: AgentdEndpoint, sessionId: String, commandId: String): Boolean {
        val tid = activeTurnIds[sessionId]
        return runCatching { rpc(endpoint, "turn/interrupt", buildJsonObject { put("threadId", sessionId); if (!tid.isNullOrBlank()) put("turnId", tid) }); true }.getOrDefault(false)
    }

    private suspend fun dispatchCodexTurn(endpoint: AgentdEndpoint, sessionId: String, request: TurnRequest): JsonObject {
        val slash = request.slashCommand
        return when {
            slash?.kind == AgentSlashKind.Command && slash.name.equals("compact", true) ->
                rpc(endpoint, "thread/compact/start", buildJsonObject { put("threadId", sessionId) })
            slash?.kind == AgentSlashKind.Command && slash.name.equals("review", true) ->
                rpc(endpoint, "review/start", buildJsonObject {
                    put("threadId", sessionId)
                    put("target", if (request.slashArgs.isBlank()) buildJsonObject { put("type", "uncommittedChanges") }
                    else buildJsonObject { put("type", "custom"); put("instructions", request.slashArgs) })
                })
            else -> {
                val isPlan = AgentExecutionPolicy.isPlanMode(request.mode, slash?.takeIf { it.kind == AgentSlashKind.Command }?.name)
                val promptText = when {
                    slash?.kind == AgentSlashKind.Command && slash.name.equals("plan", true) ->
                        request.slashArgs.ifBlank { "Create a step-by-step plan before making any changes." }
                    slash?.kind == AgentSlashKind.Skill && slash.path.isNotBlank() ->
                        AgentExecutionPolicy.skillPromptText(slash, request.slashArgs, request.textAttachments)
                    else -> request.prompt
                }
                val input = buildJsonArray {
                    if (promptText.isNotBlank()) add(buildJsonObject { put("type", "text"); put("text", promptText) })
                    if (slash?.kind == AgentSlashKind.Skill && slash.path.isNotBlank()) add(buildJsonObject { put("type", "skill"); put("name", slash.name); put("path", slash.path) })
                    request.attachments.forEach { file ->
                        AgentAttachmentEncoder.readBase64Image(file)?.let { b64 -> add(buildJsonObject { put("type", "image"); put("url", "data:${file.mimeType};base64,$b64") }) }
                    }
                }
                val policy = AgentExecutionPolicy.codexApprovalPolicy(request.mode, request.permission, slash?.name)
                val sandbox = AgentExecutionPolicy.codexSandboxPolicy(if (isPlan || request.noTools) "plan" else request.mode, request.permission)
                suspend fun startTurn(approvalPolicy: String) = rpc(endpoint, "turn/start", buildJsonObject {
                    put("threadId", sessionId); put("input", input); put("summary", "detailed")
                    if (!request.modelId.isNullOrBlank()) put("model", request.modelId)
                    if (!request.effort.isNullOrBlank()) put("effort", request.effort.lowercase())
                    put("approvalPolicy", approvalPolicy); put("approvalsReviewer", "user"); put("sandboxPolicy", sandbox)
                })
                val first = startTurn(policy)
                if (first.bool("success") == false && policy == "untrusted" && first.str("error")?.contains("untrusted", ignoreCase = true) == true) startTurn("on-request") else first
            }
        }
    }

    private suspend fun rpc(endpoint: AgentdEndpoint, method: String, params: JsonElement): JsonObject =
        client.postJson(endpoint, "/api/codex/rpc", buildJsonObject { put("method", method); put("params", params) })

    companion object {
        private const val WS_CONNECT_TIMEOUT_MS = 4_000L
        private val NON_TOOL_ITEMS = setOf("agentMessage", "reasoning", "userMessage", "contextCompaction", "enteredReviewMode", "exitedReviewMode", "plan")
        private val DECLARED_COMMANDS = listOf(
            AgentSlashCommand("compact", "Summarize the chat so far", kind = AgentSlashKind.Command),
            AgentSlashCommand("review", "Review uncommitted changes or custom target", "[instructions]", AgentSlashKind.Command),
            AgentSlashCommand("plan", "Plan before changing anything", "[task]", AgentSlashKind.Command),
            AgentSlashCommand("stop", "Stop the running turn", kind = AgentSlashKind.Command),
        )
    }
}
