package dev.icode.mobile.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.FlipToBack
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.icode.mobile.designsystem.IcodeActionMenu
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeMenuAction
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.files.ArchiveFormats
import dev.icode.mobile.domain.files.CarryWork
import dev.icode.mobile.domain.files.HeldItem
import dev.icode.mobile.domain.files.ItemInUse

/** One item as its actions need it: where it is, its name, whether a folder or a whole workspace, and its runtime path. */
data class ActionTarget(val location: String, val name: String, val folder: Boolean, val runtimePath: String, val workspace: Boolean = false) {
    val held: HeldItem get() = HeldItem(location, name, folder, workspace)
}

/**
 * What opens a page of the item sheet (docs/workspaces-and-files.md): Pack into one file — none
 * where a selection spans folders — and Details.
 */
class SheetPageActions(val compress: (() -> Unit)?, val properties: () -> Unit)

/** What the v2 item sheet draws: four tiles, any reason the item is held, and the lines beneath. */
data class ItemSheetActions(val tiles: List<IcodeMenuAction>, val lines: List<IcodeMenuAction>, val held: ItemInUse?)

/**
 * The one owner of the actions on files and folders (docs/workspaces-and-files.md): every
 * explorer and the home screen show the same four tiles and ordered lines in the v2 item sheet
 * ([ItemSheet]), graying Move, Rename and Delete before the tap whenever [ItemInUse] blocks them.
 */
object FileItemActions {
    /** Multi-selection sheet action that flips which items are ticked without leaving selection. */
    internal const val INVERT_LABEL = "Choose the others"

