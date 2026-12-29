package dev.icode.mobile.domain

import dev.icode.mobile.domain.phone.ControlTier
import dev.icode.mobile.domain.phone.PhonePolicyCategory

/**
 * Active capacity for local phone batches derived from
 * [AgentPolicy.smartBatching] (#70). Exposed identically to Settings, tool schemas, instructions,
 * and `PhoneActionBatch` so the assistant never discovers batch limits by surprise refusal.
 */
data class PhoneBatchCapacity(
    val smartBatching: Boolean,
    val maxFields: Int,
    val maxSteps: Int,
) {
    /** The steps of one `phone_act`: a whole form and its button. */
    val most: Int get() = if (smartBatching) maxFields + 1 else 1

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
 * Optional user-chosen hand-over boundaries (#71) layered on top of the locked core security
 * hand-over rules (passwords, payments, CAPTCHAs, Android permission dialogs, secure views).
 */
enum class HandOverBoundary(
    val id: String,
    val label: String,
    val guidance: String,
) {
    SendingMessages("sending_messages", "Sending messages", "sending messages, emails, or public posts"),
    DeletingData("deleting_data", "Deleting data", "deleting accounts, messages, or user data"),
    SubmittingForms("submitting_forms", "Submitting forms", "submitting external forms or applications"),
    SwitchingApps("switching_apps", "Switching apps", "switching to another app"),
    ;

    companion object {
        fun fromId(id: String): HandOverBoundary? = entries.firstOrNull { it.id == id.trim().lowercase() }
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
    /** Extra user-selected boundaries where the assistant must pause and hand over first (#71). */
    val extraHandOvers: Set<HandOverBoundary> = emptySet(),
    /** Free-form user operating instructions shared between Rules settings and every turn (#71). */
    val customInstructions: String = "",
    /** Per-category phone-control permission tiers shared between Settings and all agents (#82). */
    val phoneTiers: Map<PhonePolicyCategory, ControlTier> = PhonePolicyCategory.defaults(),
) {
    /** Active enforcement tier for [category], falling back to its safe default. */
    fun tierFor(category: PhonePolicyCategory): ControlTier = phoneTiers[category] ?: category.defaultTier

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
        const val MAX_CUSTOM_INSTRUCTIONS = 2_000

        /** Core security boundaries that always require user hand-over and cannot be turned off. */
        val CORE_SECURITY_HAND_OVERS = listOf(
            "Passwords",
            "Payments",
            "CAPTCHAs",
            "Permission dialogs",
            "Secure/withheld screens",
        )

        fun clampCheckInSteps(steps: Int): Int = steps.coerceIn(MIN_CHECK_IN_STEPS, MAX_CHECK_IN_STEPS)

        fun cleanInstructions(text: String): String = text.trim().take(MAX_CUSTOM_INSTRUCTIONS)

        fun parseHandOvers(raw: String): Set<HandOverBoundary> = raw
            .split(',')
            .mapNotNull(HandOverBoundary::fromId)
            .toSet()

        fun encodeHandOvers(boundaries: Set<HandOverBoundary>): String =
            HandOverBoundary.entries.filter { it in boundaries }.joinToString(",") { it.id }
    }
}
