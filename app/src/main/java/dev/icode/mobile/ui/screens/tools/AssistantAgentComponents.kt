package dev.icode.mobile.ui.screens.tools

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSelect
import dev.icode.mobile.designsystem.IcodeSelectVariant
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.AiIconResolver
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ModelChoices
import dev.icode.mobile.ui.AiIcon
import dev.icode.mobile.ui.CodingAgentIcon
import dev.icode.mobile.ui.LocalICodeGateway

/** Short composer chip label showing the active coding agent's selected model or built-in model. */
internal fun composerAnswererLabel(state: AssistantState, agents: CodingAgentsState): String =
    ModelChoices.chat(state.settings, agents)?.name ?: "Choose model"

/** Who answers, in the message field's chip: the name in full first, its maker's logo only where both fit. */
@Composable
internal fun ComposerAnswerer(state: AssistantState, agents: CodingAgentsState) {
    val name = composerAnswererLabel(state, agents)
    Layout(
        contents = listOf(
            { ComposerAnswererIcon(state, agents) },
            { Text(name, style = IcodeType.Caption.copy(color = IcodeColors.TextPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        ),
    ) { (icons, names), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val gap = IcodeSpacing.Space1.roundToPx()
        val icon = icons.firstOrNull()?.measure(loose)
        val beside = icon?.let { it.width + gap } ?: 0
        val shown = icon?.takeIf { names.first().maxIntrinsicWidth(constraints.maxHeight) + beside <= constraints.maxWidth }
        val start = if (shown == null) 0 else beside
        val text = names.first().measure(loose.copy(maxWidth = constraints.maxWidth - start))
        val height = maxOf(text.height, icon?.height ?: 0, constraints.minHeight)
        layout(maxOf(start + text.width, constraints.minWidth), height) {
            shown?.placeRelative(0, (height - shown.height) / 2)
            text.placeRelative(start, (height - text.height) / 2)
        }
    }
}

/** Leading icon inside the composer answerer chip. */
@Composable
private fun ComposerAnswererIcon(state: AssistantState, agents: CodingAgentsState) {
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
