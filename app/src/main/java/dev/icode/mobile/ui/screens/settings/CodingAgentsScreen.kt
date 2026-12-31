package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeLiquidCard
import dev.icode.mobile.designsystem.IcodeListRow
import dev.icode.mobile.designsystem.IcodeMenuAction
import dev.icode.mobile.designsystem.IcodeOverflowMenu
import dev.icode.mobile.designsystem.IcodePageColumn
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeSheetOverlay
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeSpinner
import dev.icode.mobile.designsystem.IcodeTextButton
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.LiquidTone
import dev.icode.mobile.designsystem.NoticeCard
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.designsystem.StatusLabel
import dev.icode.mobile.designsystem.behindSheet
import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.AnswererSearchRules
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.percentOf
import dev.icode.mobile.domain.setup.SetupWords
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.CodingAgentBadge
import dev.icode.mobile.ui.CodingAgentSubtitleText
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.TerminalOutputBar
import dev.icode.mobile.ui.TerminalOutputSheet

/**
 * Settings › Assistant › Coding Agents: native hairline rows, inline Calm Glass Wash liquid
 * progress cards for active installs/updates, and an edge-to-edge live output bar/sheet.
 */
@Composable
fun CodingAgentsScreen(actions: NavigationActions) {
    val snapshot = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val agents = snapshot.codingAgents
    LaunchedEffect(Unit) { gateway.dispatch(CodingAgentIntent.RefreshAgents) }

    var openAgentId by rememberSaveable { mutableStateOf<String?>(null) }
    var outputAgentId by rememberSaveable { mutableStateOf<String?>(null) }
    var dismissedFailedJobs by rememberSaveable(stateSaver = DISMISSED_SAVER) { mutableStateOf(emptyList()) }

    val openKind = openAgentId?.let(CodingAgentKind::of)
    val closeSheet = { openAgentId = null }
    val jobStatus = agents.statuses.values.firstOrNull { it.installJob?.running == true }
    val outputStatus = outputAgentId?.let(CodingAgentKind::of)?.let(agents::statusOf)
    val outputJob = outputStatus?.installJob
    val hasSheet = openKind != null || outputJob != null

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().behindSheet(hasSheet)) {
            IcodeTopBar(
                title = "Coding Agents",
                subtitle = summarySubtitle(agents),
                onBack = actions.back,
                actions = {
                    IconButton(onClick = { gateway.dispatch(CodingAgentIntent.RefreshAgents) }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh", tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
                    }
                    IcodeOverflowMenu(
                        contentDescription = "More coding agent options",
                        actions = listOf(
                            IcodeMenuAction("Check for updates", Icons.Outlined.Refresh, { gateway.dispatch(CodingAgentIntent.RefreshAgents) }),
                            IcodeMenuAction("Restart agent service", Icons.Outlined.RestartAlt, { gateway.dispatch(CodingAgentIntent.RestartSupervisor) }, beginsGroup = true),
                        ),
                    )
                },
            )
            IcodePageColumn(Modifier.weight(1f)) {
                agents.hostError?.let { err ->
                    NoticeCard(IcodeTone.Error, Modifier.fillMaxWidth(), title = "Couldn't reach coding agents", icon = Icons.Outlined.ErrorOutline) {
                        Text(err, style = IcodeType.Caption)
                        SecondaryButton("Retry", { gateway.dispatch(CodingAgentIntent.RefreshAgents) }, compact = true)
                    }
                }
                IcodeSection("Agents") {
                    CodingAgentKind.entries.forEach { kind ->
                        val status = agents.statusOf(kind)
                        val job = status.installJob
                        val jobKey = job?.let { "${kind.id}:${it.kind}:${it.exitCode}:${it.phase}" }
                        val jobFailed = job != null && !job.running && job.exitCode != null && job.exitCode != 0 && jobKey !in dismissedFailedJobs
                        if (job != null && (job.running || jobFailed)) {
                            AgentLiquidProgressCard(
                                kind, job, jobFailed,
                                onOutput = { outputAgentId = kind.id },
                                onRetry = {
                                    dismissedFailedJobs = dismissedFailedJobs.filterNot { it.startsWith("${kind.id}:") }
                                    gateway.dispatch(CodingAgentIntent.InstallAgent(kind, update = job.kind == "update"))
                                },
                                onDismiss = {
                                    if (jobKey != null && jobKey !in dismissedFailedJobs) {
                                        dismissedFailedJobs = dismissedFailedJobs + jobKey
                                    }
                                },
                            )
                        } else {
                            AgentRow(kind, status, agents.activeAgent == kind, {
                                dismissedFailedJobs = dismissedFailedJobs.filterNot { it.startsWith("${kind.id}:") }
                                gateway.dispatch(CodingAgentIntent.InstallAgent(kind))
                            }) {
                                openAgentId = kind.id
                            }
                        }
                    }
                }
            }
            jobStatus?.installJob?.let { activeJob ->
                TerminalOutputBar(
                    liveLine = SetupWords.job(activeJob),
                    onClick = { outputAgentId = jobStatus.kind.id },
                    label = "Output",
                    error = false,
                )
            }
        }

        openKind?.let { kind ->
            IcodeSheetOverlay(onClose = closeSheet) {
                CodingAgentHubSheet(
                    kind, agents.statusOf(kind), agents, Modifier.align(Alignment.BottomCenter), closeSheet,
                    onManageProviders = { closeSheet(); actions.navigate(Route.AssistantProviders) },
                )
            }
        }

        if (outputStatus != null && outputJob != null) {
            val title = "${jobVerb(outputJob.kind)} ${outputStatus.kind.displayName}"
            val logLines = outputJob.logLines.ifEmpty { listOf(outputJob.phase.ifBlank { "Waiting for output…" }) }
            TerminalOutputSheet(
                title = title,
                subtitle = "${outputStatus.kind.displayName} · Agent Installer",
                lines = logLines,
                onClose = { outputAgentId = null },
                onOpenTerminal = if (snapshot.runtimeHealthy) {
                    { gateway.dispatch(ICodeIntent.OpenOutputInTerminal("coding-agent:${outputStatus.kind.id}", title, logLines)) }
                } else {
                    null
                },
            )
        }
    }
}

