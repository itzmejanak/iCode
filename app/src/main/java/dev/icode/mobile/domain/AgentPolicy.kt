package dev.icode.mobile.domain

/**
 * Shared user and assistant operating policy (Issues #69, #70, #71).
 *
 * Persisted once and read identically by Settings UI, assistant turns, phone control, and the
 * `agent_policy` backend capability so both user and assistant see and reason about the same rules.
 */
data class AgentPolicy(
    /** Tool-call steps a turn may take before pausing to ask "Keep going?" (#69). */
    val checkInSteps: Int = DEFAULT_CHECK_IN_STEPS,
) {
    /** System-managed context compaction threshold (80%): automatic so long chats never overflow. */
    val autoCompactPercent: Int get() = AUTO_COMPACT_PERCENT
    val autoCompactShare: Float get() = AUTO_COMPACT_PERCENT / 100f

    companion object {
        const val MIN_CHECK_IN_STEPS = 5
        const val MAX_CHECK_IN_STEPS = 200
        const val DEFAULT_CHECK_IN_STEPS = 40
        const val AUTO_COMPACT_PERCENT = 80

        fun clampCheckInSteps(steps: Int): Int = steps.coerceIn(MIN_CHECK_IN_STEPS, MAX_CHECK_IN_STEPS)
    }
}
