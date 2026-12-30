package dev.icode.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeListRow
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTextField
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
import dev.icode.mobile.domain.ModelPurpose

/** The one searchable list of models: for the chat, on its page and in the floating panel, and for commit messages. */
@Composable
internal fun AnswererModelIndex(
    state: AssistantState,
    agents: CodingAgentsState,
    dispatch: (ICodeIntent) -> Unit,
    onChosen: () -> Unit,
    onProviders: () -> Unit,
    onAgents: () -> Unit,
    onOpenAgentHub: ((CodingAgentKind) -> Unit)? = null,
    modifier: Modifier = Modifier,
    listModifier: Modifier = Modifier,
    purpose: ModelPurpose = ModelPurpose.Chat,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var filterKey by rememberSaveable { mutableStateOf(FILTER_ALL) }
    val installed = remember(agents.statuses) { AnswererSearchRules.installedAgents(agents) }
    val filter = remember(filterKey, installed) { decodeFilter(filterKey, installed) }

    LaunchedEffect(Unit) {
        if (!agents.checked && !agents.checking) dispatch(CodingAgentIntent.RefreshAgents)
    }
    LaunchedEffect(installed) {
        installed.forEach { kind ->
            if ((agents.models[kind].isNullOrEmpty() || agents.modes[kind].isNullOrEmpty()) && kind !in agents.loadingCatalog) {
                dispatch(CodingAgentIntent.RefreshAgentCatalog(kind))
            }
        }
    }

    val items = remember(state, agents, filter, query, purpose) { AnswererSearchRules.items(state, agents, filter, query, purpose) }
    val sameAsChat = if (purpose == ModelPurpose.Commits && query.isBlank()) AnswererSearchRules.sameAsChat(state, agents) else null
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
            dispatch(CodingAgentIntent.RefreshAgentCatalog(filteredAgent, force = true))
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
        IcodeTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = "Search any model or agent…",
            leadingIcon = Icons.Outlined.Search,
            literal = true,
            trailing = if (query.isNotEmpty()) {
                {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = "Clear search",
                        tint = IcodeColors.TextSecondary,
                        modifier = Modifier.size(IcodeSizes.IconMd).clickable(role = Role.Button) { query = "" },
                    )
                }
            } else null,
        )
        FilterRail(installed, filter, { filterKey = encodeFilter(it) }) { onChosen(); onAgents() }
        if (filteredAgent != null && filteredNeedsAuth) {
            NoticeCard(IcodeTone.Warning, Modifier.fillMaxWidth(), title = "Sign in to ${filteredAgent.displayName}", icon = Icons.Outlined.WarningAmber) {
                Text("Connect your account or sync iCode providers to start chatting.", style = IcodeType.Caption)
                PrimaryButton(
                    "Sign in",
                    { if (onOpenAgentHub != null) onOpenAgentHub(filteredAgent) else { onChosen(); onAgents() } },
                    Modifier.fillMaxWidth(),
                    compact = true,
                )
            }
        }
        if (loadingAgents.isNotEmpty()) ModelHint("Loading ${loadingAgents.joinToString(", ") { it.displayName }} models…")
        LazyColumn(
            Modifier.weight(1f, fill = false).fillMaxWidth().then(listModifier),
            verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
        ) {
            sameAsChat?.let { row ->
                item(key = row.key) { CommandModelRow(row) { dispatch(ICodeIntent.ChooseCommitModel(null)); onChosen() } }
            }
            if (items.isEmpty() && loadingAgents.isEmpty()) {
                item(key = "empty") {
                    EmptyResults(
                        filter, query, onProviders, onAgents,
                        onReload = { dispatch(CodingAgentIntent.RefreshAgentCatalog(it, force = true)) },
                        onSync = { dispatch(CodingAgentIntent.SyncIcodeProviders(it)) },
                    )
                }
            }
            items(items, key = { it.key }) { item ->
                CommandModelRow(item) {
                    val agent = (item.source as? AnswererFilter.Agent)?.kind
                    if (purpose == ModelPurpose.Commits) {
                        dispatch(ICodeIntent.ChooseCommitModel(item.choice))
                    } else if (agent != null) {
                        dispatch(CodingAgentIntent.ChooseAgentAndModel(agent, item.modelId))
                    } else {
                        if (agents.activeAgent != null) dispatch(CodingAgentIntent.ChooseAgent(null))
                        dispatch(ICodeIntent.ChooseAssistantModel(item.providerId, item.modelId))
                    }
                    if (agent != null && item.needsAuth && onOpenAgentHub != null) onOpenAgentHub(agent) else onChosen()
                }
            }
        }
    }
}

@Composable
private fun FilterRail(
    installed: List<CodingAgentKind>,
    active: AnswererFilter,
    onSelect: (AnswererFilter) -> Unit,
    onManageAgents: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
        modifier = Modifier.semantics { this.selected = selected },
        shape = IcodeShapes.Small,
        elevated = selected,
        borderColor = if (selected) IcodeColors.Accent else IcodeColors.Outline,
        padding = PaddingValues(horizontal = IcodeSpacing.Space3, vertical = IcodeSpacing.Space1),
        onClick = onClick,
    ) {
        Text(label, style = IcodeType.Caption.copy(color = ink, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

@Composable
private fun CommandModelRow(item: AnswererModelItem, onClick: () -> Unit) {
    IcodeListRow(
        title = item.title,
        subtitle = item.subtitle,
        titleStyle = IcodeType.MonoSmall,
        subtitleStyle = IcodeType.Caption,
        titleColor = if (item.selected) IcodeColors.Accent else IcodeColors.TextPrimary,
        selected = item.selected,
        onClick = onClick,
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
            query.isNotBlank() -> ModelHint("No model matches \"${query.trim()}\".")
            filter is AnswererFilter.Agent -> {
                ModelHint("No models reported by ${filter.kind.displayName} yet.")
                TwoColumnActions(
                    left = { SecondaryButton("Reload", { onReload(filter.kind) }, Modifier.fillMaxWidth(), compact = true) },
                    right = { SecondaryButton("Sync Providers", { onSync(filter.kind) }, Modifier.fillMaxWidth(), compact = true) },
                )
            }
            filter == AnswererFilter.BuiltIn -> {
                ModelHint("No built-in models yet. Add a provider to get started.")
                SecondaryButton("Add Provider", onProviders, Modifier.fillMaxWidth(), compact = true)
            }
            else -> {
                ModelHint("No models available yet. Add a provider or install a coding agent.")
                TwoColumnActions(
                    left = { SecondaryButton("Providers", onProviders, Modifier.fillMaxWidth(), compact = true) },
                    right = { SecondaryButton("Agents", onAgents, Modifier.fillMaxWidth(), compact = true) },
                )
            }
        }
    }
}

@Composable
private fun ModelHint(text: String) {
    Text(text, style = IcodeType.Caption.copy(color = IcodeColors.TextMuted), modifier = Modifier.padding(vertical = IcodeSpacing.Space2))
}

internal fun activeAnswererSummary(state: AssistantState, agents: CodingAgentsState): String {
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
