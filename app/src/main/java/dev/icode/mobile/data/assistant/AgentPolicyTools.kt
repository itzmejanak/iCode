package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.capabilities.BackendCapability
import dev.icode.mobile.data.capabilities.capability
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.HandOverBoundary
import dev.icode.mobile.domain.phone.ControlTier
import dev.icode.mobile.domain.phone.PhonePolicyCategory
import org.json.JSONArray
import org.json.JSONObject

/**
 * Shared backend capability for [AgentPolicy] (#69, #70, #71): both Settings › Assistant › Rules
 * and the assistant read and update the exact same owner. Writes always require user approval,
 * while core security hand-over and 80% auto-compaction remain non-bypassable user-only boundaries.
 */
internal fun agentPolicyCapability(policy: AgentPolicyCoordinator): BackendCapability = capability(
    id = "agent_policy",
    label = "Assistant rules and policy",
    userOnlyBoundaries = setOf("core_security_hand_over", "auto_compact_safety"),
) { _, _, _ ->
    listOf(
        GetAgentPolicyTool(policy),
        SetAgentPolicyTool(policy),
    )
}

internal class GetAgentPolicyTool(private val policy: AgentPolicyCoordinator) : AssistantTool {
    override val name = AssistantToolName.GetAgentPolicy.id
    override val description =
        "Reads iCode's active shared assistant rules, operating guidance, hand-over boundaries, " +
            "autonomy budget, and phone batching policy (Settings › Assistant › Rules & Phone Control). " +
            "Use set_agent_policy to propose updates."
    override val parameters = emptyList<AssistantParameter>()
    override val kind = AssistantToolKind.Read

    override fun summary(arguments: JSONObject): String = "Read assistant rules"

    override suspend fun run(arguments: JSONObject): String = formatPolicy(policy.current)
}

internal class SetAgentPolicyTool(private val policy: AgentPolicyCoordinator) : AssistantTool {
    override val name = AssistantToolName.SetAgentPolicy.id
    override val description =
        "Updates iCode's shared assistant rules (Settings › Assistant › Rules) through the same owner as Settings. " +
            "The user is always asked to approve changes. Core security hand-over and ${AgentPolicy.AUTO_COMPACT_PERCENT}% " +
            "context compaction cannot be turned off."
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
        AssistantParameter(
            name = "extra_hand_overs",
            description = "Comma-separated optional pause boundaries (${VALID_BOUNDARY_IDS}), or empty string to clear. Core security hand-over always stays on.",
            type = AssistantParameterType.Text,
            required = false,
        ),
        AssistantParameter(
            name = "custom_instructions",
            description = "Shared user operating instructions (up to ${AgentPolicy.MAX_CUSTOM_INSTRUCTIONS} chars), or empty string to clear",
            type = AssistantParameterType.Text,
            required = false,
        ),
        AssistantParameter(
            name = "phone_tiers",
            description = "Comma-separated phone-control tiers: category=tier (tiers: free, notify, confirm, never; categories: $VALID_PHONE_CATEGORY_IDS)",
            type = AssistantParameterType.Text,
            required = false,
        ),
    )
    override val kind = AssistantToolKind.Change
    override val asksAlways = true

    override fun summary(arguments: JSONObject): String = "Update assistant rules"

    override fun detail(arguments: JSONObject): String {
        val parts = buildList {
            if (arguments.hasValue("check_in_steps")) {
                val raw = arguments.optInt("check_in_steps", AgentPolicy.DEFAULT_CHECK_IN_STEPS)
                add("check-in pace: ${AgentPolicy.clampCheckInSteps(raw)} steps")
            }
            if (arguments.hasValue("smart_batching")) {
                add(if (arguments.optBoolean("smart_batching", true)) "Smart Batching: on" else "Smart Batching: off (step-by-step)")
            }
            if (arguments.hasValue("extra_hand_overs")) {
                val parsed = runCatching { parseBoundariesArg(arguments) }.getOrNull()
                add(
                    when {
                        parsed == null -> "pause rules"
                        parsed.isEmpty() -> "extra pause rules: none"
                        else -> "pause before: ${parsed.sortedBy { it.ordinal }.joinToString(", ") { it.label }}"
                    },
                )
            }
            if (arguments.hasValue("custom_instructions")) {
                val cleaned = AgentPolicy.cleanInstructions(arguments.optString("custom_instructions", ""))
                add(if (cleaned.isEmpty()) "clear custom instructions" else "update custom instructions")
            }
            if (arguments.hasValue("phone_tiers")) {
                val parsed = runCatching { parsePhoneTiersArg(arguments.optString("phone_tiers", "")) }.getOrNull()
                add(if (parsed.isNullOrEmpty()) "phone control tiers" else "phone tiers: ${parsed.entries.joinToString(", ") { "${it.key.id}=${it.value.id}" }}")
            }
        }
        return if (parts.isEmpty()) "Update assistant rules" else "Rules: ${parts.joinToString(" · ")}"
    }

    override suspend fun run(arguments: JSONObject): String {
        val hasSteps = arguments.hasValue("check_in_steps")
        val hasBatch = arguments.hasValue("smart_batching")
        val hasHandOvers = arguments.hasValue("extra_hand_overs")
        val hasNotes = arguments.hasValue("custom_instructions")
        val hasTiers = arguments.hasValue("phone_tiers")
        if (!hasSteps && !hasBatch && !hasHandOvers && !hasNotes && !hasTiers) {
            throw AssistantToolException(
                "Provide at least one field to update: check_in_steps, smart_batching, extra_hand_overs, custom_instructions, or phone_tiers",
            )
        }
        val nextSteps = if (hasSteps) {
            val raw = arguments.optInt("check_in_steps", -1)
            if (raw !in AgentPolicy.MIN_CHECK_IN_STEPS..AgentPolicy.MAX_CHECK_IN_STEPS) {
                throw AssistantToolException(
                    "check_in_steps must be between ${AgentPolicy.MIN_CHECK_IN_STEPS} and ${AgentPolicy.MAX_CHECK_IN_STEPS}",
                )
            }
            raw
        } else {
            null
        }
        val nextHandOvers = if (hasHandOvers) parseBoundariesArg(arguments) else null
        val nextTiers = if (hasTiers) parsePhoneTiersArg(arguments.optString("phone_tiers", "")) else null

        var updated = policy.current
        if (nextSteps != null) updated = policy.setCheckInSteps(nextSteps)
        if (hasBatch) updated = policy.setSmartBatching(arguments.optBoolean("smart_batching", true))
        if (nextHandOvers != null) updated = policy.setExtraHandOvers(nextHandOvers)
        if (hasNotes) updated = policy.setCustomInstructions(arguments.optString("custom_instructions", ""))
        if (nextTiers != null) updated = policy.setPhoneTiers(nextTiers)
        return "Updated assistant rules.\n${formatPolicy(updated)}"
    }
}

