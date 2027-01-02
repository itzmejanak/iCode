package dev.icode.mobile.ui.screens.entry

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.BarKeyAlign
import dev.icode.mobile.designsystem.BarLeave
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeBarKey
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeEmpty
import dev.icode.mobile.designsystem.IcodeField
import dev.icode.mobile.designsystem.IcodeFoot
import dev.icode.mobile.designsystem.IcodeFrame
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeSkeletonRows
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.countOf
import dev.icode.mobile.domain.files.BrowsedItem
import dev.icode.mobile.domain.files.Coming
import dev.icode.mobile.domain.files.ComingFoot
import dev.icode.mobile.domain.files.Comings
import dev.icode.mobile.domain.files.FilesBrowserState
import dev.icode.mobile.domain.files.FilesRules
import dev.icode.mobile.domain.files.FilesSort
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.SheetIcon

/**
 * From this phone (design/v2/entry/Import and Clone Redesign.html): one goes to the folder that becomes a workspace, or
 * taps icons to take several, packed ones too. They are always copied; the job goes on while this page is left.
 */
@Composable
fun ImportScreen(actions: NavigationActions) {
    val browser = chosenFolder(StoragePlace.Shared)
    var ticked by rememberSaveable(browser?.path) { mutableStateOf<List<String>?>(null) }
    var naming by remember { mutableStateOf<List<BrowsedItem>?>(null) }
    val items = browser?.items.orEmpty().filter { Comings.fits(it.name, it.folder) }
    val chosen = ticked?.let { kept -> items.filter { it.location in kept } }
    val start = rememberImport(onStarted = actions.back) { naming = it }
    val tick = { item: BrowsedItem -> ticked = ticked.orEmpty().let { if (item.location in it) it - item.location else it + item.location } }
    FolderPage(
        browser, "From this phone", items,
        chosen = chosen?.map { it.location }?.toSet(),
        onTick = tick,
        onOpenFile = tick,
        onLeaveChoosing = { ticked = null },
        onBack = actions.back,
        others = browser?.items?.size?.minus(items.size) ?: 0,
        empty = { IcodeEmpty("Nothing in here", "It becomes a workspace all the same.", PearState.Idle) },
        foot = { shown ->
            val foot = ComingFoot.of(shown.name, shown.atRoot, chosen)
            IcodeFoot(foot.words, wordsColor = if (foot.refused) IcodeColors.Amber else IcodeColors.TextSecondary) {
                IcodeButton(foot.go, { start(chosen ?: listOf(shown.itself)) }, enabled = foot.can)
            }
        },
    )
    naming?.let { ComingSheet(it, onStarted = actions.back) { naming = null } }
}

/** In which workspace, and in which folder of it, a clone goes: its place in "Where it goes". */
@Composable
fun ClonePlaceScreen(actions: NavigationActions) {
    val gateway = LocalICodeGateway.current
    val state = LocalICodeSnapshot.current
    val browser = chosenFolder(StoragePlace.Private, state.projectDestination?.location)
    var making by rememberSaveable { mutableStateOf(false) }
    FolderPage(
        browser, "In which one?", browser?.items.orEmpty().filter { it.folder && it.name != ".git" },
        onBack = actions.back,
        end = { IcodeBarKey(Icons.Outlined.Add, "New folder", { making = true }, tint = IcodeColors.TextPrimary, align = BarKeyAlign.End) },
        empty = { shown ->
            if (shown.atRoot) IcodeEmpty("No workspaces yet", "A clone can be one of its own.", PearState.Hello)
            else IcodeEmpty("No folders in here", "Place Here puts it in this one.", PearState.Idle)
        },
        foot = { shown ->
            val name = state.cloneName.ifBlank { directoryNameFor(state.cloneUrl) }.ifBlank { "It" }
            IcodeFoot(if (shown.atRoot) "Open a workspace" else "$name goes in here") {
                IcodeButton("Place Here", {
                    gateway.dispatch(ICodeIntent.ChooseDestination(shown.path))
                    actions.back()
                }, enabled = !shown.atRoot)
            }
        },
    )
    if (making && browser != null) MakeInFolderSheet(browser, foldersOnly = true) { making = false }
}

/** The folder a page chooses in, at [start] or the top of [place] first; where Files is stays as it is. */
@Composable
private fun chosenFolder(place: StoragePlace, start: String? = null): FilesBrowserState? {
    val gateway = LocalICodeGateway.current
    val browser = LocalICodeSnapshot.current.explorer.chooser
    var at by rememberSaveable { mutableStateOf(start) }
    LaunchedEffect(Unit) { gateway.dispatch(ICodeIntent.ChooseFolder(place, at)) }
    LaunchedEffect(browser?.path) { browser?.let { at = it.path } }
    DisposableEffect(Unit) { onDispose { gateway.dispatch(ICodeIntent.CloseChooser) } }
    return browser
}

