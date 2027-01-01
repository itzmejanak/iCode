package dev.icode.mobile.ui.screens.entry

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeFoot
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeOption
import dev.icode.mobile.designsystem.IcodeStateHead
import dev.icode.mobile.designsystem.IcodeStepPage
import dev.icode.mobile.designsystem.IcodeSwitch
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.DeviceInfoConsent
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.WebIntent
import dev.icode.mobile.domain.setup.SetupDefaults
import dev.icode.mobile.domain.setup.SetupNetwork
import dev.icode.mobile.domain.setup.SetupPage
import dev.icode.mobile.domain.setup.SetupRules
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.screens.settings.openFirst
import dev.icode.mobile.ui.setup.AgentSheet
import dev.icode.mobile.ui.setup.ProviderSheet

/**
 * The first start (docs/first-start-and-setup.md; design/v2/entry/First Start and Setup.html): four short pages,
 * each with an answer already chosen. An answered page does not come back; the last one, Getting ready, is also
 * what Home's bar opens.
 */
@Composable
fun FirstStartScreen(actions: NavigationActions) {
    val snapshot = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    when (snapshot.setup.page) {
        SetupPage.Assistant -> AssistantPage(snapshot, gateway::dispatch, onHome = { actions.replace(Route.LauncherHome) })
        SetupPage.Voice -> VoicePage(snapshot, gateway::dispatch)
        SetupPage.Running -> RunningPage(snapshot, gateway::dispatch)
        SetupPage.GettingReady, null -> GettingReadyPage(snapshot, actions, gateway::dispatch)
    }
}

/** A page of the first start; its place among them. */
internal val SetupPage.step: Int get() = ordinal + 1
internal val SETUP_STEPS = SetupPage.entries.size

/** Under a choice made from a sheet: the same row opens it again. */
internal const val ANOTHER = "Tap for another"

private enum class AssistantSheet { Agent, Provider }

/** Who does the work: iCode's default, chosen already, another coding agent, or a model of their own. Each brings Linux with it, so one yes covers all. */
@Composable
private fun AssistantPage(snapshot: ICodeSnapshot, dispatch: (ICodeIntent) -> Unit, onHome: () -> Unit) {
    var agent by rememberSaveable { mutableStateOf(SetupDefaults.AGENT) }
    // Chosen, a model of this provider answers in place of [agent].
    var provider by rememberSaveable { mutableStateOf<AssistantProviderKind?>(null) }
    var sheet by rememberSaveable { mutableStateOf<AssistantSheet?>(null) }
    // Android does not know a network it cannot test: Try Again goes on all the same.
    var anyway by rememberSaveable { mutableStateOf(false) }
    if (snapshot.setup.network == SetupNetwork.None && !anyway) {
        NoInternetPage(onHome = { dispatch(SetupIntent.Later(all = true)); onHome() }, onAgain = { anyway = true })
        return
    }
    val own = provider
    val brought = agent.takeIf { own == null }
    val linux = SetupRules.hasLinux(snapshot)
    val size = when {
        brought != null -> ByteSize.fromMegabytes(SetupRules.sizeMb(snapshot, brought)) + if (linux) "" else " with Linux"
        linux -> "No download"
        else -> "${ByteSize.fromMegabytes(SetupDefaults.LINUX_MB)} for Linux"
    }
    val free = snapshot.storage?.availableBytes
    val needed = SetupRules.neededBytes(snapshot, brought)
    val full = free != null && free < needed
    val metered = snapshot.setup.network == SetupNetwork.Metered && !(linux && brought == null)
    val context = LocalContext.current
    IcodeStepPage(
        SetupPage.Assistant.step, SETUP_STEPS,
        foot = {
            IcodeFoot(
                words = if (full) "${ByteSize.format(free)} free, ${ByteSize.format(needed)} needed" else if (metered) "$size\non mobile data" else size,
                wordsColor = if (full) IcodeColors.Error else if (metered) IcodeColors.Amber else IcodeColors.TextSecondary,
            ) {
                IcodeButton("Later", { dispatch(SetupIntent.Later()) }, tone = ButtonTone.Other)
                if (full) {
                    IcodeButton("Free Up", { context.openFirst(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS), Intent(Settings.ACTION_SETTINGS)) })
                } else {
                    IcodeButton("Set Up", {
                        dispatch(if (own != null) SetupIntent.SetUpModel(own) else SetupIntent.SetUpAgent(agent))
                        dispatch(SetupIntent.Answered(SetupPage.Assistant))
                    })
                }
            }
        },
    ) {
        IcodeStateHead("Meet your assistant", "It codes, runs commands and uses your phone.") { Pear(PearState.Hello, Modifier.size(IcodeKit.PearRows)) }
        val other = brought?.takeIf { it != SetupDefaults.AGENT }
        IcodeOption(SetupDefaults.AGENT.displayName, "Free to start, no account", brought == SetupDefaults.AGENT, {
            agent = SetupDefaults.AGENT
            provider = null
        })
        IcodeOption(other?.displayName ?: "Another coding agent", if (other != null) ANOTHER else "Codex, Claude Code, OpenCode…", other != null, { sheet = AssistantSheet.Agent }) { Chevron() }
        IcodeOption(own?.label ?: "My own model", if (own != null) ANOTHER else "OpenAI, Anthropic, Ollama…", own != null, { sheet = AssistantSheet.Provider }) { Chevron() }
        Text(questionsGo(agent, own), style = IcodeType.Small.copy(color = IcodeColors.TextMuted), textAlign = TextAlign.Center)
    }
    when (sheet) {
        AssistantSheet.Agent -> AgentSheet(agent.takeIf { own == null }, onClose = { sheet = null }) {
            agent = it
            provider = null
            sheet = null
        }
        AssistantSheet.Provider -> ProviderSheet(own, onClose = { sheet = null }) {
            provider = it
            sheet = null
        }
        null -> Unit
    }
    // Freed on Android's page, the room is read again on the way back.
    LaunchedEffect(Unit) { dispatch(ICodeIntent.RefreshStorage) }
}

