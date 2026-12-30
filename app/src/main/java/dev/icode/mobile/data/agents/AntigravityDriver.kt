package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentModeOption
import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.AgentSlashKind
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ContextUsageSnapshot
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

/**
 * Native Google Antigravity (`agy acp --stdio`) driver speaking ACP JSON-RPC over `/api/agy/rpc`
 * and sequenced `bridge_state` / `bridge_line` events over `/api/agy/ws`.
 */
internal class AntigravityDriver(private val client: AgentdClient) : AgentSessionDriver {
    override val kind: CodingAgentKind = CodingAgentKind.Antigravity
    private val discoveredByCwd = ConcurrentHashMap<String, List<AgentSlashCommand>>()

    override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String): List<AgentModelOption> {
        val res = rpc(endpoint, "session/new", buildJsonObject { put("cwd", cwd); put("mcpServers", buildJsonArray {}) })
        if (res.bool("success") != true) return emptyList()
        val result = res.obj("result") ?: return emptyList()
        result.str("sessionId")?.takeIf { it.isNotBlank() }?.let { probeId ->
            runCatching { rpc(endpoint, "session/close", buildJsonObject { put("sessionId", probeId) }) }
        }
        return parseModels(result)
    }

    override suspend fun listModes(endpoint: AgentdEndpoint, cwd: String): List<AgentModeOption> = listOf(
        AgentModeOption("build", "Build", "Edit files and run workspace commands"),
        AgentModeOption("plan", "Plan", "Read-only planning before changing files"),
    )

    override suspend fun listSlashCommands(endpoint: AgentdEndpoint, cwd: String, forceRefresh: Boolean): List<AgentSlashCommand> {
        val params = buildList {
            if (cwd.isNotBlank()) add("cwd=${AgentdJson.encodeQuery(cwd)}")
            if (forceRefresh) add("refresh=1")
        }
        val query = if (params.isEmpty()) "" else "?${params.joinToString("&")}"
        val res = runCatching { client.getJson(endpoint, "/api/agy/commands$query", timeoutMs = COMMANDS_TIMEOUT_MS) }.getOrNull()
        val parsed = if (res?.bool("success") == true) parseAvailableCommands(res.arr("commands")) else emptyList()
        if (parsed.isNotEmpty()) {
            val merged = (parsed + STOP_COMMAND).distinctBy { it.name.lowercase() }
            discoveredByCwd[cwd] = merged
            return merged
        }
        return discoveredByCwd[cwd]?.takeIf { it.isNotEmpty() } ?: DECLARED_FALLBACK_COMMANDS
    }

    override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?): String {
        if (!existingId.isNullOrBlank()) {
            val resumed = runCatching {
                rpc(endpoint, "session/resume", buildJsonObject { put("sessionId", existingId); put("cwd", cwd); put("mcpServers", buildJsonArray {}) })
            }.getOrNull()
            if (resumed?.bool("success") == true) return existingId
        }
        val res = rpc(endpoint, "session/new", buildJsonObject { put("cwd", cwd); put("mcpServers", buildJsonArray {}) })
        if (res.bool("success") == false) error(res.str("error") ?: "Antigravity could not start a session")
        return res.obj("result")?.str("sessionId")?.takeIf { it.isNotBlank() }
            ?: error(res.str("error") ?: "Antigravity session/new did not return a sessionId")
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
        val handled = MutableStateFlow(-1L)

        coroutineScope {
            val wsJob = launch {
                try {
                    client.collectSequencedWebSocket(
                        endpoint = endpoint,
                        pathBuilder = { since -> "/api/agy/ws?since=$since" },
                        isDone = { finished.isCompleted },
                        onSeq = request.onSeq,
                        onConnected = { wsReady.complete(Unit) },
                        onHandled = { handled.value = it },
                        onText = { frame ->
                            val msg = runCatching { AgentdJson.parseObject(frame) }.getOrNull() ?: return@collectSequencedWebSocket
                            val (payload, reqKey) = when (msg.str("type")) {
                                "bridge_state" -> {
                                    msg.obj("state")?.long("next_seq")?.let { next -> handled.update { maxOf(it, next - 1) } }
                                    if (msg.str("event") == "exited" && !finished.isCompleted) {
                                        finished.complete(msg.str("error")?.ifBlank { null } ?: "Antigravity stopped unexpectedly")
                                    }
                                    return@collectSequencedWebSocket
                                }
                                "bridge_line" -> (msg.obj("data") ?: return@collectSequencedWebSocket) to msg.str("key")
                                else -> msg to msg.str("key")
                            }
                            val method = payload.str("method") ?: return@collectSequencedWebSocket
                            val params = payload.obj("params") ?: JsonObject(emptyMap())
                            val targetSession = params.str("sessionId")
                            if (targetSession != null && targetSession != sessionId) return@collectSequencedWebSocket

                            when (method) {
                                "session/update" -> handleUpdate(params.obj("update"), request.cwd, acc, listener)
                                "session/request_permission" -> reqKey?.let {
                                    listener.onPermissionRequest(AgentPermissionBridge.fromAgy(it, sessionId, params, request.toolLookup))
                                }
                                "serverRequest/resolved" -> {
                                    val resolvedKey = params.str("key") ?: reqKey
                                    if (!resolvedKey.isNullOrBlank()) listener.onApprovalResolved(resolvedKey)
                                }
                            }
                        },
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Throwable) {
                    if (!finished.isCompleted) finished.complete(failed.message ?: "Antigravity stream failed")
                }
            }

            try {
                withTimeoutOrNull(WS_CONNECT_TIMEOUT_MS) { wsReady.await() }
                configureSession(endpoint, sessionId, request)
                val promptRes = rpc(endpoint, "session/prompt", buildPromptParams(sessionId, request), timeoutMs = TURN_TIMEOUT_MS)
                // Its updates come on the other connection: the answer names the last one before it.
                promptRes.long("seq")?.let { last -> withTimeoutOrNull(LAST_UPDATES_MS) { handled.first { it >= last } } }
                if (promptRes.bool("success") == false) {
                    if (!finished.isCompleted) finished.complete(promptRes.str("error") ?: "Antigravity turn failed")
                } else {
                    val result = promptRes.obj("result")
                    val snap = extractUsage(result?.obj("usage")) ?: extractUsage(result?.obj("_meta")?.obj("antigravity")?.obj("turnUsage"))
                    if (snap != null) listener.onUsage(snap)
                    if (!finished.isCompleted) finished.complete(CUT_OFF[result?.str("stopReason")])
                    if (result?.str("stopReason") == "cancelled") listener.onStopped()
                }
                val err = finished.await()
                if (err == null && acc.hasOpenTools()) repeat(24) { if (!acc.hasOpenTools()) return@repeat; delay(25) }
                // Cut off or not, what it wrote stays.
                if (err == null || err in CUT_OFF.values) listener.onComplete(acc.currentText(), acc.currentReasoning())
                if (err != null) listener.onError(err)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Throwable) {
                listener.onError(failed.message ?: "Antigravity turn failed")
            } finally {
                wsJob.cancel()
            }
        }
    }

    override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) {
        runCatching { client.postJson(endpoint, "/api/agy/rpc", buildJsonObject { put("method", "session/cancel"); put("params", buildJsonObject { put("sessionId", sessionId) }); put("notify", true) }) }
    }

    private fun handleUpdate(update: JsonObject?, cwd: String, acc: AgentTurnAccumulator, listener: AgentTurnListener) {
        if (update == null) return
        when (update.str("sessionUpdate")) {
            "agent_thought_chunk" -> acc.appendReasoning(extractChunkText(update))
            "agent_message_chunk" -> acc.appendText(extractChunkText(update))
            "tool_call" -> {
                val id = update.str("toolCallId") ?: return
                val rawTool = update.obj("_meta")?.obj("antigravity")?.str("toolName")?.takeIf { it.isNotBlank() }
                    ?: update.str("title")?.takeIf { it.isNotBlank() }
                    ?: update.str("kind")?.takeIf { it.isNotBlank() }
                    ?: "tool"
                val rawInput = update.obj("rawInput")
                val explicitCmd = AgentEventParser.extractCommand(rawInput)
                val said = when (update.str("kind")) { "execute" -> AssistantToolKind.Command; "edit", "delete", "move" -> AssistantToolKind.Change; else -> null }
                acc.recordToolCall(id, rawTool, rawInput, explicitCmd, saidKind = said)
                if (AgentEventParser.isTerminalToolStatus(update.str("status"))) {
                    acc.recordToolResult(id, rawTool, extractToolOutput(update), AgentEventParser.isFailedToolStatus(update.str("status")), status = update.str("status"))
                }
            }
            "tool_call_update" -> {
                val id = update.str("toolCallId") ?: return
                val fallback = update.str("title") ?: update.str("kind") ?: "tool"
                update.obj("rawInput")?.let { acc.rememberToolMeta(id, fallback, it) }
                val status = update.str("status") ?: return
                if (!AgentEventParser.isTerminalToolStatus(status)) return
                acc.recordToolResult(id, fallback, extractToolOutput(update), AgentEventParser.isFailedToolStatus(status), status = status)
            }
            "usage_update", "turn_usage" -> extractUsage(update)?.let(listener::onUsage)
            "available_commands_update" -> {
                val cmds = parseAvailableCommands(update.arr("availableCommands"))
                if (cmds.isNotEmpty()) {
                    val merged = (cmds + STOP_COMMAND).distinctBy { it.name.lowercase() }
                    discoveredByCwd[cwd] = merged
                    listener.onSlashCommandsUpdated(merged)
                }
            }
        }
    }

    private suspend fun configureSession(endpoint: AgentdEndpoint, sessionId: String, request: TurnRequest) {
        val modeId = AgentExecutionPolicy.agyMode(request.mode, request.permission, request.slashCommand?.name)
        runCatching { rpc(endpoint, "session/set_mode", buildJsonObject { put("sessionId", sessionId); put("modeId", modeId) }) }
        request.modelId?.takeIf { it.isNotBlank() }?.let { runCatching { setConfig(endpoint, sessionId, "model", it) } }
        request.effort?.takeIf { it.isNotBlank() }?.let { runCatching { setConfig(endpoint, sessionId, "thought_level", it.lowercase()) } }
    }

    private suspend fun setConfig(endpoint: AgentdEndpoint, sessionId: String, configId: String, value: String) =
        rpc(endpoint, "session/set_config_option", buildJsonObject { put("sessionId", sessionId); put("configId", configId); put("value", value) })

    private fun buildPromptParams(sessionId: String, request: TurnRequest): JsonObject = buildJsonObject {
        put("sessionId", sessionId)
        put("prompt", buildJsonArray {
            if (request.prompt.isNotBlank()) add(buildJsonObject { put("type", "text"); put("text", request.prompt) })
            request.attachments.forEach { file ->
                AgentAttachmentEncoder.readBase64Image(file)?.let { add(buildJsonObject { put("type", "image"); put("data", it); put("mimeType", file.mimeType) }) }
            }
        })
    }

    private suspend fun rpc(endpoint: AgentdEndpoint, method: String, params: JsonElement, timeoutMs: Long? = null): JsonObject =
        client.postJson(endpoint, "/api/agy/rpc", buildJsonObject { put("method", method); put("params", params); if (timeoutMs != null) put("timeout_ms", timeoutMs) }, timeoutMs)

    companion object {
        private const val WS_CONNECT_TIMEOUT_MS = 4_000L
        private const val COMMANDS_TIMEOUT_MS = 30_000L
        private const val TURN_TIMEOUT_MS = 600_000L
        private const val LAST_UPDATES_MS = 2_000L

        /** The ends of a turn, by their name on the wire, that leave the answer unfinished. */
        private val CUT_OFF = mapOf(
            "refusal" to "Antigravity refused to answer",
            "max_tokens" to "Antigravity's answer was cut short: it reached its length limit",
            "max_turn_requests" to "Antigravity stopped: it reached its limit of steps for one message",
        )
        private val PLAN_COMMAND = AgentSlashCommand("plan", "Plan before changing anything", argumentHint = "[task]", kind = AgentSlashKind.Command)
        private val STOP_COMMAND = AgentSlashCommand("stop", "Stop the running turn", kind = AgentSlashKind.Command)
        private val DECLARED_FALLBACK_COMMANDS = listOf(PLAN_COMMAND, STOP_COMMAND)
        private val TIER_ORDER = listOf("none", "low", "medium", "high", "xhigh", "max")

        internal fun parseAvailableCommands(arr: JsonArray?): List<AgentSlashCommand> =
            arr.orEmpty().mapNotNull { el ->
                val obj = el.asObj() ?: return@mapNotNull null
                val name = obj.str("name")?.trim()?.removePrefix("/")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val isSkill = obj.str("kind").equals("skill", true) || obj.str("type").equals("skill", true) ||
                    obj.obj("_meta")?.str("kind").equals("skill", true)
                val hint = obj.obj("input")?.str("hint") ?: obj.str("argumentHint").orEmpty()
                AgentSlashCommand(name, obj.str("description").orEmpty(), hint, if (isSkill) AgentSlashKind.Skill else AgentSlashKind.Command)
            }.distinctBy { it.name.lowercase() }

        internal fun parseModels(result: JsonObject): List<AgentModelOption> {
            val available = result.obj("models")?.arr("availableModels")?.mapNotNull { it.asObj() }.orEmpty()
            val tiers = LinkedHashMap<String, MutableSet<String>>()
            available.forEach { entry ->
                val rawId = entry.str("modelId") ?: return@forEach
                val matched = TIER_ORDER.firstOrNull { rawId.endsWith("-$it") } ?: return@forEach
                tiers.getOrPut(rawId.removeSuffix("-$matched")) { LinkedHashSet() }.add(matched)
            }
            val cfg = result.arr("configOptions")?.mapNotNull { it.asObj() }.orEmpty()
            val globalLevels = cfg.firstOrNull { it.str("id") == "thought_level" }?.arr("options")
                ?.mapNotNull { it.asObj()?.str("value") }.orEmpty()
            val modelCfg = cfg.firstOrNull { it.str("id") == "model" }
            val currentModel = modelCfg?.str("currentValue")
            val cfgOptions = modelCfg?.arr("options")?.mapNotNull { it.asObj() }.orEmpty()
            if (cfgOptions.isNotEmpty()) {
                return cfgOptions.mapNotNull { opt ->
                    val id = opt.str("value")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val variants = tiers[id]?.let { set -> TIER_ORDER.filter { it in set } } ?: globalLevels
                    AgentModelOption(id, opt.str("name")?.ifBlank { null } ?: id, "antigravity", variants, images = true, reasoning = variants.isNotEmpty(), contextWindow = opt.long("contextWindow") ?: opt.long("maxInputTokens") ?: opt.obj("limits")?.long("context"), isDefault = id == currentModel)
                }
            }
            val fallbackCurrent = result.obj("models")?.str("currentModelId")
            return available.mapNotNull { entry ->
                val id = entry.str("modelId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                AgentModelOption(id, entry.str("name")?.ifBlank { null } ?: id, "antigravity", images = true, contextWindow = entry.long("contextWindow") ?: entry.long("maxInputTokens") ?: entry.obj("limits")?.long("context"), isDefault = id == fallbackCurrent)
            }
        }

        private fun extractChunkText(update: JsonObject): String = update.obj("content")?.str("text") ?: update.str("text").orEmpty()

        private fun extractToolOutput(update: JsonObject): String =
            update.arr("content")?.mapNotNull { it.asObj()?.let { o -> o.obj("content")?.str("text") ?: o.str("text") } }
                ?.filter { it.isNotBlank() }?.joinToString("\n")?.takeIf { it.isNotBlank() }
                ?: update.str("output") ?: update.str("rawOutput") ?: update.str("status").orEmpty()

        private fun extractUsage(obj: JsonObject?): ContextUsageSnapshot? {
            val o = obj ?: return null
            val input = listOf("inputTokens", "contextTokens", "used").firstNotNullOfOrNull { o.long(it)?.takeIf { v -> v > 0L } }
            val fill = input?.let { it + (o.long("outputTokens") ?: 0L) + (o.long("cachedInputTokens") ?: o.long("cacheReadTokens") ?: 0L) } ?: o.long("totalTokens")?.takeIf { it > 0L }
            val win = listOf("size", "contextWindow", "maxInputTokens", "limit").firstNotNullOfOrNull { o.long(it)?.takeIf { v -> v > 0L } }
            return if (fill != null || win != null) ContextUsageSnapshot(contextTokens = fill, contextWindow = win) else null
        }
    }
}
