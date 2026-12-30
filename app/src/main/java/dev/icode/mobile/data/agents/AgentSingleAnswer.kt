package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantTurnException
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.CodingAgentKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One answer from a coding agent outside every chat, as for a commit message: in a session of its own, in an empty
 * folder, deleted after it. What it is given can hold anybody's words, so the agent must not be able to act on them:
 * OpenCode and LarpCode have no tools at all, and the others are refused whatever they ask for. Those are not asked
 * while a chat has iCode's own tools open, for any session of an agent reaches them.
 */
internal class AgentSingleAnswer(
    private val client: AgentdClient,
    private val drivers: Map<CodingAgentKind, AgentSessionDriver>,
    private val paths: GuestPaths,
    private val ready: suspend () -> AgentdEndpoint,
    private val installed: suspend (AgentdEndpoint, CodingAgentKind) -> Boolean,
    private val chatWorking: () -> Boolean,
    private val attention: AgentAttentionHub? = null,
    private val timeoutMillis: Long = 180_000L,
    private val againMillis: Long = 500L,
) {
    suspend fun ask(kind: CodingAgentKind, model: String?, prompt: String): String {
        val name = kind.displayName
        val driver = drivers.getValue(kind)
        if (!kind.capabilities.isOpenCodeProtocol && chatWorking()) throw AssistantTurnException("$name can write once the agent at work in a chat has finished")
        val ep = try {
            ready()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            throw AssistantTurnException(failed.message ?: "$name could not be started")
        }
        if (!installed(ep, kind)) throw AssistantTurnException("$name is not installed: choose another model")
        paths.hostOf(FOLDER).mkdirs()
        // Seen through even when the writing is stopped meanwhile: a session nobody knows of is never deleted.
        val session = withContext(NonCancellable) { driver.ensureSession(ep, FOLDER, null) }
        var over = false
        try {
            val heard = withTimeoutOrNull(timeoutMillis) {
                coroutineScope {
                    Listener(ep, this).also { driver.runTurn(ep, TurnRequest(session, FOLDER, prompt, model, noTools = true), it) }
                }
            } ?: throw AssistantTurnException("$name took too long to answer: try again")
            over = true
            heard.failure?.let { throw AssistantTurnException(it) }
            return heard.text
        } finally {
            withContext(NonCancellable) {
                if (!over) runCatching { driver.abortTurn(ep, session) }
                if (!AgentSessionDelete(client, ep, againMillis).delete(kind, session)) BackendLog.w(TAG, "$name kept the session of a single answer")
            }
        }
    }

    private inner class Listener(private val ep: AgentdEndpoint, private val scope: CoroutineScope) : AgentTurnListener {
        @Volatile var text = ""
        @Volatile var failure: String? = null

        override fun onTextDelta(full: String) { text = full }
        override fun onComplete(finalText: String, reasoning: String) { if (finalText.isNotBlank()) text = finalText }
        override fun onError(message: String) { failure = message }
        override fun onApprovalNeeded(action: AgentPendingAction) {
            // Refused here: the user is not shown a card for something they did not start.
            attention?.claimItem(action.id)
            scope.launch {
                try {
                    AgentdManagement(client).answerAttention(ep, action, "deny", ONLY_TEXT)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Exception) {
                    BackendLog.w(TAG, "A refusal did not reach the agent (${failed.javaClass.simpleName})")
                } finally {
                    attention?.releaseItem(action.id)
                }
            }
        }
        override fun onReasoningDelta(full: String) = Unit
        override fun onStep(summary: String) = Unit
        override fun onToolCall(call: AssistantCall) = Unit
        override fun onToolResult(result: AssistantResult) = Unit
        override fun onRunningCommands(commands: List<AgentRunningCommand>) = Unit
    }

    private companion object {
        const val TAG = "AgentSingleAnswer"
        const val FOLDER = "/root/.icode/single-answer"
        const val ONLY_TEXT = "No tools are for this: answer in text only"
    }
}

/** Deletes an agent's session, in the agent's own way. */
internal class AgentSessionDelete(private val client: AgentdClient, private val endpoint: AgentdEndpoint, private val againMillis: Long = 500L) {
    /** True once it is gone. */
    suspend fun delete(kind: CodingAgentKind, id: String): Boolean = when (kind) {
        CodingAgentKind.OpenCode, CodingAgentKind.LarpCode -> deleteFromOpenCode("${kind.apiPrefix}/x/session/$id")
        CodingAgentKind.Claude -> done { client.deleteJson(endpoint, "/api/claude/sessions/$id").bool("success") == true }
        CodingAgentKind.DeepSeekHarness -> done { client.postJson(endpoint, "/api/dsh/sessions/$id/delete").bool("success") == true }
        CodingAgentKind.Codex -> call("/api/codex/rpc", "thread/delete", "threadId", id)
        // Not every version can delete one: then it is closed at least.
        CodingAgentKind.Antigravity -> call("/api/agy/rpc", "session/delete", "sessionId", id) || run { call("/api/agy/rpc", "session/close", "sessionId", id); false }
    }

    /** One that has only just had its last word can still be there after a first go. */
    private suspend fun deleteFromOpenCode(path: String): Boolean {
        repeat(DELETES) { before ->
            if (before > 0) delay(againMillis)
            runCatching { client.deleteJson(endpoint, path) }
            val look = runCatching { client.getJson(endpoint, path) }.exceptionOrNull()
            if ((look as? AgentdHttpException)?.statusCode == 404) return true
        }
        return false
    }

    private suspend fun call(path: String, method: String, key: String, id: String): Boolean = done {
        client.postJson(endpoint, path, buildJsonObject { put("method", method); put("params", buildJsonObject { put(key, id) }) }).bool("success") == true
    }

    private suspend fun done(ask: suspend () -> Boolean): Boolean = runCatching { ask() }.getOrDefault(false)

    private companion object { const val DELETES = 6 }
}
