package dev.icode.mobile.ui

import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.LanguageFeatureIntent
import dev.icode.mobile.domain.PaletteCommand
import dev.icode.mobile.domain.PaletteCommandId
import dev.icode.mobile.domain.TextPosition
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.navigation.ToolPanelTab

/**
 * Single command runner shared by [dev.icode.mobile.ui.screens.workspace.WorkspaceQuickSearch]
 * and the legacy command palette screen.
 */
internal fun runWorkspaceCommand(
    command: PaletteCommand,
    snapshot: ICodeSnapshot,
    dispatch: (ICodeIntent) -> Unit,
    navigate: (Route) -> Unit,
    close: () -> Unit,
    caret: TextPosition? = null,
    openPanel: ((ToolPanelTab) -> Unit)? = null,
    onNewFile: (() -> Unit)? = null,
    onSwitchToFiles: (() -> Unit)? = null,
    inEditor: Boolean = true,
) {
    if (!command.available) return
    command.id.language?.let { query ->
        val document = snapshot.activeDocument ?: return
        dispatch(LanguageFeatureIntent.Ask(query, document.location, caret ?: TextPosition(0, 0)))
        if (inEditor) close() else navigate(Route.WorkspaceEditor)
        return
    }
    when (command.id) {
        PaletteCommandId.PushBranch -> {
            dispatch(ICodeIntent.PushRemote())
            navigate(Route.PullFetchProgress)
        }
        PaletteCommandId.PullBranch -> {
            dispatch(ICodeIntent.PullRemote())
            navigate(Route.PullFetchProgress)
        }
        // A commit requires a message; Source Control owns that form and validation.
        PaletteCommandId.CommitStaged -> navigate(Route.SourceControl)
        PaletteCommandId.CheckoutBranch -> navigate(Route.BranchSelector)
        PaletteCommandId.SaveCurrent -> snapshot.activeDocument?.let {
            dispatch(ICodeIntent.SaveDocument(it.location))
            close()
        }
        PaletteCommandId.NewFile -> if (onNewFile != null) {
            close()
            onNewFile()
        } else {
            navigate(Route.WorkspaceExplorer)
        }
        PaletteCommandId.QuickOpen -> if (onSwitchToFiles != null) onSwitchToFiles() else navigate(Route.WorkspaceExplorer)
        PaletteCommandId.SearchWorkspace -> navigate(Route.WorkspaceSearch)
        PaletteCommandId.OpenTerminal -> if (openPanel != null) {
            close()
            openPanel(ToolPanelTab.Terminal)
        } else {
            navigate(Route.TerminalExpanded)
        }
        PaletteCommandId.RunTask -> if (openPanel != null) {
            close()
            openPanel(ToolPanelTab.Run)
        } else {
            navigate(Route.TerminalExpanded)
        }
        PaletteCommandId.OpenSourceControl -> navigate(Route.SourceControl)
        PaletteCommandId.OpenAssistant -> navigate(Route.Assistant)
        // Asked above, by their question.
        else -> Unit
    }
}
