package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentAuthStyle
import dev.icode.mobile.domain.AgentCheckpointSummary
import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.OpenCodeAuthRules
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Status, install/update/uninstall jobs, daemon lifecycle, cross-agent attention queue, and
 * pre-turn workspace checkpoints backed by `icode-agentd`.
 */
internal class AgentdManagement(private val client: AgentdClient) {
    /** Fetches installation, daemon, authentication, and custom-provider count for one coding agent. */
    suspend fun fetchStatus(
        endpoint: AgentdEndpoint,
        kind: CodingAgentKind,
        probeAccount: Boolean = false,
        fallbackProviderCount: Int = 0,
    ): CodingAgentStatus {
        val raw = client.getJson(endpoint, "${kind.apiPrefix}/status")
        val auth = raw.obj("auth")
        val signedIn = when {
            auth != null -> auth.bool("loggedIn") ?: auth.bool("logged_in")
            raw.bool("has_key") != null -> raw.bool("has_key")
            raw.bool("logged_in") != null -> raw.bool("logged_in")
            else -> null
        }
        val authMethod = auth?.str("authMethod")?.takeIf { it.isNotBlank() && !it.equals("none", ignoreCase = true) }
        val accountLabel = auth?.str("email")?.takeIf { it.isNotBlank() }
            ?: authMethod.takeIf { signedIn != false }
            ?: raw.str("provider")?.takeIf { it.isNotBlank() }
        val installed = raw.bool("installed") == true
        val running = raw.bool("running") == true
        var resolvedSignedIn = signedIn
        var resolvedLabel = accountLabel
        if (kind == CodingAgentKind.Codex && installed && (running || probeAccount) && resolvedSignedIn == null) {
            runCatching {
                client.postJson(
                    endpoint,
                    "/api/codex/rpc",
                    buildJsonObject {
                        put("method", "account/read")
                        put("params", buildJsonObject {})
                    },
                )
            }.getOrNull()?.let { rpc ->
                val acct = rpc.obj("result")?.obj("account")
                resolvedSignedIn = acct != null
                resolvedLabel = acct?.str("email")?.ifBlank { null }
                    ?: acct?.str("planType")?.ifBlank { null }
                    ?: acct?.str("type")?.ifBlank { null }
                    ?: resolvedLabel
            }
        }
        if (kind.capabilities.authStyle == AgentAuthStyle.MultiIntegration && installed && (running || probeAccount) && resolvedSignedIn == null) {
            val creds = runCatching { OpenCodeAuthClient(client).listCredentials(endpoint, kind) }.getOrNull()
            if (!creds.isNullOrEmpty()) {
                resolvedSignedIn = true
                resolvedLabel = OpenCodeAuthRules.accountSummary(creds)
            }
        }
        val providerCount = if (installed) fetchCustomProviderCount(endpoint, kind) ?: fallbackProviderCount else 0
        return CodingAgentStatus(
            kind = kind,
            installed = installed,
            running = running,
            starting = raw.bool("starting") == true,
            version = raw.str("version")?.takeIf { it.isNotBlank() },
            binary = raw.str("binary") ?: raw.str("bin_path"),
            signedIn = resolvedSignedIn,
            accountLabel = resolvedLabel,
            error = if (installed) raw.str("error")?.takeIf { it.isNotBlank() } else null,
            installJob = parseInstallJob(raw.obj("job")),
            providerCount = providerCount,
            updateAvailable = raw.bool("update_available") == true,
        )
    }

    /** Reads how many managed `icode-*` providers are stored inside [kind] so status persists across restarts. */
    private suspend fun fetchCustomProviderCount(endpoint: AgentdEndpoint, kind: CodingAgentKind): Int? {
        if (!kind.capabilities.supportsProviderSync) return 0
        if (kind == CodingAgentKind.DeepSeekHarness) {
            return runCatching {
                client.getJson(endpoint, "/api/dsh/config").obj("config")?.arr("custom_providers")
                    ?.count { it.asObj()?.str("id")?.startsWith(AgentProviderSync.MANAGED_PREFIX) == true }
            }.getOrNull()
        }
        val path = AgentProviderSync.restPath(kind)
        return runCatching {
            client.getJson(endpoint, path).arr("providers")
                ?.count { it.asObj()?.str("id")?.startsWith(AgentProviderSync.MANAGED_PREFIX) == true }
        }.getOrNull()
    }

