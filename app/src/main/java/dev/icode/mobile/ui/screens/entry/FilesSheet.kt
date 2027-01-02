package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeField
import dev.icode.mobile.designsystem.IcodeIcons
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeMenuAction
import dev.icode.mobile.designsystem.IcodeRowsLabel
import dev.icode.mobile.designsystem.IcodeSegments
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSwitch
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.WorkspaceNameRules
import dev.icode.mobile.domain.files.BrowsedItem
import dev.icode.mobile.domain.files.Comings
import dev.icode.mobile.domain.files.FileSelection
import dev.icode.mobile.domain.files.FilesBrowserState
import dev.icode.mobile.domain.files.FilesLook
import dev.icode.mobile.domain.files.FilesRules
import dev.icode.mobile.domain.files.FilesSort
import dev.icode.mobile.domain.files.FilesView
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.ui.ActionTarget
import dev.icode.mobile.ui.FileItemActions
import dev.icode.mobile.ui.ItemSheet
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.SheetFolder
import dev.icode.mobile.ui.SheetIcon
import dev.icode.mobile.ui.rememberPendingRequest

/**
 * The file explorer's v2 [ItemSheet] (docs/workspaces-and-files.md): one item or a selection's
 * [items], sharing [FileItemActions] with Home and the IDE tree.
 */
@Composable
internal fun FilesSheet(
    items: List<BrowsedItem>,
    here: FilesBrowserState?,
    onActed: () -> Unit,
    onClose: () -> Unit,
    onInvert: (() -> Unit)? = null,
    onCarried: (() -> Unit)? = null,
    onPackCarried: (() -> Unit)? = null,
    onLostText: () -> Unit = {},
    showInFolder: (() -> Unit)? = null,
    onMakeWorkspaces: () -> Unit = {},
) {
    val gateway = LocalICodeGateway.current
    val context = LocalContext.current
    val state = LocalICodeSnapshot.current
    val top = here != null && here.place == StoragePlace.Private && here.atRoot
    val targets = items.map { ActionTarget(it.location, it.name, it.folder, it.path, workspace = top) }
    val folder = here?.let { shown ->
        SheetFolder(shown.name.takeUnless { shown.atRoot }, shown.runtimePathOf(shown.path), shown.items.map { it.name }.toSet(), shown.place == StoragePlace.Shared)
    }
    val one = items.singleOrNull()
    val now = remember(items) { System.currentTimeMillis() }
    val canImport = items.all { it.place == StoragePlace.Shared && Comings.fits(it.name, it.folder) } && Comings.refusal(items) == null
    ItemSheet(
        targets = targets,
        title = one?.name ?: "${items.size} chosen",
        detail = one?.let { if (top) it.path else if (here == null) FilesRules.gatheredDetail(it, now, size = true) else FilesRules.itemDetail(it, now) } ?: FileSelection.summary(items, state.workspaceSizes),
        leading = { if (one != null) SheetIcon(one.name, one.folder, one.location) else SheetIcon(Icons.Outlined.Checklist, IcodeColors.Accent) },
        onClose = onClose,
        folder = folder,
        branch = one?.branch,
        onActed = onActed,
        onPackCarried = onPackCarried,
        onLostText = onLostText,
    ) { rename, pages ->
        FileItemActions.of(
            context = context,
            dispatch = gateway::dispatch,
            targets = targets,
            snapshot = state,
            onRename = rename,
            pages = pages,
            open = one?.takeIf { top }?.let { IcodeMenuAction("Open", Icons.Outlined.FolderOpen, { gateway.dispatch(ICodeIntent.OpenWorkspace(it.location)) }) },
            openTerminal = one?.takeIf { top }?.let { item -> { gateway.dispatch(ICodeIntent.OpenWorkspaceTerminal(item.location)) } },
            showInList = showInFolder,
            onMakeWorkspace = onMakeWorkspaces.takeIf { canImport },
            onInvert = onInvert,
            onCarried = onCarried,
        )
    }
}