@Composable
private fun AgentRow(kind: CodingAgentKind, status: CodingAgentStatus, active: Boolean, onInstall: () -> Unit, onClick: () -> Unit) {
    val showError = status.installed && status.error != null
    val sub = when {
        showError -> status.error.orEmpty()
        status.installed -> listOfNotNull(status.versionLabel, status.accountLabel, if (status.providerCount > 0) "${status.providerCount} synced" else null).joinToString(" · ").ifBlank { kind.subtitle }
        else -> kind.subtitle
    }
    IcodeListRow(
        card = true,
        selected = active,
        onClick = onClick,
        leading = { CodingAgentBadge(kind, highlighted = active) },
        content = {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro)) {
                Text(kind.displayName, style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                CodingAgentSubtitleText(kind, sub, IcodeType.Caption.copy(color = if (showError) IcodeColors.Error else IcodeColors.TextSecondary))
            }
        },
        trailing = {
            when {
                !status.installed -> SecondaryButton("Install", onInstall, compact = true)
                AnswererSearchRules.needsAuth(status) -> StatusLabel("Sign in", IcodeColors.Amber)
                status.updateAvailable -> StatusLabel("Update", IcodeColors.Blue)
                else -> Unit
            }
            if (status.installed) Chevron()
        },
    )
}

@Composable
private fun AgentLiquidProgressCard(kind: CodingAgentKind, job: AgentInstallJob, failed: Boolean, onOutput: () -> Unit, onRetry: () -> Unit, onDismiss: () -> Unit) {
    val verb = jobVerb(job.kind)
    IcodeLiquidCard(
        progress = if (failed) 1f else job.fraction,
        tone = if (failed) LiquidTone.Error else LiquidTone.Accent,
        modifier = Modifier.fillMaxWidth(),
        onClick = onOutput,
        footer = if (failed) {
            {
                IcodeTextButton("Output", onOutput, compact = true)
                Spacer(Modifier.weight(1f))
                if (job.kind != "uninstall" && job.kind != "remove") IcodeTextButton("Retry", onRetry, compact = true)
                IcodeTextButton("Dismiss", onDismiss, compact = true)
            }
        } else {
            null
        },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3)) {
            CodingAgentBadge(kind, highlighted = !failed)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (failed) "${kind.displayName} ${job.kind} failed" else "$verb ${kind.displayName}", style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    when {
                        failed -> Text("Failed", style = IcodeType.MonoSmall.copy(color = IcodeColors.Error))
                        job.fraction != null -> Text(percentOf(job.fraction), style = IcodeType.MonoSmall.copy(color = IcodeColors.Accent))
                        else -> IcodeSpinner(size = IcodeSizes.IconSm, color = IcodeColors.Accent)
                    }
                }
                Text(SetupWords.job(job), style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary), maxLines = if (failed) 2 else 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private val DISMISSED_SAVER = listSaver<List<String>, String>(save = { it }, restore = { it })

private fun jobVerb(kind: String): String = when (kind) {
    "update" -> "Updating"
    "uninstall", "remove" -> "Removing"
    else -> "Installing"
}

private fun summarySubtitle(agents: CodingAgentsState): String {
    if (agents.checking && agents.statuses.isEmpty()) return "Checking agents…"
    val updating = agents.statuses.values.count { it.installJob?.running == true }
    return listOfNotNull(
        "${agents.installedCount} installed",
        if (updating > 0) "$updating updating" else agents.activeAgent?.let { "${it.displayName} active" },
    ).joinToString(" · ")
}
