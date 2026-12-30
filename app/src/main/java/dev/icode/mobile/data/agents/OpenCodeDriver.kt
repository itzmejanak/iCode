package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentModeOption
import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.AgentSlashKind
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ContextUsageSnapshot
import dev.icode.mobile.domain.LarpCodeEgressState
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Native OpenCode v2 driver shared by OpenCode and protocol-compatible forks (such as LarpCode).
 */
internal class OpenCodeDriver(
    private val client: AgentdClient,
    override val kind: CodingAgentKind = CodingAgentKind.OpenCode,
    private val onEgressUpdated: ((LarpCodeEgressState) -> Unit)? = null,
    private val autoRetryPollMs: Long = LarpCodeAutoRetry.POLL_INTERVAL_MS,
    private val autoRetrySettleMs: Long = LarpCodeAutoRetry.SETTLE_DELAY_MS,
    private val autoResumeSettleMs: Long = LarpCodeAutoRetry.AUTO_RESUME_SETTLE_TIMEOUT_MS,
    private val autoRetryFailedGraceMs: Long = LarpCodeAutoRetry.FAILED_EGRESS_GRACE_MS,
    private val autoRetryRotationTimeoutMs: Long = LarpCodeAutoRetry.ROTATION_WAIT_TIMEOUT_MS,
) : AgentSessionDriver {
    private val api get() = kind.apiPrefix

    override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String): List<AgentModelOption> {
        var data = client.getJson(endpoint, "$api/x/model").arr("data")
        if (data.isNullOrEmpty()) {
            delay(SKILL_RETRY_MS)
            data = client.getJson(endpoint, "$api/x/model").arr("data")
        }
        if (data.isNullOrEmpty()) return emptyList()
        var providerArr = runCatching { client.getJson(endpoint, "$api/x/provider").arr("data") }.getOrNull()
        if (providerArr.isNullOrEmpty()) {
            delay(SKILL_RETRY_MS)
            providerArr = runCatching { client.getJson(endpoint, "$api/x/provider").arr("data") }.getOrNull()
        }
        val providerNames = providerArr.orEmpty().mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            id to (obj.str("name") ?: id)
        }.toMap()
        val defaultId = runCatching {
            client.getJson(endpoint, "$api/x/model/default").obj("data")?.let { d ->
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
            val result = runCatching { OpenCodeWire.parseModes(client.getJson(endpoint, "$api/x/agent").arr("data")) }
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
        val commands = OpenCodeWire.parseCommands(runCatching { client.getJson(endpoint, "$api/x/command$q").arr("data") }.getOrNull())
        val cmdNames = commands.map { it.name.lowercase() }.toSet()
        var skills = OpenCodeWire.parseSkills(runCatching { client.getJson(endpoint, "$api/x/skill$q").arr("data") }.getOrNull(), cmdNames)
        if (skills.isEmpty()) {
            delay(SKILL_RETRY_MS)
            skills = OpenCodeWire.parseSkills(runCatching { client.getJson(endpoint, "$api/x/skill$q").arr("data") }.getOrNull(), cmdNames)
        }
        return commands + skills
    }

    override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?): String {
        if (existingId?.startsWith("ses_") == true && !AgentSessionLookup(client, endpoint).goneFromOpenCode(api, existingId)) return existingId
        val sessionId = OpenCodeWire.newId("ses", descending = true)
        val body = buildJsonObject {
            put("id", sessionId)
            put("location", buildJsonObject { put("directory", cwd) })
        }
        client.postJson(endpoint, "$api/x/session", body)
        return sessionId
    }

    override suspend fun runTurn(endpoint: AgentdEndpoint, request: TurnRequest, listener: AgentTurnListener) {
        val sessionId = request.sessionId
        if (!request.modelId.isNullOrBlank()) {
            OpenCodeWire.modelRefJson(request.modelId, request.effort)?.let { ref -> runCatching { client.postJson(endpoint, "$api/x/session/$sessionId/model", buildJsonObject { put("model", ref) }) } }
        }
        if (!request.mode.isNullOrBlank()) runCatching { client.postJson(endpoint, "$api/x/session/$sessionId/agent", buildJsonObject { put("agent", request.mode) }) }
        val rules = if (request.noTools) AgentExecutionPolicy.openCodeNoTools() else AgentExecutionPolicy.openCodeSessionPermissions(request.mode, request.permission, request.slashCommand?.name)
        runCatching { client.patchJson(endpoint, "$api/x/session/$sessionId", buildJsonObject { put("permissions", rules) }) }.onFailure { if (request.noTools) throw it }
        if (AgentExecutionPolicy.isPlanMode(request.mode, request.slashCommand?.name) || request.permission != AssistantPermission.FullAccess) clearSavedPermissions(endpoint)
        val state = OpenCodeTurnState(sessionId, request.cwd, listener, request.toolLookup, kind, onEgressUpdated)
        var lastExitIp = if (kind == CodingAgentKind.LarpCode) LarpCodeAutoRetry.currentExitIp(client, endpoint) else null
        var recoveryWave = 0; var sendLegacyPrompt = false
        while (true) {
            val sseReady = CompletableDeferred<Unit>(); val dispatched = AtomicBoolean(false); var done = false
            var legacyRetryPlan: LarpCodeAutoRetry.RecoveryPlan.WaitForInFlightRotationThenPrompt? = null
            val streamErr = coroutineScope {
                var watchdogJob: Job? = null
                lateinit var streamJob: Job
                streamJob = launch {
                    client.collectSse(endpoint = endpoint, path = "$api/x/event", onConnected = { sseReady.complete(Unit) }) { eventName, data ->
                        if (done) return@collectSse
                        val envelope = runCatching { AgentdJson.parseObject(data) }.getOrNull() ?: return@collectSse
                        val type = envelope.str("type") ?: eventName ?: return@collectSse
                        val payload = envelope.obj("data") ?: envelope.obj("properties") ?: envelope
                        val targetSession = payload.str("sessionID") ?: payload.obj("form")?.str("sessionID") ?: payload.str("session_id")
                        if (type != "larpcode.egress.updated" && targetSession != null && targetSession != sessionId) return@collectSse
                        if (!dispatched.get() && (type == "session.idle" || type.startsWith("session.execution."))) return@collectSse
                        val finished = state.apply(type, payload)
                        if (!state.awaitingAutoResume) watchdogJob?.cancel()
                        if (!finished) return@collectSse
                        val errMsg = state.failedMessage
                        if (kind == CodingAgentKind.LarpCode && errMsg != null) {
                            when (val plan = LarpCodeAutoRetry.planRecovery(client, endpoint, state.failedErrorType, errMsg, lastExitIp, state.sawEgressRotating, recoveryWave, onEgressUpdated)) {
                                is LarpCodeAutoRetry.RecoveryPlan.WaitForServerAutoResume -> {
                                    recoveryWave++; state.beginAutoResumeWait(plan.egress, plan.stepLabel); watchdogJob?.cancel()
                                    watchdogJob = launch {
                                        val timeoutErr = LarpCodeAutoRetry.watchAutoResume(
                                            client, endpoint, errMsg, { state.awaitingAutoResume && !done }, { state.lastEgress },
                                            state::notePolledEgress, autoRetryPollMs, autoResumeSettleMs, autoRetryFailedGraceMs, autoRetryRotationTimeoutMs,
                                        )
                                        if (timeoutErr != null && state.awaitingAutoResume && !done) { state.failAutoResumeWait(timeoutErr); done = true; streamJob.cancel() }
                                    }
                                    return@collectSse
                                }
                                is LarpCodeAutoRetry.RecoveryPlan.WaitForInFlightRotationThenPrompt -> { legacyRetryPlan = plan; done = true; throw TurnFinishedSignal() }
                                is LarpCodeAutoRetry.RecoveryPlan.FailNow -> state.replaceFailure(plan.message)
                            }
                        }
                        done = true; throw TurnFinishedSignal()
                    }
                }
                try {
                    withTimeoutOrNull(SSE_CONNECT_TIMEOUT_MS) { sseReady.await() }
                    dispatched.set(true)
                    if (sendLegacyPrompt && state.sawActivity) {
                        client.postJson(endpoint, "$api/x/session/$sessionId/prompt", buildJsonObject { put("id", OpenCodeWire.newId("msg", descending = false)); put("text", "Continue from where the previous step left off.") })
                    } else dispatchTurn(endpoint, sessionId, request)
                    streamJob.join(); null
                } catch (_: TurnFinishedSignal) { streamJob.cancel(); null }
                catch (cancelled: CancellationException) { streamJob.cancel(); throw cancelled }
                catch (failed: Throwable) { streamJob.cancel(); failed.message ?: "${kind.displayName} turn failed" }
                finally { watchdogJob?.cancel() }
            }
            if (streamErr != null) { listener.onError(streamErr); return }
            val pending = legacyRetryPlan
            if (pending != null) {
                val ready = LarpCodeAutoRetry.waitForInFlightRotationReady(client, endpoint, pending.egress, recoveryWave + 1, autoRetryPollMs, autoRetryRotationTimeoutMs, autoRetrySettleMs, listener::onStep, onEgressUpdated)
                if (ready != null) {
                    if (!ready.exitIp.isNullOrBlank()) lastExitIp = ready.exitIp
                    recoveryWave++; sendLegacyPrompt = true; state.clearFailureForRetry(); continue
                }
                state.replaceFailure(LarpCodeAutoRetry.formatFailureMessage(state.failedMessage.orEmpty(), state.lastEgress ?: pending.egress))
            }
            break
        }

        val err = state.failedMessage
        if (err != null) {
            listener.onError(err)
            return
        }
        val openIds = state.openToolIds()
        if (!state.sawUsage || openIds.isNotEmpty()) {
            runCatching {
                val data = client.getJson(endpoint, "$api/x/session/$sessionId/message?limit=10&order=desc").arr("data")
                openIds.forEach { id ->
                    OpenCodeWire.extractToolOutcome(data, id)?.let { (out, failed) -> state.reconcileTool(id, out, failed) }
                }
                if (!state.sawUsage && data != null) {
                    for (el in data) {
                        val obj = el.asObj() ?: continue
                        val mType = obj.str("type")
                        if (mType == "compaction" && (obj.str("status") == "completed" || obj.bool("completed") == true || obj.obj("state")?.str("status") == "completed")) {
                            listener.onCompacted()
                            break
                        }
                        if (mType == "assistant" || (mType == null && (obj.obj("tokens") != null || obj.obj("usage") != null))) {
                            val tokens = OpenCodeWire.extractOpenCodeTokens(obj.obj("tokens") ?: obj.obj("usage") ?: obj.obj("data")?.obj("tokens"))
                            if (tokens != null) {
                                listener.onUsage(ContextUsageSnapshot(contextTokens = tokens))
                                break
                            }
                        }
                    }
                }
            }
        }
        listener.onComplete(state.finalText(), state.finalReasoning())
    }

    override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) {
        runCatching { client.postJson(endpoint, "$api/x/session/$sessionId/interrupt") }
    }

    override suspend fun listRunningCommands(endpoint: AgentdEndpoint, sessionId: String): List<AgentRunningCommand> {
        val raw = runCatching { client.getJson(endpoint, "$api/commands?session_id=$sessionId") }.getOrNull() ?: return emptyList()
        return raw.arr("commands").orEmpty().mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            AgentRunningCommand(id = id, command = obj.str("command") ?: obj.str("title").orEmpty(), startedAt = obj.long("started_at") ?: 0L)
        }
    }

    override suspend fun killCommand(endpoint: AgentdEndpoint, sessionId: String, commandId: String): Boolean =
        runCatching {
            client.deleteJson(endpoint, "$api/x/shell/$commandId")
            true
        }.getOrDefault(false)

    override suspend fun fetchToolDetail(endpoint: AgentdEndpoint, sessionId: String, callId: String): String? =
        runCatching {
            val res = client.getJson(endpoint, "$api/x/session/$sessionId/message?limit=80&order=desc")
            OpenCodeWire.extractToolDetail(res.arr("data"), callId)
        }.getOrNull()

    private suspend fun clearSavedPermissions(endpoint: AgentdEndpoint) {
        val saved = runCatching { client.getJson(endpoint, "$api/x/permission/saved").arr("data") }.getOrNull() ?: return
        saved.forEach { el ->
            val id = el.asObj()?.str("id")?.takeIf { it.isNotBlank() } ?: return@forEach
            runCatching { client.deleteJson(endpoint, "$api/x/permission/saved/${AgentdJson.encodeQuery(id)}") }
        }
    }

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
            client.postJson(endpoint, "$api/x/session/$sessionId/command", buildJsonObject {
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
            client.postJson(endpoint, "$api/x/session/$sessionId/prompt", buildJsonObject {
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
