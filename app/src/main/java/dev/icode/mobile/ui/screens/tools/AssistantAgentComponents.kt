package dev.icode.mobile.ui.screens.tools

import androidx.compose.runtime.Composable
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSelect
import dev.icode.mobile.designsystem.IcodeSelectVariant
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.domain.AiIconResolver
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.ui.AiIcon
import dev.icode.mobile.ui.CodingAgentIcon
import dev.icode.mobile.ui.LocalICodeGateway

/** Short composer chip label showing the active coding agent's selected model or built-in model. */
internal fun composerAnswererLabel(state: AssistantState, agents: CodingAgentsState): String {
    val active = agents.activeAgent ?: return modelLabel(state).ifEmpty { "Choose model" }
    val selectedId = agents.selectedModel[active]
    val modelName = agents.models[active]?.firstOrNull { it.id == selectedId }?.name
        ?: selectedId?.substringAfterLast('/')
    return modelName?.takeIf { it.isNotBlank() } ?: active.displayName
}

/** Leading icon inside the composer answerer chip. */
@Composable
internal fun ComposerAnswererIcon(state: AssistantState, agents: CodingAgentsState) {
    val active = agents.activeAgent
    if (active != null) {
        CodingAgentIcon(active, size = IcodeSizes.IconSm, tint = IcodeColors.TextSecondary)
    } else if (state.settings.model != null) {
        val icon = AiIconResolver.resolveModel(state.settings.model?.id, state.settings.provider)
        AiIcon(icon, size = IcodeSizes.IconSm, tint = IcodeColors.TextSecondary)
    }
}

/** Dynamic mode/agent chip shown in the composer when an external coding agent is active. */
@Composable
internal fun ComposerAgentModeChip(agents: CodingAgentsState) {
    val active = agents.activeAgent ?: return
    val modes = agents.modes[active].orEmpty()
    if (modes.isEmpty()) return
    val gateway = LocalICodeGateway.current
    val selected = modes.firstOrNull { it.id.equals(agents.selectedMode[active], ignoreCase = true) } ?: modes.first()
    IcodeSelect(
        options = modes,
        selected = selected,
        optionLabel = { it.name },
        onSelect = { gateway.dispatch(CodingAgentIntent.ChooseAgentMode(active, it.id)) },
        label = selected.name,
        variant = IcodeSelectVariant.Chip,
        chipRole = "Agent mode",
        optionDescription = { it.description.ifBlank { null } },
    )
}
