package dev.icode.mobile.domain

/** Intents updating the shared [AgentPolicy] owned by `AgentPolicyCoordinator` (#69, #70, #71). */
sealed interface AgentPolicyIntent : ICodeIntent {
    /** Updates the step budget before a turn pauses to ask "Keep going?" (#69). */
    data class SetCheckInSteps(val steps: Int) : AgentPolicyIntent

    /** Enables or disables Smart Batching for phone control actions & forms (#70). */
    data class SetSmartBatching(val enabled: Boolean) : AgentPolicyIntent

    /** Toggles an optional user hand-over boundary in Settings › Assistant › Rules (#71). */
    data class ToggleHandOverBoundary(val boundary: HandOverBoundary) : AgentPolicyIntent

    /** Updates shared user operating instructions in Settings › Assistant › Rules (#71). */
    data class SetCustomInstructions(val instructions: String) : AgentPolicyIntent
}
