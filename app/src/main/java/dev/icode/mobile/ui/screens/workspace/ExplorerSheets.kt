package dev.icode.mobile.ui.screens.workspace

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.outlined.ViewSidebar
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import dev.icode.mobile.designsystem.BottomTabEntry
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeBottomTabs
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeMenuAction
import dev.icode.mobile.designsystem.IcodeSwitch
import dev.icode.mobile.domain.FileEntry
import dev.icode.mobile.domain.FileKind
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.GitStatusCodes
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ToolsLayout
import dev.icode.mobile.domain.files.ExplorerView
import dev.icode.mobile.domain.files.FileSelection
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.navigation.ToolPanelTab
import dev.icode.mobile.ui.ActionTarget
import dev.icode.mobile.ui.FileItemActions
import dev.icode.mobile.ui.ItemSheet
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.ui.LocalWorkspacePreferencesRepository
import dev.icode.mobile.ui.SheetFolder
import dev.icode.mobile.ui.SheetIcon
import dev.icode.mobile.ui.screens.settings.rememberSettingSaver

/**
 * The tree's shared [ItemSheet] (design/v2/workspace/Tree Redesign.html): uses real leaf names
 * for compacted folders, triggers inline tree rename for single items, leads folder sheets with
 * New file/New folder/Open in the terminal, and shows Git status wording for files.
 */
@Composable
internal fun ExplorerItemSheet(
    entries: List<FileEntry>,
    actions: NavigationActions,
    onSelect: ((List<String>) -> Unit)?,
    onInlineRename: (FileEntry) -> Unit,
    onCreateIn: (parent: String, folder: Boolean) -> Unit,
    onInvert: (() -> Unit)?,
    onActed: () -> Unit,
    onClose: () -> Unit,
    onLostText: () -> Unit = {},
) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val context = LocalContext.current
    val root = state.activeWorkspaceLocation
    val targets = entries.map {
        ActionTarget(it.path, it.path.substringAfterLast('/'), it.kind == FileKind.Folder, state.runtimePathOf(it.path))
    }
    val one = entries.singleOrNull()
    val oneName = one?.path?.substringAfterLast('/')
    val folders = entries.count { it.kind == FileKind.Folder }
    val folder = entries.map { it.path.substringBeforeLast('/') }.distinct().singleOrNull()?.takeIf { one == null }?.let { location ->
        SheetFolder(
            if (location == root) state.activeWorkspace else location.substringAfterLast('/'),
            state.runtimePathOf(location),
            state.files.filter { it.path.substringBeforeLast('/') == location }.map { it.path.substringAfterLast('/') }.toSet(),
            ignoreCase = false,
        )
    }
    val detail = if (one != null) {
        val runtime = state.runtimePathOf(one.path)
        if (one.kind == FileKind.File) gitStatusWord(one.gitStatus, one.ignored)?.let { "$it · $runtime" } ?: runtime
        else runtime
    } else {
        FileSelection.counted(folders, entries.size - folders)
    }
    ItemSheet(
        targets = targets,
        title = oneName ?: "${entries.size} chosen",
        detail = detail,
        leading = {
            if (one != null && oneName != null) SheetIcon(oneName, one.kind == FileKind.Folder, one.path)
            else SheetIcon(Icons.Outlined.Checklist, IcodeColors.Accent)
        },
        onClose = onClose,
        folder = folder,
        onActed = onActed,
        onLostText = onLostText,
    ) { rename, pages ->
        val folderLeading = if (one != null && one.kind == FileKind.Folder) {
            listOf(
                IcodeMenuAction("New file in here", Icons.AutoMirrored.Outlined.NoteAdd, { onCreateIn(one.path, false) }),
                IcodeMenuAction("New folder in here", Icons.Outlined.CreateNewFolder, { onCreateIn(one.path, true) }),
            )
        } else {
            emptyList()
        }
        FileItemActions.of(
            context = context,
            dispatch = gateway::dispatch,
            targets = targets,
            snapshot = state,
            onRename = if (one != null && rename != null) ({ onClose(); onInlineRename(one) }) else rename,
            pages = pages,
            open = one?.takeIf { it.kind == FileKind.File }?.let { entry ->
                FileItemActions.openFile { gateway.dispatch(ICodeIntent.OpenFile(entry.path)) }
            },
            openTerminal = one?.takeIf { it.kind == FileKind.Folder }?.let { { actions.openPanel(ToolPanelTab.Terminal) } },
            onSelect = onSelect,
            onInvert = onInvert,
            extraLeading = folderLeading,
        )
    }
}

