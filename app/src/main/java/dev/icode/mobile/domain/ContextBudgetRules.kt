package dev.icode.mobile.domain

/** Runtime token usage and limit metadata reported by an active coding-agent session. */
data class ContextUsageSnapshot(
    val contextTokens: Long? = null,
    val contextWindow: Long? = null,
    val maxOutput: Long? = null,
    val inputLimit: Long? = null,
    val sessionTotalTokens: Long? = null,
) {
    /** Merges non-null positive updates onto this snapshot, preserving known limits when omitted. */
    fun merge(next: ContextUsageSnapshot): ContextUsageSnapshot = ContextUsageSnapshot(
        contextTokens = next.contextTokens?.takeIf { it > 0L } ?: contextTokens,
        contextWindow = next.contextWindow?.takeIf { it > 0L } ?: contextWindow,
        maxOutput = next.maxOutput?.takeIf { it > 0L } ?: maxOutput,
        inputLimit = next.inputLimit?.takeIf { it > 0L } ?: inputLimit,
        sessionTotalTokens = next.sessionTotalTokens?.takeIf { it > 0L }?.let { maxOf(it, sessionTotalTokens ?: 0L) } ?: sessionTotalTokens,
    )

    /** Clears current context fill after compaction while keeping known window limits and session total. */
    fun withoutContext(): ContextUsageSnapshot = copy(contextTokens = null)
}

/** Display model for the composer context meter and its popover across all harnesses. */
data class ContextMeterModel(
    val contextTokens: Long,
    val window: Long?,
    val thresholdTokens: Long?,
    val share: Float?,
    val warning: Boolean,
    val label: String,
    val percentText: String?,
    val thresholdLine: String?,
    val sessionTotalLabel: String?,
    val canCompact: Boolean,
)

/**
 * Single source of truth for context fill, effective window, auto-compaction threshold, and
 * cross-agent isolation across every external harness and built-in iCode Assistant.
 */
object ContextBudgetRules {
    private const val OPENCODE_RESERVE_MIN = 16_000L
    private const val OPENCODE_RESERVE_SHARE = 0.15
    private const val CLAUDE_RESERVE_MIN = 33_000L
    private const val CLAUDE_MAX_SHARE = 0.85
    private const val CLAUDE_MIN_SHARE = 0.70
    private const val CODEX_SHARE = 0.85
    private const val DEFAULT_EXTERNAL_SHARE = 0.80

    /** Scopes live runtime usage snapshots to a single external agent session. */
    fun usageKey(kind: CodingAgentKind, sessionId: String): String = "${kind.id}:$sessionId"

    /**
     * Estimates the context fill at which [agent] (`null` for built-in iCode Assistant) auto-compacts.
     * Returns `null` when [window] is unknown or non-positive.
     */
    fun compactThresholdTokens(
        window: Long?,
        maxOutput: Long? = null,
        inputLimit: Long? = null,
        agent: CodingAgentKind? = null,
        policyShare: Float = AgentPolicy().autoCompactShare,
    ): Long? {
        if (window == null || window <= 0L) return null
        return when (agent) {
            CodingAgentKind.OpenCode, CodingAgentKind.LarpCode -> {
                val usable = inputLimit?.takeIf { it in 1L..window } ?: window
                val reserve = maxOf(OPENCODE_RESERVE_MIN, (usable * OPENCODE_RESERVE_SHARE).toLong())
                (usable - reserve).coerceIn(1L, window)
            }
            CodingAgentKind.Claude -> {
                val reserve = maxOf(CLAUDE_RESERVE_MIN, maxOutput?.coerceAtMost(window / 3L) ?: 0L)
                minOf((window * CLAUDE_MAX_SHARE).toLong(), window - reserve)
                    .coerceAtLeast((window * CLAUDE_MIN_SHARE).toLong())
                    .coerceIn(1L, window)
            }
            CodingAgentKind.Codex -> (window * CODEX_SHARE).toLong().coerceIn(1L, window)
            CodingAgentKind.DeepSeekHarness, CodingAgentKind.Antigravity ->
                (window * DEFAULT_EXTERNAL_SHARE).toLong().coerceIn(1L, window)
            null -> {
                val policyTokens = (window * policyShare.coerceIn(0.1f, 0.99f)).toLong()
                val outputCap = if (maxOutput != null && maxOutput in 1L until window) {
                    (window - maxOutput).coerceAtLeast(window / 2L)
                } else {
                    window
                }
                minOf(policyTokens, outputCap).coerceIn(1L, window)
            }
        }
    }

    /** True when built-in iCode Assistant should auto-compact before sending the next turn. */
    fun shouldAutoCompactNative(
        contextTokens: Long?,
        window: Long?,
        maxOutput: Long? = null,
        policyShare: Float = AgentPolicy().autoCompactShare,
    ): Boolean {
        if (contextTokens == null || contextTokens <= 0L) return false
        val threshold = compactThresholdTokens(window, maxOutput, agent = null, policyShare = policyShare) ?: return false
        return contextTokens >= threshold
    }

    /** Builds the UI meter model for the currently active harness with strict per-agent isolation. */
    fun meter(
        state: AssistantState,
        agents: CodingAgentsState,
        policy: AgentPolicy,
    ): ContextMeterModel {
        val activeAgent = agents.activeAgent
        val expectedAgentId = activeAgent?.id
        val modelOption = activeAgent?.let { kind ->
            agents.models[kind]?.firstOrNull { it.id == agents.selectedModel[kind] }
        }
        val runtime = if (activeAgent != null && state.session != null) {
            agents.sessionUsage[usageKey(activeAgent, state.session)]
        } else {
            null
        }
        val sameAgent = state.contextUsageAgent == expectedAgentId
        val tokens = when {
            runtime?.contextTokens != null && runtime.contextTokens > 0L -> runtime.contextTokens
            sameAgent -> state.contextTokens?.coerceAtLeast(0L) ?: 0L
            else -> 0L
        }
        val window = runtime?.contextWindow?.takeIf { it > 0L }
            ?: if (activeAgent != null) modelOption?.contextWindow else state.settings.model?.contextWindow
        val maxOutput = runtime?.maxOutput?.takeIf { it > 0L }
            ?: if (activeAgent != null) modelOption?.maxOutput else state.settings.model?.maxOutput
        val inputLimit = runtime?.inputLimit?.takeIf { it > 0L } ?: modelOption?.inputLimit
        val threshold = compactThresholdTokens(window, maxOutput, inputLimit, activeAgent, policy.autoCompactShare)
        val share = if (window != null && window > 0L) (tokens.toFloat() / window.toFloat()).coerceIn(0f, 1f) else null
        val warning = threshold != null && tokens >= threshold
        val pct = share?.let { "${(it * 100f).toInt()}%" }
        val thresholdLine = threshold?.let { "Compacts near ${AssistantRules.tokenCount(it)}" }
        val total = runtime?.sessionTotalTokens?.takeIf { it > tokens }
        val totalLabel = total?.let { "Session total: ${AssistantRules.tokenCount(it)}" }
        val canCompact = activeAgent == null || activeAgent.capabilities.supportsCompaction
        return ContextMeterModel(
            contextTokens = tokens,
            window = window,
            thresholdTokens = threshold,
            share = share,
            warning = warning,
            label = AssistantRules.contextLabel(tokens, window),
            percentText = pct,
            thresholdLine = thresholdLine,
            sessionTotalLabel = totalLabel,
            canCompact = canCompact,
        )
    }
}