/** Unified "How it looks" sheet (design/v2/entry/Files Redesign.html), replacing ☰ and ⋮ menus. */
@Composable
internal fun FilesLookSheet(
    look: FilesLook,
    showHidden: Boolean,
    sortable: Boolean,
    onLook: (FilesLook) -> Unit,
    onHidden: ((Boolean) -> Unit)?,
    onSelect: () -> Unit,
    onManage: () -> Unit,
    onClose: () -> Unit,
) {
    IcodeAskSheet(
        title = "How it looks",
        words = if (onHidden != null) "Kept for every folder" else "Kept for this list",
        onClose = onClose,
        face = { KitIcon(Icons.Outlined.Tune, IcodeColors.TextSecondary) },
    ) {
        IcodeAskList {
            IcodeSegments(FilesView.entries, look.view, FilesView::label) { onLook(look.copy(view = it)) }
            if (sortable) {
                IcodeRowsLabel("Order, tap again to turn it")
                IcodeSegments(
                    FilesLook.SORT_ORDER,
                    look.sort,
                    FilesSort::label,
                    trailing = { sort ->
                        if (sort == look.sort) {
                            Icon(
                                if (look.descending) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp,
                                contentDescription = if (look.descending) "Descending" else "Ascending",
                                tint = IcodeColors.TextPrimary,
                                modifier = Modifier.size(IcodeSizes.IconSm),
                            )
                        }
                    },
                ) { onLook(look.tapped(it)) }
            }
            onHidden?.let { change ->
                IcodeChoice(
                    Icons.Outlined.Visibility,
                    "Hidden files",
                    "Such as .git and .env",
                    onClick = { change(!showHidden) },
                    end = { IcodeSwitch(showHidden) { change(it) } },
                )
            }
            IcodeChoice(Icons.Outlined.Checklist, "Choose several", "Or tap the icon of a file", onClick = { onClose(); onSelect() }, end = { Chevron() })
            IcodeChoice(Icons.Outlined.DataUsage, "Free up space", "Largest files and duplicates", onClick = { onClose(); onManage() }, end = { Chevron() })
        }
        IcodeButton("Done", onClose, Modifier.fillMaxWidth())
    }
}

/** At Workspaces' top, + offers three ways to start a workspace. */
@Composable
internal fun NewWorkspaceWaysSheet(onClone: () -> Unit, onPhone: () -> Unit, onEmpty: () -> Unit, onClose: () -> Unit) {
    IcodeAskSheet("New workspace", "Three ways to start", onClose, face = { Pear(PearState.Hello, Modifier.size(IcodeKit.PearHead)) }) {
        IcodeChoice(IcodeIcons.Branch, "Clone", "From GitHub or any address", onClick = { onClose(); onClone() }, end = { Chevron() })
        IcodeChoice(Icons.Outlined.PhoneAndroid, "From this phone", "Copies a folder in", onClick = { onClose(); onPhone() }, end = { Chevron() })
        IcodeChoice(Icons.Outlined.Add, "Empty", "Only needs a name", onClick = { onClose(); onEmpty() }, end = { Chevron() })
    }
}

/** Inside any folder, + opens one sheet for making a folder or a file, checking duplicates as you type. */
@Composable
internal fun MakeInFolderSheet(browser: FilesBrowserState, foldersOnly: Boolean, onClose: () -> Unit) {
    val gateway = LocalICodeGateway.current
    var folder by rememberSaveable(browser.path, foldersOnly) { mutableStateOf(true) }
    var name by rememberSaveable(browser.path) { mutableStateOf("") }
    val request = rememberPendingRequest("make:${browser.path}", onClose)
    val trimmed = name.trim()
    val ignoreCase = browser.place == StoragePlace.Shared
    val taken = trimmed.isNotEmpty() && browser.items.any { it.name.equals(trimmed, ignoreCase = ignoreCase) }
    val problem = when {
        taken -> "$trimmed is there already"
        folder -> WorkspaceNameRules.workspaceFolderValidationError(name)
        else -> WorkspaceNameRules.fileValidationError(name)
    }
    val workspace = browser.workspace ?: browser.rootPath
    IcodeAskSheet(
        title = if (folder) "New folder" else "New file",
        words = "In ${browser.name}",
        onClose = onClose,
        face = {
            if (folder) SheetIcon("folder", folder = true)
            else KitIcon(Icons.Outlined.Description, IcodeColors.TextSecondary)
        },
    ) {
        if (!foldersOnly) {
            IcodeSegments(listOf(true, false), folder, { if (it) "Folder" else "File" }) {
                folder = it
                request.failure = null
            }
        }
        IcodeField(
            "Name",
            name,
            { name = it; request.failure = null },
            placeholder = if (folder) "components" else "example.ts",
            wrong = (problem ?: request.failure).takeIf { name.isNotEmpty() },
        )
        IcodeButton(
            "Create",
            {
                request.send { id ->
                    if (folder) gateway.dispatch(ICodeIntent.CreateWorkspaceFolder(trimmed, browser.path, workspace, id))
                    else gateway.dispatch(ICodeIntent.CreateFile(trimmed, browser.path, workspace, id))
                }
            },
            Modifier.fillMaxWidth(),
            enabled = problem == null,
            busy = request.waiting,
        )
    }
}
