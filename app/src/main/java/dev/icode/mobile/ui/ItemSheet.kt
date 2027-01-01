package dev.icode.mobile.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeFactRow
import dev.icode.mobile.designsystem.IcodeField
import dev.icode.mobile.designsystem.IcodeIconKey
import dev.icode.mobile.designsystem.IcodeItemSheet
import dev.icode.mobile.designsystem.IcodeJob
import dev.icode.mobile.designsystem.IcodeLoadingLine
import dev.icode.mobile.designsystem.IcodeMenuAction
import dev.icode.mobile.designsystem.IcodeOption
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.designsystem.rememberSheetPages
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.WorkspaceNameRules
import dev.icode.mobile.domain.files.ArchiveFormats
import dev.icode.mobile.domain.files.CarryWork
import dev.icode.mobile.domain.files.CompressFormat
import dev.icode.mobile.domain.files.FileProperties
import dev.icode.mobile.domain.files.FileWords
import dev.icode.mobile.domain.files.ItemInUse
import dev.icode.mobile.domain.files.PropertyRow
import dev.icode.mobile.domain.news.NewsWay

/** The pages an item's or a selection's sheet opens within itself (docs/workspaces-and-files.md). */
internal enum class ItemPage { Rename, Compress, Properties }

/**
 * The folder a sheet acts in: its name — null at a place's top — and runtime path, the
 * names in it, and whether it ignores case, as phone storage does.
 */
internal class SheetFolder(val name: String?, val runtimePath: String, val names: Set<String>, val ignoreCase: Boolean)

/**
 * The one v2 sheet of actions on files and folders, wherever they are listed: the file
 * explorer's, the IDE's tree, and the home screen's workspaces. Already wraps itself in
 * [dev.icode.mobile.designsystem.IcodeModalSheet], so callers invoke it directly.
 */
@Composable
internal fun ItemSheet(
    targets: List<ActionTarget>,
    title: String,
    detail: String,
    leading: @Composable () -> Unit,
    onClose: () -> Unit,
    folder: SheetFolder? = null,
    branch: String? = null,
    onActed: () -> Unit = {},
    onPackCarried: (() -> Unit)? = null,
    onLostText: () -> Unit = {},
    actions: (rename: (() -> Unit)?, pages: SheetPageActions) -> ItemSheetActions,
) {
    val pages = rememberSheetPages<ItemPage>(targets.map { it.location })
    val one = targets.singleOrNull()
    val byFolder = one != null || folder != null
    when (pages.current) {
        null -> {
            val model = actions(
                { pages.open(ItemPage.Rename) }.takeIf { byFolder },
                SheetPageActions({ pages.open(ItemPage.Compress) }.takeIf { byFolder }, { pages.open(ItemPage.Properties) }),
            )
            fun List<IcodeMenuAction>.acted() = map { action ->
                if (action.opensPage || action.label == FileItemActions.INVERT_LABEL) action
                else action.copy(onClick = { action.onClick(); onActed() })
            }
            IcodeItemSheet(
                title = title,
                words = detail,
                tiles = model.tiles.acted(),
                lines = model.lines.acted(),
                onClose = onClose,
                held = model.held?.let { held -> { HeldRow(held, onLostText, onClose) } },
                lead = leading,
            )
        }
        ItemPage.Rename -> if (one != null) RenamePage(one, leading, pages.back, onClose) else folder?.let { BatchRenamePage(targets, it, pages.back, onClose) }
        ItemPage.Compress -> CompressPage(targets, folder, onActed, onPackCarried, pages.back, onClose)
        ItemPage.Properties -> PropertiesPage(targets, one?.runtimePath ?: folder?.runtimePath, title, detail.takeIf { one == null }, branch, leading, pages.back, onClose)
    }
}

@Composable
private fun HeldRow(held: ItemInUse, onLostText: () -> Unit, onClose: () -> Unit) {
    val gateway = LocalICodeGateway.current
    IcodeJob(
        icon = Icons.Outlined.Schedule,
        title = held.title,
        words = held.words,
        fraction = 1f,
        tone = IcodeTone.Warning,
        opens = false,
        end = {
            held.helps?.let { step ->
                IcodeButton(
                    step.label,
                    onClick = {
                        when (val way = step.way) {
                            is NewsWay.Ask -> {
                                gateway.dispatch(way.intent)
                                if (way.intent is ICodeIntent.OpenWorkspace || way.intent is ICodeIntent.OpenFile || way.intent is ICodeIntent.ShowTerminalSession) {
                                    onClose()
                                }
                            }
                            NewsWay.LostText -> {
                                onClose()
                                onLostText()
                            }
                            else -> Unit
                        }
                    },
                    mini = true,
                )
            }
        },
    )
}

/** What leads an item sheet's head when it is no one file or folder: a selection's icon. */
@Composable
internal fun SheetIcon(icon: ImageVector, tint: Color) {
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(IcodeSizes.IconXl))
}

/** What leads a file's or a folder's sheet: its icon as its row draws it, [location] giving the folder it is in. */
@Composable
internal fun SheetIcon(name: String, folder: Boolean, location: String? = null) =
    FileTypeIcon(name, folder, size = IcodeSizes.IconXl, parent = location?.let(::parentName))

