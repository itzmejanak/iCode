package dev.icode.mobile.domain

/** Intents updating the shared [AgentPolicy] owned by `AgentPolicyCoordinator` (#69, #70, #71). */
sealed interface AgentPolicyIntent : ICodeIntent {
    /** Updates the step budget before a turn pauses to ask "Keep going?" (#69). */
    data class SetCheckInSteps(val steps: Int) : AgentPolicyIntent

    /** Enables or disables Smart Batching for phone control actions & forms (#70). */
    data class SetSmartBatching(val enabled: Boolean) : AgentPolicyIntent
}
