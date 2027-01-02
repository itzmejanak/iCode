package dev.icode.mobile.ui.screens.workspace

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.BarKeyAlign
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.FileMark
import dev.icode.mobile.designsystem.IcodeBarKey
import dev.icode.mobile.designsystem.IcodeCheckbox
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeFileLine
import dev.icode.mobile.designsystem.IcodeFold
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpinner
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.gitStatusTone
import dev.icode.mobile.designsystem.rememberShownWhileBusy
import dev.icode.mobile.domain.BusyAction
import dev.icode.mobile.domain.DiagnosticRules
import dev.icode.mobile.domain.FileEntry
import dev.icode.mobile.domain.FileKind
import dev.icode.mobile.domain.GitStatusCodes
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.QuickOpenRules
import dev.icode.mobile.domain.Severity
import dev.icode.mobile.domain.files.CarryWork
import dev.icode.mobile.domain.isBusy
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.ExplorerSelection
import dev.icode.mobile.ui.FileTypeIcon
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.ui.parentName
import java.io.File

/** Scrollable Explorer body: Open Editors, carry rows, inline create/rename rows, and file tree entries. */
@Composable
internal fun ExplorerTreeList(
    actions: NavigationActions,
    selection: ExplorerSelection,
    openEditorsOpen: Boolean,
    onToggleOpenEditors: () -> Unit,
    filesOpen: Boolean,
    onToggleFiles: () -> Unit,
    showOpenEditors: Boolean,
    editing: Boolean,
    editParent: String?,
    editOldPath: String?,
    inlineEdit: @Composable (Int) -> Unit,
    selectedFolder: String?,
    highlightedPath: String,
    problemCounts: Map<String, DiagnosticRules.Count>,
    onSelectPath: (String) -> Unit,
    onMoreFor: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val layout = LocalWorkspacePreferences.current.effectiveLayout
    val root = state.activeWorkspaceLocation
    val activeDoc = state.activeDocument?.location
    val carried = state.explorer.carried
    val unsavedCount = state.openDocuments.count { it.dirty }
    val rootInteraction = remember { MutableInteractionSource() }

    LazyColumn(
        modifier.fillMaxWidth().clickable(rootInteraction, null, onClickLabel = "Select workspace root") { onSelectPath("") },
    ) {
        if (showOpenEditors) {
            item(key = "section-open-editors") {
                IcodeFold(
                    "Open Editors",
                    openEditorsOpen,
                    onToggleOpenEditors,
                    badge = if (unsavedCount > 0) "$unsavedCount unsaved" else null,
                )
            }
            if (openEditorsOpen) {
                items(state.openDocuments, key = { "open:${it.location}" }) { doc ->
                    IcodeFileLine(
                        name = doc.name,
                        picked = doc.location == activeDoc && !editing,
                        roomy = layout.roomyRows,
                        sub = QuickOpenRules.relativeFolder(doc.location, root),
                        mark = if (doc.dirty) FileMark("●", "Not saved", IcodeTone.Warning) else null,
                        end = if (!doc.dirty) ({
                            IcodeBarKey(Icons.Outlined.Close, "Close ${doc.name}", { gateway.dispatch(ICodeIntent.CloseDocument(doc.location)) }, size = IcodeSizes.IconSm, align = BarKeyAlign.End)
                        }) else null,
                        onClick = { gateway.dispatch(ICodeIntent.OpenFile(doc.location)) },
                    ) { FileTypeIcon(doc.name, folder = false, parent = parentName(doc.location)) }
                }
            }
        }
        item(key = "section-files") { IcodeFold("Files", filesOpen, onToggleFiles) }
        if (filesOpen) {
            if (carried != null) {
                item(key = "carry-top") {
                    IcodeFileLine("Top of ${state.activeWorkspace}", { onSelectPath("") }, picked = selectedFolder == root, roomy = layout.roomyRows) {
                        Icon(Icons.Outlined.ArrowUpward, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
                    }
                }
                item(key = "carry-other") {
                    IcodeFileLine(
                        "Another place",
                        { actions.navigate(Route.Workspaces) },
                        roomy = layout.roomyRows,
                        end = { Chevron(Modifier.padding(end = IcodeKit.Edge)) },
                    ) {
                        Icon(Icons.Outlined.PhoneAndroid, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
                    }
                }
            }
            if (editing && editOldPath == null && editParent == root) item(key = "inline-root-create") { inlineEdit(0) }
            items(state.files, key = { it.path }) { entry ->
                if (editing && editOldPath == entry.path) {
                    inlineEdit(entry.depth)
                } else {
                    val folder = entry.kind == FileKind.Folder
                    val ticked = selection.ticked?.let { entry.path in it }
                    val picked = when {
                        ticked != null -> ticked
                        editing -> false
                        carried != null -> entry.path == selectedFolder
                        else -> entry.path == highlightedPath
                    }
                    val moved = carried?.work == CarryWork.Move && carried.items.any { it.location == entry.path }
                    IcodeFileLine(
                        name = entry.name,
                        depth = entry.depth,
                        open = if (folder) entry.expanded else null,
                        picked = picked,
                        roomy = layout.roomyRows,
                        weak = entry.ignored,
                        faded = moved,
                        mark = explorerMark(entry, problemCounts[entry.path], layout.gitWords),
                        onToggleFold = if (folder && selection.selecting) ({ gateway.dispatch(ICodeIntent.ToggleFolder(entry.path)) }) else null,
                        onClick = {
                            when {
                                ticked != null -> selection.toggle(entry.path)
                                carried != null -> onSelectPath(entry.path)
                                folder -> gateway.dispatch(ICodeIntent.ToggleFolder(entry.path))
                                else -> gateway.dispatch(ICodeIntent.OpenFile(entry.path))
                            }
                            onSelectPath(entry.path)
                        },
                        onLongClick = {
                            if (ticked != null) selection.toggle(entry.path) else onMoreFor(entry.path)
                            onSelectPath(entry.path)
                        },
                        onMore = if (picked && !selection.selecting && carried == null && !editing) ({ onMoreFor(entry.path) }) else null,
                    ) {
                        when {
                            ticked != null -> IcodeCheckbox(ticked, onCheckedChange = null, modifier = Modifier.size(IcodeSizes.IconMd))
                            rememberShownWhileBusy(state.isBusy(BusyAction.OpenFile, entry.path)) -> IcodeSpinner(size = IcodeSizes.IconMd)
                            else -> FileTypeIcon(entry.name.substringAfterLast('/'), folder, open = entry.expanded, parent = parentName(entry.path))
                        }
                    }
                    if (editing && editOldPath == null && editParent == entry.path) inlineEdit(entry.depth + 1)
                }
            }
        }
    }
}

internal fun explorerMark(entry: FileEntry, problems: DiagnosticRules.Count?, words: Boolean): FileMark? {
    if (entry.ignored) return null
    val folder = entry.kind == FileKind.Folder
    val status = entry.gitStatus
    if (status == GitStatusCodes.CONFLICTED) return FileMark(if (words) "conflict" else if (folder) "●" else "!", "In conflict", IcodeTone.Error)
    if (problems?.worst == Severity.Error) return FileMark(if (words) if (folder) "errors" else "${problems.count} errors" else if (folder) "●" else problems.count.toString(), "Has errors", IcodeTone.Error)
    if (status == null) return null
    val word = when (status) {
        GitStatusCodes.MODIFIED -> "modified"
        GitStatusCodes.UNTRACKED, GitStatusCodes.ADDED -> "new"
        GitStatusCodes.DELETED -> "deleted"
        else -> status
    }
    val label = if (words) if (folder) "changed" else word else if (folder) "●" else if (status == GitStatusCodes.UNTRACKED) "U" else status
    return FileMark(label, word, gitStatusTone(status))
}

internal fun siblingNamesOf(files: List<FileEntry>, parent: String, root: String?): Set<String> {
    if (parent == root) return files.filter { it.depth == 0 }.map { it.name.substringBefore('/') }.toSet()
    val index = files.indexOfFirst { it.path == parent }
    if (index < 0) return emptySet()
    val depth = files[index].depth
    return files.drop(index + 1).takeWhile { it.depth > depth }.filter { it.depth == depth + 1 }.map { it.name.substringBefore('/') }.toSet()
}

internal fun readDiskSiblings(parent: String): Set<String> = File(parent).list()?.toSet().orEmpty()
