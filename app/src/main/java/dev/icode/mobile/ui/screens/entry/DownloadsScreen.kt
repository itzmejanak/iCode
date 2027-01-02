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
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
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
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.LiquidTone
import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.jobs.JobKind
import dev.icode.mobile.domain.jobs.JobState
import dev.icode.mobile.domain.jobs.JobStep
import dev.icode.mobile.domain.jobs.WorkJob
import dev.icode.mobile.domain.jobs.WorkJobs
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.JobSheet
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
    val entries = WorkJobs.of(state).filterNot { it.state == JobState.Done }
    val active = entries.filter { it.state == JobState.Running || it.state == JobState.Waiting }
    val ready = entries.filter { it.state == JobState.Ready }
    val failed = entries.filter { it.state == JobState.Failed }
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
            BackgroundPlace.Clone -> sheetEntryId = WorkJobs.GIT
            BackgroundPlace.Sync -> actions.navigate(Route.PullFetchProgress)
            is BackgroundPlace.Task -> sheetEntryId = "task:${place.id}"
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
                                    onOpen = { openPlace(entry.place) },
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
                                    onOpen = { openPlace(entry.place) },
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
                                    onOpen = { openPlace(entry.place) },
                                    onShowOutput = { sheetEntryId = entry.id },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    sheetEntry?.let { JobSheet(it) { sheetEntryId = null } }
}

@Composable
private fun DownloadEntryCard(
    entry: WorkJob,
    onDispatch: (ICodeIntent) -> Unit,
    onOpen: () -> Unit,
    onShowOutput: () -> Unit,
) {
    val tone = when (entry.state) {
        JobState.Running, JobState.Waiting -> LiquidTone.Accent
        JobState.Ready, JobState.Done -> LiquidTone.Done
        JobState.Failed -> LiquidTone.Error
    }
    val tint = when (entry.state) {
        JobState.Running, JobState.Waiting -> if (entry.kind == JobKind.Update) IcodeColors.Blue else IcodeColors.Accent
        JobState.Ready, JobState.Done -> IcodeColors.Green
        JobState.Failed -> IcodeColors.Error
    }

    // The update's place is this page.
    val opens = entry.place != BackgroundPlace.Downloads
    val hasActions = entry.output.isNotEmpty() || opens || entry.next != null || entry.putAway != null || entry.stop != null
    IcodeLiquidCard(
        progress = if (entry.state == JobState.Failed) 1f else entry.fraction,
        tone = tone,
        modifier = Modifier.fillMaxWidth(),
        onClick = onOpen.takeIf { opens },
        footer = if (hasActions) {
            {
                if (entry.output.isNotEmpty()) {
                    IcodeTextButton("Output", onShowOutput, compact = true)
                }
                if (opens) {
                    IcodeTextButton(if (entry.kind == JobKind.Tools) "Queue" else "Open", onOpen, compact = true)
                }
                Spacer(Modifier.weight(1f))
                listOfNotNull(entry.putAway?.let { JobStep("Put Away", it) }, entry.stop?.let { JobStep("Stop", it) }, entry.next).forEach { step ->
                    IcodeTextButton(step.label, { onDispatch(step.intent) }, compact = true)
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
                    entry.words,
                    style = IcodeType.MonoSmall.copy(color = IcodeColors.TextSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun iconFor(kind: JobKind): ImageVector = when (kind) {
    JobKind.Linux -> IcodeIcons.Runtime
    JobKind.Tools -> Icons.Outlined.Extension
    JobKind.Agent -> Icons.Outlined.SmartToy
    JobKind.Voice -> Icons.Outlined.GraphicEq
    JobKind.Update -> Icons.Outlined.SystemUpdate
    JobKind.Git -> IcodeIcons.Branch
    JobKind.Files -> Icons.Outlined.ContentCopy
}
