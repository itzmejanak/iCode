package dev.icode.mobile.ui.screens.entry

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeFoot
import dev.icode.mobile.designsystem.IcodeFrame
import dev.icode.mobile.designsystem.IcodeSkeletonRows
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.WorkspaceNow
import dev.icode.mobile.domain.files.BrowsedItem
import dev.icode.mobile.domain.files.CarryWork
import dev.icode.mobile.domain.files.ExplorerView
import dev.icode.mobile.domain.files.ExplorerViews
import dev.icode.mobile.domain.files.FileSelection
import dev.icode.mobile.domain.files.FilesRules
import dev.icode.mobile.domain.files.StorageInsights
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.domain.files.TrashedItem
import dev.icode.mobile.domain.news.NewsRank
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.CarryBar
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.LocalWorkspacePreferencesRepository
import dev.icode.mobile.ui.NewWorkspaceSheet
import dev.icode.mobile.ui.NewsDock
import dev.icode.mobile.ui.among
import dev.icode.mobile.ui.rememberNews
import dev.icode.mobile.ui.rememberSelection
import kotlinx.coroutines.launch

/**
 * Unified v2 file explorer (design/v2/entry/Files Redesign.html): four bottom places (Workspaces,
 * This phone, Recent, Trash), ancestor breadcrumb above subfolders, pinned folder pills at each
 * place's root, one unified Look sheet, and Manage storage views in the same frame.
 */
