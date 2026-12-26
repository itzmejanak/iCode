package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeListRow
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.NoticeCard
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.designsystem.StatusLabel
import dev.icode.mobile.designsystem.TwoColumnActions
import dev.icode.mobile.domain.AiIconResolver
import dev.icode.mobile.domain.AnswererFilter
import dev.icode.mobile.domain.AnswererModelItem
import dev.icode.mobile.domain.AnswererSearchRules
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.ui.AiIcon
import dev.icode.mobile.ui.CodingAgentBadge
import dev.icode.mobile.ui.LocalICodeGateway

/**
 * Variant C · Search-First Command Sheet: flat searchable model index across iCode Built-in
 * and every installed coding agent, with a sticky filter rail.
 */
@Composable
internal fun AssistantModelCommandSheet(
    state: AssistantState,
    agents: CodingAgentsState,
    modifier: Modifier,
    onClose: () -> Unit,
    onProviders: () -> Unit,
    onAgents: () -> Unit,
    onOpenAgentHub: ((CodingAgentKind) -> Unit)? = null,
) {
    val gateway = LocalICodeGateway.current
    var query by rememberSaveable { mutableStateOf("") }
    var filterKey by rememberSaveable { mutableStateOf(FILTER_ALL) }
    val installed = remember(agents.statuses) { AnswererSearchRules.installedAgents(agents) }
    val filter = remember(filterKey, installed) { decodeFilter(filterKey, installed) }

    LaunchedEffect(Unit) {
        if (agents.statuses.isEmpty() && !agents.checking) gateway.dispatch(CodingAgentIntent.RefreshAgents)
    }
    LaunchedEffect(installed) {
        installed.forEach { kind ->
            if ((agents.models[kind].isNullOrEmpty() || agents.modes[kind].isNullOrEmpty()) && kind !in agents.loadingCatalog) {
                gateway.dispatch(CodingAgentIntent.RefreshAgentCatalog(kind))
            }
        }
    }

    val items = remember(state, agents, filter, query) { AnswererSearchRules.items(state, agents, filter, query) }
    val loadingAgents = remember(agents.loadingCatalog, filter, installed) {
        when (filter) {
            AnswererFilter.BuiltIn -> emptyList()
            AnswererFilter.All -> installed.filter { it in agents.loadingCatalog }
            is AnswererFilter.Agent -> listOf(filter.kind).filter { it in agents.loadingCatalog }
        }
    }
    val filteredAgent = (filter as? AnswererFilter.Agent)?.kind
    val filteredNeedsAuth = filteredAgent?.let { AnswererSearchRules.needsAuth(agents.statusOf(it)) } == true
    LaunchedEffect(filteredAgent) {
        if (filteredAgent != null && (agents.models[filteredAgent].isNullOrEmpty() || agents.modes[filteredAgent].isNullOrEmpty()) && filteredAgent !in agents.loadingCatalog) {
            gateway.dispatch(CodingAgentIntent.RefreshAgentCatalog(filteredAgent, force = true))
        }
    }

    IcodeBottomSheet(
        title = "Switch Model",
        subtitle = activeAnswererSummary(state, agents),
        onClose = onClose,
        modifier = modifier,
        scroll = false,
    ) {
        Search(query, "Search any model or agent…", literal = true) { query = it }
        FilterRail(installed, agents, filter, { filterKey = encodeFilter(it) }) { onClose(); onAgents() }
        if (filteredAgent != null && filteredNeedsAuth) {
            NoticeCard(IcodeTone.Warning, Modifier.fillMaxWidth(), title = "Sign in to ${filteredAgent.displayName}", icon = Icons.Outlined.WarningAmber) {
                Text("Connect your account or sync iCode providers to start chatting.", style = IcodeType.Caption)
                PrimaryButton(
                    "Sign in",
                    { if (onOpenAgentHub != null) onOpenAgentHub(filteredAgent) else { onClose(); onAgents() } },
                    Modifier.fillMaxWidth(),
                    compact = true,
                )
            }
        }
        if (loadingAgents.isNotEmpty()) Hint("Loading ${loadingAgents.joinToString(", ") { it.displayName }} models…")
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
            if (items.isEmpty() && loadingAgents.isEmpty()) {
                item(key = "empty") {
                    EmptyResults(
                        filter, query, onProviders, onAgents,
                        onReload = { gateway.dispatch(CodingAgentIntent.RefreshAgentCatalog(it, force = true)) },
                        onSync = { gateway.dispatch(CodingAgentIntent.SyncIcodeProviders(it)) },
                    )
                }
            }
            items(items, key = { it.key }) { item ->
                CommandModelRow(item) {
                    when (val source = item.source) {
                        AnswererFilter.BuiltIn -> {
                            if (agents.activeAgent != null) gateway.dispatch(CodingAgentIntent.ChooseAgent(null))
                            gateway.dispatch(ICodeIntent.ChooseAssistantModel(item.providerId, item.modelId))
                            onClose()
                        }
                        is AnswererFilter.Agent -> {
                            gateway.dispatch(CodingAgentIntent.ChooseAgentAndModel(source.kind, item.modelId))
                            if (item.needsAuth && onOpenAgentHub != null) onOpenAgentHub(source.kind) else onClose()
                        }
                        AnswererFilter.All -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterRail(
    installed: List<CodingAgentKind>,
    agents: CodingAgentsState,
    active: AnswererFilter,
    onSelect: (AnswererFilter) -> Unit,
    onManageAgents: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1), verticalAlignment = Alignment.CenterVertically) {
        FilterPill("All", active == AnswererFilter.All) { onSelect(AnswererFilter.All) }
        FilterPill("iCode", active == AnswererFilter.BuiltIn) { onSelect(AnswererFilter.BuiltIn) }
        installed.forEach { kind -> FilterPill(kind.displayName, active == AnswererFilter.Agent(kind)) { onSelect(AnswererFilter.Agent(kind)) } }
        FilterPill("+ Agents", selected = false, muted = true, onClick = onManageAgents)
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, muted: Boolean = false, onClick: () -> Unit) {
    val ink = when { selected -> IcodeColors.Accent; muted -> IcodeColors.TextMuted; else -> IcodeColors.TextSecondary }
    IcodeCard(
        modifier = Modifier.semantics { this.selected = selected }, elevated = selected,
        borderColor = if (selected) IcodeColors.Accent else IcodeColors.Outline,
        padding = PaddingValues(horizontal = IcodeSpacing.Space3, vertical = IcodeSpacing.Space1), onClick = onClick,
    ) {
        Text(label, style = IcodeType.Caption.copy(color = ink, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

@Composable
private fun CommandModelRow(item: AnswererModelItem, onClick: () -> Unit) {
    IcodeListRow(
        title = item.title, subtitle = item.subtitle, titleStyle = IcodeType.MonoSmall, subtitleStyle = IcodeType.Caption,
        titleColor = if (item.selected) IcodeColors.Accent else IcodeColors.TextPrimary, selected = item.selected, onClick = onClick,
        leading = {
            when (val src = item.source) {
                AnswererFilter.BuiltIn -> Box(Modifier.size(IcodeSizes.BadgeSm).background(IcodeColors.SurfaceElevated, IcodeShapes.Small), contentAlignment = Alignment.Center) {
                    AiIcon(AiIconResolver.resolveModel(item.modelId, item.provider), size = IcodeSizes.IconMd, tint = if (item.selected) IcodeColors.Accent else IcodeColors.TextPrimary)
                }
                is AnswererFilter.Agent -> CodingAgentBadge(src.kind, highlighted = item.selected, size = IcodeSizes.BadgeSm, iconSize = IcodeSizes.IconSm)
                AnswererFilter.All -> Unit
            }
        },
        trailing = {
            if (item.selected) Icon(Icons.Outlined.CheckCircle, contentDescription = "Selected", tint = IcodeColors.Accent, modifier = Modifier.size(IcodeSizes.IconMd))
            else if (item.needsAuth) StatusLabel("Sign in", IcodeColors.Amber)
        },
    )
}

@Composable
private fun EmptyResults(filter: AnswererFilter, query: String, onProviders: () -> Unit, onAgents: () -> Unit, onReload: (CodingAgentKind) -> Unit, onSync: (CodingAgentKind) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = IcodeSpacing.Space2), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
        when {
            query.isNotBlank() -> Hint("No model matches \"${query.trim()}\".")
            filter is AnswererFilter.Agent -> {
                Hint("No models reported by ${filter.kind.displayName} yet.")
                TwoColumnActions(
                    left = { SecondaryButton("Reload", { onReload(filter.kind) }, Modifier.fillMaxWidth(), compact = true) },
                    right = { SecondaryButton("Sync Providers", { onSync(filter.kind) }, Modifier.fillMaxWidth(), compact = true) },
                )
            }
            filter == AnswererFilter.BuiltIn -> {
                Hint("No built-in models yet. Add a provider to get started.")
                SecondaryButton("Add Provider", onProviders, Modifier.fillMaxWidth(), compact = true)
            }
            else -> {
                Hint("No models available yet. Add a provider or install a coding agent.")
                TwoColumnActions(
                    left = { SecondaryButton("Providers", onProviders, Modifier.fillMaxWidth(), compact = true) },
                    right = { SecondaryButton("Agents", onAgents, Modifier.fillMaxWidth(), compact = true) },
                )
            }
        }
    }
}

private fun activeAnswererSummary(state: AssistantState, agents: CodingAgentsState): String {
    val active = agents.activeAgent ?: return listOfNotNull("iCode Built-in", state.settings.mode.label, AssistantRules.effortFor(state.settings.effort, state.settings.model)?.label).joinToString(" · ")
    val mode = agents.modes[active]?.firstOrNull { it.id.equals(agents.selectedMode[active], ignoreCase = true) }?.name
    val effort = agents.selectedEffort[active]?.takeIf { it.isNotBlank() }?.let(AnswererSearchRules::formatVariantLabel)
    return listOfNotNull(active.displayName, mode, effort).joinToString(" · ")
}

private fun encodeFilter(filter: AnswererFilter): String = when (filter) {
    AnswererFilter.All -> FILTER_ALL
    AnswererFilter.BuiltIn -> FILTER_BUILTIN
    is AnswererFilter.Agent -> "agent:${filter.kind.id}"
}

private fun decodeFilter(key: String, installed: List<CodingAgentKind>): AnswererFilter = when {
    key == FILTER_BUILTIN -> AnswererFilter.BuiltIn
    key.startsWith("agent:") -> CodingAgentKind.of(key.removePrefix("agent:"))?.takeIf { it in installed }?.let(AnswererFilter::Agent) ?: AnswererFilter.All
    else -> AnswererFilter.All
}

private const val FILTER_ALL = "all"
private const val FILTER_BUILTIN = "builtin"
