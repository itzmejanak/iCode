package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.ui.AnswererModelIndex
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.activeAnswererSummary

/**
 * Search-First Command Sheet: flat searchable model index across iCode Built-in
 * and every installed coding agent, sharing [AnswererModelIndex] with the floating chat panel.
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
    IcodeBottomSheet(
        title = "Switch Model",
        subtitle = activeAnswererSummary(state, agents),
        onClose = onClose,
        modifier = modifier,
        scroll = false,
    ) {
        AnswererModelIndex(
            state = state,
            agents = agents,
            dispatch = gateway::dispatch,
            onChosen = onClose,
            onProviders = onProviders,
            onAgents = onAgents,
            onOpenAgentHub = onOpenAgentHub,
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
        )
    }
}