    /** Queries all four coding-agent status endpoints concurrently. */
    suspend fun fetchAllStatuses(endpoint: AgentdEndpoint): Map<CodingAgentKind, CodingAgentStatus> = coroutineScope {
        CodingAgentKind.entries.map { kind ->
            async {
                kind to runCatching { fetchStatus(endpoint, kind) }
                    .getOrElse { failed -> CodingAgentStatus(kind = kind, error = failed.message ?: "Status check failed") }
            }
        }.awaitAll().toMap()
    }

    /** Starts an install or update job for [kind]; returns the server's initial job object. */
    suspend fun startInstall(endpoint: AgentdEndpoint, kind: CodingAgentKind, update: Boolean): AgentInstallJob {
        val action = if (update) "update" else "install"
        val res = client.postJson(endpoint, "${kind.apiPrefix}/cli/$action")
        if (res.bool("success") == false) {
            error(res.str("error") ?: "Could not start $action for ${kind.displayName}")
        }
        return parseInstallJob(res.obj("job")) ?: AgentInstallJob(kind = action, running = true)
    }

    /** Starts an uninstall job for [kind]; with [purgeData], deletes sign-in, settings, and chats. */
    suspend fun uninstall(endpoint: AgentdEndpoint, kind: CodingAgentKind, purgeData: Boolean): AgentInstallJob {
        val body = buildJsonObject {
            put("delete_data", purgeData)
            if (purgeData) put("delete_settings", true)
        }
        val res = client.postJson(endpoint, "${kind.apiPrefix}/cli/uninstall", body)
        if (res.bool("success") == false) {
            error(res.str("error") ?: "Could not uninstall ${kind.displayName}")
        }
        return parseInstallJob(res.obj("job")) ?: AgentInstallJob(kind = "uninstall", running = true, phase = "Removing files…")
    }

    /** Reads the active or most recent CLI install/update/uninstall job for [kind]. */
    suspend fun fetchInstallJob(endpoint: AgentdEndpoint, kind: CodingAgentKind): AgentInstallJob? =
        parseInstallJob(client.getJson(endpoint, "${kind.apiPrefix}/cli/job").obj("job"))

    /** Starts or restarts a shared agent daemon (Claude has no global daemon, so only refreshes). */
    suspend fun startOrRestart(endpoint: AgentdEndpoint, kind: CodingAgentKind, restart: Boolean) {
        if (!kind.hasSharedDaemon) return
        val action = if (restart) "restart" else "start"
        val res = client.postJson(
            endpoint,
            "${kind.apiPrefix}/$action",
            timeoutMs = kind.capabilities.startTimeoutMs,
        )
        if (res.bool("success") == false) {
            error(res.str("error") ?: "Could not $action ${kind.displayName}")
        }
    }

    /** Reads every pending approval or question across all managed coding-agent chats. */
    suspend fun fetchAttention(endpoint: AgentdEndpoint): List<AgentPendingAction> {
        val res = client.getJson(endpoint, "/api/attention")
        val chats = res.arr("chats") ?: return emptyList()
        return parseAttentionChats(chats)
    }

