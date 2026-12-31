package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.runtime.remember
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
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.setup.PartState
import dev.icode.mobile.domain.setup.Readiness
import dev.icode.mobile.domain.setup.SetupDefaults
import dev.icode.mobile.domain.setup.SetupOutput
import dev.icode.mobile.domain.setup.SetupPage
import dev.icode.mobile.domain.setup.SetupPart
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.languageName
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.TerminalOutputSheet
import dev.icode.mobile.ui.setup.SignInSheet
import dev.icode.mobile.ui.setup.ToolSheet
import dev.icode.mobile.ui.setup.addProvider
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
    val adding = snapshot.setup.wishes.model?.takeIf { now.assistant != PartState.Ready }
    if (now.wanted.isEmpty() && now.assistant == PartState.Ready) {
        val signIn = now.signIn
        if (signIn != null) SignInPage(signIn, actions, home) else ReadyPage(onHome = home) {
            // Back from the chat leads Home, never to this page.
            if (!actions.canGoBack) actions.replace(Route.LauncherHome)
            if (actions.canGoBack) actions.replace(Route.Assistant) else actions.navigate(Route.Assistant)
        }
        return
    }
    val language = languageName(LocalModelCatalog.languageHeard(snapshot.voice.chosen(SpeechWay.Listening).language, phoneLanguage()))
    var open by rememberSaveable { mutableStateOf<SetupPart?>(null) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var output by remember { mutableStateOf(emptyMap<SetupPart, SetupOutput>()) }
    LaunchedEffect(snapshot, seen) { output = SetupOutput.of(snapshot, now, shown, output) }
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
            if (part == SetupPart.Assistant && adding != null) {
                AddModelRow(adding) { actions.addProvider(adding, dispatch) }
            } else {
                PartRow(now, part, language, dispatch, onOutput = { open = part }) { choosing = true }
            }
        }
    }
    if (choosing) ToolSheet(snapshot, dispatch) { choosing = false }
    val part = open ?: return
    output[part]?.let { said ->
        val inTerminal = { dispatch(ICodeIntent.OpenOutputInTerminal("setup:${part.name}", said.title, said.lines)) }.takeIf { snapshot.runtimeHealthy }
        TerminalOutputSheet(said.title, said.subtitle, said.lines, onClose = { open = null }, onOpenTerminal = inTerminal)
    }
}

/** A part and how far it is; a tap shows what its installer says. */
@Composable
private fun PartRow(now: Readiness, part: SetupPart, language: String, dispatch: (ICodeIntent) -> Unit, onOutput: () -> Unit, onChooseTools: () -> Unit) {
    val name = now.name(part)
    val choose: @Composable RowScope.() -> Unit = { if (part == SetupPart.Tools) IcodeButton("Choose", onChooseTools, tone = ButtonTone.Quiet, mini = true) }
    when (val state = now.of(part)) {
        PartState.Ready -> IcodeJob(Icons.Outlined.Check, name, if (part == SetupPart.Listening) "Ready · $language" else "Ready", 1f, tone = IcodeTone.Success, onClick = onOutput, end = choose)
        is PartState.Failed -> IcodeJob(Icons.Outlined.WarningAmber, name, state.words, state.fraction, tone = IcodeTone.Error, onClick = onOutput) {
            IcodeButton("Retry", { dispatch(SetupIntent.Retry(part)) }, mini = true)
        }
        is PartState.Coming -> IcodeJob(if (state.waiting) Icons.Outlined.Schedule else Icons.Outlined.Download, name, state.words, state.fraction ?: 0f, onClick = onOutput, end = choose)
        is PartState.Missing -> IcodeJob(Icons.Outlined.Schedule, name, "Not asked for", null, tone = IcodeTone.Neutral)
    }
}

/** The provider of their own model: its key, or its address, is the user's to add, now or later. */
@Composable
private fun AddModelRow(provider: AssistantProviderKind, onAdd: () -> Unit) =
    IcodeJob(Icons.Outlined.SmartToy, provider.label, if (provider.asksBaseUrl) "Add its address" else "Add its key", null) { IcodeButton("Add", onAdd, mini = true) }

/** All is here, and [agent] answers once the user has signed in: that is the next step, not a chat that fails. */
@Composable
private fun SignInPage(agent: CodingAgentKind, actions: NavigationActions, onHome: () -> Unit) {
    var signing by rememberSaveable { mutableStateOf(false) }
    IcodeStepPage(
        SetupPage.GettingReady.step, SETUP_STEPS, centred = true,
        foot = {
            IcodeFoot(null) {
                IcodeButton("Open iCode", onHome, Modifier.weight(1f), tone = ButtonTone.Other)
                IcodeButton("Sign In", { signing = true }, Modifier.weight(1f))
            }
        },
    ) {
        IcodeStateHead("Sign in to ${agent.displayName}", "It is installed. It works with\nyour ${SetupDefaults.offer(agent).needs}.") { Pear(PearState.Asking, Modifier.size(IcodeKit.PearReady)) }
    }
    if (signing) SignInSheet(agent, actions) { signing = false }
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
