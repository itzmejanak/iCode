package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.domain.AiIconResolver
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.ui.AiIcon
import dev.icode.mobile.ui.AnswererModelIndex
import dev.icode.mobile.ui.CodingAgentIcon
import dev.icode.mobile.ui.activeAnswererSummary

/** Centered header pill showing the active coding agent's selected model or built-in model. */
@Composable
internal fun FloatingHeaderModelPill(
    state: AssistantState,
    agents: CodingAgentsState,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val active = agents.activeAgent
    val selectedModelName = active?.let { kind ->
        val id = agents.selectedModel[kind]
        agents.models[kind]?.firstOrNull { it.id == id }?.name ?: id?.substringAfterLast('/')
    }
    val label = if (active != null) selectedModelName?.takeIf { it.isNotBlank() } ?: active.displayName
    else state.settings.model?.id ?: "Choose model"
    Row(
        modifier = modifier
            .widthIn(max = 220.dp)
            .height(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_PILL))
            .clickable(role = Role.Button, onClickLabel = "Answerer: $label, change", onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (active != null) CodingAgentIcon(active, size = IcodeSizes.IconSm)
        else AiIcon(AiIconResolver.resolveModel(state.settings.model?.id, state.settings.provider), size = IcodeSizes.IconSm)
        Text(label, style = floatingText(14f, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconSm))
    }
}

/** Inline `Switch Model` view inside the floating panel, sharing [AnswererModelIndex] with the in-app sheet. */
@Composable
internal fun InlineModelPicker(
    state: AssistantState,
    agents: CodingAgentsState,
    actions: PanelActions,
    maxListHeight: Dp,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
    ) {
        InlineSubHeader(
            title = "Switch Model",
            subtitle = activeAnswererSummary(state, agents),
            onBack = onBack,
        )
        AnswererModelIndex(
            state = state,
            agents = agents,
            dispatch = actions.dispatch,
            onChosen = onBack,
            onProviders = { onBack(); actions.providers() },
            onAgents = { onBack(); actions.agents() },
            onOpenAgentHub = { onBack(); actions.agents() },
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
            listModifier = Modifier.heightIn(max = maxListHeight),
        )
    }
}
