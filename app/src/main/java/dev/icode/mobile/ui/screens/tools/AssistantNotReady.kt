package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeDock
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeStateBody
import dev.icode.mobile.designsystem.IcodeStateHead
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.FreeLimit
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.setup.PartState
import dev.icode.mobile.domain.setup.Readiness
import dev.icode.mobile.domain.setup.SetupDefaults
import dev.icode.mobile.domain.setup.SetupPart
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.VoiceTroubleDock
import dev.icode.mobile.ui.help
import dev.icode.mobile.ui.setup.AgentSheet
import dev.icode.mobile.ui.setup.ProviderSheet
import dev.icode.mobile.ui.setup.addProvider
import dev.icode.mobile.ui.setup.setUpLabel

// The chat where nothing can answer yet (docs/first-start-and-setup.md): what is missing, how large it is, one button.

/** Never set up, gone with Linux, or a download that failed. */
@Composable
internal fun AssistantNotReady(snapshot: ICodeSnapshot, now: Readiness, actions: NavigationActions, modifier: Modifier) {
    val gateway = LocalICodeGateway.current
    var picked by rememberSaveable { mutableStateOf<CodingAgentKind?>(null) }
    var asking by rememberSaveable { mutableStateOf<Asking?>(null) }
    val agent = picked ?: now.offered
    val setUp = { gateway.dispatch(SetupIntent.SetUpAgent(agent)) }
    val others = { actions.navigate(Route.CodingAgents) }
    val failed = now.failed
    IcodeStateBody(modifier, centred = true) {
        when {
            failed != null -> {
                IcodeStateHead("${now.name(failed.first)} is missing", failed.second.words) { Face(PearState.Confused) }
                IcodeButton("Retry", { gateway.dispatch(SetupIntent.Retry(failed.first)) }, Modifier.fillMaxWidth())
                IcodeButton("Use Something Else", others, Modifier.fillMaxWidth(), tone = ButtonTone.Other)
            }
            now.gone -> {
                IcodeStateHead("${agent.displayName} is gone", "It was removed when Linux was reset.\nYour chats are still here.") { Face(PearState.Confused) }
                IcodeButton(setUpLabel(snapshot, "Install Again"), setUp, Modifier.fillMaxWidth())
                IcodeButton("Use Something Else", others, Modifier.fillMaxWidth(), tone = ButtonTone.Other)
            }
            else -> {
                val offer = SetupDefaults.offer(agent)
                val words = offer.needs?.let { "${agent.displayName} works with\nyour $it." } ?: "${agent.displayName} is free to start\nand needs no account."
                IcodeStateHead("Set up the assistant", words) { Face(PearState.Hello) }
                IcodeButton(setUpLabel(snapshot, agent = agent), setUp, Modifier.fillMaxWidth())
                // One added already is chosen on its page.
                val own = { if (snapshot.assistant.settings.providers.isEmpty()) asking = Asking.Provider else actions.navigate(Route.AssistantProviders) }
                IcodeButton("Use My Own Model", own, Modifier.fillMaxWidth(), tone = ButtonTone.Other)
                IcodeButton("Another coding agent", { asking = Asking.Agent }, tone = ButtonTone.Quiet)
                Text("Questions go to ${offer.host}", style = IcodeType.Small.copy(color = IcodeColors.TextMuted))
            }
        }
    }
    when (asking) {
        Asking.Agent -> AgentSheet(agent, onClose = { asking = null }) {
            picked = it
            asking = null
        }
        Asking.Provider -> ProviderSheet(null, onClose = { asking = null }) {
            asking = null
            actions.addProvider(it, gateway::dispatch)
        }
        null -> Unit
    }
}

private enum class Asking { Agent, Provider }

/** It is on its way: what is written waits in the field, and Send wakes up with it. */
@Composable
internal fun AssistantComing(modifier: Modifier) = IcodeStateBody(modifier, centred = true) {
    IcodeStateHead("Almost there", "You can write already.") { Face(PearState.Connecting) }
}

/** The one bar on the message field: what keeps the assistant from answering, else from hearing, and the way on. */
@Composable
internal fun AssistantDock(snapshot: ICodeSnapshot, now: Readiness, actions: NavigationActions, draft: String, onModels: () -> Unit) {
    val gateway = LocalICodeGateway.current
    val state = snapshot.assistant
    val talked = state.opened && state.messages.isNotEmpty()
    val failed = now.failed
    if (failed != null) {
        val (missing, why) = failed
        if (talked) {
            IcodeDock("${now.name(missing)} is missing", why.words, fraction = why.fraction, tone = IcodeTone.Error, lead = { KitIcon(Icons.Outlined.WarningAmber, IcodeColors.Error) }) {
                IcodeButton("Retry", { gateway.dispatch(SetupIntent.Retry(missing)) }, mini = true)
            }
        }
        return
    }
    when (val part = now.assistant) {
        is PartState.Coming -> IcodeDock(
            now.name(SetupPart.Assistant), part.words, fraction = part.fraction ?: 0f, onClick = { actions.navigate(Route.FirstStart) },
            lead = { KitIcon(Icons.Outlined.Download, IcodeColors.Accent) },
        )
        is PartState.Failed -> Unit
        is PartState.Missing -> if (talked) {
            IcodeDock(if (part.gone) "${now.offered.displayName} is gone" else "No assistant yet", "To go on with this chat", lead = { KitIcon(Icons.Outlined.WarningAmber, IcodeColors.Amber) }) {
                IcodeButton(setUpLabel(snapshot, if (part.gone) "Install" else "Set Up"), { gateway.dispatch(SetupIntent.SetUpAgent(now.offered)) }, mini = true)
            }
        }
        PartState.Ready -> if (!state.running && FreeLimit.reached(state.failure)) {
            IcodeDock("Free limit reached", "It opens again later", lead = { KitIcon(Icons.Outlined.Schedule, IcodeColors.Amber) }) {
                IcodeButton("Other Model", onModels, mini = true)
            }
        } else if (!snapshot.voice.live.active) {
            VoiceTroubleDock(snapshot.voice, draft) { actions.help(it, live = false, gateway::dispatch) }
        }
    }
}

@Composable
private fun Face(state: PearState) = Pear(state, Modifier.size(IcodeKit.PearState))
