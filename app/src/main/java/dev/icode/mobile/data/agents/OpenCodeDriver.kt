package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentModeOption
import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.AgentSlashKind
import dev.icode.mobile.domain.CodingAgentKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Native OpenCode v2 driver speaking the shared `opencode serve` daemon proxied at `/api/opencode/x/`.
 */
internal class OpenCodeDriver(private val client: AgentdClient) : AgentSessionDriver {
    override val kind: CodingAgentKind = CodingAgentKind.OpenCode

    override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String): List<AgentModelOption> {
        var data = client.getJson(endpoint, "/api/opencode/x/model").arr("data")
        if (data.isNullOrEmpty()) {
            delay(SKILL_RETRY_MS)
            data = client.getJson(endpoint, "/api/opencode/x/model").arr("data")
        }
        if (data.isNullOrEmpty()) return emptyList()
        var providerArr = runCatching { client.getJson(endpoint, "/api/opencode/x/provider").arr("data") }.getOrNull()
        if (providerArr.isNullOrEmpty()) {
            delay(SKILL_RETRY_MS)
            providerArr = runCatching { client.getJson(endpoint, "/api/opencode/x/provider").arr("data") }.getOrNull()
        }
        val providerNames = providerArr.orEmpty().mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            id to (obj.str("name") ?: id)
        }.toMap()
        val defaultId = runCatching {
            client.getJson(endpoint, "/api/opencode/x/model/default").obj("data")?.let { d ->
                val p = d.str("providerID") ?: return@let null
                val m = d.str("id") ?: d.str("modelID") ?: return@let null
                "$p/$m"
            }
        }.getOrNull()
        return OpenCodeWire.parseModels(data, providerNames, defaultId)
    }

    override suspend fun listModes(endpoint: AgentdEndpoint, cwd: String): List<AgentModeOption> {
        var lastError: Throwable? = null
        repeat(MODE_ATTEMPTS) { attempt ->
            val result = runCatching { OpenCodeWire.parseModes(client.getJson(endpoint, "/api/opencode/x/agent").arr("data")) }
            val parsed = result.getOrNull()
            if (!parsed.isNullOrEmpty()) return parsed
            lastError = result.exceptionOrNull()
            if (attempt < MODE_ATTEMPTS - 1) delay(SKILL_RETRY_MS)
        }
        lastError?.let { throw it }
        return emptyList()
    }

    override suspend fun listSlashCommands(endpoint: AgentdEndpoint, cwd: String, forceRefresh: Boolean): List<AgentSlashCommand> {
        val q = if (cwd.isNotBlank()) "?directory=${AgentdJson.encodeQuery(cwd)}" else ""
        val commands = OpenCodeWire.parseCommands(runCatching { client.getJson(endpoint, "/api/opencode/x/command$q").arr("data") }.getOrNull())
        val cmdNames = commands.map { it.name.lowercase() }.toSet()
        var skills = OpenCodeWire.parseSkills(runCatching { client.getJson(endpoint, "/api/opencode/x/skill$q").arr("data") }.getOrNull(), cmdNames)
        if (skills.isEmpty()) {
            delay(SKILL_RETRY_MS)
            skills = OpenCodeWire.parseSkills(runCatching { client.getJson(endpoint, "/api/opencode/x/skill$q").arr("data") }.getOrNull(), cmdNames)
        }
        return commands + skills
    }

    override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?): String {
        if (!existingId.isNullOrBlank() && existingId.startsWith("ses_")) return existingId
        val sessionId = OpenCodeWire.newId("ses", descending = true)
        val body = buildJsonObject {
            put("id", sessionId)
            put("location", buildJsonObject { put("directory", cwd) })
        }
        client.postJson(endpoint, "/api/opencode/x/session", body)
        return sessionId
    }

    override suspend fun runTurn(endpoint: AgentdEndpoint, request: TurnRequest, listener: AgentTurnListener) {
        val sessionId = request.sessionId
        if (!request.modelId.isNullOrBlank()) {
            OpenCodeWire.modelRefJson(request.modelId, request.effort)?.let { ref ->
                runCatching {
                    client.postJson(endpoint, "/api/opencode/x/session/$sessionId/model", buildJsonObject { put("model", ref) })
                }
            }
        }
        if (!request.mode.isNullOrBlank()) {
            runCatching {
                client.postJson(endpoint, "/api/opencode/x/session/$sessionId/agent", buildJsonObject { put("agent", request.mode) })
            }
        }
        val autoApprove = AgentExecutionPolicy.openCodeAutoApprove(request.mode, request.permission)
        val state = OpenCodeTurnState(sessionId, request.cwd, listener, request.toolLookup)
        val sseReady = CompletableDeferred<Unit>()
        var done = false

        coroutineScope {
            val streamJob = launch {
                client.collectSse(
                    endpoint = endpoint,
                    path = "/api/opencode/x/event",
                    onConnected = { sseReady.complete(Unit) },
                ) { eventName, data ->
                    if (done) return@collectSse
                    val envelope = runCatching { AgentdJson.parseObject(data) }.getOrNull() ?: return@collectSse
                    val type = envelope.str("type") ?: eventName ?: return@collectSse
                    val payload = envelope.obj("data") ?: envelope.obj("properties") ?: envelope
                    val targetSession = payload.str("sessionID") ?: payload.obj("form")?.str("sessionID") ?: payload.str("session_id")
                    if (targetSession != null && targetSession != sessionId) return@collectSse
                    if (autoApprove && (type == "permission.asked" || type == "permission.updated")) {
                        val reqId = payload.str("id")
                        if (!reqId.isNullOrBlank()) {
                            runCatching {
                                client.postJson(
                                    endpoint,
                                    "/api/opencode/x/session/$sessionId/permission/$reqId/reply",
                                    buildJsonObject { put("decision", "once") },
                                )
                            }
                            return@collectSse
                        }
                    }
                    if (state.apply(type, payload)) {
                        done = true
                        throw TurnFinishedSignal()
                    }
                }
            }

            try {
                withTimeoutOrNull(SSE_CONNECT_TIMEOUT_MS) { sseReady.await() }
                dispatchTurn(endpoint, sessionId, request)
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

        val err = state.failedMessage
        if (err != null) {
            listener.onError(err)
            return
        }
        if (!state.sawUsage) {
            runCatching {
                val data = client.getJson(endpoint, "/api/opencode/x/session/$sessionId/message?limit=5&order=desc").arr("data")
                data?.firstNotNullOfOrNull { el ->
                    val obj = el.asObj()
                    OpenCodeWire.extractOpenCodeTokens(obj?.obj("tokens") ?: obj?.obj("usage") ?: obj?.obj("data")?.obj("tokens"))
                }
            }.getOrNull()?.let(listener::onUsage)
        }
        listener.onComplete(state.finalText(), state.finalReasoning())
    }

    override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) {
        runCatching { client.postJson(endpoint, "/api/opencode/x/session/$sessionId/interrupt") }
    }

    override suspend fun listRunningCommands(endpoint: AgentdEndpoint, sessionId: String): List<AgentRunningCommand> {
        val raw = runCatching { client.getJson(endpoint, "/api/opencode/commands?session_id=$sessionId") }.getOrNull() ?: return emptyList()
        return raw.arr("commands").orEmpty().mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            AgentRunningCommand(id = id, command = obj.str("command") ?: obj.str("title").orEmpty(), startedAt = obj.long("started_at") ?: 0L)
        }
    }

    override suspend fun killCommand(endpoint: AgentdEndpoint, sessionId: String, commandId: String): Boolean =
        runCatching {
            client.deleteJson(endpoint, "/api/opencode/x/shell/$commandId")
            true
        }.getOrDefault(false)

    override suspend fun fetchToolDetail(endpoint: AgentdEndpoint, sessionId: String, callId: String): String? =
        runCatching {
            val res = client.getJson(endpoint, "/api/opencode/x/session/$sessionId/message?limit=40&order=desc")
            res.arr("data")?.firstOrNull { callId in it.toString() }?.toString() ?: res.toString()
        }.getOrNull()

    private suspend fun dispatchTurn(endpoint: AgentdEndpoint, sessionId: String, request: TurnRequest) {
        val files = buildJsonArray {
            request.attachments.forEach { file ->
                val b64 = AgentAttachmentEncoder.readBase64Image(file) ?: return@forEach
                add(buildJsonObject {
                    put("uri", "data:${file.mimeType};base64,$b64")
                    put("name", file.name)
                    put("source", buildJsonObject { put("type", "inline") })
                })
            }
        }
        val slash = request.slashCommand
        if (slash?.kind == AgentSlashKind.Command) {
            client.postJson(endpoint, "/api/opencode/x/session/$sessionId/command", buildJsonObject {
                put("name", slash.name)
                put("text", request.slashArgs)
                if (files.isNotEmpty()) put("files", files)
            })
        } else {
            val text = if (slash?.kind == AgentSlashKind.Skill) {
                AgentExecutionPolicy.skillPromptText(slash, request.slashArgs, request.textAttachments)
            } else {
                request.prompt.ifBlank { "See the attached file." }
            }
            client.postJson(endpoint, "/api/opencode/x/session/$sessionId/prompt", buildJsonObject {
                put("id", OpenCodeWire.newId("msg", descending = false))
                put("text", text)
                if (files.isNotEmpty()) put("files", files)
                if (slash?.kind == AgentSlashKind.Skill) {
                    put("skills", buildJsonArray { add(buildJsonObject { put("id", slash.name) }) })
                }
            })
        }
    }

    private class TurnFinishedSignal : CancellationException("turn finished")

    companion object {
        private const val SSE_CONNECT_TIMEOUT_MS = 4_000L
        private const val SKILL_RETRY_MS = 1_200L
        private const val MODE_ATTEMPTS = 3
    }
}