    fun of(
        context: Context,
        dispatch: (ICodeIntent) -> Unit,
        targets: List<ActionTarget>,
        snapshot: ICodeSnapshot,
        onRename: (() -> Unit)?,
        pages: SheetPageActions,
        open: IcodeMenuAction? = null,
        openTerminal: (() -> Unit)? = null,
        showInList: (() -> Unit)? = null,
        onMakeWorkspace: (() -> Unit)? = null,
        onSelect: ((List<String>) -> Unit)? = null,
        onInvert: (() -> Unit)? = null,
        onCarried: (() -> Unit)? = null,
        extraLeading: List<IcodeMenuAction> = emptyList(),
    ): ItemSheetActions {
        val one = targets.singleOrNull()
        val locations = targets.map { it.location }
        val files = targets.filterNot { it.folder }
        val folders = targets.filter { it.folder }
        val archives = files.mapNotNull { target -> ArchiveFormats.of(target.name)?.let { target to it } }
        val blocked = targets.firstNotNullOfOrNull { ItemInUse.of(snapshot, it.location, whole = it.workspace) }
        val held = blocked ?: ItemInUse("They are in several folders", "Rename and Pack work in one").takeIf { targets.size > 1 && onRename == null }
        fun carry(work: CarryWork) {
            dispatch(FilesIntent.Carry(work, locations))
            onCarried?.invoke()
        }
        val tiles = listOf(
            IcodeMenuAction("Copy", Icons.Outlined.ContentCopy, { carry(CarryWork.Copy) }),
            IcodeMenuAction("Move", Icons.AutoMirrored.Outlined.DriveFileMove, { carry(CarryWork.Move) }, enabled = blocked == null),
            IcodeMenuAction("Rename", Icons.Outlined.Edit, { onRename?.invoke() }, enabled = blocked == null && onRename != null, opensPage = true),
            IcodeMenuAction("Delete", Icons.Outlined.DeleteOutline, { dispatch(FilesIntent.Trash(locations)) }, enabled = blocked == null, destructive = true),
        )
        val lines = buildList {
            addAll(extraLeading)
            open?.let(::add)
            openTerminal?.let { add(IcodeMenuAction("Open in the terminal", Icons.Outlined.Terminal, it)) }
            showInList?.let { add(IcodeMenuAction(if (one?.workspace == true) "Show its files" else "Show in its folder", Icons.Outlined.FolderCopy, it)) }
            onMakeWorkspace?.let { add(IcodeMenuAction(if (one != null) "Make it a workspace" else "Make them workspaces", Icons.Outlined.Download, it, opensPage = true)) }
            if (archives.size == targets.size && archives.isNotEmpty()) {
                val unreadable = archives.firstNotNullOfOrNull { it.second.unreadable }
                if (unreadable == null) {
                    add(IcodeMenuAction("Unpack here", Icons.Outlined.Unarchive, { dispatch(FilesIntent.Extract(locations)) }))
                    add(IcodeMenuAction("Unpack elsewhere", Icons.AutoMirrored.Outlined.DriveFileMove, { carry(CarryWork.Unpack) }))
                } else {
                    add(IcodeMenuAction("Unpack", Icons.Outlined.Unarchive, {}, enabled = false, detail = unreadable, detailTone = IcodeTone.Warning))
                }
            }
            if (one != null && !one.folder) add(IcodeMenuAction("Open in another app", Icons.AutoMirrored.Outlined.OpenInNew, { SharedFiles.open(context, one.location, dispatch) }))
            if (files.isNotEmpty() && folders.isEmpty()) {
                add(IcodeMenuAction(if (one != null) "Share" else "Share the files", Icons.Outlined.Share, { SharedFiles.share(context, files.map { it.location }, dispatch) }))
            }
            add(IcodeMenuAction("Duplicate", Icons.Outlined.FileCopy, { dispatch(FilesIntent.Duplicate(locations)) }))
            if (archives.size < targets.size) {
                pages.compress?.let { add(IcodeMenuAction("Pack into one file", Icons.Outlined.Archive, it, opensPage = true)) }
            }
            if (folders.isNotEmpty()) {
                val unpinned = folders.filterNot { folder -> snapshot.explorer.favorites.any { it.location == folder.location } }
                val what = when {
                    one == null -> if (folders.size == 1) " the folder" else " the folders"
                    one.workspace -> " in Files"
                    else -> ""
                }
                add(
                    if (unpinned.isEmpty()) {
                        IcodeMenuAction("Unpin$what", Icons.Outlined.Star, { folders.forEach { dispatch(FilesIntent.Favorite(it.location, pinned = false)) } })
                    } else {
                        IcodeMenuAction("Pin$what", Icons.Outlined.StarBorder, { unpinned.forEach { dispatch(FilesIntent.Favorite(it.location, pinned = true)) } })
                    },
                )
            }
            add(copyPath(context, targets.joinToString("\n") { it.runtimePath }, dispatch, many = one == null))
            add(IcodeMenuAction("Details", Icons.Outlined.Info, pages.properties, opensPage = true))
            onSelect?.let { select -> add(IcodeMenuAction("Choose several", Icons.Outlined.Checklist, { select(locations) })) }
            onInvert?.let { invert -> add(IcodeMenuAction(INVERT_LABEL, Icons.Outlined.FlipToBack, invert)) }
        }
        return ItemSheetActions(tiles, lines, held)
    }

    /** Copy path: the runtime path, or for [many] their paths one to a line. */
    fun copyPath(context: Context, runtimePath: String, dispatch: (ICodeIntent) -> Unit, many: Boolean = false) =
        if (many) IcodeMenuAction("Copy the paths", Icons.Outlined.Link, { copyText(context, "Paths", runtimePath, "Paths copied", dispatch) })
        else IcodeMenuAction("Copy the path", Icons.Outlined.Link, { copyText(context, "Path", runtimePath, "Path copied", dispatch) })

    /** What + makes in the folder shown: New folder, and New file where a file can go. */
    fun creation(onNewFile: (() -> Unit)?, onNewFolder: () -> Unit): List<IcodeMenuAction> =
        listOfNotNull(
            IcodeMenuAction("New folder", Icons.Outlined.CreateNewFolder, onNewFolder),
            onNewFile?.let { IcodeMenuAction("New file", Icons.Outlined.Description, it) },
        )

    /** Open, for a file: into the editor. */
    fun openFile(onOpen: () -> Unit) = IcodeMenuAction("Open", Icons.Outlined.Description, onOpen)
}

/** + in the Explorer's top bar, and the [actions] it offers ([FileItemActions.creation]). */
@Composable
fun NewItemButton(contentDescription: String, actions: List<IcodeMenuAction>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Outlined.Add, contentDescription = contentDescription, tint = IcodeColors.TextPrimary)
        }
        IcodeActionMenu(expanded = open, onDismiss = { open = false }, actions = actions)
    }
}
