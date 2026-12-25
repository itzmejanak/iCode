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
        "Reads iCode's active shared assistant rules and autonomy policy (Settings › Assistant › Rules): " +
            "the current check-in step budget (${AgentPolicy.MIN_CHECK_IN_STEPS}..${AgentPolicy.MAX_CHECK_IN_STEPS}, default ${AgentPolicy.DEFAULT_CHECK_IN_STEPS}) " +
            "and automatic context compaction threshold (${AgentPolicy.AUTO_COMPACT_PERCENT}%). Use set_agent_policy to propose changes."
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
        }
        return if (parts.isEmpty()) "Update assistant rules" else "Rules: ${parts.joinToString(" · ")}"
    }

    override suspend fun run(arguments: JSONObject): String {
        if (!arguments.has("check_in_steps") || arguments.isNull("check_in_steps")) {
            throw AssistantToolException("Provide check_in_steps (${AgentPolicy.MIN_CHECK_IN_STEPS}..${AgentPolicy.MAX_CHECK_IN_STEPS})")
        }
        val raw = arguments.optInt("check_in_steps", -1)
        if (raw !in AgentPolicy.MIN_CHECK_IN_STEPS..AgentPolicy.MAX_CHECK_IN_STEPS) {
            throw AssistantToolException("check_in_steps must be between ${AgentPolicy.MIN_CHECK_IN_STEPS} and ${AgentPolicy.MAX_CHECK_IN_STEPS}")
        }
        val updated = policy.setCheckInSteps(raw)
        return "Updated assistant rules.\n${formatPolicy(updated)}"
    }
}

private fun formatPolicy(policy: AgentPolicy): String = buildString {
    appendLine("Autonomy budget:")
    appendLine("- check_in_steps: ${policy.checkInSteps} (pauses to ask 'Keep going?' after ${policy.checkInSteps} tool steps; allowed ${AgentPolicy.MIN_CHECK_IN_STEPS}..${AgentPolicy.MAX_CHECK_IN_STEPS})")
    appendLine("- context_compaction: automatic at ${policy.autoCompactPercent}% of context window (system-managed)")
}.trimEnd()
