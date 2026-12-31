package dev.icode.mobile.ui.setup

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeAskHead
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeJob
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.setup.PartState
import dev.icode.mobile.domain.setup.Readiness
import dev.icode.mobile.domain.setup.SetupDefaults
import dev.icode.mobile.domain.setup.SetupPart
import dev.icode.mobile.domain.setup.SetupRules
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot

/** The words a set-up button carries: what it takes, before it is tapped. */
internal fun setUpLabel(snapshot: ICodeSnapshot, verb: String = "Set Up", agent: CodingAgentKind = Readiness.of(snapshot).offered): String {
    val mb = SetupRules.sizeMb(snapshot, agent)
    return if (mb > 0) "$verb · ${ByteSize.fromMegabytes(mb)}" else verb
}

/** Nothing can answer yet, said where it was asked: the same help as in the chat, as a sheet. Once the assistant is there, what was tapped happens ([onReady]). */
@Composable
internal fun SetUpSheet(onClose: () -> Unit, onOther: () -> Unit, onReady: () -> Unit = onClose) {
    val snapshot = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val now = Readiness.of(snapshot)
    LaunchedEffect(now.assistant) { if (now.assistant == PartState.Ready) onReady() }
    IcodeAskSheet(title = setUpTitle(now), words = setUpWords(now), onClose = onClose, face = { SetUpFace(now) }) {
        SetUpWays(snapshot, now, gateway::dispatch, onOther)
    }
}

/** The same in the floating panel, which is a sheet already. */
@Composable
internal fun SetUpAsk(snapshot: ICodeSnapshot, dispatch: (ICodeIntent) -> Unit, onOther: () -> Unit) {
    val now = Readiness.of(snapshot)
    IcodeAskHead(setUpTitle(now), setUpWords(now)) { SetUpFace(now) }
    SetUpWays(snapshot, now, dispatch, onOther)
}

private fun setUpTitle(now: Readiness) = now.failed?.let { "${now.name(it.first)} is missing" } ?: when (now.assistant) {
    is PartState.Coming, is PartState.Failed -> "Almost there"
    is PartState.Missing -> if (now.gone) "${now.offered.displayName} is gone" else "Set up the assistant"
    PartState.Ready -> "Ready"
}

private fun setUpWords(now: Readiness) = now.failed?.second?.words ?: when (now.assistant) {
    is PartState.Coming, is PartState.Failed -> "It goes on while you do something else"
    is PartState.Missing -> if (now.gone) "It was removed with Linux" else now.offered.let { "${it.displayName}, ${SetupDefaults.offer(it).needs?.let { needs -> "with your $needs" } ?: "free to start"}" }
    PartState.Ready -> "Ask something, or say it"
}

@Composable
private fun SetUpFace(now: Readiness) {
    val state = if (now.failed != null) PearState.Confused else when (now.assistant) {
        is PartState.Coming, is PartState.Failed -> PearState.Connecting
        is PartState.Missing -> if (now.gone) PearState.Confused else PearState.Hello
        PartState.Ready -> PearState.Excited
    }
    Pear(state, Modifier.size(IcodeKit.PearHead))
}

@Composable
private fun SetUpWays(snapshot: ICodeSnapshot, now: Readiness, dispatch: (ICodeIntent) -> Unit, onOther: () -> Unit) {
    val failed = now.failed
    if (failed != null) IcodeButton("Retry", { dispatch(SetupIntent.Retry(failed.first)) }, Modifier.fillMaxWidth()) else when (val state = now.assistant) {
        is PartState.Coming -> SetupJob(now, SetupPart.Assistant, state)
        is PartState.Failed -> Unit
        is PartState.Missing -> IcodeButton(setUpLabel(snapshot, if (now.gone) "Install Again" else "Set Up"), { dispatch(SetupIntent.SetUpAgent(now.offered)) }, Modifier.fillMaxWidth())
        PartState.Ready -> Unit
    }
    if (now.assistant != PartState.Ready) IcodeButton("Other Ways", onOther, Modifier.fillMaxWidth(), tone = ButtonTone.Other)
}

/** A part on its way, as its row says it. */
@Composable
internal fun SetupJob(now: Readiness, part: SetupPart, state: PartState.Coming) =
    IcodeJob(Icons.Outlined.Download, now.name(part), state.words, state.fraction ?: 0f, tone = IcodeTone.Accent)
