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
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.Divider
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeLiquidCard
import dev.icode.mobile.designsystem.IcodeLoadingLine
import dev.icode.mobile.designsystem.IcodeOptionRow
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeSpinner
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.LiquidTone
import dev.icode.mobile.designsystem.PageHeading
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.RuntimeToolAction
import dev.icode.mobile.domain.RuntimeToolMeasuring
import dev.icode.mobile.domain.RuntimeToolPlan
import dev.icode.mobile.domain.RuntimeToolRules
import dev.icode.mobile.domain.RuntimeToolStatus
import dev.icode.mobile.domain.RuntimeToolWork
import dev.icode.mobile.domain.RuntimeToolsState
import dev.icode.mobile.domain.percentOf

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

/**
 * 1-by-1 tool progress queue: done and queued tools stay flat hairline rows while ONLY the active
 * tool lifts into a Calm Glass Wash [IcodeLiquidCard] (no duplicated active-tool header box).
 */
@Composable
internal fun ToolProgressQueue(work: RuntimeToolWork) {
    val failure = work.failure
    if (failure != null) {
        val verb = if (work.action == RuntimeToolAction.Install) "Installation Failed" else "Removal Failed"
        PageHeading(verb)
        IcodeLiquidCard(progress = 1f, tone = LiquidTone.Error, modifier = Modifier.fillMaxWidth()) {
            Text(work.activeTool?.name ?: work.title, style = IcodeType.Title.copy(color = IcodeColors.Error))
            Text(failure, style = IcodeType.MonoSmall.copy(color = IcodeColors.TextSecondary))
        }
        return
    }

    val activeId = work.activeTool?.id
    val stepDetail = listOfNotNull(work.step, work.item).joinToString(" · ")
    val activeReadout = work.fraction?.let(::percentOf) ?: work.counts ?: "…"

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
        work.tools.forEachIndexed { index, tool ->
            val isDone = tool.id in work.completedIds
            val isActive = !isDone && (tool.id == activeId || (activeId == null && index == work.activeIndex))
            if (isActive) {
                IcodeLiquidCard(
                    progress = work.fraction,
                    modifier = Modifier.fillMaxWidth().padding(vertical = IcodeSpacing.Space1),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
                    ) {
                        IcodeSpinner(size = IcodeSizes.IconSm)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(tool.name, style = IcodeType.Title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(activeReadout, style = IcodeType.MonoSmall.copy(color = IcodeColors.Accent))
                            }
                            Text(
                                stepDetail.ifBlank { "Preparing…" },
                                style = IcodeType.MonoSmall.copy(color = IcodeColors.TextSecondary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = IcodeSpacing.Space3),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
                ) {
                    Box(Modifier.size(IcodeSizes.PhaseDot), contentAlignment = Alignment.Center) {
                        if (isDone) {
                            Icon(Icons.Outlined.Check, contentDescription = null, tint = IcodeColors.Green, modifier = Modifier.size(IcodeSizes.IconSm))
                        } else {
                            Icon(Icons.Outlined.RadioButtonUnchecked, contentDescription = null, tint = IcodeColors.TextMuted, modifier = Modifier.size(IcodeSizes.DotMd))
                        }
                    }
                    Text(
                        tool.name,
                        style = IcodeType.Body.copy(color = if (isDone) IcodeColors.TextSecondary else IcodeColors.TextMuted),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (isDone) "Done" else "Queued",
                        style = IcodeType.MonoSmall.copy(color = if (isDone) IcodeColors.Green else IcodeColors.TextMuted),
                    )
                }
                if (index < work.tools.lastIndex) Divider()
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

/** Starting phase before apt publishes its first run, rendered in a Calm Glass Wash liquid card. */
@Composable
internal fun ToolsStarting(measuring: RuntimeToolMeasuring?) {
    IcodeLiquidCard(progress = null, modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
        ) {
            IcodeSpinner(size = IcodeSizes.IconSm)
            Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro)) {
                Text(
                    if (measuring == RuntimeToolMeasuring.Lists) "Reading package lists…" else "Preparing package manager…",
                    style = IcodeType.Title,
                )
                Text(
                    if (measuring == RuntimeToolMeasuring.Lists) "apt reads lists once before installing." else "Starting the Linux package run.",
                    style = IcodeType.Caption,
                )
            }
        }
    }
}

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
