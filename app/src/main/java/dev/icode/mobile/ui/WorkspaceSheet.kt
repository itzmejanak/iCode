package dev.icode.mobile.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import dev.icode.mobile.designsystem.IcodeMenuAction
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.WorkspaceSummary
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route

/**
 * A workspace's v2 [ItemSheet] on the home screen, from its ⋮ or a long press
 * (docs/workspaces-and-files.md): four tiles (Copy, Move, Rename, Delete) gated by `ItemInUse`,
 * and the workspace actions underneath. Copy and Move open Files with [CarryBar] ready; Pack
 * carries to phone storage.
 */
@Composable
internal fun WorkspaceSheet(
    item: WorkspaceSummary,
    actions: NavigationActions,
    onClose: () -> Unit,
) {
    val gateway = LocalICodeGateway.current
    val context = LocalContext.current
    val snapshot = LocalICodeSnapshot.current
    val targets = listOf(ActionTarget(item.location, item.name, folder = true, runtimePath = item.path, workspace = true))
    ItemSheet(
        targets = targets,
        title = item.name,
        detail = item.path,
        leading = { SheetIcon(item.name, folder = true, item.location) },
        onClose = onClose,
        branch = item.branch,
        onPackCarried = {
            gateway.dispatch(ICodeIntent.BrowsePlace(StoragePlace.Shared))
            actions.navigate(Route.Workspaces)
        },
        onLostText = { actions.navigate(Route.DocumentRecovery) },
    ) { rename, pages ->
        FileItemActions.of(
            context = context,
            dispatch = gateway::dispatch,
            targets = targets,
            snapshot = snapshot,
            onRename = rename,
            pages = pages,
            open = IcodeMenuAction("Open", Icons.Outlined.FolderOpen, { gateway.dispatch(ICodeIntent.OpenWorkspace(item.location)) }),
            openTerminal = { gateway.dispatch(ICodeIntent.OpenWorkspaceTerminal(item.location)) },
            showInList = { gateway.dispatch(ICodeIntent.ShowInFiles(item.location)) },
            onCarried = { gateway.dispatch(ICodeIntent.ShowInFiles(item.location.substringBeforeLast('/'))) },
        )
    }
}
