package dev.icode.mobile.data.agents

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Whether an agent's own session is gone, asked before each message (docs/chat-memory.md). Only the agent's word that
 * it does not have that session counts. Any other trouble is not taken for it: the turn then meets it, and says it.
 */
internal class AgentSessionLookup(private val client: AgentdClient, private val endpoint: AgentdEndpoint) {
    /** OpenCode and LarpCode, whose server answers under [api]. */
    suspend fun goneFromOpenCode(api: String, id: String): Boolean = said {
        try {
            client.getJson(endpoint, "$api/x/session/$id")
            false
        } catch (refused: AgentdHttpException) {
            refused.statusCode == 404 && "SessionNotFound" in refused.body
        }
    }

    suspend fun goneFromCodex(id: String): Boolean = said {
        refusal("/api/codex/rpc", "thread/read", "threadId", id)?.let { words -> CODEX_GONE.any { it in words.lowercase() } } == true
    }

    /** The service gives a session's subagents with the size of its transcript, where there is one. */
    suspend fun goneFromClaude(id: String): Boolean = said {
        val answer = client.getJson(endpoint, "/api/claude/sessions/$id/subagents")
        answer.bool("success") == true && answer.long("size_bytes") == null
    }

    suspend fun goneFromDsh(id: String): Boolean = said {
        refusal("/api/dsh/rpc", "session/resume", "sessionId", id)?.contains("does not exist") == true
    }

    /** Why [method] was refused for the session [id]; null when it was not. */
    private suspend fun refusal(path: String, method: String, key: String, id: String): String? {
        val answer = client.postJson(endpoint, path, buildJsonObject { put("method", method); put("params", buildJsonObject { put(key, id) }) }, timeoutMs = TIMEOUT_MILLIS)
        return if (answer.bool("success") == false) answer.str("error").orEmpty() else null
    }

    private suspend fun said(ask: suspend () -> Boolean): Boolean = try {
        ask()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    private companion object {
        /** As long as an agent may take to start. */
        const val TIMEOUT_MILLIS = 120_000L
        val CODEX_GONE = listOf("thread not loaded", "thread not found", "no rollout found")
    }
}
