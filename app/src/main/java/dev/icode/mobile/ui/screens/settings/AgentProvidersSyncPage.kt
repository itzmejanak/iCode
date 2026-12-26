package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import dev.icode.mobile.designsystem.DangerButton
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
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
import dev.icode.mobile.domain.AgentProviderSyncItem
import dev.icode.mobile.domain.AgentProviderSyncSnapshot
import dev.icode.mobile.domain.AgentProviderSyncStatus
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.ui.LocalICodeGateway

/**
 * Full CRUD manager for iCode-managed (`icode-*`) provider copies inside one coding agent.
 * Never alters source providers in iCode or manual custom providers configured inside the agent.
 */
@Composable
internal fun AgentProvidersSyncPage(
    kind: CodingAgentKind,
    agents: CodingAgentsState,
    modifier: Modifier,
    onBack: () -> Unit,
    onClose: () -> Unit,
    onManageProviders: (() -> Unit)? = null,
) {
    val gateway = LocalICodeGateway.current
    val snap = agents.providerSync[kind] ?: AgentProviderSyncSnapshot(kind, loading = true)
    LaunchedEffect(kind) { gateway.dispatch(CodingAgentIntent.LoadAgentProviderSync(kind)) }

    IcodeBottomSheet(
        title = "iCode Providers",
        subtitle = "Synced with ${kind.displayName}",
        onBack = onBack,
        onClose = onClose,
        modifier = modifier,
    ) {
        if (snap.loading && snap.items.isEmpty()) {
            IcodeCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                    IndeterminateProgressTrack(Modifier.fillMaxWidth())
                    Text("Checking ${kind.displayName} providers…", style = IcodeType.Caption)
                }
            }
            return@IcodeBottomSheet
        }
        snap.error?.let { err ->
            NoticeCard(IcodeTone.Error, Modifier.fillMaxWidth(), title = "Couldn't load providers", icon = Icons.Outlined.ErrorOutline) {
                Text(err, style = IcodeType.Caption)
                SecondaryButton("Retry", { gateway.dispatch(CodingAgentIntent.LoadAgentProviderSync(kind)) }, compact = true)
            }
        }
        if (snap.hasDrift) {
            val driftMsg = buildList {
                if (snap.outdatedCount > 0) add("${snap.outdatedCount} provider${if (snap.outdatedCount == 1) "" else "s"} updated")
                if (snap.orphanedCount > 0) add("${snap.orphanedCount} removed in iCode")
            }.joinToString(" · ")
            NoticeCard(IcodeTone.Warning, Modifier.fillMaxWidth(), icon = Icons.Outlined.WarningAmber) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                    Column(Modifier.weight(1f)) {
                        Text("Out of sync", style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold, color = IcodeColors.Amber))
                        Text(driftMsg, style = IcodeType.Caption)
                    }
                    PrimaryButton(
                        "Sync Changes",
                        { gateway.dispatch(CodingAgentIntent.ReconcileAgentProviders(kind, includeAvailable = false)) },
                        compact = true,
                    )
                }
            }
        }
        if (snap.items.isEmpty() && snap.error == null) {
            NoticeCard(IcodeTone.Info, Modifier.fillMaxWidth(), title = "No iCode providers yet") {
                Text("Add an API provider in Assistant settings to share it with ${kind.displayName}.", style = IcodeType.Caption)
                if (onManageProviders != null) {
                    PrimaryButton("Manage iCode Providers", onManageProviders, Modifier.fillMaxWidth(), compact = true)
                }
            }
            return@IcodeBottomSheet
        }

        SectionLabel("iCode Source Providers")
        snap.items.forEach { item ->
            ProviderSyncCard(
                item = item,
                onSync = { id -> gateway.dispatch(CodingAgentIntent.SyncAgentProvider(kind, id)) },
                onUnsync = { slug -> gateway.dispatch(CodingAgentIntent.UnsyncAgentProvider(kind, slug)) },
            )
        }
        if (onManageProviders != null) {
            TwoColumnActions(
                left = { SecondaryButton("Manage Providers", onManageProviders, Modifier.fillMaxWidth(), compact = true) },
                right = {
                    PrimaryButton(
                        "Sync All",
                        { gateway.dispatch(CodingAgentIntent.ReconcileAgentProviders(kind, includeAvailable = true)) },
                        Modifier.fillMaxWidth(),
                        compact = true,
                    )
                },
            )
        } else {
            PrimaryButton(
                "Sync All",
                { gateway.dispatch(CodingAgentIntent.ReconcileAgentProviders(kind, includeAvailable = true)) },
                Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ProviderSyncCard(
    item: AgentProviderSyncItem,
    onSync: (String) -> Unit,
    onUnsync: (String) -> Unit,
) {
    val modelsLabel = "${item.modelCount} model${if (item.modelCount == 1) "" else "s"}"
    when (item.status) {
        AgentProviderSyncStatus.Synced -> IcodeCard(Modifier.fillMaxWidth(), borderColor = IcodeColors.Accent) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
                    Text("${item.kindLabel} · $modelsLabel", style = IcodeType.Caption)
                }
                IcodeToggle(checked = true) { onUnsync(item.slug) }
            }
        }
        AgentProviderSyncStatus.Outdated -> IcodeCard(Modifier.fillMaxWidth(), borderColor = IcodeColors.Amber) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
                    Text("${item.kindLabel} · Updated in iCode", style = IcodeType.Caption.copy(color = IcodeColors.Amber))
                }
                IcodeToggle(checked = true) { onUnsync(item.slug) }
            }
            item.providerId?.let { id ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Apply latest config from iCode", style = IcodeType.Caption)
                    PrimaryButton("Update", { onSync(id) }, compact = true)
                }
            }
        }
        AgentProviderSyncStatus.Available -> IcodeCard(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
                    Text("${item.kindLabel} · $modelsLabel · Not synced", style = IcodeType.Caption)
                }
                item.providerId?.let { id -> IcodeToggle(checked = false) { onSync(id) } }
            }
        }
        AgentProviderSyncStatus.Orphaned -> IcodeCard(Modifier.fillMaxWidth(), borderColor = IcodeColors.Error) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
                    Text("Deleted from iCode", style = IcodeType.Caption.copy(color = IcodeColors.Error))
                }
                DangerButton("Remove", { onUnsync(item.slug) })
            }
        }
        AgentProviderSyncStatus.Unsupported -> IcodeCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                Text(item.name, style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold, color = IcodeColors.TextSecondary))
                Text(item.detail.ifBlank { "Not supported by this agent" }, style = IcodeType.Caption.copy(color = IcodeColors.TextMuted))
            }
        }
    }
}
