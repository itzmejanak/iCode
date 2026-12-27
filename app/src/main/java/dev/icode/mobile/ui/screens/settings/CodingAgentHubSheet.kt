package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import dev.icode.mobile.designsystem.DangerButton
import dev.icode.mobile.designsystem.Divider
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeToggle
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.IndeterminateProgressTrack
import dev.icode.mobile.designsystem.NoticeCard
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.designsystem.SectionLabel
import dev.icode.mobile.designsystem.TwoColumnActions
import dev.icode.mobile.designsystem.rememberSheetPages
import dev.icode.mobile.domain.AgentAuthOption
import dev.icode.mobile.domain.AgentAuthStyle
import dev.icode.mobile.domain.AgentProviderSyncSnapshot
import dev.icode.mobile.domain.AnswererSearchRules
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.ui.CodingAgentBadge
import dev.icode.mobile.ui.CodingAgentSubtitleText
import dev.icode.mobile.ui.LocalICodeGateway

internal enum class HubPage { SignIn, Providers, NetworkSettings, ConfirmSignOut, ConfirmRemove }

/**
 * Variant 1 · Agent Hub Sheet (Variant B): Account card owns native auth + iCode Providers CRUD,
 * while Agent Controls owns the default-ON iCode Tools Access toggle and runtime actions.
 */
