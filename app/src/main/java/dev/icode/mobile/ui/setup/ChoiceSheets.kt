package dev.icode.mobile.ui.setup

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeModalSheet
import dev.icode.mobile.designsystem.IcodeOption
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.AiIconResolver
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.setup.SetupDefaults
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.AiIconBadge
import dev.icode.mobile.ui.CodingAgentBadge
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.screens.settings.CodingAgentHubSheet

// One sheet for each question that has more answers than a page shows (docs/first-start-and-setup.md). Choosing
// closes it and starts nothing.

/** The coding agents beside iCode's default: what each needs, and how large it is. */
@Composable
internal fun AgentSheet(chosen: CodingAgentKind?, onClose: () -> Unit, onChoose: (CodingAgentKind) -> Unit) {
    IcodeAskSheet("Another coding agent", "Who does the work", onClose, face = { Face(PearState.Hello) }) {
        IcodeAskList {
            SetupDefaults.otherAgents.forEach { agent ->
                IcodeOption(agent.displayName, SetupDefaults.offer(agent).words, agent == chosen, { onChoose(agent) }, lead = { CodingAgentBadge(agent, highlighted = agent == chosen) })
            }
        }
    }
}

/** The providers a model of one's own comes from: on the first page, in the chat, and wherever one is added. */
@Composable
internal fun ProviderSheet(chosen: AssistantProviderKind?, onClose: () -> Unit, onChoose: (AssistantProviderKind) -> Unit) {
    IcodeAskSheet("Your own model", "Choose its provider", onClose, face = { Face(PearState.Hello) }) {
        IcodeAskList {
            AssistantProviderKind.entries.forEach { kind ->
                IcodeOption(kind.label, kind.description, kind == chosen, { onChoose(kind) }, lead = { AiIconBadge(AiIconResolver.resolveProviderKind(kind), highlighted = kind == chosen) })
            }
        }
    }
}

internal val AssistantProviderKind.description: String
    get() = when (this) {
        AssistantProviderKind.Ollama -> "A model server; on this phone by default"
        AssistantProviderKind.OpenAICompatible -> "Groq, LM Studio, vLLM and other servers"
        else -> "Needs an API key"
    }

/** The form of a provider being added, with its kind known already. */
internal fun NavigationActions.addProvider(kind: AssistantProviderKind, dispatch: (ICodeIntent) -> Unit) {
    dispatch(ICodeIntent.EditAssistantProvider("", kind))
    navigate(Route.AssistantProvider)
}

/** The account of [agent], which is here and cannot answer without one. */
@Composable
internal fun SignInSheet(agent: CodingAgentKind, actions: NavigationActions, onClose: () -> Unit) {
    val agents = LocalICodeSnapshot.current.codingAgents
    IcodeModalSheet(onClose = onClose) {
        CodingAgentHubSheet(agent, agents.statusOf(agent), agents, Modifier.align(Alignment.BottomCenter), onClose, onManageProviders = {
            onClose()
            actions.navigate(Route.AssistantProviders)
        })
    }
}

/** The assistant beside a short question. */
@Composable
internal fun Face(state: PearState) = Pear(state, Modifier.size(IcodeKit.PearHead))
