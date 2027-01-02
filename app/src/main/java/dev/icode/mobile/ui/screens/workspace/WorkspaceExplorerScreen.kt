package dev.icode.mobile.ui.screens.workspace

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.BarKeyAlign
import dev.icode.mobile.designsystem.BarLeave
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeBarKey
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeEmpty
import dev.icode.mobile.designsystem.IcodeHeadAction
import dev.icode.mobile.designsystem.IcodeInlineFileEdit
import dev.icode.mobile.designsystem.IcodeLines
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTop
import dev.icode.mobile.domain.DiagnosticRules
import dev.icode.mobile.domain.FileEntry
import dev.icode.mobile.domain.FileKind
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.ToolsLayout
import dev.icode.mobile.domain.WorkspaceNameRules
import dev.icode.mobile.domain.WorkspaceTool
import dev.icode.mobile.domain.files.CarryWork
import dev.icode.mobile.domain.files.FileSelection
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.CarryBar
import dev.icode.mobile.ui.FileTypeIcon
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.ui.LocalWorkspaceSignals
import dev.icode.mobile.ui.among
import dev.icode.mobile.ui.rememberPendingRequest
import dev.icode.mobile.ui.rememberSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The workspace Explorer in its shared [WorkspaceFrame] (design/v2/workspace/Tree Redesign.html):
 * Open Editors, inline file/folder naming and rename, multi-select, carry rows, and inline quick search.
 */