@Composable
internal fun CodingAgentHubSheet(
    kind: CodingAgentKind,
    status: CodingAgentStatus,
    agents: CodingAgentsState,
    modifier: Modifier,
    onClose: () -> Unit,
    onManageProviders: (() -> Unit)? = null,
) {
    val gateway = LocalICodeGateway.current
    val pages = rememberSheetPages<HubPage>(kind.id)
    val active = agents.activeAgent == kind
    val syncSnap = agents.providerSync[kind]

    val caps = kind.capabilities

    LaunchedEffect(kind, status.installed) {
        if (!status.installed) return@LaunchedEffect
        if (caps.supportsProviderSync) gateway.dispatch(CodingAgentIntent.LoadAgentProviderSync(kind))
        if (caps.supportsNetworkSettings) gateway.dispatch(CodingAgentIntent.LoadLarpCodeNetwork())
        if (status.signedIn == null && caps.probeAccountOnOpen) gateway.dispatch(CodingAgentIntent.RefreshAgentStatus(kind, probeAccount = true))
    }

    val closeHub = {
        val flow = agents.loginFlow
        if (flow?.agent == kind && flow.state != "pending") gateway.dispatch(CodingAgentIntent.ClearAgentLoginFlow)
        onClose()
    }

    when (pages.current) {
        HubPage.SignIn -> if (caps.authStyle == AgentAuthStyle.MultiIntegration) {
            OpenCodeAccountsPage(status, agents, modifier, onBack = { pages.back?.invoke() }, onClose = closeHub)
        } else {
            HubSignInPage(kind, status, agents, modifier, onBack = { pages.back?.invoke() }, onClose = closeHub)
        }
        HubPage.Providers -> AgentProvidersSyncPage(kind, agents, modifier, onBack = { pages.back?.invoke() }, onClose = closeHub, onManageProviders = onManageProviders)
        HubPage.NetworkSettings -> LarpCodeNetworkPage(agents.larpCodeNetwork, modifier, onBack = { pages.back?.invoke() }, onClose = closeHub)
        HubPage.ConfirmSignOut -> HubConfirmSignOutPage(kind, modifier, onBack = { pages.back?.invoke() }, onClose = closeHub)
        HubPage.ConfirmRemove -> HubConfirmRemovePage(kind, modifier, onBack = { pages.back?.invoke() }, onClose = closeHub)
        null -> IcodeBottomSheet(
            title = kind.displayName,
            subtitle = hubSubtitle(status, active),
            onClose = closeHub,
            modifier = modifier,
            leading = { CodingAgentBadge(kind, highlighted = active, size = IcodeSizes.BadgeMd, iconSize = IcodeSizes.IconLg) },
            actions = {
                if (status.installed) {
                    IcodeToggle(checked = active) { on ->
                        gateway.dispatch(CodingAgentIntent.ChooseAgent(if (on) kind else null))
                    }
                }
            },
        ) {
            if (!status.installed) {
                NoticeCard(IcodeTone.Info, Modifier.fillMaxWidth(), title = "Not installed", icon = Icons.Outlined.Info) {
                    CodingAgentSubtitleText(kind, kind.subtitle, IcodeType.Caption)
                    PrimaryButton(
                        "Install ${kind.displayName}",
                        { gateway.dispatch(CodingAgentIntent.InstallAgent(kind)); closeHub() },
                        Modifier.fillMaxWidth(),
                    )
                }
                return@IcodeBottomSheet
            }

            AccountStatusCard(kind, status, syncSnap, { pages.open(HubPage.SignIn) }, { pages.open(HubPage.Providers) }, { pages.open(HubPage.ConfirmSignOut) })

            agents.loginFlow?.takeIf { it.agent == kind && it.state == "pending" }?.let { pending ->
                NoticeCard(IcodeTone.Info, Modifier.fillMaxWidth()) {
                    Text("Sign-in waiting for approval…", style = IcodeType.Body)
                    IndeterminateProgressTrack(Modifier.fillMaxWidth())
                    TwoColumnActions(
                        left = { PrimaryButton("Resume", { pages.open(HubPage.SignIn) }, Modifier.fillMaxWidth(), compact = true) },
                        right = { SecondaryButton("Cancel", { gateway.dispatch(CodingAgentIntent.CancelAgentLogin(kind, pending.loginId)) }, Modifier.fillMaxWidth(), compact = true) },
                    )
                }
            }

            SectionLabel("Agent Controls")
            IcodeCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3)) {
                    Icon(Icons.Outlined.Sync, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
                    Column(Modifier.weight(1f)) {
                        Text("iCode Tools Access", style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
                        Text(if (status.mcpEnabled) "Editor, LSP, Terminal & Phone" else "Disabled for this agent", style = IcodeType.Caption)
                    }
                    IcodeToggle(checked = status.mcpEnabled) { on -> gateway.dispatch(CodingAgentIntent.SetAgentMcpEnabled(kind, on)) }
                }
            }
            if (caps.supportsNetworkSettings) {
                ControlRow("Network & Routing", agents.larpCodeNetwork.summaryLine(), Icons.Outlined.Public) { pages.open(HubPage.NetworkSettings) }
            }
            if (caps.supportsWebUi) {
                ControlRow("Open in Browser", "Operate ${kind.displayName} from its local web UI", Icons.Outlined.OpenInBrowser) { gateway.dispatch(CodingAgentIntent.OpenAgentWeb(kind)) }
            }
            if (kind.hasSharedDaemon) {
                ControlRow(
                    if (status.running) "Restart ${kind.displayName}" else "Start ${kind.displayName}",
                    "Reload providers, config & tools",
                    Icons.Outlined.RestartAlt,
                ) { gateway.dispatch(if (status.running) CodingAgentIntent.RestartAgent(kind) else CodingAgentIntent.StartAgent(kind)) }
            }
            ControlRow(
                "Check for Updates",
                status.versionLabel?.let { "Installed $it · fetch latest release" } ?: "Fetch latest release",
                Icons.Outlined.SystemUpdate,
            ) { gateway.dispatch(CodingAgentIntent.InstallAgent(kind, update = true)); closeHub() }
            Divider()
            DangerButton("Remove ${kind.displayName}…", { pages.open(HubPage.ConfirmRemove) }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun AccountStatusCard(
    kind: CodingAgentKind,
    status: CodingAgentStatus,
    syncSnap: AgentProviderSyncSnapshot?,
    onOpenSignIn: () -> Unit,
    onOpenProviders: () -> Unit,
    onOpenSignOut: () -> Unit,
) {
    val caps = kind.capabilities
    val providerNote = if (caps.supportsProviderSync) {
        syncSnap?.summaryLabel() ?: if (status.providerCount > 0) "${status.providerCount} iCode provider${if (status.providerCount == 1) "" else "s"} synced" else null
    } else null
    val providersLabel = if (syncSnap?.hasDrift == true) "iCode Providers · Sync" else "iCode Providers"
    val accountLabel = when {
        caps.supportsLogout -> "Sign out"
        caps.authStyle == AgentAuthStyle.MultiIntegration -> "Accounts"
        else -> "Manage Auth"
    }
    val onAccountAction = if (caps.supportsLogout) onOpenSignOut else onOpenSignIn
    when {
        status.signedIn == true -> NoticeCard(IcodeTone.Success, Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                Text(status.accountLabel ?: "${kind.displayName} account", style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
                Text(providerNote ?: "Verified account", style = IcodeType.Caption)
            }
            if (caps.supportsProviderSync) {
                TwoColumnActions(
                    left = { SecondaryButton(providersLabel, onOpenProviders, Modifier.fillMaxWidth(), compact = true) },
                    right = { SecondaryButton(accountLabel, onAccountAction, Modifier.fillMaxWidth(), compact = true) },
                )
            } else {
                SecondaryButton(accountLabel, onAccountAction, Modifier.fillMaxWidth(), compact = true)
            }
        }
        status.signedIn == false -> {
            val usingProviders = !AnswererSearchRules.needsAuth(status)
            val gateway = LocalICodeGateway.current
            val runOption: (AgentAuthOption) -> Unit = { opt ->
                if (!opt.openSheetOnly) gateway.dispatch(CodingAgentIntent.StartAgentLogin(kind, opt.method))
                onOpenSignIn()
            }
            NoticeCard(if (usingProviders) IcodeTone.Info else IcodeTone.Warning, Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        if (usingProviders) providerNote.orEmpty() else "Not signed in",
                        style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold, color = if (usingProviders) IcodeColors.Blue else IcodeColors.Amber),
                    )
                    if (!usingProviders) Text("Required to chat", style = IcodeType.Caption)
                }
                Text(
                    if (usingProviders) "Synced iCode providers are active. Sign in directly if you also want your subscription models."
                    else if (caps.supportsProviderSync) "Connect your ${kind.displayName} account or share an existing iCode provider key."
                    else "Connect your ${kind.displayName} account to start chatting.",
                    style = IcodeType.Caption,
                )
                caps.authOptions.firstOrNull()?.let { primary ->
                    PrimaryButton(primary.label, { runOption(primary) }, Modifier.fillMaxWidth(), compact = true)
                }
                val secondary = caps.authOptions.getOrNull(1)
                when {
                    secondary != null && caps.supportsProviderSync -> TwoColumnActions(
                        left = { SecondaryButton(secondary.label, { runOption(secondary) }, Modifier.fillMaxWidth(), compact = true) },
                        right = { SecondaryButton(providersLabel, onOpenProviders, Modifier.fillMaxWidth(), compact = true) },
                    )
                    secondary != null -> SecondaryButton(secondary.label, { runOption(secondary) }, Modifier.fillMaxWidth(), compact = true)
                    caps.supportsProviderSync && caps.authStyle != AgentAuthStyle.MultiIntegration ->
                        SecondaryButton(providersLabel, onOpenProviders, Modifier.fillMaxWidth(), compact = true)
                }
            }
        }
        caps.hasFreeTierWithoutAuth -> NoticeCard(IcodeTone.Success, Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                Text(listOfNotNull("Free models", providerNote).joinToString(" · "), style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
                Text("Free models active. Sign in for ${kind.displayName} Go or subscriptions.", style = IcodeType.Caption)
            }
            TwoColumnActions(
                left = { SecondaryButton(providersLabel, onOpenProviders, Modifier.fillMaxWidth(), compact = true) },
                right = { PrimaryButton(caps.authOptions.firstOrNull()?.label ?: "Connect Account", onOpenSignIn, Modifier.fillMaxWidth(), compact = true) },
            )
        }
        else -> NoticeCard(IcodeTone.Info, Modifier.fillMaxWidth(), icon = Icons.Outlined.WarningAmber) {
            Text(if (caps.probeAccountOnOpen) "Checking ${kind.displayName} account…" else "Account status ready to check.", style = IcodeType.Caption)
            IndeterminateProgressTrack(Modifier.fillMaxWidth())
            if (caps.supportsProviderSync) {
                TwoColumnActions(
                    left = { SecondaryButton("Sign in", onOpenSignIn, Modifier.fillMaxWidth(), compact = true) },
                    right = { SecondaryButton(providersLabel, onOpenProviders, Modifier.fillMaxWidth(), compact = true) },
                )
            } else {
                SecondaryButton("Sign in", onOpenSignIn, Modifier.fillMaxWidth(), compact = true)
            }
        }
    }
}

@Composable
private fun ControlRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    IcodeCard(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3)) {
            Icon(icon, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
            Column(Modifier.weight(1f)) {
                Text(title, style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
                Text(subtitle, style = IcodeType.Caption)
            }
            if (trailing != null) trailing()
            else Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = IcodeColors.TextMuted, modifier = Modifier.size(IcodeSizes.IconMd))
        }
    }
}

private fun hubSubtitle(status: CodingAgentStatus, active: Boolean): String = when {
    !status.installed -> "Not installed"
    else -> listOfNotNull(status.versionLabel ?: "Installed", if (active) "Active in Assistant" else "Installed").joinToString(" · ")
}
