package dev.icode.mobile.ui.screens.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.HighlightOff
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.BarKeyAlign
import dev.icode.mobile.designsystem.BottomBarEntry
import dev.icode.mobile.designsystem.BottomBarItem
import dev.icode.mobile.designsystem.IcodeBarKey
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeFileLine
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeLines
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.KeyChip
import dev.icode.mobile.domain.Diagnostic
import dev.icode.mobile.domain.QuickOpenRules
import dev.icode.mobile.domain.Severity
import dev.icode.mobile.domain.countOf
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.ToolPanelTab
import dev.icode.mobile.ui.FileTypeIcon
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.parentName

/** Inline Problems panel over the Editor status bar (design/v2/workspace/Editor Redesign.html). */
@Composable
internal fun EditorProblemsPanel(
    actions: NavigationActions,
    onOpenProblem: (Diagnostic) -> Unit,
    onClose: () -> Unit,
) {
    val state = LocalICodeSnapshot.current
    val root = state.activeWorkspaceLocation
    val all = state.problems
    var hideErrors by rememberSaveable { mutableStateOf(false) }
    var hideWarnings by rememberSaveable { mutableStateOf(false) }
    val errorCount = all.count { it.severity == Severity.Error }
    val warningCount = all.count { it.severity == Severity.Warning }
    val shown = remember(all, hideErrors, hideWarnings) {
        all.filter {
            when (it.severity) {
                Severity.Error -> !hideErrors
                Severity.Warning -> !hideWarnings
                Severity.Info -> true
            }
        }.groupBy { it.file }
    }

    Column(Modifier.fillMaxWidth().heightIn(max = IcodeKit.TallSheet).background(IcodeColors.Surface)) {
        Row(
            Modifier.fillMaxWidth().height(IcodeLines.Tabs).padding(start = IcodeKit.Edge),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
        ) {
            BottomBarEntry(BottomBarItem("Terminal", { onClose(); actions.openPanel(ToolPanelTab.Terminal) }))
            BottomBarEntry(BottomBarItem("Run", { onClose(); actions.openPanel(ToolPanelTab.Run) }))
            BottomBarEntry(BottomBarItem("Problems", {}, active = true, count = all.size.takeIf { it > 0 }))
            BottomBarEntry(BottomBarItem("Output", { onClose(); actions.openPanel(ToolPanelTab.Output) }))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                IcodeBarKey(Icons.Outlined.Close, "Close", onClose, align = BarKeyAlign.End)
            }
        }
        if (all.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = IcodeKit.Edge, vertical = IcodeSpacing.Space2),
                horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
            ) {
                KeyChip(countOf(errorCount, "Error"), active = !hideErrors, compact = true, onClick = { hideErrors = !hideErrors })
                KeyChip(countOf(warningCount, "Warning"), active = !hideWarnings, compact = true, onClick = { hideWarnings = !hideWarnings })
            }
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            if (shown.isEmpty()) {
                item(key = "empty") {
                    Text(
                        if (all.isEmpty()) "No problems. A build and the language servers write them here." else "None of this kind",
                        Modifier.padding(IcodeKit.Edge),
                        style = IcodeType.Body.copy(color = IcodeColors.TextSecondary),
                    )
                }
            } else {
                shown.forEach { (file, items) ->
                    item(key = "hdr:$file") {
                        val name = file.substringAfterLast('/')
                        IcodeFileLine(
                            name = name,
                            sub = QuickOpenRules.relativeFolder(root?.let { "$it/$file" } ?: file, root),
                            end = {
                                Text(items.size.toString(), Modifier.padding(end = IcodeKit.Edge), style = IcodeType.Small.copy(color = IcodeColors.TextMuted))
                            },
                            onClick = { items.firstOrNull()?.let(onOpenProblem) },
                        ) { FileTypeIcon(name, folder = false, parent = parentName(file)) }
                    }
                    items(items) { diagnostic ->
                        val line = diagnostic.range?.start?.line?.plus(1)
                        val icon = when (diagnostic.severity) {
                            Severity.Error -> Icons.Outlined.HighlightOff
                            Severity.Warning -> Icons.Outlined.WarningAmber
                            Severity.Info -> Icons.Outlined.Info
                        }
                        val tint = when (diagnostic.severity) {
                            Severity.Error -> IcodeColors.Error
                            Severity.Warning -> IcodeColors.Amber
                            Severity.Info -> IcodeColors.TextSecondary
                        }
                        IcodeFileLine(
                            name = diagnostic.message,
                            depth = 1,
                            end = line?.let { ln ->
                                { Text("Ln $ln", Modifier.padding(end = IcodeKit.Edge), style = IcodeType.Small.copy(color = IcodeColors.TextMuted)) }
                            },
                            onClick = { onOpenProblem(diagnostic) },
                        ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(IcodeSizes.IconMd)) }
                    }
                }
            }
        }
    }
}
