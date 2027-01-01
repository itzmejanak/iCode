package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.EmptyState
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeIcons
import dev.icode.mobile.designsystem.IcodeLiquidCard
import dev.icode.mobile.designsystem.IcodePageColumn
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTextButton
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.LiquidTone
import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.DownloadEntry
import dev.icode.mobile.domain.DownloadKind
import dev.icode.mobile.domain.DownloadStatus
import dev.icode.mobile.domain.DownloadsRules
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.TerminalOutputSheet

/**
 * Unified iCode Downloads center: shows every active, ready-to-install, or failed download across
 * Runtime setup, 1-by-1 Runtime Tools, in-app APK Updates, Git transfers, and background tasks,
 * each rendered with Calm Glass Wash [IcodeLiquidCard] and wired to [TerminalOutputSheet].
 */
@Composable
fun DownloadsScreen(actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val entries = DownloadsRules.of(state)
    val active = entries.filter { it.status == DownloadStatus.Active }
    val ready = entries.filter { it.status == DownloadStatus.Ready }
    val failed = entries.filter { it.status == DownloadStatus.Failed }
    var sheetEntryId by rememberSaveable { mutableStateOf<String?>(null) }
    val sheetEntry = entries.firstOrNull { it.id == sheetEntryId }

    val subtitle = when {
        entries.isEmpty() -> "All caught up"
        else -> listOfNotNull(
            active.takeIf { it.isNotEmpty() }?.let { "${it.size} active" },
            ready.takeIf { it.isNotEmpty() }?.let { "${it.size} ready" },
            failed.takeIf { it.isNotEmpty() }?.let { "${it.size} failed" },
        ).joinToString(" · ")
    }

    fun openPlace(place: BackgroundPlace) {
        when (place) {
            BackgroundPlace.Runtime -> actions.navigate(Route.RuntimeInstalling)
            BackgroundPlace.RuntimeTools -> actions.navigate(Route.RuntimeTools)
            BackgroundPlace.CodingAgents -> actions.navigate(Route.CodingAgents)
            BackgroundPlace.Voice -> actions.navigate(Route.VoiceSettings)
            BackgroundPlace.Clone -> actions.navigate(Route.CloneProgress)
            BackgroundPlace.Sync -> actions.navigate(Route.PullFetchProgress)
            is BackgroundPlace.Task -> gateway.dispatch(ICodeIntent.ShowTask(place.id))
            else -> Unit
        }
    }

    Column(Modifier.fillMaxSize()) {
        IcodeTopBar("Downloads", subtitle = subtitle, onBack = actions.back)
        if (entries.isEmpty()) {
            Box(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = IcodeSpacing.Space6),
                contentAlignment = Alignment.Center,
            ) {
                EmptyState(
                    title = "No active downloads",
                    description = "Installs, clones and updates show here while they run.",
                    icon = Icons.Outlined.Download,
                )
            }
        } else {
            IcodePageColumn(Modifier.weight(1f)) {
                if (active.isNotEmpty()) {
                    IcodeSection("Active (${active.size})") {
                        Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                            active.forEach { entry ->
                                DownloadEntryCard(
                                    entry = entry,
                                    onDispatch = gateway::dispatch,
                                    onOpen = { entry.openPlace?.let(::openPlace) },
                                    onShowOutput = { sheetEntryId = entry.id },
                                )
                            }
                        }
                    }
                }
                if (ready.isNotEmpty()) {
                    IcodeSection("Ready (${ready.size})") {
                        Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                            ready.forEach { entry ->
                                DownloadEntryCard(
                                    entry = entry,
                                    onDispatch = gateway::dispatch,
                                    onOpen = { entry.openPlace?.let(::openPlace) },
                                    onShowOutput = { sheetEntryId = entry.id },
                                )
                            }
                        }
                    }
                }
                if (failed.isNotEmpty()) {
                    IcodeSection("Stopped (${failed.size})") {
                        Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                            failed.forEach { entry ->
                                DownloadEntryCard(
                                    entry = entry,
                                    onDispatch = gateway::dispatch,
                                    onOpen = { entry.openPlace?.let(::openPlace) },
                                    onShowOutput = { sheetEntryId = entry.id },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (sheetEntry != null) {
        TerminalOutputSheet(
            title = sheetEntry.title,
            words = sheetEntry.subtitle,
            lines = sheetEntry.terminalLog,
            onClose = { sheetEntryId = null },
            tone = when (sheetEntry.status) {
                DownloadStatus.Active -> IcodeTone.Neutral
                DownloadStatus.Ready -> IcodeTone.Success
                DownloadStatus.Failed -> IcodeTone.Error
            },
            fraction = sheetEntry.fraction,
            onOpenTerminal = if (state.runtimeHealthy) {
                { gateway.dispatch(ICodeIntent.OpenOutputInTerminal(sheetEntry.id, sheetEntry.title, sheetEntry.terminalLog)) }
            } else {
                null
            },
        )
    }
}

@Composable
private fun DownloadEntryCard(
    entry: DownloadEntry,
    onDispatch: (ICodeIntent) -> Unit,
    onOpen: () -> Unit,
    onShowOutput: () -> Unit,
) {
    val tone = when (entry.status) {
        DownloadStatus.Active -> LiquidTone.Accent
        DownloadStatus.Ready -> LiquidTone.Done
        DownloadStatus.Failed -> LiquidTone.Error
    }
    val tint = when (entry.status) {
        DownloadStatus.Active -> if (entry.kind == DownloadKind.AppUpdate) IcodeColors.Blue else IcodeColors.Accent
        DownloadStatus.Ready -> IcodeColors.Green
        DownloadStatus.Failed -> IcodeColors.Error
    }

    val hasActions = entry.terminalLog.isNotEmpty() || entry.openPlace != null || entry.actionIntent != null || entry.cancelIntent != null
    IcodeLiquidCard(
        progress = entry.fraction,
        tone = tone,
        modifier = Modifier.fillMaxWidth(),
        onClick = entry.openPlace?.let { onOpen },
        footer = if (hasActions) {
            {
                if (entry.terminalLog.isNotEmpty()) {
                    IcodeTextButton("Output", onShowOutput, compact = true)
                }
                if (entry.openPlace != null) {
                    IcodeTextButton(if (entry.kind == DownloadKind.Tools) "Queue" else "Open", onOpen, compact = true)
                }
                Spacer(Modifier.weight(1f))
                if (entry.actionLabel != null && entry.actionIntent != null) {
                    IcodeTextButton(entry.actionLabel, { onDispatch(entry.actionIntent) }, compact = true)
                }
                if (entry.cancelIntent != null) {
                    IcodeTextButton("Cancel", { onDispatch(entry.cancelIntent) }, compact = true)
                }
            }
        } else {
            null
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
        ) {
            Box(
                modifier = Modifier
                    .size(IcodeSizes.BadgeSm)
                    .clip(IcodeShapes.Small)
                    .background(IcodeColors.SurfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                Icon(iconFor(entry.kind), contentDescription = null, tint = tint, modifier = Modifier.size(IcodeSizes.IconMd))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(entry.title, style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(entry.readout, style = IcodeType.MonoSmall.copy(color = tint))
                }
                Text(
                    entry.subtitle,
                    style = IcodeType.MonoSmall.copy(color = IcodeColors.TextSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun iconFor(kind: DownloadKind): ImageVector = when (kind) {
    DownloadKind.Runtime -> IcodeIcons.Runtime
    DownloadKind.Tools -> Icons.Outlined.Extension
    DownloadKind.CodingAgent -> Icons.Outlined.SmartToy
    DownloadKind.Voice -> Icons.Outlined.GraphicEq
    DownloadKind.AppUpdate -> Icons.Outlined.SystemUpdate
    DownloadKind.Git -> IcodeIcons.Branch
    DownloadKind.Transfer -> Icons.Outlined.FolderCopy
}
