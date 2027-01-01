package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import dev.icode.mobile.designsystem.BarKeyAlign
import dev.icode.mobile.designsystem.BarLeave
import dev.icode.mobile.designsystem.BottomTabEntry
import dev.icode.mobile.designsystem.IcodeBarKey
import dev.icode.mobile.designsystem.IcodeBottomTabs
import dev.icode.mobile.designsystem.IcodeBreadcrumb
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeHeadAction
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeLines
import dev.icode.mobile.designsystem.IcodePinPill
import dev.icode.mobile.designsystem.IcodeSearch
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.WorkspaceNow
import dev.icode.mobile.domain.WorkspaceWork
import dev.icode.mobile.domain.files.BrowsedItem
import dev.icode.mobile.domain.files.Crumb
import dev.icode.mobile.domain.files.ExplorerView
import dev.icode.mobile.domain.files.FavoriteFolder
import dev.icode.mobile.domain.files.FilesRules
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.domain.files.TrashRules
import dev.icode.mobile.domain.files.TrashedItem
import dev.icode.mobile.ui.screens.workspace.icon

/** Top bar for Files: choosing header (✕, count, All/None) or folder/view header with breadcrumb, +, Search, Look (sliders), or Empty. */
@Composable
internal fun FilesTopBar(
    selecting: Boolean,
    chosenCount: Int,
    allChosen: Boolean,
    onLeaveSelection: () -> Unit,
    onToggleAll: () -> Unit,
    title: String,
    subtitle: String?,
    way: Pair<Boolean, List<Crumb>>?,
    onCrumb: (String) -> Unit,
    onBack: () -> Unit,
    canCreate: Boolean,
    onCreate: () -> Unit,
    canSearch: Boolean,
    searching: Boolean,
    onToggleSearch: () -> Unit,
    canLook: Boolean,
    onOpenLook: () -> Unit,
    showEmpty: Boolean,
    onEmptyTrash: () -> Unit,
) {
    if (selecting) {
        IcodeTopBar(
            title = if (chosenCount > 0) "$chosenCount chosen" else "Choose",
            onBack = onLeaveSelection,
            leaving = BarLeave.Selection,
            actions = { IcodeHeadAction(if (allChosen) "None" else "All", onToggleAll) },
        )
    } else {
        IcodeTopBar(
            title = title,
            subtitle = subtitle,
            onBack = onBack,
            subtitleContent = way?.takeIf { it.second.isNotEmpty() }?.let { { FolderWay(it, onCrumb) } },
            actions = {
                if (canCreate) IcodeBarKey(Icons.Outlined.Add, "New", onCreate, wide = IcodeLines.Beside, tint = IcodeColors.TextPrimary)
                if (canSearch) IcodeBarKey(
                    Icons.Outlined.Search,
                    if (searching) "Close search" else "Search",
                    onToggleSearch,
                    wide = if (canLook) IcodeLines.Beside else IcodeLines.End,
                    tint = IcodeColors.TextPrimary,
                    align = if (canLook) BarKeyAlign.Center else BarKeyAlign.End,
                )
                if (canLook) IcodeBarKey(Icons.Outlined.Tune, "How it looks", onOpenLook, wide = IcodeLines.End, tint = IcodeColors.TextPrimary, align = BarKeyAlign.End)
                if (showEmpty) IcodeBarKey(Icons.Outlined.DeleteSweep, "Empty Trash", onEmptyTrash, wide = IcodeLines.End, tint = IcodeColors.Error, align = BarKeyAlign.End)
            },
        )
    }
}

/** The folders above the one shown, each a tap away; whether the first of them are left out, and those that stand. */
@Composable
internal fun FolderWay(way: Pair<Boolean, List<Crumb>>, onCrumb: (String) -> Unit) =
    IcodeBreadcrumb(way.second.map { it.label }, onCrumb = { onCrumb(way.second[it].location) }, trimmed = way.first)

/** Pinned folders strip at the top of Workspaces and This phone. */
@Composable
internal fun PinnedFoldersRow(favorites: List<FavoriteFolder>, onOpen: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = IcodeKit.Edge, vertical = IcodeSpacing.Space2),
        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
    ) {
        favorites.forEach { fav -> IcodePinPill(fav.name, Icons.Outlined.StarBorder, { onOpen(fav.location) }) }
    }
}

