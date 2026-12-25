package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentCheckpointSummary
import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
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
    /** Fetches installation, daemon, and authentication status for one coding agent. */
    suspend fun fetchStatus(endpoint: AgentdEndpoint, kind: CodingAgentKind): CodingAgentStatus {
        val raw = client.getJson(endpoint, "${kind.apiPrefix}/status")
        val auth = raw.obj("auth")
        val signedIn = when {
            auth != null -> auth.bool("loggedIn") ?: auth.bool("logged_in")
            raw.bool("has_key") != null -> raw.bool("has_key")
            raw.bool("logged_in") != null -> raw.bool("logged_in")
            else -> null
        }
        val accountLabel = auth?.str("email")
            ?: auth?.str("authMethod")
            ?: raw.str("provider")?.takeIf { it.isNotBlank() }
        return CodingAgentStatus(
            kind = kind,
            installed = raw.bool("installed") == true,
            running = raw.bool("running") == true,
            starting = raw.bool("starting") == true,
            version = raw.str("version")?.takeIf { it.isNotBlank() },
            binary = raw.str("binary") ?: raw.str("bin_path"),
            signedIn = signedIn,
            accountLabel = accountLabel,
            error = raw.str("error")?.takeIf { it.isNotBlank() },
            installJob = parseInstallJob(raw.obj("job")),
        )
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
        val body = buildJsonObject { put("delete_data", purgeData) }
        val res = client.postJson(endpoint, "${kind.apiPrefix}/cli/uninstall", body)
        if (res.bool("success") == false) {
            error(res.str("error") ?: "Could not uninstall ${kind.displayName}")
        }
        return parseInstallJob(res.obj("job")) ?: AgentInstallJob(kind = "uninstall", running = true)
    }

    /** Reads the active or most recent CLI install/update/uninstall job for [kind]. */
    suspend fun fetchInstallJob(endpoint: AgentdEndpoint, kind: CodingAgentKind): AgentInstallJob? =
        parseInstallJob(client.getJson(endpoint, "${kind.apiPrefix}/cli/job").obj("job"))

    /** Starts or restarts a shared agent daemon (Claude has no global daemon, so only refreshes). */
    suspend fun startOrRestart(endpoint: AgentdEndpoint, kind: CodingAgentKind, restart: Boolean) {
        if (!kind.hasSharedDaemon) return
        val action = if (restart) "restart" else "start"
        val res = client.postJson(endpoint, "${kind.apiPrefix}/$action")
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

    /** Delivers the user's decision (`approve`, `deny`, or `answer`) to the waiting agent chat. */
    suspend fun answerAttention(
        endpoint: AgentdEndpoint,
        action: AgentPendingAction,
        decision: String,
        message: String = "",
    ) {
        val body = buildJsonObject {
            put("agent", action.agent.id)
            put("chat_id", action.chatId)
            put("item_id", action.id)
            put("action", decision)
            if (message.isNotBlank()) put("message", message)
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
        private const val MAX_LOG_LINES = 40
        private const val MAX_CHECKPOINT_PROMPT = 300

        internal fun parseInstallJob(obj: JsonObject?): AgentInstallJob? {
            if (obj == null) return null
            val tail = obj.str("log").orEmpty().lineSequence().toList().takeLast(MAX_LOG_LINES).joinToString("\n")
            return AgentInstallJob(
                kind = obj.str("kind") ?: "install",
                running = obj.bool("running") == true,
                exitCode = obj.int("exit_code"),
                logTail = tail,
            )
        }

        internal fun parseAttentionChats(chats: kotlinx.serialization.json.JsonArray): List<AgentPendingAction> =
            buildList {
                chats.forEach { element ->
                    val chat = element.asObj() ?: return@forEach
                    val agent = chat.str("agent")?.let(CodingAgentKind::of) ?: return@forEach
                    val chatId = chat.str("chat_id") ?: return@forEach
                    val waiting = chat.arr("waiting") ?: return@forEach
                    waiting.forEach { itemEl ->
                        val item = itemEl.asObj() ?: return@forEach
                        val id = item.str("id") ?: return@forEach
                        val options = item.arr("options")?.mapNotNull { opt ->
                            opt.asObj()?.str("label") ?: (opt as? kotlinx.serialization.json.JsonPrimitive)?.content
                        }.orEmpty()
                        add(
                            AgentPendingAction(
                                id = id,
                                agent = agent,
                                chatId = chatId,
                                kind = item.str("kind") ?: "approval",
                                title = item.str("title") ?: item.str("tool") ?: "Waiting for your answer",
                                detail = item.str("full") ?: item.str("text").orEmpty(),
                                options = options,
                            ),
                        )
                    }
                }
            }
    }
}