/** Folders to go through, each with ›, and what is done with the one shown at the [foot]. Back goes up. */
@Composable
private fun FolderPage(
    browser: FilesBrowserState?,
    title: String,
    items: List<BrowsedItem>,
    onBack: () -> Unit,
    foot: @Composable (FilesBrowserState) -> Unit,
    empty: @Composable (FilesBrowserState) -> Unit,
    chosen: Set<String>? = null,
    onTick: ((BrowsedItem) -> Unit)? = null,
    onOpenFile: (BrowsedItem) -> Unit = {},
    onLeaveChoosing: () -> Unit = {},
    others: Int = 0,
    end: @Composable () -> Unit = {},
) {
    val gateway = LocalICodeGateway.current
    val go = { path: String -> gateway.dispatch(ICodeIntent.ChooseFolder(browser?.place ?: StoragePlace.Private, path)) }
    val up = browser?.parent
    val back = { if (chosen != null) onLeaveChoosing() else if (up != null) go(up) else onBack() }
    BackHandler(enabled = chosen != null || up != null) { back() }
    IcodeFrame(
        head = {
            if (chosen != null) IcodeTopBar("${chosen.size} chosen", onBack = onLeaveChoosing, leaving = BarLeave.Selection)
            else {
                val top = browser == null || browser.atRoot
                IcodeTopBar(
                    title = if (top) title else browser.name,
                    onBack = back,
                    subtitleContent = browser?.wayShown?.takeUnless { top }?.let { way -> { FolderWay(way, go) } },
                    actions = { if (!top && !browser.gone) end() },
                )
            }
        },
        bar = { if (browser != null && browser.access && !browser.gone) foot(browser) },
    ) {
        when {
            browser == null -> IcodeSkeletonRows(count = 6, description = "Loading folders", lines = true)
            !browser.access -> StorageAccessEmpty("Allow it, to copy folders in. Workspaces work without it.") { gateway.dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Storage)) }
            browser.gone -> FolderGone { go(browser.parent ?: browser.rootPath) }
            browser.items.isEmpty() || (items.isEmpty() && others == 0) -> empty(browser)
            else -> {
                val now = System.currentTimeMillis()
                val workspaces = browser.place == StoragePlace.Private && browser.atRoot
                val shown = remember(items) { FilesRules.sorted(items, FilesSort.Name, descending = false, sizes = emptyMap()) }
                val taps = ListingTaps(chosen, onTick, onActions = null, onOpen = { if (it.folder) go(it.location) else onOpenFile(it) }, opens = true)
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = IcodeSpacing.Space1)) {
                    items(shown, key = { it.location }) { ItemRow(it, taps, compact = false, detail = if (workspaces) FilesRules.workspaceDetail(it, now, open = false) else FilesRules.itemDetail(it, now)) }
                    if (others > 0) item {
                        Text(
                            "${if (shown.isEmpty()) "Only" else "And"} ${countOf(others, "file")}",
                            Modifier.padding(horizontal = IcodeKit.Edge, vertical = IcodeSpacing.Space2),
                            style = IcodeType.Small,
                        )
                    }
                }
            }
        }
    }
}

/** Starts what becomes workspaces; where a name cannot be, they are asked about first ([ComingSheet]). */
@Composable
private fun rememberImport(onStarted: () -> Unit, onAsk: (List<BrowsedItem>) -> Unit): (List<BrowsedItem>) -> Unit {
    val gateway = LocalICodeGateway.current
    val taken = takenNames()
    return { items ->
        val names = items.map { Comings.nameOf(it.name, it.folder) }
        if (Comings.proposed(names, taken) != names) onAsk(items)
        else {
            gateway.dispatch(FilesIntent.Import(items.zip(names) { item, name -> Coming(item.location, name) }))
            onStarted()
        }
    }
}

@Composable
private fun takenNames(): Set<String> = LocalICodeSnapshot.current.workspaces.map { it.name }.toSet()

/** What [items] are called as workspaces: those whose name is there already or cannot be one, or, from Files, [all] of them. */
@Composable
internal fun ComingSheet(items: List<BrowsedItem>, all: Boolean = false, onStarted: () -> Unit = {}, onClose: () -> Unit) {
    val gateway = LocalICodeGateway.current
    val taken = takenNames()
    val wanted = items.map { Comings.nameOf(it.name, it.folder) }
    var names by rememberSaveable(wanted) { mutableStateOf(Comings.proposed(wanted, taken)) }
    val clashing = remember(wanted) { wanted.indices.filter { names[it] != wanted[it] } }
    val asked = if (all) wanted.indices.toList() else clashing
    val problems = Comings.problems(names.map(String::trim), taken)
    val first = items[clashing.firstOrNull() ?: 0]
    val one = clashing.singleOrNull()?.let(wanted::get)
    IcodeAskSheet(
        title = when {
            clashing.isEmpty() -> if (items.size == 1) "${first.name} becomes a workspace" else "Each becomes a workspace"
            one == null -> "${clashing.size} need other names"
            one in taken -> "$one is there already"
            else -> "$one cannot be its name"
        },
        words = when {
            clashing.isEmpty() -> "${if (items.size > 1) "They are" else "It is"} ${if (items.all { it.folder }) "copied" else "unpacked"}, and ${if (items.size > 1) "stay" else "stays"} here too"
            one == null -> "These are free"
            else -> "It gets another name"
        },
        onClose = onClose,
        face = { SheetIcon(first.name, first.folder, first.location) },
    ) {
        IcodeAskList {
            asked.forEach { at ->
                IcodeField(
                    if (asked.size == 1) "Name" else wanted[at],
                    names[at],
                    { typed -> names = names.toMutableList().also { it[at] = typed } },
                    wrong = problems[at].takeIf { names[at].isNotEmpty() },
                    literal = true,
                )
            }
        }
        IcodeButton(
            ComingFoot.of("", top = false, items).go,
            {
                gateway.dispatch(FilesIntent.Import(items.zip(names) { item, name -> Coming(item.location, name.trim()) }))
                onClose()
                onStarted()
            },
            Modifier.fillMaxWidth(),
            enabled = problems.all { it == null },
        )
    }
}