/** Rename: the new name as it is typed, checked by the same rules as everywhere; done, the sheet closes. */
@Composable
private fun RenamePage(target: ActionTarget, leading: @Composable () -> Unit, onBack: (() -> Unit)?, onClose: () -> Unit) {
    val gateway = LocalICodeGateway.current
    val form = rememberRenameForm(target.location, target.name, target.folder, target.workspace, onClose)
    IcodeAskSheet("Rename", if (target.workspace) "Its chats and settings come along" else target.name, onClose = onBack ?: onClose, face = leading) {
        IcodeField(
            label = "Name",
            value = form.name,
            onValueChange = { form.name = it; form.request.failure = null },
            wrong = (form.problem ?: form.request.failure).takeIf { form.name.isNotEmpty() },
            literal = form.workspace,
        )
        IcodeButton("Rename", { form.send(gateway::dispatch) }, Modifier.fillMaxWidth(), enabled = form.ready, busy = form.request.waiting)
    }
}

/**
 * Pack into one file: what kind, its name, and where it goes — beside what is packed, or from Workspaces, where only
 * folders go, to the phone's downloads; a tap on that carries it to another folder ([onPackCarried] shows one).
 */
@Composable
private fun CompressPage(
    targets: List<ActionTarget>,
    folder: SheetFolder?,
    onActed: () -> Unit,
    onPackCarried: (() -> Unit)?,
    onBack: (() -> Unit)?,
    onClose: () -> Unit,
) {
    val gateway = LocalICodeGateway.current
    val locations = targets.map { it.location }
    val one = targets.singleOrNull()
    var format by rememberSaveable(locations) { mutableStateOf(CompressFormat.Zip) }
    var name by rememberSaveable(locations) { mutableStateOf(ArchiveFormats.archiveName(one?.let { it.name to it.folder }, folder?.name)) }
    val problem = WorkspaceNameRules.fileValidationError(name.trim() + format.extension)
    val workspaces = targets.any { it.workspace }
    val mayWrite = !workspaces || LocalICodeSnapshot.current.systemAccess?.storage == true
    val here = folder?.name ?: one?.location?.let(::parentName)
    fun acted(intent: FilesIntent) {
        gateway.dispatch(intent)
        onActed()
        onClose()
    }
    IcodeAskSheet(
        title = "Pack ${FileWords.subject(targets.map { it.name })}",
        words = if (workspaces && one != null) "The workspace stays" else "What is in it stays as it is",
        onClose = onBack ?: onClose,
        face = { KitIcon(Icons.Outlined.Archive, IcodeColors.TextSecondary) },
    ) {
        IcodeAskList {
            CompressFormat.entries.forEach { entry ->
                IcodeOption(entry.label, entry.note, chosen = entry == format, onClick = { format = entry })
            }
            IcodeField("Name", name, { name = it }, wrong = problem.takeIf { name.isNotEmpty() })
            IcodeChoice(
                icon = if (workspaces) Icons.Outlined.PhoneAndroid else Icons.Outlined.Folder,
                title = "Goes to",
                words = when {
                    !mayWrite -> "iCode may not write there yet"
                    workspaces -> "This phone, Download"
                    else -> here?.let { "Here, in $it" } ?: "Right here"
                },
                tone = if (mayWrite) IcodeTone.Neutral else IcodeTone.Warning,
                onClick = if (problem != null) null else ({
                    onPackCarried?.invoke()
                    acted(FilesIntent.Carry(CarryWork.Pack(format, name.trim()), locations))
                }),
                end = {
                    if (mayWrite) Chevron()
                    else IcodeButton("Allow", { gateway.dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Storage)) }, mini = true)
                },
            )
        }
        IcodeButton("Pack", { acted(FilesIntent.Compress(locations, format, name.trim())) }, Modifier.fillMaxWidth(), enabled = problem == null && mayWrite)
    }
}

/** Details: what is known shown at once, the size of a folder or of many measured while it is open; [words] what many are. */
@Composable
private fun PropertiesPage(
    targets: List<ActionTarget>,
    path: String?,
    subject: String,
    words: String?,
    branch: String?,
    leading: @Composable () -> Unit,
    onBack: (() -> Unit)?,
    onClose: () -> Unit,
) {
    val gateway = LocalICodeGateway.current
    val locations = targets.map { it.location }
    val facts = LocalICodeSnapshot.current.explorer.facts?.takeIf { it.locations == locations }
    DisposableEffect(locations) {
        gateway.dispatch(FilesIntent.Properties(locations))
        onDispose { gateway.dispatch(FilesIntent.CloseProperties) }
    }
    IcodeAskSheet(subject, words ?: facts?.let { FileProperties.kind(it, subject) }.orEmpty(), onBack ?: onClose, leading) {
        IcodeAskList {
            if (facts == null) IcodeLoadingLine("Reading…")
            else FileProperties.rows(facts, path, branch).forEach { PropertyLine(it) }
        }
        IcodeButton("Done", onClose, Modifier.fillMaxWidth(), tone = ButtonTone.Other)
    }
}

/** One of Details' rows; a path with Copy beside it. */
@Composable
internal fun PropertyLine(row: PropertyRow) {
    val context = LocalContext.current
    val gateway = LocalICodeGateway.current
    IcodeFactRow(row.label, row.value, below = row.path) {
        if (row.path) IcodeIconKey(Icons.Outlined.ContentCopy, "Copy the path", { copyText(context, "Path", row.value, "Path copied", gateway::dispatch) }, tint = IcodeColors.TextSecondary)
    }
}