    /** Delivers the user's decision (`approve`, `approve_session`, `deny`, or `answer`) to the waiting agent chat. */
    suspend fun answerAttention(
        endpoint: AgentdEndpoint,
        action: AgentPendingAction,
        decision: String,
        message: String = "",
        answer: String = "",
        answers: Map<String, List<String>> = emptyMap(),
        custom: Map<String, String> = emptyMap(),
    ) {
        val body = buildJsonObject {
            put("agent", action.agent.id)
            put("chat_id", action.chatId)
            put("item_id", action.id)
            put("action", decision)
            if (message.isNotBlank()) put("message", message)
            if (answer.isNotBlank()) put("answer", answer)
            if (answers.isNotEmpty()) {
                put("answers", buildJsonObject {
                    answers.forEach { (k, vals) ->
                        put(k, kotlinx.serialization.json.buildJsonArray { vals.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                    }
                })
            }
            if (custom.isNotEmpty()) {
                put("custom", buildJsonObject { custom.forEach { (k, v) -> put(k, v) } })
            }
        }
        val res = client.postJson(endpoint, "/api/attention/answer", body)
        if (res.bool("success") == false) {
            error(res.str("error") ?: "Could not answer agent request")
        }
    }

    /** Lists recent workspace checkpoints recorded by `icode-agentd`. */
    suspend fun fetchCheckpoints(
        endpoint: AgentdEndpoint,
        projectPath: String,
        limit: Int = 30,
    ): List<AgentCheckpointSummary> {
        val encoded = AgentdJson.encodeQuery(projectPath)
        val res = client.getJson(endpoint, "/api/checkpoints/history?project=$encoded&limit=$limit")
        val list = res.arr("checkpoints") ?: return emptyList()
        return list.mapNotNull { item ->
            val obj = item.asObj() ?: return@mapNotNull null
            val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            AgentCheckpointSummary(
                id = id,
                createdAt = obj.long("created_at") ?: obj.long("timestamp") ?: 0L,
                message = obj.str("label") ?: obj.str("prompt") ?: obj.str("message").orEmpty(),
                fileCount = obj.int("file_count") ?: obj.int("files") ?: 0,
            )
        }
    }

    /** Records a lightweight pre-turn checkpoint for [projectPath] (best-effort caller handling). */
    suspend fun createTurnCheckpoint(
        endpoint: AgentdEndpoint,
        projectPath: String,
        key: String,
        prompt: String,
    ) {
        val body = buildJsonObject {
            put("project", projectPath)
            put("key", key)
            put("prompt", prompt.take(MAX_CHECKPOINT_PROMPT))
        }
        client.postJson(endpoint, "/api/checkpoints/turn", body)
    }

    /** Restores workspace files at [projectPath] back to checkpoint [checkpointId]. */
    suspend fun restoreCheckpoint(endpoint: AgentdEndpoint, projectPath: String, checkpointId: String) {
        val body = buildJsonObject {
            put("project", projectPath)
            put("id", checkpointId)
        }
        val res = client.postJson(endpoint, "/api/checkpoints/restore", body)
        if (res.bool("success") == false) {
            error(res.str("error") ?: "Could not restore checkpoint")
        }
    }

    companion object {
        private const val MAX_CHECKPOINT_PROMPT = 300

        internal fun parseInstallJob(obj: JsonObject?): AgentInstallJob? =
            AgentEventParser.formatInstallJob(obj)

        internal fun parseAttentionChats(chats: kotlinx.serialization.json.JsonArray): List<AgentPendingAction> =
            buildList {
                chats.forEach { element ->
                    val chat = element.asObj() ?: return@forEach
                    val agent = chat.str("agent")?.let(CodingAgentKind::of) ?: return@forEach
                    val chatId = chat.str("id")?.ifBlank { null } ?: chat.str("chat_id") ?: return@forEach
                    val waiting = chat.arr("waiting") ?: return@forEach
                    waiting.forEach { itemEl ->
                        val item = itemEl.asObj() ?: return@forEach
                        val id = item.str("id") ?: return@forEach
                        val kind = item.str("kind") ?: "approval"
                        val options = item.arr("options")?.mapNotNull { opt ->
                            opt.asObj()?.str("label") ?: (opt as? kotlinx.serialization.json.JsonPrimitive)?.content
                        }.orEmpty()
                        add(
                            AgentPendingAction(
                                id = id,
                                agent = agent,
                                chatId = chatId,
                                kind = kind,
                                title = item.str("title")?.ifBlank { null }
                                    ?: item.str("tool")?.takeIf { it.isNotBlank() && '/' !in it }
                                    ?: if (kind == "question") "Question" else "Approval needed",
                                detail = item.str("full")?.ifBlank { null }
                                    ?: item.str("text")?.ifBlank { null }
                                    ?: item.str("detail").orEmpty(),
                                options = options,
                            ),
                        )
                    }
                }
            }
    }
}
