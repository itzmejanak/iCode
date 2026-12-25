package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.capabilities.BackendCapability
import dev.icode.mobile.data.capabilities.capability
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import org.json.JSONObject

/**
 * Shared backend capability for [AgentPolicy] (#69, #70, #71): both Settings › Assistant › Rules
 * and the assistant read and update the exact same owner. Writes always require user approval.
 */
internal fun agentPolicyCapability(policy: AgentPolicyCoordinator): BackendCapability = capability(
    id = "agent_policy",
    label = "Assistant rules and policy",
    userOnlyBoundaries = setOf("auto_compact_safety"),
) { _, _, _ ->
    listOf(
        GetAgentPolicyTool(policy),
        SetAgentPolicyTool(policy),
    )
}

internal class GetAgentPolicyTool(private val policy: AgentPolicyCoordinator) : AssistantTool {
    override val name = AssistantToolName.GetAgentPolicy.id
    override val description =
        "Reads iCode's active shared assistant rules, autonomy budget, and phone batching policy " +
            "(Settings › Assistant › Rules & Phone Control): check-in step budget, automatic 80% context compaction, " +
            "and Smart Batching capacity. Use set_agent_policy to propose changes."
    override val parameters = emptyList<AssistantParameter>()
    override val kind = AssistantToolKind.Read

    override fun summary(arguments: JSONObject): String = "Read assistant rules"

    override suspend fun run(arguments: JSONObject): String = formatPolicy(policy.current)
}

internal class SetAgentPolicyTool(private val policy: AgentPolicyCoordinator) : AssistantTool {
    override val name = AssistantToolName.SetAgentPolicy.id
    override val description =
        "Updates iCode's shared assistant rules (Settings › Assistant › Rules) through the same owner as Settings. " +
            "The user is always asked to approve changes. Context compaction at ${AgentPolicy.AUTO_COMPACT_PERCENT}% is system-managed."
    override val parameters = listOf(
        AssistantParameter(
            name = "check_in_steps",
            description = "Steps per turn before pausing to ask 'Keep going?' (${AgentPolicy.MIN_CHECK_IN_STEPS}..${AgentPolicy.MAX_CHECK_IN_STEPS}, default ${AgentPolicy.DEFAULT_CHECK_IN_STEPS})",
            type = AssistantParameterType.Integer,
            required = false,
        ),
        AssistantParameter(
            name = "smart_batching",
            description = "true to auto-batch visible phone forms & predictable taps; false for step-by-step (1 action per call)",
            type = AssistantParameterType.Boolean,
            required = false,
        ),
    )
    override val kind = AssistantToolKind.Change
    override val asksAlways = true

    override fun summary(arguments: JSONObject): String = "Update assistant rules"

    override fun detail(arguments: JSONObject): String {
        val parts = buildList {
            if (arguments.has("check_in_steps") && !arguments.isNull("check_in_steps")) {
                val raw = arguments.optInt("check_in_steps", AgentPolicy.DEFAULT_CHECK_IN_STEPS)
                add("check-in pace: ${AgentPolicy.clampCheckInSteps(raw)} steps")
            }
            if (arguments.has("smart_batching") && !arguments.isNull("smart_batching")) {
                add(if (arguments.optBoolean("smart_batching", true)) "Smart Batching: on" else "Smart Batching: off (step-by-step)")
            }
        }
        return if (parts.isEmpty()) "Update assistant rules" else "Rules: ${parts.joinToString(" · ")}"
    }

    override suspend fun run(arguments: JSONObject): String {
        val hasSteps = arguments.has("check_in_steps") && !arguments.isNull("check_in_steps")
        val hasBatch = arguments.has("smart_batching") && !arguments.isNull("smart_batching")
        if (!hasSteps && !hasBatch) {
            throw AssistantToolException("Provide at least one field to update: check_in_steps or smart_batching")
        }
        var updated = policy.current
        if (hasSteps) {
            val raw = arguments.optInt("check_in_steps", -1)
            if (raw !in AgentPolicy.MIN_CHECK_IN_STEPS..AgentPolicy.MAX_CHECK_IN_STEPS) {
                throw AssistantToolException("check_in_steps must be between ${AgentPolicy.MIN_CHECK_IN_STEPS} and ${AgentPolicy.MAX_CHECK_IN_STEPS}")
            }
            updated = policy.setCheckInSteps(raw)
        }
        if (hasBatch) {
            updated = policy.setSmartBatching(arguments.optBoolean("smart_batching", true))
        }
        return "Updated assistant rules.\n${formatPolicy(updated)}"
    }
}

private fun formatPolicy(policy: AgentPolicy): String = buildString {
    val batch = policy.phoneBatch
    appendLine("Autonomy budget:")
    appendLine("- check_in_steps: ${policy.checkInSteps} (pauses to ask 'Keep going?' after ${policy.checkInSteps} tool steps; allowed ${AgentPolicy.MIN_CHECK_IN_STEPS}..${AgentPolicy.MAX_CHECK_IN_STEPS})")
    appendLine("- context_compaction: automatic at ${policy.autoCompactPercent}% of context window (system-managed)")
    appendLine("Phone batching:")
    if (batch.smartBatching) {
        appendLine("- smart_batching: true (auto-batches up to ${batch.maxFields} visible form fields in phone_fill and up to ${batch.maxSteps} ordered actions in phone_actions, aborting immediately on unexpected dialogs or window switches)")
    } else {
        appendLine("- smart_batching: false (step-by-step mode: 1 field / 1 action per call, re-reading the screen after every action)")
    }
}.trimEnd()
