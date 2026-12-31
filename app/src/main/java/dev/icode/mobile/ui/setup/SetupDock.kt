package dev.icode.mobile.ui.setup

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeDock
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.setup.SetupBar
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LocalICodeGateway

/**
 * How setting iCode up stands, on Home's bottom bar (docs/first-start-and-setup.md): a tap opens the whole
 * page, its button does the one thing there is to do. "Ready" goes once Home was left.
 */
@Composable
internal fun SetupDock(bar: SetupBar, actions: NavigationActions) {
    val gateway = LocalICodeGateway.current
    val shown by rememberUpdatedState(bar)
    DisposableEffect(gateway) { onDispose { if (shown == SetupBar.Ready) gateway.dispatch(SetupIntent.BarSeen) } }
    val page = { actions.navigate(Route.FirstStart) }
    when (bar) {
        is SetupBar.Coming -> IcodeDock(bar.title, bar.words, fraction = bar.fraction, onClick = page, lead = { DockFace(PearState.Working) })
        is SetupBar.Failed -> IcodeDock(bar.title, bar.words, fraction = bar.fraction, tone = IcodeTone.Error, onClick = page, lead = { DockFace(PearState.Confused) }) {
            IcodeButton("Retry", { gateway.dispatch(SetupIntent.Retry(bar.part)) }, mini = true)
        }
        is SetupBar.AddModel -> {
            val add = { actions.addProvider(bar.provider, gateway::dispatch) }
            IcodeDock(bar.title, bar.words, onClick = add, lead = { DockFace(PearState.Asking) }) { IcodeButton("Add", add, mini = true) }
        }
        is SetupBar.SignIn -> {
            var signing by rememberSaveable { mutableStateOf(false) }
            val sign = { signing = true }
            IcodeDock(bar.title, bar.words, onClick = sign, lead = { DockFace(PearState.Asking) }) { IcodeButton("Sign In", sign, mini = true) }
            if (signing) SignInSheet(bar.agent, actions) { signing = false }
        }
        SetupBar.Ready -> {
            val chat = { actions.navigate(Route.Assistant) }
            IcodeDock(bar.title, bar.words, fraction = 1f, tone = IcodeTone.Success, onClick = chat, lead = { DockFace(PearState.Excited) }) { IcodeButton("Start a Chat", chat, mini = true) }
        }
        is SetupBar.Offer -> IcodeDock(bar.title, bar.words, onClick = { actions.navigate(Route.Assistant) }, lead = { DockFace(PearState.Hello) }) {
            IcodeButton("Set Up", { gateway.dispatch(SetupIntent.SetUpAgent()) }, mini = true)
            IconButton(onClick = { gateway.dispatch(SetupIntent.BarSeen) }, Modifier.size(IcodeSizes.CornerAction)) {
                Icon(Icons.Outlined.Close, contentDescription = "Remove", tint = IcodeColors.TextMuted, modifier = Modifier.size(IcodeSizes.IconLg))
            }
        }
    }
}

/** The assistant at the start of a bar. */
@Composable
internal fun DockFace(state: PearState) = Pear(state, Modifier.size(IcodeKit.PearDock))
