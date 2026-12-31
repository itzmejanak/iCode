package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.Divider
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeJob
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeLoadingLine
import dev.icode.mobile.designsystem.IcodeOptionRow
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.PageHeading
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.RuntimeToolAction
import dev.icode.mobile.domain.RuntimeToolMeasuring
import dev.icode.mobile.domain.RuntimeToolPlan
import dev.icode.mobile.domain.RuntimeToolRules
import dev.icode.mobile.domain.RuntimeToolStatus
import dev.icode.mobile.domain.RuntimeToolWork
import dev.icode.mobile.domain.RuntimeToolsState
import dev.icode.mobile.domain.setup.SetupTools
import dev.icode.mobile.domain.setup.SetupWords
import dev.icode.mobile.domain.setup.ToolStanding
import dev.icode.mobile.ui.setup.ToolJob

/** Install Type: Standard (core tools with live size) or Custom (full tool catalog). */
@Composable
internal fun InstallTypeChoice(custom: Boolean, tools: RuntimeToolsState, standard: Set<String>, onCustom: (Boolean) -> Unit) {
    val plan = tools.installed?.let { RuntimeToolRules.plan(standard, it) }
    val cost = when {
        plan == null -> null
        plan.install.isEmpty() -> "Installed"
        else -> RuntimeToolRules.downloadBytes(plan.install, tools.downloads)?.let(ByteSize::format)
    }
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
        IcodeOptionRow(
            title = "Standard",
            description = "$STANDARD_NAMES — core tools for Source Control, SSH remotes, and search.",
            selected = !custom,
            onSelect = { onCustom(false) },
            trailing = cost,
        )
        IcodeOptionRow(
            title = "Custom",
            description = "Pick Android SDK, NDK, Node.js, Python, uv, and C/C++ build tools.",
            selected = custom,
            onSelect = { onCustom(true) },
        )
    }
}

/** Verify Settings / Confirm Changes: clean flat hairline rows (no boxed cards, no storage bar). */
@Composable
internal fun VerifyChanges(plan: RuntimeToolPlan?, tools: RuntimeToolsState) {
    when {
        plan == null -> IcodeLoadingLine("Reading what is installed…")
        plan.isEmpty -> Text("Nothing will be installed or removed.", style = IcodeType.Body)
        else -> {
            if (plan.install.isNotEmpty()) {
                IcodeSection("Install (${plan.install.size})") {
                    Column(Modifier.fillMaxWidth()) {
                        Divider()
                        plan.install.forEach { tool ->
                            val status = RuntimeToolRules.status(tool, true, tools)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = IcodeSpacing.Space3),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(tool.name, style = IcodeType.Body)
                                    Text(tool.summary, style = IcodeType.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(label(status), style = IcodeType.MonoSmall.copy(color = color(status)))
                            }
                            Divider()
                        }
                    }
                }
            }
            if (plan.remove.isNotEmpty()) {
                IcodeSection("Remove (${plan.remove.size})") {
                    Column(Modifier.fillMaxWidth()) {
                        Divider()
                        plan.remove.forEach { tool ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = IcodeSpacing.Space3),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(tool.name, style = IcodeType.Body)
                                    Text(tool.summary, style = IcodeType.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text("Remove", style = IcodeType.MonoSmall.copy(color = IcodeColors.Amber))
                            }
                            Divider()
                        }
                    }
                }
            }
        }
    }
}

/** The tools of the run in hand, each a row as on Getting ready; a tap on one shows the output. */
@Composable
internal fun ToolProgressQueue(work: RuntimeToolWork, snapshot: ICodeSnapshot, onOutput: () -> Unit) {
    val failure = work.failure
    val rows = if (failure == null && work.action == RuntimeToolAction.Install) SetupTools.asked(snapshot) else work.tools.map { it to SetupTools.within(work, it) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(IcodeKit.Gap)) {
        rows.forEach { (tool, standing) ->
            if (failure != null && standing == ToolStanding.Working) {
                val why = if (work.action == RuntimeToolAction.Install) SetupWords.failure(failure) else "It could not be removed"
                IcodeJob(Icons.Outlined.WarningAmber, tool.name, why, 1f, tone = IcodeTone.Error, onClick = onOutput)
            } else if (failure == null || standing == ToolStanding.Here) {
                ToolJob(tool.name, standing, work, onOutput)
            }
        }
    }
}

/** License Agreement with original explicit Decline / Accept radio selection. */
@Composable
internal fun LicenceAgreement(plan: RuntimeToolPlan, tools: RuntimeToolsState, accepted: Set<String>, onAnswer: (String, Boolean) -> Unit) {
    plan.licences.forEach { id ->
        IcodeSection(id) {
            Text("For ${spoken(plan.install.filter { it.licence == id }.map { it.name })}.", style = IcodeType.Caption)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IcodeSizes.LicenceText)
                    .clip(IcodeShapes.Small)
                    .background(IcodeColors.BackgroundDeep)
                    .padding(IcodeSpacing.CardPadding),
            ) {
                val licence = tools.licences[id]
                if (licence == null) IcodeLoadingLine("Reading the licence…")
                else Text(licence, style = IcodeType.MonoSmall, modifier = Modifier.verticalScroll(rememberScrollState()))
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                IcodeOptionRow("Decline", "Nothing that needs it is installed.", selected = id !in accepted, onSelect = { onAnswer(id, false) })
                IcodeOptionRow("Accept", "I have read the licence and agree to its terms.", selected = id in accepted, onSelect = { onAnswer(id, true) })
            }
        }
    }
}

/** Before apt says anything of its run. */
@Composable
internal fun ToolsStarting(measuring: RuntimeToolMeasuring?) =
    IcodeJob(Icons.Outlined.Schedule, "Starting…", if (measuring == RuntimeToolMeasuring.Lists) "Reading the package lists" else "Starting the package installer", 0f)

/** Finish: what changed, by name. */
@Composable
internal fun ToolsApplied(applied: Applied) {
    IcodeSection {
        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = IcodeColors.Green, modifier = Modifier.size(IcodeSizes.IconXl))
        PageHeading(
            if (applied.removed.isEmpty()) "Tools Installed" else "Changes Applied",
            description = listOfNotNull(
                applied.installed.takeIf { it.isNotEmpty() }?.let { "Installed ${spoken(it)}." },
                applied.removed.takeIf { it.isNotEmpty() }?.let { "Removed ${spoken(it)}." },
            ).joinToString(" "),
        )
    }
}

internal fun label(status: RuntimeToolStatus): String = when (status) {
    RuntimeToolStatus.Installed -> "Installed"
    RuntimeToolStatus.WillBeRemoved -> "Remove"
    is RuntimeToolStatus.Download -> ByteSize.format(status.bytes)
    RuntimeToolStatus.Measuring -> "Measuring…"
    RuntimeToolStatus.SizeUnknown -> "Size unknown"
}

@Composable
internal fun color(status: RuntimeToolStatus) = when (status) {
    RuntimeToolStatus.Installed -> IcodeColors.Green
    RuntimeToolStatus.WillBeRemoved -> IcodeColors.Amber
    is RuntimeToolStatus.Download -> IcodeColors.TextSecondary
    RuntimeToolStatus.Measuring, RuntimeToolStatus.SizeUnknown -> IcodeColors.TextMuted
}
