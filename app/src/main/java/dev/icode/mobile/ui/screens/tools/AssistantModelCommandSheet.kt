package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ModelChoices
import dev.icode.mobile.domain.ModelPurpose
import dev.icode.mobile.ui.AnswererModelIndex
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.activeAnswererSummary

/** The sheet a model is chosen in, for the chat or for commit messages: [AnswererModelIndex] under a title that says which. */
@Composable
internal fun AssistantModelCommandSheet(
    state: AssistantState,
    agents: CodingAgentsState,
    modifier: Modifier,
    onClose: () -> Unit,
    onProviders: () -> Unit,
    onAgents: () -> Unit,
    onOpenAgentHub: ((CodingAgentKind) -> Unit)? = null,
    purpose: ModelPurpose = ModelPurpose.Chat,
) {
    val gateway = LocalICodeGateway.current
    IcodeBottomSheet(
        title = if (purpose == ModelPurpose.Chat) "Switch Model" else "Commit Message Model",
        subtitle = if (purpose == ModelPurpose.Chat) activeAnswererSummary(state, agents)
        else ModelChoices.commitLabel(state.settings, agents) ?: "Writes the message from your staged changes",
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
            purpose = purpose,
        )
    }
}
