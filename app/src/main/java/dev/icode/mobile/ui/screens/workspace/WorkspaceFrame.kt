package dev.icode.mobile.ui.screens.workspace

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import dev.icode.mobile.designsystem.ActivityRail
import dev.icode.mobile.designsystem.ActivityRailEntry
import dev.icode.mobile.designsystem.BarKeyAlign
import dev.icode.mobile.designsystem.BarLeave
import dev.icode.mobile.designsystem.IcodeBarGit
import dev.icode.mobile.designsystem.IcodeBarKey
import dev.icode.mobile.designsystem.IcodeBarProblems
import dev.icode.mobile.designsystem.IcodeFrame
import dev.icode.mobile.designsystem.IcodeMarkKey
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeStatusBar
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.ToolsPlace
import dev.icode.mobile.domain.Severity
import dev.icode.mobile.domain.ToolBadges
import dev.icode.mobile.domain.UpdateSurfaceRules
import dev.icode.mobile.domain.WorkspaceTool
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.navigation.ToolPanelTab
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.ui.NewsDock
import dev.icode.mobile.ui.dot
import dev.icode.mobile.ui.icon
import dev.icode.mobile.ui.rememberNews
import dev.icode.mobile.ui.tint
import dev.icode.mobile.ui.updateOfferColor

/**
 * Shared frame around workspace pages (design/v2/workspace/Tree Redesign.html): tools rail or bottom tabs,
 * workspace-scoped news line, and bottom status bar with Linux mark, Git, problems, and notifications bell.
 */
@Composable
internal fun WorkspaceFrame(
    activeTool: WorkspaceTool,
    actions: NavigationActions,
    head: @Composable (back: @Composable () -> Unit) -> Unit,
    onBack: (() -> Unit)? = { actions.navigate(Route.LauncherHome) },
    leaving: BarLeave = BarLeave.Back,
    showStatusBar: Boolean = true,
    showBottomTools: Boolean = true,
    showTools: Boolean = true,
    newsOverride: (@Composable () -> Unit)? = null,
    barOverride: (@Composable () -> Unit)? = null,
    statusBarOverride: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val state = LocalICodeSnapshot.current
    val layout = LocalWorkspacePreferences.current.effectiveLayout
    val place = layout.tools.toPlace()
    val bottomToolsShown = showTools && place == ToolsPlace.Bottom && showBottomTools
    val activeBar: (@Composable () -> Unit)? = barOverride ?: if (showStatusBar && layout.statusBar) {
        statusBarOverride ?: { WorkspaceStatusBar(place, actions) }
    } else null
    val barShown = activeBar != null
    val news = rememberNews(offers = false, workspace = state.activeWorkspaceLocation)

    IcodeFrame(
        head = head,
        onBack = onBack,
        leaving = leaving,
        place = place,
        tools = if (!showTools || (place == ToolsPlace.Bottom && !showBottomTools)) null else ({ WorkspaceTools(activeTool, place, actions) }),
        news = newsOverride ?: {
            NewsDock(news, actions, last = !barShown && !bottomToolsShown)
        },
        bar = activeBar,
        content = content,
    )
}

@Composable
private fun WorkspaceTools(activeTool: WorkspaceTool, place: ToolsPlace, actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    val dirtyCount = ToolBadges.of(WorkspaceTool.Editor, state).count
    val searchEntry = railEntry(WorkspaceTool.Search, activeTool == WorkspaceTool.Search) { actions.navigate(Route.WorkspaceSearch) }
    val scBadge = ToolBadges.of(WorkspaceTool.SourceControl, state)
    val scEntry = ActivityRailEntry(
        WorkspaceTool.SourceControl.icon,
        WorkspaceTool.SourceControl.label,
        active = activeTool == WorkspaceTool.SourceControl,
        badge = scBadge.count,
        short = "Git",
        onClick = { actions.navigate(Route.SourceControl) },
    )
    val termBadge = ToolBadges.of(WorkspaceTool.Terminal, state)
    val terminalEntry = ActivityRailEntry(
        WorkspaceTool.Terminal.icon,
        WorkspaceTool.Terminal.label,
        active = activeTool == WorkspaceTool.Terminal,
        badge = termBadge.count,
        tone = if (termBadge.count > 0) IcodeTone.Error else IcodeTone.Accent,
        dot = termBadge.dot,
        onClick = { actions.openPanel(ToolPanelTab.Terminal) },
    )
    val assistantEntry = railEntry(WorkspaceTool.Assistant, activeTool == WorkspaceTool.Assistant) { actions.navigate(Route.Assistant) }
    val explorerEntry = ActivityRailEntry(
        WorkspaceTool.Explorer.icon,
        WorkspaceTool.Explorer.label,
        active = activeTool == WorkspaceTool.Explorer,
        badge = dirtyCount,
        onClick = { actions.navigate(Route.WorkspaceExplorer) },
    )
    val update = UpdateSurfaceRules.visible(state.web)
    ActivityRail(
        entries = listOf(explorerEntry, searchEntry, scEntry, terminalEntry, assistantEntry),
        bottomEntries = listOf(
            ActivityRailEntry(
                Icons.Outlined.Settings,
                update?.let { "Settings, ${it.title}" } ?: "Settings of this workspace",
                dot = update?.let { updateOfferColor(it.tone) },
            ) { actions.navigate(Route.WorkspaceSettings) },
        ),
        place = place,
    )
}

@Composable
private fun WorkspaceStatusBar(place: ToolsPlace, actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    val waits = state.runtime.needsUser
    val unread = state.notices.any { !it.read } || state.recoverableDrafts.isNotEmpty()
    val repo = state.gitRepository
    val errors = state.problems.count { it.severity == Severity.Error }
    val warnings = state.problems.count { it.severity == Severity.Warning }
    IcodeStatusBar(end = {
        IcodeBarKey(
            Icons.Outlined.Notifications,
            if (unread) "Notifications, unread" else "Notifications",
            { actions.navigate(Route.Notifications) },
            size = IcodeSizes.IconLg,
            dot = unread,
            align = if (place == ToolsPlace.Right) BarKeyAlign.Center else BarKeyAlign.End,
        )
    }) {
        IcodeMarkKey(
            if (waits) "Linux needs you" else "Linux",
            { actions.navigate(if (state.runtimeHealthy) Route.SettingsRuntime else Route.RuntimeInstalling) },
            ready = !waits,
        )
        if (repo != null) {
            IcodeBarGit(
                branch = repo.branch,
                onBranch = { actions.navigate(Route.BranchSelector) },
                behind = repo.behind,
                ahead = repo.ahead,
                published = repo.upstream != null,
                onSync = if (repo.detached) null else { { actions.navigate(Route.SourceControl) } },
            )
        }
        if (state.files.isNotEmpty() || state.problems.isNotEmpty()) {
            IcodeBarProblems(errors, warnings) { actions.openPanel(ToolPanelTab.Problems) }
        }
    }
}

@Composable
private fun railEntry(tool: WorkspaceTool, active: Boolean, onClick: () -> Unit): ActivityRailEntry {
    val badge = ToolBadges.of(tool, LocalICodeSnapshot.current)
    return ActivityRailEntry(tool.icon, tool.label, active, badge.count, tint = badge.tint, dot = badge.dot, onClick = onClick)
}