/** Files' four bottom places (design/v2/entry/Files Redesign.html); Recent and Trash pause while carrying. */
@Composable
internal fun FilesBottomBar(
    view: ExplorerView?,
    place: StoragePlace?,
    carrying: Boolean,
    onPlace: (StoragePlace) -> Unit,
    onView: (ExplorerView) -> Unit,
) {
    IcodeBottomTabs(
        listOf(
            BottomTabEntry(Icons.Outlined.Folder, StoragePlace.Private.label, active = view == null && place == StoragePlace.Private) { onPlace(StoragePlace.Private) },
            BottomTabEntry(Icons.Outlined.PhoneAndroid, StoragePlace.Shared.label, active = view == null && place == StoragePlace.Shared) { onPlace(StoragePlace.Shared) },
            BottomTabEntry(Icons.Outlined.Schedule, ExplorerView.Recent.title, active = view == ExplorerView.Recent, enabled = !carrying) { onView(ExplorerView.Recent) },
            BottomTabEntry(Icons.Outlined.DeleteOutline, ExplorerView.Trash.title, active = view == ExplorerView.Trash, enabled = !carrying) { onView(ExplorerView.Trash) },
        ),
    )
}

/** Selection actions at the bottom of Files: Bring Back & Delete for Good in Trash; Copy, Move, Delete, More elsewhere. */
@Composable
internal fun FilesSelectionBar(
    trash: Boolean,
    any: Boolean,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onMore: () -> Unit,
    onRestore: () -> Unit,
) {
    val entries = if (trash) {
        listOf(
            BottomTabEntry(Icons.Outlined.RestoreFromTrash, "Bring Back", enabled = any, strong = true, onClick = onRestore),
            BottomTabEntry(Icons.Outlined.DeleteOutline, "Delete for Good", enabled = any, strong = true, onClick = onDelete),
        )
    } else {
        listOf(
            BottomTabEntry(Icons.Outlined.ContentCopy, "Copy", enabled = any, strong = true, onClick = onCopy),
            BottomTabEntry(Icons.AutoMirrored.Outlined.DriveFileMove, "Move", enabled = any, strong = true, onClick = onMove),
            BottomTabEntry(Icons.Outlined.DeleteOutline, "Delete", enabled = any, strong = true, onClick = onDelete),
            BottomTabEntry(Icons.Outlined.MoreVert, "More", enabled = any, strong = true, onClick = onMore),
        )
    }
    IcodeBottomTabs(entries, tabs = false)
}

/** What stands for each view: in Manage storage and Storage settings. */
internal val ExplorerView.icon: ImageVector
    get() = when (this) {
        ExplorerView.Recent -> Icons.Outlined.History
        ExplorerView.Trash -> Icons.Outlined.DeleteOutline
        is ExplorerView.Category -> category.icon
        is ExplorerView.Largest -> Icons.Outlined.Straighten
        is ExplorerView.Duplicates -> Icons.Outlined.FileCopy
    }

/** 🔍's field, under the bar, ready to type in. */
@Composable
internal fun SearchField(query: String, placeholder: String, onQuery: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    IcodeSearch(query, onQuery, placeholder, Modifier.padding(horizontal = IcodeKit.Edge, vertical = IcodeSpacing.Space2), inputModifier = Modifier.focusRequester(focus))
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** Row detail line for a folder, workspace root, Trash, or gathered view item. */
internal fun filesRowDetail(
    item: BrowsedItem,
    view: ExplorerView?,
    top: Boolean,
    state: ICodeSnapshot,
    trashed: Map<String, TrashedItem>,
    now: Long,
): String = when {
    view == ExplorerView.Trash -> trashed[item.location]?.let { TrashRules.rowDetail(it, now) } ?: FilesRules.gatheredDetail(item, now, size = true)
    view != null -> FilesRules.gatheredDetail(item, now, size = view is ExplorerView.Largest || view is ExplorerView.Category)
    top -> WorkspaceNow.of(item.location, state)?.takeIf { it.work != WorkspaceWork.Open }?.line ?: FilesRules.workspaceDetail(item, now, open = item.location == state.activeWorkspaceLocation)
    else -> FilesRules.itemDetail(item, now)
}

/** Row detail tone: highlights live workspace work or unsaved warnings at Workspaces' root. */
internal fun filesRowDetailTone(item: BrowsedItem, top: Boolean, state: ICodeSnapshot): IcodeTone =
    when (if (top) WorkspaceNow.of(item.location, state)?.work else null) {
        WorkspaceWork.Asks, WorkspaceWork.Unsaved -> IcodeTone.Warning
        WorkspaceWork.Works, WorkspaceWork.Git -> IcodeTone.Accent
        else -> IcodeTone.Neutral
    }