private fun questionsGo(agent: CodingAgentKind, own: AssistantProviderKind?): String {
    if (own != null) return if (own.asksBaseUrl) "Questions go to your own server" else "Questions go to ${own.label}. You add the key later."
    val offer = SetupDefaults.offer(agent)
    return "Questions go to ${offer.host}" + if (offer.needs != null) ". You sign in later." else ""
}

@Composable
private fun NoInternetPage(onHome: () -> Unit, onAgain: () -> Unit) = IcodeStepPage(
    SetupPage.Assistant.step, SETUP_STEPS, centred = true,
    foot = {
        IcodeFoot(null) {
            IcodeButton("Open iCode", onHome, Modifier.weight(1f), tone = ButtonTone.Other)
            IcodeButton("Try Again", onAgain, Modifier.weight(1f))
        }
    },
) {
    IcodeStateHead("No internet", "The assistant needs one download.\nEditing files works without it.") { Pear(PearState.Sad, Modifier.size(IcodeKit.PearState)) }
}

/** What Android allows, and what is shared: all optional, on one page. The microphone is asked for at the first tap on it. */
@Composable
private fun RunningPage(snapshot: ICodeSnapshot, dispatch: (ICodeIntent) -> Unit) {
    val access = snapshot.systemAccess
    var sharing by rememberSaveable { mutableStateOf(snapshot.web.consent == DeviceInfoConsent.Shared) }
    var telling by rememberSaveable { mutableStateOf(false) }
    IcodeStepPage(
        SetupPage.Running.step, SETUP_STEPS,
        foot = {
            IcodeFoot("") {
                IcodeButton("Next", {
                    // Each is offered once: what was not allowed is not asked again, and Settings is the way back.
                    access?.onboardingSteps.orEmpty().forEach { dispatch(ICodeIntent.DeclineSystemPermission(it)) }
                    dispatch(WebIntent.SetDeviceInfoConsent(sharing))
                    dispatch(SetupIntent.Answered(SetupPage.Running))
                })
            }
        },
    ) {
        IcodeStateHead("Keep it running", "All optional. Change them in Settings.") { Pear(PearState.Happy, Modifier.size(IcodeKit.PearRows)) }
        val allow = { permission: SystemPermission -> dispatch(ICodeIntent.RequestSystemPermission(permission)) }
        PermitRow(Icons.Outlined.FolderOpen, "Files and folders", "Phone storage for you and assistants", access?.storage == true) { allow(SystemPermission.Storage) }
        PermitRow(Icons.Outlined.Notifications, "Notifications", "Downloads and answers", access?.notifications == true) { allow(SystemPermission.Notifications) }
        PermitRow(Icons.Outlined.BatteryChargingFull, "Background work", "Long work is not paused", access?.unrestrictedBattery == true) { allow(SystemPermission.Battery) }
        IcodeChoice(Icons.Outlined.Shield, "Share device info", "Phone model and version, no files", onClick = { sharing = !sharing }) { IcodeSwitch(sharing) { sharing = it } }
        IcodeButton("What is shared", { telling = true }, tone = ButtonTone.Quiet)
    }
    if (telling) {
        IcodeAskSheet("What is shared", "Only if you turn it on", onClose = { telling = false }, face = { Pear(PearState.Happy, Modifier.size(IcodeKit.PearHead)) }) {
            SharedFacts.forEach { (icon, title, words) -> Fact(icon, title, words) }
        }
    }
}

@Composable
private fun PermitRow(icon: ImageVector, title: String, words: String, granted: Boolean, onAllow: () -> Unit) = IcodeChoice(icon, title, words) {
    if (granted) KitIcon(Icons.Outlined.Check, IcodeColors.Green) else IcodeButton("Allow", onAllow, mini = true)
}

/** What sharing sends, and what it never does (PRIVACY.md). */
private val SharedFacts = listOf(
    Triple(Icons.Outlined.PhoneAndroid, "Shared", "iCode's and Android's version, phone model, language, whether Linux runs"),
    Triple(Icons.Outlined.Lock, "Never shared", "Files, workspaces, keys, the terminal, chats"),
    Triple(Icons.Outlined.Tune, "Yours to end", "Off in Settings, and what was sent is deleted"),
)

@Composable
private fun Fact(icon: ImageVector, title: String, words: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        KitIcon(icon, IcodeColors.TextSecondary)
        Column(Modifier.padding(start = IcodeKit.Gap)) {
            Text(title, style = IcodeType.Name)
            Text(words, style = IcodeType.Small)
        }
    }
}
