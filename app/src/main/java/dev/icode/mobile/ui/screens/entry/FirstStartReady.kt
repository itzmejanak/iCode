package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeFoot
import dev.icode.mobile.designsystem.IcodeJob
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeStateHead
import dev.icode.mobile.designsystem.IcodeStepPage
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.setup.PartState
import dev.icode.mobile.domain.setup.Readiness
import dev.icode.mobile.domain.setup.SetupAssistant
import dev.icode.mobile.domain.setup.SetupPage
import dev.icode.mobile.domain.setup.SetupPart
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.setup.languageName
import dev.icode.mobile.ui.setup.page
import dev.icode.mobile.ui.setup.phoneLanguage

/** All that was asked for at once, each part with its progress. Nobody need wait here: it goes on in iCode, and while iCode is away. */
@Composable
internal fun GettingReadyPage(snapshot: ICodeSnapshot, actions: NavigationActions, dispatch: (ICodeIntent) -> Unit) {
    val now = Readiness.of(snapshot)
    // What is done is asked for no longer; its row stays while the page is open.
    var seen by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val shown = SetupPart.entries.filter { it in now.wanted || it.name in seen || it == SetupPart.Linux && now.wanted.any { part -> part != SetupPart.Listening } }
    LaunchedEffect(shown) { seen = shown.map { it.name } }
    val home = { if (actions.canGoBack) actions.back() else actions.replace(Route.LauncherHome) }
    val first = snapshot.setup.page == SetupPage.GettingReady
    // Everything was put off: there is nothing to get ready.
    val nothing = !snapshot.setup.wishes.any && seen.isEmpty()
    LaunchedEffect(first, nothing) {
        if (first) dispatch(SetupIntent.Answered(SetupPage.GettingReady))
        if (nothing) home()
    }
    if (nothing) return
    val failed = now.wanted.any { now.of(it) is PartState.Failed }
    val choose = snapshot.setup.wishes.choose?.takeIf { now.assistant != PartState.Ready }
    if (now.wanted.isEmpty() && now.assistant == PartState.Ready) {
        ReadyPage(onHome = home) {
            // Back from the chat leads Home, never to this page.
            if (!actions.canGoBack) actions.replace(Route.LauncherHome)
            if (actions.canGoBack) actions.replace(Route.Assistant) else actions.navigate(Route.Assistant)
        }
        return
    }
    val language = languageName(LocalModelCatalog.languageHeard(snapshot.voice.chosen(SpeechWay.Listening).language, phoneLanguage()))
    IcodeStepPage(
        SetupPage.GettingReady.step, SETUP_STEPS,
        foot = { IcodeFoot("") { IcodeButton("Open iCode", home) } },
    ) {
        if (failed) {
            IcodeStateHead("One part is missing", "The rest is ready to use.") { Pear(PearState.Confused, Modifier.size(IcodeKit.PearWork)) }
        } else {
            IcodeStateHead("Getting ready", "You need not wait here.") { Pear(PearState.Working, Modifier.size(IcodeKit.PearWork)) }
        }
        shown.forEach { part ->
            if (part == SetupPart.Assistant && choose != null) ChooseRow(choose) { actions.navigate(choose.page) } else PartRow(now, part, language, dispatch) { actions.navigate(Route.RuntimeTools) }
        }
    }
}

@Composable
private fun PartRow(now: Readiness, part: SetupPart, language: String, dispatch: (ICodeIntent) -> Unit, onChooseTools: () -> Unit) {
    val name = now.name(part)
    when (val state = now.of(part)) {
        PartState.Ready -> IcodeJob(Icons.Outlined.Check, name, if (part == SetupPart.Listening) "Ready · $language" else "Ready", 1f, tone = IcodeTone.Success)
        is PartState.Failed -> IcodeJob(Icons.Outlined.WarningAmber, name, state.words, state.fraction, tone = IcodeTone.Error) {
            IcodeButton("Retry", { dispatch(SetupIntent.Retry(part)) }, mini = true)
        }
        is PartState.Coming -> IcodeJob(if (state.waiting) Icons.Outlined.Schedule else Icons.Outlined.Download, name, state.words, state.fraction ?: 0f) {
            if (part == SetupPart.Tools) IcodeButton("Choose", onChooseTools, tone = ButtonTone.Quiet, mini = true)
        }
        is PartState.Missing -> IcodeJob(Icons.Outlined.Schedule, name, "Not asked for", null, tone = IcodeTone.Neutral)
    }
}

/** Linux is on its way or here; who works in it is the user's to choose. */
@Composable
private fun ChooseRow(choose: SetupAssistant, onChoose: () -> Unit) {
    val own = choose == SetupAssistant.OwnModel
    IcodeJob(Icons.Outlined.SmartToy, if (own) "Your model" else "Your agent", if (own) "Add it with its key" else "Codex, Claude Code…", null) {
        IcodeButton("Choose", onChoose, mini = true)
    }
}

@Composable
private fun ReadyPage(onHome: () -> Unit, onChat: () -> Unit) = IcodeStepPage(
    SetupPage.GettingReady.step, SETUP_STEPS, centred = true,
    foot = {
        IcodeFoot(null) {
            IcodeButton("Open iCode", onHome, Modifier.weight(1f), tone = ButtonTone.Other)
            IcodeButton("Start a Chat", onChat, Modifier.weight(1f))
        }
    },
) {
    IcodeStateHead("Ready", "Ask something, or say it.") { Pear(PearState.Excited, Modifier.size(IcodeKit.PearReady)) }
}
