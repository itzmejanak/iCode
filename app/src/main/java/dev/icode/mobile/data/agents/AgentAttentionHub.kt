package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Always-on attention coordinator observing [hostState]. Connects `/ws` as soon as
 * `icode-agentd` starts (regardless of whether Settings was opened), scopes incoming items to
 * local sessions via [AgentSessionLedger], and prunes answered/resolved items optimistically.
 */
internal class AgentAttentionHub(
    private val hostState: StateFlow<AgentdState>,
    private val client: AgentdClient,
    private val management: AgentdManagement,
    private val ledger: AgentSessionLedger,
    private val scope: CoroutineScope,
    private val currentState: () -> CodingAgentsState,
    private val update: ((CodingAgentsState) -> CodingAgentsState) -> Unit,
) {
    private val claimedItems = ConcurrentHashMap.newKeySet<String>()
    private var watchJob: Job? = null
    private var socketJob: Job? = null

    fun start() {
        if (watchJob?.isActive == true) return
        watchJob = scope.launch {
            hostState.collect { state ->
                if (state is AgentdState.Running) {
                    connect(state.endpoint)
                } else {
                    socketJob?.cancel()
                    socketJob = null
                    if (currentState().pendingActions.isNotEmpty()) {
                        update { it.copy(pendingActions = emptyList()) }
                    }
                }
            }
        }
    }

    fun claimItem(actionId: String) {
        if (actionId.isBlank()) return
        claimedItems.add(actionId)
        resolve(actionId)
    }

    fun releaseItem(actionId: String) {
        if (actionId.isBlank()) return
        claimedItems.remove(actionId)
    }

    fun claimQuestion(actionId: String) = claimItem(actionId)

    fun releaseQuestion(actionId: String) = releaseItem(actionId)

    fun add(action: AgentPendingAction) {
        if (action.id in claimedItems) return
        val enriched = enrich(action)
        update { s -> s.copy(pendingActions = s.pendingActions.filterNot { it.id == enriched.id } + enriched) }
    }

    fun resolve(actionId: String) {
        if (actionId.isBlank()) return
        update { s ->
            val next = s.pendingActions.filterNot { it.id == actionId }
            if (next.size == s.pendingActions.size) s else s.copy(pendingActions = next)
        }
    }

    fun clearForChat(agent: CodingAgentKind, remoteId: String) {
        update { s ->
            val next = s.pendingActions.filterNot { it.agent == agent && it.chatId == remoteId }
            if (next.size == s.pendingActions.size) s else s.copy(pendingActions = next)
        }
    }

    suspend fun sync(endpoint: AgentdEndpoint) {
        val waiting = runCatching { management.fetchAttention(endpoint).map(::enrich) }.getOrNull() ?: return
        val filtered = waiting.filterNot { it.id in claimedItems }
        update { it.copy(pendingActions = filtered) }
    }

    suspend fun answer(
        endpoint: AgentdEndpoint,
        action: AgentPendingAction,
        decision: String,
        message: String = "",
        answer: String = "",
    ) {
        management.answerAttention(endpoint, action, decision, message, answer)
        resolve(action.id)
        sync(endpoint)
    }

    private fun connect(endpoint: AgentdEndpoint) {
        if (socketJob?.isActive == true) return
        socketJob = scope.launch {
            var backoffMs = INITIAL_BACKOFF_MS
            while ((hostState.value as? AgentdState.Running)?.endpoint == endpoint) {
                sync(endpoint)
                try {
                    client.collectWebSocket(
                        endpoint = endpoint,
                        path = "/ws",
                        onConnected = { backoffMs = INITIAL_BACKOFF_MS },
                        onText = { sync(endpoint) },
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    // Transient drop: retry with capped backoff while supervisor remains alive.
                }
                delay(backoffMs)
                backoffMs = (backoffMs * 2L).coerceAtMost(MAX_BACKOFF_MS)
            }
        }
    }

    private fun enrich(action: AgentPendingAction): AgentPendingAction {
        if (!action.localSessionId.isNullOrBlank() && action.workspace != null) return action
        val key = ledger.snapshot().sessions.entries.firstOrNull { (k, rec) ->
            k.agent == action.agent && rec.remoteSessionId == action.chatId
        }?.key ?: return action
        return action.copy(
            localSessionId = action.localSessionId?.takeIf(String::isNotBlank) ?: key.session,
            workspace = action.workspace ?: key.workspace,
        )
    }

    private companion object {
        const val INITIAL_BACKOFF_MS = 1_000L
        const val MAX_BACKOFF_MS = 15_000L
    }
}