@Composable
fun FilesScreen(actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val preferences = LocalWorkspacePreferencesRepository.current
    val scope = rememberCoroutineScope()
    val snapshotView = state.explorer.view
    // Read synchronous StateFlow on initial entry so BrowseView(Trash) + navigate() never flickers a folder on frame 0.
    val initialView = remember { gateway.snapshot.value.explorer.view }
    var synced by remember { mutableStateOf(snapshotView == initialView) }
    if (snapshotView == initialView) synced = true
    val view = if (synced) snapshotView else initialView
    val trash = view == ExplorerView.Trash
    val hasFourPlaces = view == null || view == ExplorerView.Recent || view == ExplorerView.Trash
    var reveal by rememberSaveable { mutableStateOf<String?>(null) }
    var openedOnView by rememberSaveable { mutableStateOf(initialView != null) }
    LaunchedEffect(view == null) { if (view == null) openedOnView = false }

    val browser = state.filesBrowser
    val settings = state.explorer.settings
    val look = settings.look(view)
    val listKey = view?.key ?: browser?.path
    var searching by rememberSaveable(listKey) { mutableStateOf(false) }
    var query by rememberSaveable(listKey) { mutableStateOf("") }
    var lookOpen by rememberSaveable { mutableStateOf(false) }
    var waysOpen by rememberSaveable { mutableStateOf(false) }
    var makingWorkspace by rememberSaveable { mutableStateOf(false) }
    var makingInFolder by rememberSaveable { mutableStateOf(false) }
    var actionsFor by rememberSaveable(listKey) { mutableStateOf<String?>(null) }
    var forGood by remember { mutableStateOf<List<TrashedItem>?>(null) }
    var coming by remember { mutableStateOf<List<BrowsedItem>?>(null) }
    var emptying by remember { mutableStateOf(false) }

    val focus by rememberSaveable(listKey) { mutableStateOf(reveal?.takeIf { view == null && it.substringBeforeLast('/') == browser?.path }) }
    val selection = rememberSelection(listKey, focus?.let { listOf(it) })
    LaunchedEffect(focus) { if (focus != null) reveal = null }
    LaunchedEffect(Unit) {
        if (initialView == null) gateway.dispatch(ICodeIntent.BrowseFiles())
    }
    LaunchedEffect(view) { if (trash) gateway.dispatch(FilesIntent.ReadTrash) }
    if (view?.scope != null) {
        DisposableEffect(view) {
            gateway.dispatch(FilesIntent.ListView(view))
            onDispose { gateway.dispatch(FilesIntent.CloseView) }
        }
    }
    LaunchedEffect(state.workspaces.map { it.location }) { gateway.dispatch(ICodeIntent.MeasureWorkspaces) }

    val browse = { path: String -> gateway.dispatch(ICodeIntent.BrowseFiles(path)) }
    val opening = opening(browse)
    val carried = state.explorer.carried
    val groups = state.explorer.scanned?.groups.orEmpty()
    val listed = remember(view, browser, state.explorer) {
        if (view != null) ExplorerViews.rows(view, state.explorer) else browser?.items.orEmpty()
    }
    val shown = remember(view, listed, query, look.sort, look.descending, state.workspaceSizes) {
        val found = FilesRules.matching(listed, query)
        when {
            view == null -> FilesRules.sorted(found, look.sort, look.descending, state.workspaceSizes)
            ExplorerViews.sortable(view) -> FilesRules.sorted(found, look.sort, look.descending, emptyMap(), foldersFirst = false)
            else -> found
        }
    }
    val rowGroups = remember(view, shown, look.sort, groups) {
        if (view == null) FilesRules.grouped(shown, look.sort) else ExplorerViews.grouped(view, shown, look.sort, groups)
    }
    val selected = selection.among(listed) { it.location }
    val top = view == null && (browser == null || (browser.place == StoragePlace.Private && browser.atRoot))
    val up = if (view == null) browser?.takeIf { it.access }?.parent else null
    val trashedByLocation = remember(state.explorer.trash) { state.explorer.trash.associateBy { it.heldAt } }
    val back = {
        when {
            selection.selecting -> selection.leave()
            searching -> { searching = false; query = "" }
            up != null -> browse(up)
            view != null && !openedOnView -> gateway.dispatch(ICodeIntent.BrowseFiles())
            else -> actions.back()
        }
    }
    BackHandler(enabled = selection.selecting || searching || up != null || view != null) { back() }

    val sheetItems = if (selection.sheet) selected.orEmpty() else listOfNotNull(listed.firstOrNull { it.location == actionsFor })
    val news = rememberNews(offers = false)
    val hasBar = selection.selecting || hasFourPlaces || (view is ExplorerView.Duplicates && listed.isNotEmpty())
    val canSearch = (view == null && browser?.access == true) || view?.scope != null
    val canLook = (view == null && browser?.access == true) || (view?.scope != null && view !is ExplorerView.Duplicates)

    IcodeFrame(
        head = {
            val allShown = shown.map { it.location }
            val allChosen = allShown.isNotEmpty() && (selected?.size ?: 0) == allShown.size
            FilesTopBar(
                selecting = selection.selecting,
                chosenCount = selected?.size ?: 0,
                allChosen = allChosen,
                onLeaveSelection = selection::leave,
                onToggleAll = { selection.start(if (allChosen) emptyList() else allShown) },
                title = view?.title ?: browser?.name.orEmpty(),
                subtitle = view?.let { ExplorerViews.subtitle(it, listed, groups) }?.takeIf { it.isNotEmpty() },
                way = if (view == null) browser?.wayShown else null,
                onCrumb = browse,
                onBack = back,
                canCreate = view == null && browser?.access == true && !browser.gone,
                onCreate = { if (top) waysOpen = true else makingInFolder = true },
                canSearch = canSearch,
                searching = searching,
                onToggleSearch = { searching = !searching; query = "" },
                canLook = canLook,
                onOpenLook = { lookOpen = true },
                showEmpty = trash && listed.isNotEmpty(),
                onEmptyTrash = { emptying = true },
            )
        },
        news = {
            if (!selection.selecting) {
                if (view == null && browser != null && browser.access && carried != null && news?.rank != NewsRank.Undo) {
                    CarryBar(carried, browser.path, browser.name, top, onPlace = { gateway.dispatch(FilesIntent.PlaceHere(browser.path)) }, last = !hasBar)
                } else {
                    NewsDock(news, actions, last = !hasBar)
                }
            }
        },
        bar = {
            when {
                selection.selecting -> {
                    val items = selected.orEmpty()
                    val locations = items.map { it.location }
                    FilesSelectionBar(
                        trash = trash,
                        any = items.isNotEmpty(),
                        onCopy = { gateway.dispatch(FilesIntent.Carry(CarryWork.Copy, locations)); selection.leave() },
                        onMove = { gateway.dispatch(FilesIntent.Carry(CarryWork.Move, locations)); selection.leave() },
                        onDelete = {
                            if (trash) forGood = locations.mapNotNull(trashedByLocation::get)
                            else { gateway.dispatch(FilesIntent.Trash(locations)); selection.leave() }
                        },
                        onMore = { selection.sheet = true },
                        onRestore = { gateway.dispatch(FilesIntent.Restore(locations.mapNotNull { trashedByLocation[it]?.id })); selection.leave() },
                    )
                }
                view is ExplorerView.Duplicates && listed.isNotEmpty() -> IcodeFoot("The oldest of each stays") {
                    IcodeButton("Choose Copies", { selection.start(StorageInsights.extraCopies(groups)) })
                }
                hasFourPlaces -> FilesBottomBar(view, browser?.place, carried != null, { gateway.dispatch(ICodeIntent.BrowsePlace(it)) }, { gateway.dispatch(ICodeIntent.BrowseView(it)) })
            }
        },
    ) {
        if (searching && canSearch) SearchField(query, "Search in ${view?.title ?: browser?.name.orEmpty()}") { query = it }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                view == null && browser == null -> IcodeSkeletonRows(count = 6, description = "Loading files", lines = true)
                view == null && !browser!!.access -> StorageAccessEmpty("Allow it, to copy folders in and open files here. Workspaces work without it.") { gateway.dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Storage)) }
                view == null && browser!!.gone -> FolderGone { browse(browser.parent ?: browser.rootPath) }
                else -> {
                    val now = System.currentTimeMillis()
                    val pins = if (view == null && browser!!.atRoot && query.isEmpty() && !selection.selecting && carried == null) state.explorer.favorites else emptyList()
                    val taps = ListingTaps(
                        selection = selection.ticked?.toSet(),
                        onTick = { selection.toggle(it.location) },
                        onActions = { actionsFor = it.location },
                        showMore = carried == null,
                        onOpen = { item ->
                            when {
                                trash -> actionsFor = item.location
                                top && carried == null -> gateway.dispatch(ICodeIntent.OpenWorkspace(item.location))
                                else -> opening.tap(item)
                            }
                        },
                    )
                    FilesListing(
                        groups = rowGroups,
                        look = look,
                        taps = taps,
                        detail = { filesRowDetail(it, view, top, state, trashedByLocation, now) },
                        compactDetail = { if (top) WorkspaceNow.of(it.location, state)?.words ?: FilesRules.detail(it) else FilesRules.detail(it) },
                        detailTone = { filesRowDetailTone(it, top, state) },
                        empty = { if (view != null) ViewEmpty(view, listed.isNotEmpty(), query) else FolderEmpty(browser!!, query, carried != null) },
                        header = pins.takeIf { it.isNotEmpty() }?.let { { PinnedFoldersRow(it, browse) } },
                        focus = focus,
                    )
                }
            }
        }
    }

    if (lookOpen && canLook) FilesLookSheet(
        look, settings.showHidden, sortable = view == null || ExplorerViews.sortable(view),
        onLook = { scope.launch { preferences.setFilesLook(view, it) } },
        onHidden = if (view == null) ({ scope.launch { preferences.setShowHidden(it) } }) else null,
        onSelect = { selection.start() }, onManage = { actions.navigate(Route.ManageStorage) },
        onClose = { lookOpen = false },
    )
    if (waysOpen) NewWorkspaceWaysSheet({ actions.navigate(Route.CloneRepository) }, { actions.navigate(Route.Import) }, { makingWorkspace = true }) { waysOpen = false }
    if (makingWorkspace) NewWorkspaceSheet { makingWorkspace = false }
    if (makingInFolder && browser != null) MakeInFolderSheet(browser, foldersOnly = false) { makingInFolder = false }
    if ((view != null || browser != null) && sheetItems.isNotEmpty()) {
        val close = { actionsFor = null; selection.sheet = false }
        val one = sheetItems.singleOrNull()
        val trashed = one?.let { trashedByLocation[it.location] }
        if (trash && trashed != null) TrashSheet(trashed, { forGood = listOf(trashed) }, close)
        else if (!trash) FilesSheet(
            items = sheetItems,
            here = if (view == null) browser else null,
            onActed = selection.acted,
            onClose = close,
            onInvert = if (selection.sheet) ({ selection.start(FileSelection.inverted(selection.ticked.orEmpty().toSet(), shown.map { it.location }).toList()) }) else null,
            onCarried = if (view != null) ({ gateway.dispatch(ICodeIntent.BrowseFiles()) }) else null,
            onPackCarried = if (top || view != null) ({ gateway.dispatch(if (top) ICodeIntent.BrowsePlace(StoragePlace.Shared) else ICodeIntent.BrowseFiles()) }) else null,
            onLostText = { actions.navigate(Route.DocumentRecovery) },
            onMakeWorkspaces = { coming = sheetItems; close() },
            showInFolder = one?.let { item ->
                if (top) ({ browse(item.location) })
                else if (view != null) ({ reveal = item.location; browse(item.location.substringBeforeLast('/')) })
                else null
            },
        )
    }
    coming?.let { ComingSheet(it, all = true, onStarted = selection::leave) { coming = null } }
    forGood?.let { ForGoodSheet(it, all = false, onActed = selection::leave) { forGood = null } }
    if (emptying) ForGoodSheet(state.explorer.trash, all = true, onActed = selection::leave) { emptying = false }
}