private val VALID_BOUNDARY_IDS = HandOverBoundary.entries.joinToString(", ") { it.id }
private val VALID_PHONE_CATEGORY_IDS = PhonePolicyCategory.entries.joinToString(", ") { it.id }
private val VALID_TIER_IDS = ControlTier.entries.joinToString(", ") { it.id }

private fun parsePhoneTiersArg(raw: String): Map<PhonePolicyCategory, ControlTier> {
    val tokens = raw.split(',').map(String::trim).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) throw AssistantToolException("Provide category=tier entries (categories: $VALID_PHONE_CATEGORY_IDS; tiers: $VALID_TIER_IDS)")
    val out = linkedMapOf<PhonePolicyCategory, ControlTier>()
    tokens.forEach { token ->
        val idx = token.indexOf('=')
        if (idx <= 0) throw AssistantToolException("Invalid phone_tiers entry “$token”: expected category=tier")
        val cat = PhonePolicyCategory.fromId(token.substring(0, idx))
            ?: throw AssistantToolException("Unknown phone category “${token.substring(0, idx).trim()}”. Allowed: $VALID_PHONE_CATEGORY_IDS")
        val tier = ControlTier.fromId(token.substring(idx + 1))
            ?: throw AssistantToolException("Unknown tier “${token.substring(idx + 1).trim()}”. Allowed: $VALID_TIER_IDS")
        out[cat] = tier
    }
    return out
}

private fun JSONObject.hasValue(key: String): Boolean = has(key) && !isNull(key)

private fun parseBoundariesArg(arguments: JSONObject): Set<HandOverBoundary> {
    val value: Any? = arguments.opt("extra_hand_overs")
    val rawTokens: List<String> = when {
        value is JSONArray -> List(value.length()) { index -> value.optString(index, "").trim() }.filter { it.isNotEmpty() }
        value is String -> value.split(',').map(String::trim).filter { it.isNotEmpty() }
        else -> throw AssistantToolException("extra_hand_overs must be a comma-separated string of: $VALID_BOUNDARY_IDS")
    }
    val parsed = linkedSetOf<HandOverBoundary>()
    val unknown = mutableListOf<String>()
    rawTokens.forEach { token ->
        val match = HandOverBoundary.fromId(token)
        if (match != null) parsed += match else unknown += token
    }
    if (unknown.isNotEmpty()) {
        throw AssistantToolException("Unknown extra_hand_overs: ${unknown.joinToString(", ")}. Allowed: $VALID_BOUNDARY_IDS")
    }
    return parsed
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
    appendLine("Hand-over boundaries:")
    appendLine("- security_hand_over: ALWAYS (locked: ${AgentPolicy.CORE_SECURITY_HAND_OVERS.joinToString(", ")})")
    if (policy.extraHandOvers.isEmpty()) {
        appendLine("- extra_hand_overs: none (available: $VALID_BOUNDARY_IDS)")
    } else {
        val active = HandOverBoundary.entries.filter { it in policy.extraHandOvers }.joinToString(", ") { "${it.id} (${it.label})" }
        appendLine("- extra_hand_overs: $active")
    }
    appendLine("Phone control tiers:")
    PhonePolicyCategory.entries.forEach { cat ->
        appendLine("- ${cat.id}: ${policy.tierFor(cat).id} (${cat.layer.label} · ${cat.label})")
    }
    appendLine("Custom instructions:")
    appendLine(if (policy.customInstructions.isBlank()) "- (none)" else policy.customInstructions)
}.trimEnd()
