package dev.icode.mobile.domain

/**
 * Active capacity for local phone batches (`phone_fill`, `phone_actions`) derived from
 * [AgentPolicy.smartBatching] (#70). Exposed identically to Settings, tool schemas, instructions,
 * and `PhoneActionBatch` so the assistant never discovers batch limits by surprise refusal.
 */
data class PhoneBatchCapacity(
    val smartBatching: Boolean,
    val maxFields: Int,
    val maxSteps: Int,
) {
    companion object {
        /** Generous automatic ceiling when Smart Batching is on; screen elements & surprise guards bound actual execution. */
        const val AUTO_MAX_FIELDS = 25
        const val AUTO_MAX_STEPS = 16

        val Auto = PhoneBatchCapacity(smartBatching = true, maxFields = AUTO_MAX_FIELDS, maxSteps = AUTO_MAX_STEPS)
        val StepByStep = PhoneBatchCapacity(smartBatching = false, maxFields = 1, maxSteps = 1)

        fun of(smartBatching: Boolean): PhoneBatchCapacity = if (smartBatching) Auto else StepByStep
    }
}

/**
 * Shared user and assistant operating policy (Issues #69, #70, #71).
 *
 * Persisted once and read identically by Settings UI, assistant turns, phone control, and the
 * `agent_policy` backend capability so both user and assistant see and reason about the same rules.
 */
data class AgentPolicy(
    /** Tool-call steps a turn may take before pausing to ask "Keep going?" (#69). */
    val checkInSteps: Int = DEFAULT_CHECK_IN_STEPS,
    /** Auto-batches visible phone forms & predictable taps; off runs step-by-step (#70). */
    val smartBatching: Boolean = true,
) {
    /** System-managed context compaction threshold (80%): automatic so long chats never overflow. */
    val autoCompactPercent: Int get() = AUTO_COMPACT_PERCENT
    val autoCompactShare: Float get() = AUTO_COMPACT_PERCENT / 100f

    /** Effective phone batch capacity enforced in `PhoneActionBatch` and advertised in tool schemas. */
    val phoneBatch: PhoneBatchCapacity get() = PhoneBatchCapacity.of(smartBatching)

    companion object {
        const val MIN_CHECK_IN_STEPS = 5
        const val MAX_CHECK_IN_STEPS = 200
        const val DEFAULT_CHECK_IN_STEPS = 40
        const val AUTO_COMPACT_PERCENT = 80

        fun clampCheckInSteps(steps: Int): Int = steps.coerceIn(MIN_CHECK_IN_STEPS, MAX_CHECK_IN_STEPS)
    }
}
