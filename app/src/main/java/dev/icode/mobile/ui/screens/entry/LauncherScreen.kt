package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.BarKeyAlign
import dev.icode.mobile.designsystem.IcodeBarKey
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeFrame
import dev.icode.mobile.designsystem.IcodeHomeLabel
import dev.icode.mobile.designsystem.IcodeHomeTop
import dev.icode.mobile.designsystem.IcodeIcons
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeLines
import dev.icode.mobile.designsystem.IcodeLinkLine
import dev.icode.mobile.designsystem.IcodeMarkKey
import dev.icode.mobile.designsystem.IcodeSkeletonRows
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeStatusBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.IcodeWatermark
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.ToolBadges
import dev.icode.mobile.domain.WorkspaceListRules
import dev.icode.mobile.domain.WorkspaceTool
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.domain.jobs.WorkJobs
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.navigation.ToolPanelTab
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.NewWorkspaceSheet
import dev.icode.mobile.ui.NewsDock
import dev.icode.mobile.ui.WorkspaceRow
import dev.icode.mobile.ui.WorkspaceSheet
import dev.icode.mobile.ui.icon
import dev.icode.mobile.ui.rememberNews
import dev.icode.mobile.ui.spoken
import dev.icode.mobile.ui.tint

/**
 * Home (design/v2/entry/Home Redesign.html), as VS Code's Welcome page: three ways to start, the five workspaces opened
 * last, and More… for the rest. Its name scrolls away with the page. Below stand the one line of news and the bar with
 * iCode's mark. The mark is behind the page, too, only while no workspace would stand on it.
 */
@Composable
fun LauncherScreen(actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    var making by rememberSaveable { mutableStateOf(false) }
    // The workspace whose sheet is shown; gone with the workspace.
    var sheetFor by rememberSaveable { mutableStateOf<String?>(null) }
    query?.let { typed ->
        HomeSearch(typed, { query = it }, state.workspaces, onLeave = { query = null }) { item ->
            query = null
            gateway.dispatch(ICodeIntent.OpenWorkspace(item.location))
        }
        return
    }
    IcodeFrame(head = {}, news = { NewsDock(rememberNews(), actions) }, bar = { HomeBar(state, actions) }) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val none = state.workspacesLoaded && state.workspaces.isEmpty()
            if (none) IcodeWatermark(Modifier.align(Alignment.BottomEnd))
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    IcodeHomeTop {
                        IcodeBarKey(Icons.Outlined.Search, "Search workspaces", { query = "" }, wide = IcodeLines.Beside)
                        IcodeBarKey(Icons.Outlined.Settings, "Settings", { actions.navigate(Route.SettingsRoot) }, align = BarKeyAlign.End)
                    }
                }
                item { IcodeHomeLabel("Start", first = true) }
                item { IcodeLinkLine("New Workspace…", { making = true }, icon = Icons.Outlined.CreateNewFolder) }
                item { IcodeLinkLine("Clone Git Repository…", { actions.navigate(Route.CloneRepository) }, icon = IcodeIcons.Branch) }
                item { IcodeLinkLine("From This Phone…", { actions.navigate(Route.Import) }, icon = Icons.Outlined.PhoneAndroid) }
                item { IcodeHomeLabel("Recent") }
                when {
                    // Before they are read once, their places are drawn: "No workspaces yet" would be untrue.
                    !state.workspacesLoaded -> item { IcodeSkeletonRows(count = 3, description = "Loading workspaces", lines = true) }
                    none -> item {
                        Text("No workspaces yet. Start one above.", Modifier.padding(horizontal = IcodeKit.Edge, vertical = IcodeSpacing.Space2), style = IcodeType.Body.copy(color = IcodeColors.TextSecondary))
                    }
                    else -> {
                        items(WorkspaceListRules.recent(state.workspaces), key = { it.location }) { WorkspaceRow(it, onMore = { sheetFor = it.location }) }
                        item {
                            IcodeLinkLine("More…", {
                                gateway.dispatch(ICodeIntent.BrowsePlace(StoragePlace.Private))
                                actions.navigate(Route.Workspaces)
                            })
                        }
                    }
                }
            }
        }
    }
    if (making) NewWorkspaceSheet { making = false }
    state.workspaces.firstOrNull { it.location == sheetFor }?.let { workspace ->
        WorkspaceSheet(workspace, actions, onClose = { sheetFor = null })
    }
}

/**
 * Home's bar: Linux under iCode's own mark, amber while it waits for the user; the terminal and the assistant outside of any
 * workspace, in `$HOME`; what is being fetched; and the bell.
 */
@Composable
private fun HomeBar(state: ICodeSnapshot, actions: NavigationActions) {
    // Unsaved work that waits keeps the dot until it is settled.
    val unread = state.notices.any { !it.read } || state.recoverableDrafts.isNotEmpty()
    IcodeStatusBar(end = {
        IcodeBarKey(Icons.Outlined.Notifications, if (unread) "Notifications, unread" else "Notifications", { actions.navigate(Route.Notifications) }, dot = unread, align = BarKeyAlign.End)
    }) {
        val waits = state.runtime.needsUser
        IcodeMarkKey(if (waits) "Linux needs you" else "Linux", { actions.navigate(if (state.runtimeHealthy) Route.SettingsRuntime else Route.RuntimeInstalling) }, ready = !waits)
        HomeTool(WorkspaceTool.Terminal, state) { actions.openPanel(ToolPanelTab.Terminal) }
        HomeTool(WorkspaceTool.Assistant, state) { actions.navigate(Route.Assistant) }
        val running = WorkJobs.active(state)
        IcodeBarKey(
            Icons.Outlined.Download,
            if (running > 0) "Downloads, $running active" else "Downloads",
            { actions.navigate(Route.Downloads) },
            wide = IcodeLines.Tool,
            tint = if (running > 0) IcodeColors.Accent else IcodeColors.TextSecondary,
            count = running,
        )
    }
}

/** [tool] in Home's bar, with what the dock shows on it ([ToolBadges]). */
@Composable
private fun HomeTool(tool: WorkspaceTool, state: ICodeSnapshot, onClick: () -> Unit) {
    val badge = ToolBadges.of(tool, state)
    IcodeBarKey(tool.icon, badge.spoken(tool), onClick, wide = IcodeLines.Tool, tint = badge.tint ?: IcodeColors.TextSecondary, count = badge.count, dot = badge.runs)
}