@Composable
fun WorkspaceExplorerScreen(actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val signals = LocalWorkspaceSignals.current
    val layout = LocalWorkspacePreferences.current.effectiveLayout
    val root = state.activeWorkspaceLocation
    var selectedPath by rememberSaveable(state.activePath) { mutableStateOf(state.initialExplorerSelection.orEmpty()) }
    var openEditorsOpen by rememberSaveable(state.activePath) { mutableStateOf(true) }
    var filesOpen by rememberSaveable(state.activePath) { mutableStateOf(true) }
    var quickSearchOpen by rememberSaveable(state.activePath) { mutableStateOf(false) }
    var quickQuery by rememberSaveable(state.activePath) { mutableStateOf("") }
    var editParent by rememberSaveable(state.activePath) { mutableStateOf<String?>(null) }
    var editFolder by rememberSaveable(state.activePath) { mutableStateOf(false) }
    var editOldPath by rememberSaveable(state.activePath) { mutableStateOf<String?>(null) }
    var editName by rememberSaveable(state.activePath) { mutableStateOf("") }
    var actionsFor by rememberSaveable { mutableStateOf<String?>(null) }
    var placeSheetOpen by rememberSaveable { mutableStateOf(false) }
    var layoutSheetOpen by rememberSaveable { mutableStateOf(false) }
    val clearEdit = { editParent = null; editOldPath = null; editName = "" }
    val editRequest = rememberPendingRequest(Triple(editParent, editOldPath, editFolder)) { clearEdit() }
    val editing = editParent != null
    val selection = rememberSelection(state.activePath)
    val covered = selection.among(state.files) { it.path }?.let { ticked ->
        FileSelection.covering(ticked.map { it.path }).mapNotNull { path -> ticked.firstOrNull { it.path == path } }
    }
    val allPaths = state.files.map { it.path }
    val allChosen = selection.selecting && allPaths.isNotEmpty() && selection.ticked.orEmpty().size == allPaths.size
    val activeDoc = state.activeDocument?.location
    LaunchedEffect(activeDoc) { if (activeDoc != null) selectedPath = activeDoc }
    val carried = state.explorer.carried
    val selectedFolder = creationParentLocation(root, selectedPath, state.files)
    val folderName = selectedFolder?.let { if (it == root) state.activeWorkspace else it.substringAfterLast('/') }.orEmpty()
    val startCreate: (String?, Boolean) -> Unit = { parent, folder ->
        val target = parent ?: root
        if (target != null) {
            filesOpen = true
            if (target != root && state.files.firstOrNull { it.path == target }?.expanded == false) {
                gateway.dispatch(ICodeIntent.ToggleFolder(target))
            }
            editParent = target
            editFolder = folder
            editOldPath = null
            editName = ""
            editRequest.failure = null
        }
    }
    val startRename: (FileEntry) -> Unit = { entry ->
        editParent = entry.path.substringBeforeLast('/')
        editFolder = entry.kind == FileKind.Folder
        editOldPath = entry.path
        editName = entry.path.substringAfterLast('/')
        editRequest.failure = null
    }
    LaunchedEffect(signals.pendingNewFile, root) {
        if (signals.pendingNewFile && root != null) {
            signals.pendingNewFile = false
            startCreate(selectedFolder, false)
        }
    }
    DisposableEffect(signals) { onDispose { signals.pendingNewFile = false } }

    if (quickSearchOpen) {
        WorkspaceQuickSearch(
            activeTool = WorkspaceTool.Explorer,
            actions = actions,
            query = quickQuery,
            onQuery = { quickQuery = it },
            onLeave = { quickSearchOpen = false; quickQuery = "" },
            onNewFile = { startCreate(selectedFolder, false) },
        )
        return
    }

    BackHandler(enabled = selection.selecting || editing) { if (editing) clearEdit() else selection.leave() }
    val problemCounts = remember(state.diagnostics, state.languageDiagnostics, root) { DiagnosticRules.countsByLocation(state.problems, root) }
    val sheetEntries = if (selection.sheet) covered.orEmpty() else listOfNotNull(state.files.firstOrNull { it.path == actionsFor })
    val emptyWorkspace = state.files.isEmpty() && root != null && carried == null && !editing
    val currentName = editOldPath?.substringAfterLast('/')
    val diskSiblings by produceState(emptySet<String>(), editParent) {
        value = editParent?.let { parent -> withContext(Dispatchers.IO) { readDiskSiblings(parent) } }.orEmpty()
    }
    val siblings = remember(state.files, editParent, root, diskSiblings) {
        editParent?.let { siblingNamesOf(state.files, it, root) + diskSiblings }.orEmpty()
    }
    val editError = if (editing) WorkspaceNameRules.inlineNameError(editName, editFolder, siblings, currentName) else null
    val canConfirm = editing && editError == null && editName.trim().isNotEmpty() && (currentName == null || editName.trim() != currentName) && !editRequest.waiting
    val submitEdit = {
        val parent = editParent
        val trimmed = editName.trim()
        if (parent != null && root != null && canConfirm) {
            editRequest.send { id ->
                val old = editOldPath
                when {
                    old != null -> gateway.dispatch(ICodeIntent.RenameWorkspaceItem(old, trimmed, id))
                    editFolder -> gateway.dispatch(ICodeIntent.CreateWorkspaceFolder(trimmed, parent, root, id))
                    else -> gateway.dispatch(ICodeIntent.CreateFile(trimmed, parent, root, id))
                }
            }
        }
    }
    val inlineEdit: @Composable (Int) -> Unit = { depth ->
        IcodeInlineFileEdit(
            value = editName,
            onValueChange = { editName = it; editRequest.failure = null },
            placeholder = if (editFolder) "Name of the folder" else "Name of the file",
            depth = depth,
            folder = editFolder,
            canConfirm = canConfirm,
            busy = editRequest.waiting,
            error = editRequest.failure ?: editError.takeIf { editName.isNotEmpty() },
            onConfirm = submitEdit,
            onCancel = clearEdit,
            roomy = layout.roomyRows,
        ) {
            FileTypeIcon(editName.ifBlank { if (editFolder) "folder" else "file" }, folder = editFolder, open = false, parent = editParent?.substringAfterLast('/'))
        }
    }

    WorkspaceFrame(
        activeTool = WorkspaceTool.Explorer,
        actions = actions,
        onBack = if (selection.selecting) selection::leave else { { actions.navigate(Route.LauncherHome) } },
        leaving = if (selection.selecting) BarLeave.Selection else BarLeave.Back,
        showStatusBar = !selection.selecting,
        showBottomTools = !selection.selecting,
        head = { back ->
            val title = if (selection.selecting) (covered?.size ?: 0).let { if (it > 0) "$it chosen" else "Choose" } else state.activeWorkspace
            IcodeTop(title, back) {
                if (selection.selecting) {
                    IcodeHeadAction(if (allChosen) "None" else "All") { selection.start(if (allChosen) emptyList() else allPaths) }
                } else {
                    if (!emptyWorkspace && carried == null) {
                        IcodeBarKey(Icons.Outlined.Search, "Find a file", { quickSearchOpen = true }, wide = IcodeLines.Beside)
                    }
                    if (carried == null) {
                        IcodeBarKey(Icons.AutoMirrored.Outlined.NoteAdd, "New File", { startCreate(selectedFolder, false) }, wide = IcodeLines.Beside)
                    }
                    IcodeBarKey(Icons.Outlined.MoreVert, "More of the Explorer", { placeSheetOpen = true }, align = BarKeyAlign.End)
                }
            }
        },
        barOverride = if (selection.selecting) {
            {
                val locations = covered.orEmpty().map { it.path }
                ExplorerSelectionBar(
                    any = locations.isNotEmpty(),
                    onCopy = { gateway.dispatch(FilesIntent.Carry(CarryWork.Copy, locations)); selection.leave() },
                    onMove = { gateway.dispatch(FilesIntent.Carry(CarryWork.Move, locations)); selection.leave() },
                    onDelete = { gateway.dispatch(FilesIntent.Trash(locations)); selection.leave() },
                    onMore = { selection.sheet = true },
                )
            }
        } else null,
        newsOverride = when {
            selection.selecting || editing -> ({})
            carried != null && selectedFolder != null -> {
                { CarryBar(carried, selectedFolder, folderName, top = false, onPlace = { gateway.dispatch(FilesIntent.PlaceHere(selectedFolder)) }, last = !layout.statusBar && layout.tools != ToolsLayout.Bottom) }
            }
            else -> null
        },
    ) {
        if (emptyWorkspace) {
            IcodeEmpty("Nothing in here yet", "Say what you want to build, or start with a file.", PearState.Hello) {
                Row(horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                    IcodeButton("Ask the Assistant", { actions.navigate(Route.Assistant) })
                    IcodeButton("New File", { startCreate(root, false) }, tone = ButtonTone.Other)
                }
            }
        } else {
            ExplorerTreeList(
                actions = actions,
                selection = selection,
                openEditorsOpen = openEditorsOpen,
                onToggleOpenEditors = { openEditorsOpen = !openEditorsOpen },
                filesOpen = filesOpen,
                onToggleFiles = { filesOpen = !filesOpen },
                showOpenEditors = layout.openEditors && !selection.selecting && carried == null && state.openDocuments.isNotEmpty(),
                editing = editing,
                editParent = editParent,
                editOldPath = editOldPath,
                inlineEdit = inlineEdit,
                selectedFolder = selectedFolder,
                highlightedPath = selectedPath.ifEmpty { activeDoc.orEmpty() },
                problemCounts = problemCounts,
                onSelectPath = { selectedPath = it },
                onMoreFor = { actionsFor = it },
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (sheetEntries.isNotEmpty()) {
        ExplorerItemSheet(
            entries = sheetEntries,
            actions = actions,
            onSelect = selection::start.takeUnless { selection.sheet },
            onInlineRename = startRename,
            onCreateIn = startCreate,
            onInvert = if (selection.sheet) ({ selection.start(FileSelection.inverted(selection.ticked.orEmpty().toSet(), allPaths).toList()) }) else null,
            onActed = selection.acted,
            onClose = { actionsFor = null; selection.sheet = false },
            onLostText = { actions.navigate(Route.DocumentRecovery) },
        )
    }
    if (placeSheetOpen) ExplorerPlaceSheet(actions, { startCreate(selectedFolder, true) }, { selection.start(emptyList()) }, { layoutSheetOpen = true }, { placeSheetOpen = false })
    if (layoutSheetOpen) WorkspaceLayoutSheet(onClose = { layoutSheetOpen = false })
}

/** A selected file targets its containing visible directory; a folder targets itself. */
internal fun creationParentLocation(root: String?, selectedPath: String, files: List<FileEntry>): String? {
    val index = files.indexOfFirst { it.path == selectedPath }
    if (index < 0) return root
    val selected = files[index]
    if (selected.kind == FileKind.Folder) return selected.path
    return files.take(index).lastOrNull { it.kind == FileKind.Folder && it.depth == selected.depth - 1 }?.path ?: root
}
