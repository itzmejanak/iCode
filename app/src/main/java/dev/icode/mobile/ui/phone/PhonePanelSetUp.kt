package dev.icode.mobile.ui.phone

import androidx.compose.runtime.Composable
import dev.icode.mobile.designsystem.IcodeAskBody
import dev.icode.mobile.domain.setup.ListenRules
import dev.icode.mobile.domain.setup.Readiness
import dev.icode.mobile.domain.voice.phoneLanguage
import dev.icode.mobile.ui.setup.ListenQuestion
import dev.icode.mobile.ui.setup.SetUpAsk

/** What the microphone was tapped for in the panel. */
internal enum class PanelVoice { Listen, Talk }

/** The panel cannot answer yet, or asks first who listens: that stands in its place (docs/first-start-and-setup.md). */
internal fun PanelView.asksFirst(): Boolean = !Readiness.answers(snapshot) || presence.hearing != null && ListenRules.ask(snapshot, phoneLanguage()) != null

@Composable
internal fun SetUpPanel(view: PanelView, actions: PanelActions) = IcodeAskBody(onClose = actions.close) {
    val ask = ListenRules.ask(view.snapshot, phoneLanguage())
    if (!Readiness.answers(view.snapshot)) SetUpAsk(view.snapshot, actions.dispatch, onOther = actions.openInICode) else if (ask != null) ListenQuestion(ask, view.snapshot, actions.dispatch)
}
