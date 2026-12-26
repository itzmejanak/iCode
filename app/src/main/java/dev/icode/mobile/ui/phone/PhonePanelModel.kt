package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.domain.AiIconResolver
import dev.icode.mobile.domain.AnswererSearchRules
import dev.icode.mobile.domain.AssistantChoice
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.ui.AiIcon
import dev.icode.mobile.ui.AiIconBadge
import dev.icode.mobile.ui.CodingAgentBadge
import dev.icode.mobile.ui.CodingAgentIcon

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

/**
 * State 5: Inline Models | Agents switcher inside the floating bottom panel.
 */
@Composable
internal fun InlineModelPicker(
    state: AssistantState,
    agents: CodingAgentsState,
    actions: PanelActions,
    onBack: () -> Unit,
) {
    val providers = state.settings.providers
    val current = state.settings.choice
    val selectedFill = IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_PILL)
    var tab by rememberSaveable { mutableStateOf(if (agents.activeAgent != null) "Agents" else "Models") }
    val active = agents.activeAgent

    LaunchedEffect(tab, active) {
        if (tab == "Agents" && active != null && agents.models[active].isNullOrEmpty() && active !in agents.loadingCatalog) {
            actions.dispatch(CodingAgentIntent.RefreshAgentCatalog(active))
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FloatingIconButton(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Back", onClick = onBack)
            Text(
                text = "Answerer",
                style = floatingText(17f, FontWeight.SemiBold),
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(PhonePanelTokens.IconButtonSize))
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).clip(RoundedCornerShape(12.dp)).background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_TILE)).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf("Models", "Agents").forEach { option ->
                val isActive = tab == option
                Text(
                    text = option,
                    textAlign = TextAlign.Center,
                    style = floatingText(13f, if (isActive) FontWeight.SemiBold else FontWeight.Medium, if (isActive) IcodeColors.TextPrimary else IcodeColors.TextSecondary),
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (isActive) selectedFill else Color.Transparent).clickable(role = Role.Button) { tab = option }.padding(vertical = 7.dp),
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
        ) {
            if (tab == "Agents") {
                val installed = AnswererSearchRules.installedAgents(agents)
                if (installed.isEmpty()) {
                    Text(
                        "No coding agents installed yet. Install one in Settings.",
                        style = floatingText(14f, color = IcodeColors.TextSecondary),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
                installed.forEach { kind ->
                    val status = agents.statusOf(kind)
                    val chosen = active == kind
                    val sub = when {
                        AnswererSearchRules.needsAuth(status) -> "Sign in required"
                        status.versionLabel != null -> status.versionLabel.orEmpty()
                        else -> "Ready"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 58.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (chosen) selectedFill else Color.Transparent)
                            .clickable(role = Role.Button) {
                                if (chosen) onBack() else actions.dispatch(CodingAgentIntent.ChooseAgent(kind))
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CodingAgentBadge(kind, highlighted = chosen, size = IcodeSizes.BadgeSm, iconSize = IcodeSizes.IconMd, shape = CircleShape, background = IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_TILE))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(kind.displayName, style = floatingText(15.5f, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(sub, style = floatingText(12.5f, color = if (AnswererSearchRules.needsAuth(status)) IcodeColors.Amber else IcodeColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (chosen) Icon(Icons.Outlined.Check, contentDescription = "Chosen", tint = IcodeColors.Accent, modifier = Modifier.size(20.dp))
                    }
                }
                if (active != null && active in installed) {
                    val agentModels = agents.models[active].orEmpty()
                    if (agentModels.isNotEmpty()) {
                        Text(
                            "${active.displayName} models",
                            style = floatingText(12f, FontWeight.SemiBold, IcodeColors.TextMuted),
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                        )
                        agentModels.forEach { model ->
                            val chosen = agents.selectedModel[active] == model.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (chosen) selectedFill else Color.Transparent)
                                    .clickable(role = Role.Button) {
                                        actions.dispatch(CodingAgentIntent.ChooseAgentAndModel(active, model.id))
                                        onBack()
                                    }
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(model.name, style = floatingText(14f, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (model.provider.isNotBlank()) {
                                        Text(model.provider, style = floatingText(12f, color = IcodeColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (chosen) Icon(Icons.Outlined.Check, contentDescription = "Chosen", tint = IcodeColors.Accent, modifier = Modifier.size(18.dp))
                            }
                        }
                    } else if (active in agents.loadingCatalog) {
                        Text(
                            "Loading models from ${active.displayName}…",
                            style = floatingText(13f, color = IcodeColors.TextSecondary),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                }
            } else {
                val allModels = providers.flatMap { provider -> provider.models.map { provider to it } }
                if (allModels.isEmpty()) {
                    Text(
                        text = "No models yet. Add a provider in Settings.",
                        style = floatingText(14f, color = IcodeColors.TextSecondary),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                } else {
                    allModels.forEach { (provider, model) ->
                        val chosen = active == null && current == AssistantChoice(provider.id, model.id)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 58.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (chosen) selectedFill else Color.Transparent)
                                .clickable(role = Role.Button) {
                                    if (active != null) actions.dispatch(CodingAgentIntent.ChooseAgent(null))
                                    actions.dispatch(ICodeIntent.ChooseAssistantModel(provider.id, model.id))
                                    onBack()
                                }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            AiIconBadge(
                                iconId = AiIconResolver.resolveModel(model.id, provider),
                                highlighted = chosen,
                                size = IcodeSizes.BadgeSm,
                                iconSize = IcodeSizes.IconMd,
                                shape = CircleShape,
                                background = IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_TILE),
                                fallback = Icons.Outlined.AutoAwesome,
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(model.id, style = floatingText(15.5f, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(provider.name, style = floatingText(12.5f, color = IcodeColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (chosen) Icon(Icons.Outlined.Check, contentDescription = "Chosen", tint = IcodeColors.Accent, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }

        Text(
            text = if (tab == "Agents") "Manage coding agents in Assistant settings." else "Every chat uses it. Add providers in Settings.",
            style = floatingText(13f, color = IcodeColors.TextSecondary),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button) {
                    onBack()
                    if (tab == "Agents") actions.settings() else actions.providers()
                }
                .padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}
