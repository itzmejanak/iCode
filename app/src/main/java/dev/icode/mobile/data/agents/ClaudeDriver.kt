package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentModeOption
import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.AgentSlashKind
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ContextUsageSnapshot
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Native Claude Code driver speaking `stream-json` NDJSON wrapped in `bridge_state` /
 * `bridge_line` / `bridge_error` envelopes over `/api/claude/session`.
 */
internal class ClaudeDriver(private val client: AgentdClient) : AgentSessionDriver {
    override val kind: CodingAgentKind = CodingAgentKind.Claude

    override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String): List<AgentModelOption> {
        val raw = runCatching { client.getJson(endpoint, "/api/claude/info?cwd=${AgentdJson.encodeQuery(cwd)}", timeoutMs = INFO_TIMEOUT_MS) }.getOrNull()
        val official = (raw?.obj("info")?.arr("models") ?: raw?.obj("response")?.arr("models") ?: raw?.arr("models")).orEmpty().mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val id = obj.str("value") ?: obj.str("id") ?: return@mapNotNull null
            val efforts = obj.arr("supportedEffortLevels")?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
            AgentModelOption(
                id = id,
                name = obj.str("displayName") ?: obj.str("name") ?: id,
                provider = "Anthropic",
                variants = efforts,
                images = true,
                reasoning = efforts.isNotEmpty(),
                contextWindow = obj.long("contextWindow"),
                isDefault = id == "default",
            )
        }
        val custom = runCatching {
            client.getJson(endpoint, "/api/claude/providers").arr("providers").orEmpty().flatMap { pEl ->
                val p = pEl.asObj() ?: return@flatMap emptyList()
                val pid = p.str("id") ?: return@flatMap emptyList()
                val pname = p.str("name") ?: pid
                p.arr("models").orEmpty().mapNotNull { mEl ->
                    val m = mEl.asObj() ?: return@mapNotNull null
                    val mid = m.str("id") ?: return@mapNotNull null
                    AgentModelOption(
                        id = "@$pid/$mid",
                        name = m.str("name")?.takeIf { it.isNotBlank() } ?: mid,
                        provider = pname,
                        images = true,
                        reasoning = m.bool("can_think") == true,
                        contextWindow = m.long("context_length"),
                    )
                }
            }
        }.getOrDefault(emptyList())
        return official + custom
    }

    override suspend fun listModes(endpoint: AgentdEndpoint, cwd: String): List<AgentModeOption> = listOf(
        AgentModeOption("build", "Build", "Edit files and run workspace commands"),
        AgentModeOption("plan", "Plan", "Read-only planning before changing files"),
    )

    override suspend fun listSlashCommands(endpoint: AgentdEndpoint, cwd: String, forceRefresh: Boolean): List<AgentSlashCommand> {
        val q = "cwd=${AgentdJson.encodeQuery(cwd)}${if (forceRefresh) "&refresh=1" else ""}"
        val raw = runCatching { client.getJson(endpoint, "/api/claude/info?$q", timeoutMs = INFO_TIMEOUT_MS) }.getOrNull() ?: return emptyList()
        val root = raw.obj("info") ?: raw.obj("response") ?: raw
        val cmds = root.arr("commands").orEmpty().mapNotNull { el ->
            val obj = el.asObj()
            val name = (obj?.str("name") ?: (el as? JsonPrimitive)?.content)?.trim()?.removePrefix("/")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val desc = obj?.str("description").orEmpty()
            if (desc.startsWith("(removed)")) return@mapNotNull null
            val isSkill = obj?.bool("builtin") == false || name.contains(':') ||
                obj?.str("kind").equals("skill", true) || obj?.str("type").equals("skill", true)
            AgentSlashCommand(name, desc, obj?.str("argumentHint") ?: obj?.str("argument_hint").orEmpty(), if (isSkill) AgentSlashKind.Skill else AgentSlashKind.Command)
        }
        val skills = root.arr("skills").orEmpty().mapNotNull { el ->
            val obj = el.asObj()
            val name = (obj?.str("name") ?: (el as? JsonPrimitive)?.content)?.trim()?.removePrefix("/")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val desc = obj?.str("description").orEmpty()
            if (desc.startsWith("(removed)")) return@mapNotNull null
            AgentSlashCommand(name, desc, obj?.str("argumentHint") ?: obj?.str("argument_hint").orEmpty(), AgentSlashKind.Skill)
        }
        return (cmds.filter { it.kind == AgentSlashKind.Command } + cmds.filter { it.kind == AgentSlashKind.Skill } + skills)
            .distinctBy { it.name.lowercase() }
    }

    override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?): String =
        existingId?.takeIf { UUID_RE.matches(it) && !AgentSessionLookup(client, endpoint).goneFromClaude(it) } ?: UUID.randomUUID().toString()

    override suspend fun runTurn(endpoint: AgentdEndpoint, request: TurnRequest, listener: AgentTurnListener) {
        val sessionId = request.sessionId
        val outgoing = MutableSharedFlow<String>(replay = 8, extraBufferCapacity = 8)
        val finished = CompletableDeferred<String?>()
        val acc = AgentTurnAccumulator(request.cwd, listener, request.toolLookup)
        var promptSent = false
        var apiError: String? = null

        val permissionMode = AgentExecutionPolicy.claudePermissionMode(request.mode, request.permission, request.slashCommand?.name)

        coroutineScope {
            val wsJob = launch {
                try {
                    client.collectSequencedWebSocket(
                        endpoint = endpoint,
                        pathBuilder = { since -> buildSessionQuery(sessionId, request, permissionMode, since) },
                        isDone = { finished.isCompleted },
                        onSeq = request.onSeq,
                        outgoing = outgoing,
                        onText = { frame ->
                            val msg = runCatching { AgentdJson.parseObject(frame) }.getOrNull() ?: return@collectSequencedWebSocket
                            val data = when (msg.str("type")) {
                                "bridge_state", "state" -> {
                                    when (msg.str("event")) {
                                        "attached" -> if (!promptSent) {
                                            promptSent = true
                                            outgoing.tryEmit(buildPromptFrame(request.prompt, request.attachments))
                                        }
                                        "exited" -> if (promptSent && !finished.isCompleted) {
                                            finished.complete(msg.str("error")?.ifBlank { null } ?: "Claude stopped before it had answered")
                                        }
                                    }
                                    return@collectSequencedWebSocket
                                }
                                "bridge_error" -> {
                                    if (!finished.isCompleted) finished.complete(msg.str("error") ?: "Claude session error")
                                    return@collectSequencedWebSocket
                                }
                                "bridge_line" -> msg.obj("data") ?: return@collectSequencedWebSocket
                                else -> msg
                            }
                            // A helper agent's: what it runs is told, its words and its context are its own.
                            val helper = data.str("parent_tool_use_id") != null
                            when (data.str("type")) {
                                "stream_event" -> {
                                    val event = data.obj("event")?.takeUnless { helper } ?: return@collectSequencedWebSocket
                                    if (event.str("type") == "content_block_delta") {
                                        val delta = event.obj("delta") ?: return@collectSequencedWebSocket
                                        when (delta.str("type")) {
                                            "text_delta" -> acc.appendText(delta.str("text").orEmpty())
                                            "thinking_delta" -> acc.appendReasoning(delta.str("thinking").orEmpty())
                                        }
                                    }
                                }
                                "assistant" -> {
                                    val message = data.obj("message")
                                    claudeTokens(message?.obj("usage"))?.takeUnless { helper }?.let { listener.onUsage(ContextUsageSnapshot(contextTokens = it)) }
                                    val content = message?.arr("content").orEmpty()
                                    val isSynthetic = message?.str("model") == "<synthetic>"
                                    val joinedText = content.mapNotNull { it.asObj()?.takeIf { b -> b.str("type") == "text" }?.str("text") }.joinToString("\n").trim()
                                    val reasoning = acc.currentReasoning().ifEmpty { content.mapNotNull { it.asObj()?.takeIf { b -> b.str("type") == "thinking" }?.str("thinking") }.joinToString("\n").trim() }
                                    if (joinedText.isNotEmpty() && !helper && (isSynthetic || acc.currentText().isEmpty())) {
                                        acc.finalizeStep(joinedText, reasoning)
                                    }
                                    if (data.bool("isApiErrorMessage") == true && joinedText.isNotEmpty()) {
                                        apiError = joinedText
                                    }
                                    content.forEach { blockEl ->
                                        val block = blockEl.asObj() ?: return@forEach
                                        if (block.str("type") == "tool_use") {
                                            val id = block.str("id") ?: return@forEach
                                            acc.recordToolCall(id, block.str("name") ?: "tool", block.obj("input"))
                                        }
                                    }
                                }
                                "user" -> data.obj("message")?.arr("content")?.forEach { blockEl ->
                                    val block = blockEl.asObj() ?: return@forEach
                                    if (block.str("type") == "tool_result") {
                                        val id = block.str("tool_use_id") ?: return@forEach
                                        acc.recordToolResult(id, "tool", resultText(block), block.bool("is_error") == true, block.arr("structuredPatch"))
                                    }
                                }
                                "system" -> when (data.str("subtype")) {
                                    "local_command" -> extractLocalCommandOutput(data.str("content").orEmpty())?.let(acc::appendText)
                                    "api_retry" -> if (!helper) listener.retries(data.int("error_status"), data.str("error"), data.int("attempt"), data.int("max_retries"), data.long("retry_delay_ms"))
                                    "compact_boundary" -> { listener.onCompacted(); if (acc.currentText().isEmpty()) acc.appendText("Conversation compacted.") }
                                }
                                "control_request" -> {
                                    val req = data.obj("request") ?: return@collectSequencedWebSocket
                                    val id = data.str("request_id") ?: req.str("tool_use_id") ?: return@collectSequencedWebSocket
                                    val tool = req.str("tool_name") ?: "permission"
                                    val input = req.obj("input")
                                    when (tool) {
                                        "AskUserQuestion" -> {
                                            val structured = AgentQuestionBridge.fromClaude(id, sessionId, input)
                                            if (structured != null) listener.onQuestionNeeded(structured)
                                            else listener.onApprovalNeeded(AgentPendingAction(id, kind, sessionId, "question", "Question needed", ""))
                                        }
                                        "ExitPlanMode" -> listener.onApprovalNeeded(AgentPendingAction(id, kind, sessionId, "plan", "Approve plan?", input?.str("plan").orEmpty()))
                                        else -> listener.onPermissionRequest(AgentPermissionBridge.fromClaude(id, sessionId, tool, input, request.toolLookup))
                                    }
                                }
                                "control_cancel_request" -> data.str("request_id")?.let(listener::onApprovalResolved)
                                "result" -> if (promptSent) {
                                    emitClaudeResultUsage(data, request.modelId, listener)
                                    val isErr = data.bool("is_error") == true
                                    finished.complete(if (isErr) data.str("result") ?: apiError ?: "Claude turn failed" else null)
                                }
                                "error" -> finished.complete(data.str("error") ?: "Claude session error")
                            }
                        },
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Throwable) {
                    if (!finished.isCompleted) finished.complete(failed.message ?: "Claude stream failed")
                }
            }

            val err = try { finished.await() } finally { wsJob.cancel() }
            if (err != null) listener.onError(err)
            else listener.onComplete(acc.currentText(), acc.currentReasoning())
        }
    }

    override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) {
        runCatching { client.postJson(endpoint, "/api/claude/sessions/$sessionId/kill") }
    }

    override suspend fun fetchToolDetail(endpoint: AgentdEndpoint, sessionId: String, callId: String): String? =
        runCatching {
            val entry = client.getJson(endpoint, "/api/claude/sessions/$sessionId/tool-result?media=refs&tool_use_id=${AgentdJson.encodeQuery(callId)}").obj("entry")
            val block = entry?.obj("message")?.arr("content")?.mapNotNull { it.asObj() }?.firstOrNull { it.str("type") == "tool_result" && it.str("tool_use_id") == callId }
            block?.let(::resultText)?.takeIf { it.isNotBlank() } ?: entry?.str("toolUseResult")?.takeIf { it.isNotBlank() }
        }.getOrNull()

    private fun buildPromptFrame(prompt: String, attachments: List<AssistantAttachment>): String {
        val content = buildJsonArray {
            attachments.forEach { file ->
                val b64 = AgentAttachmentEncoder.readBase64Image(file) ?: return@forEach
                add(buildJsonObject {
                    put("type", "image")
                    put("source", buildJsonObject { put("type", "base64"); put("media_type", file.mimeType); put("data", b64) })
                })
            }
            if (prompt.isNotBlank() || attachments.isEmpty()) {
                add(buildJsonObject { put("type", "text"); put("text", prompt.ifBlank { "See the attached file." }) })
            }
        }
        return buildJsonObject {
            put("type", "user")
            put("uuid", UUID.randomUUID().toString())
            put("message", buildJsonObject { put("role", "user"); put("content", content) })
        }.toString()
    }

    private fun buildSessionQuery(sessionId: String, request: TurnRequest, permissionMode: String, since: Long): String = buildString {
        append("/api/claude/session?id=").append(AgentdJson.encodeQuery(sessionId))
        append("&preview=1&since=").append(since).append("&cwd=").append(AgentdJson.encodeQuery(request.cwd))
        if (!request.modelId.isNullOrBlank()) append("&model=").append(AgentdJson.encodeQuery(request.modelId))
        if (!request.effort.isNullOrBlank()) append("&effort=").append(AgentdJson.encodeQuery(request.effort.lowercase()))
        append("&permission_mode=").append(AgentdJson.encodeQuery(permissionMode))
        append("&policy_enforced=").append(if (AgentExecutionPolicy.claudeEnforcePolicy(request.mode, request.permission, request.slashCommand?.name)) "1" else "0")
    }

    private fun claudeTokens(usage: JsonObject?): Long? = usage?.let { u ->
        ((u.long("input_tokens") ?: 0L) + (u.long("cache_read_input_tokens") ?: 0L) + (u.long("cache_creation_input_tokens") ?: 0L) + (u.long("output_tokens") ?: 0L)).takeIf { it > 0L }
    }

    private fun emitClaudeResultUsage(data: JsonObject, modelId: String?, listener: AgentTurnListener) {
        val total = claudeTokens(data.obj("usage"))
        val modelUsage = data.obj("modelUsage")
        val entry = modelUsage?.let { mu -> (modelId?.let { mu.obj(it) } ?: mu.values.firstOrNull { it.asObj()?.long("contextWindow")?.let { w -> w > 0L } == true }?.asObj() ?: mu.values.firstOrNull()?.asObj()) }
        val snap = ContextUsageSnapshot(contextWindow = entry?.long("contextWindow"), maxOutput = entry?.long("maxOutputTokens"), sessionTotalTokens = total)
        if (snap.contextWindow != null || snap.maxOutput != null || snap.sessionTotalTokens != null) listener.onUsage(snap)
    }

    private fun extractLocalCommandOutput(raw: String): String? {
        val stdout = if ("<local-command-stdout>" in raw) raw.substringAfter("<local-command-stdout>").substringBefore("</local-command-stdout>").trim() else ""
        val stderr = if ("<local-command-stderr>" in raw) raw.substringAfter("<local-command-stderr>").substringBefore("</local-command-stderr>").trim() else ""
        return listOf(stdout, stderr).filter { it.isNotEmpty() }.joinToString("\n").ifEmpty {
            if ("<local-command-" in raw) null else raw.trim().ifEmpty { null }
        }
    }

    private fun resultText(block: JsonObject): String {
        val direct = block.str("content")
        if (direct != null) return direct
        val arr: JsonArray = block.arr("content") ?: return ""
        return arr.mapNotNull { it.asObj()?.str("text") }.joinToString("\n")
    }

    companion object {
        private const val INFO_TIMEOUT_MS = 60_000L
        private val UUID_RE = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }
}