/** The Explorer's top-right ⋮ sheet: actions for the whole list (design/v2/workspace/Tree Redesign.html). */
@Composable
internal fun ExplorerPlaceSheet(
    actions: NavigationActions,
    onNewFolder: () -> Unit,
    onChooseSeveral: () -> Unit,
    onOpenLayout: () -> Unit,
    onClose: () -> Unit,
) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val preferences = LocalWorkspacePreferences.current
    val repository = LocalWorkspacePreferencesRepository.current
    val saver = rememberSettingSaver(preferences, "Could not save setting")
    val layout = preferences.effectiveLayout
    val showHidden = preferences.explorer.showHidden
    val unread = state.notices.count { !it.read }

    IcodeAskSheet(
        title = state.activeWorkspace,
        words = state.activePath,
        onClose = onClose,
        face = { SheetIcon(state.activeWorkspace, folder = true, state.activeWorkspaceLocation) },
    ) {
        IcodeAskList {
            IcodeChoice(Icons.Outlined.CreateNewFolder, "New Folder", "", onClick = { onClose(); onNewFolder() })
            IcodeChoice(Icons.Outlined.UnfoldLess, "Close all folders", "", onClick = {
                gateway.dispatch(ICodeIntent.CollapseAllFolders)
                onClose()
            })
            IcodeChoice(Icons.Outlined.Checklist, "Choose several", "", onClick = { onClose(); onChooseSeveral() })
            IcodeChoice(Icons.Outlined.Visibility, "Hidden files", "") {
                IcodeSwitch(showHidden) { checked -> saver.save { repository.setShowHidden(checked) } }
            }
            IcodeChoice(Icons.AutoMirrored.Outlined.ViewSidebar, "Layout", layout.summary(preferences.layoutOverride != null), onClick = {
                onClose()
                onOpenLayout()
            })
            IcodeChoice(Icons.Outlined.Delete, "Trash", "", onClick = {
                gateway.dispatch(FilesIntent.ReadTrash)
                gateway.dispatch(ICodeIntent.BrowseView(ExplorerView.Trash))
                onClose()
                actions.navigate(Route.Workspaces)
            })
            if (!layout.statusBar) {
                val words = if (unread > 0) "$unread new" else ""
                IcodeChoice(Icons.Outlined.Notifications, "Notifications", words, onClick = {
                    onClose()
                    actions.navigate(Route.Notifications)
                })
            }
            if (layout.tools == ToolsLayout.Bottom) {
                IcodeChoice(Icons.Outlined.Settings, "Settings of this workspace", "", onClick = {
                    onClose()
                    actions.navigate(Route.WorkspaceSettings)
                })
            }
        }
    }
}

/** Multi-select bottom action bar matching [dev.icode.mobile.ui.screens.entry.FilesSelectionBar]. */
@Composable
internal fun ExplorerSelectionBar(
    any: Boolean,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onMore: () -> Unit,
) {
    IcodeBottomTabs(
        listOf(
            BottomTabEntry(Icons.Outlined.ContentCopy, "Copy", enabled = any, strong = true, onClick = onCopy),
            BottomTabEntry(Icons.AutoMirrored.Outlined.DriveFileMove, "Move", enabled = any, strong = true, onClick = onMove),
            BottomTabEntry(Icons.Outlined.DeleteOutline, "Delete", enabled = any, strong = true, onClick = onDelete),
            BottomTabEntry(Icons.Outlined.MoreVert, "More", enabled = any, strong = true, onClick = onMore),
        ),
        tabs = false,
    )
}

internal fun gitStatusWord(status: String?, ignored: Boolean): String? = when {
    ignored -> "Ignored by Git"
    status == GitStatusCodes.CONFLICTED -> "In conflict"
    status == GitStatusCodes.MODIFIED -> "Modified"
    status == GitStatusCodes.UNTRACKED || status == GitStatusCodes.ADDED -> "Not in Git yet"
    status == GitStatusCodes.DELETED -> "Deleted"
    else -> null
}
