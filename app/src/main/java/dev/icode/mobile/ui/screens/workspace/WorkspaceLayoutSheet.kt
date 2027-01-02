package dev.icode.mobile.ui.screens.workspace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewSidebar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeControlRow
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeLayoutTile
import dev.icode.mobile.designsystem.IcodeSegments
import dev.icode.mobile.designsystem.IcodeSwitchRow
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.designsystem.ToolsPlace
import dev.icode.mobile.domain.ToolsLayout
import dev.icode.mobile.domain.WorkspaceLayout
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.ui.LocalWorkspacePreferencesRepository
import dev.icode.mobile.ui.screens.settings.rememberSettingSaver

/** Layout sheet shared by the Explorer's ⋯ menu and Workspace Settings (design/v2/workspace/Tree Redesign.html). */
@Composable
internal fun WorkspaceLayoutSheet(onClose: () -> Unit) {
    val state = LocalICodeSnapshot.current
    val preferences = LocalWorkspacePreferences.current
    val repository = LocalWorkspacePreferencesRepository.current
    val root = state.activeWorkspaceLocation
    val saver = rememberSettingSaver(preferences, "Could not save layout")
    val onlyHere = root != null && preferences.layoutOverride != null
    var rememberedLocal by remember(root) { mutableStateOf(preferences.layoutOverride) }
    val layout = preferences.effectiveLayout

    fun update(next: WorkspaceLayout) {
        if (onlyHere) rememberedLocal = next
        saver.save {
            if (onlyHere) repository.setLayoutOverride(checkNotNull(root), next)
            else repository.setGlobalLayout(next)
        }
    }

    IcodeAskSheet(
        title = "Layout",
        words = "A choice counts at once",
        onClose = onClose,
        face = { KitIcon(Icons.AutoMirrored.Outlined.ViewSidebar, IcodeColors.Accent) },
    ) {
        if (root != null) {
            IcodeSegments(
                values = listOf(false, true),
                chosen = onlyHere,
                label = { if (it) "Only ${state.activeWorkspace}" else "Everywhere" },
            ) { local ->
                if (!local && onlyHere) rememberedLocal = layout
                saver.save {
                    repository.setLayoutOverride(root, if (local) (rememberedLocal ?: layout) else null)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IcodeKit.RowGap)) {
            ToolsLayout.entries.forEach { entry ->
                val label = when (entry) {
                    ToolsLayout.Left -> "Tools left"
                    ToolsLayout.Right -> "Tools right"
                    ToolsLayout.Bottom -> "Tools bottom"
                }
                IcodeLayoutTile(
                    label = label,
                    place = entry.toPlace(),
                    selected = layout.tools == entry,
                    onClick = { update(layout.copy(tools = entry)) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        IcodeControlRow("Rows") {
            IcodeSegments(listOf(false, true), layout.roomyRows, { if (it) "Roomy" else "Compact" }, inRow = true) {
                update(layout.copy(roomyRows = it))
            }
        }
        IcodeControlRow("Git") {
            IcodeSegments(listOf(false, true), layout.gitWords, { if (it) "Words" else "Letters" }, inRow = true) {
                update(layout.copy(gitWords = it))
            }
        }
        IcodeSwitchRow("Open Editors", layout.openEditors) { update(layout.copy(openEditors = it)) }
        IcodeSwitchRow("Tools beside the code", layout.toolsBesideCode) { update(layout.copy(toolsBesideCode = it)) }
        IcodeSwitchRow("Status bar", layout.statusBar) { update(layout.copy(statusBar = it)) }
    }
}

internal fun ToolsLayout.toPlace(): ToolsPlace = when (this) {
    ToolsLayout.Left -> ToolsPlace.Left
    ToolsLayout.Right -> ToolsPlace.Right
    ToolsLayout.Bottom -> ToolsPlace.Bottom
}
