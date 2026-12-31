package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import dev.icode.mobile.ui.setup.setUpLabel

// The chat where nothing can answer yet (docs/first-start-and-setup.md): what is missing, how large it is, one button.

/** Never set up, gone with Linux, or a download that failed. */
@Composable
internal fun AssistantNotReady(snapshot: ICodeSnapshot, now: Readiness, actions: NavigationActions, modifier: Modifier) {
    val gateway = LocalICodeGateway.current
    val agent = now.offered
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
                IcodeStateHead("Set up the assistant", "${agent.displayName} is free to start\nand needs no account.") { Face(PearState.Hello) }
                IcodeButton(setUpLabel(snapshot), setUp, Modifier.fillMaxWidth())
                IcodeButton("Use My Own Model", { actions.navigate(Route.AssistantProviders) }, Modifier.fillMaxWidth(), tone = ButtonTone.Other)
                IcodeButton("Other coding agents", others, tone = ButtonTone.Quiet)
                Text("Questions go to ${SetupDefaults.AGENT_HOST}", style = IcodeType.Small.copy(color = IcodeColors.TextMuted))
            }
        }
    }
}

/** It is on its way: what is written waits in the field, and Send wakes up with it. */
@Composable
internal fun AssistantComing(modifier: Modifier) = IcodeStateBody(modifier, centred = true) {
    IcodeStateHead("Almost there", "You can write already.") { Face(PearState.Connecting) }
}

/** The one bar on the message field: what keeps the assistant from answering, and the way on. */
@Composable
internal fun AssistantDock(snapshot: ICodeSnapshot, now: Readiness, actions: NavigationActions, onModels: () -> Unit) {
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
        }
    }
}

@Composable
private fun Face(state: PearState) = Pear(state, Modifier.size(IcodeKit.PearState))
