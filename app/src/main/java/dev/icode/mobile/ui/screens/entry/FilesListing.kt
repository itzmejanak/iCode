package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeEmpty
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.SectionLabel
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.files.BrowsedItem
import dev.icode.mobile.domain.files.ExplorerView
import dev.icode.mobile.domain.files.FilesBrowserState
import dev.icode.mobile.domain.files.FilesLook
import dev.icode.mobile.domain.files.FilesRules
import dev.icode.mobile.domain.files.FilesView
import dev.icode.mobile.domain.files.RowGroup
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.domain.files.TrashRules

/** What the listing does with a tap, a long press and a tap on an item's icon (docs/workspaces-and-files.md). */
internal class ListingTaps(
    /** Ticked, in selection; null while not selecting. */
    val selection: Set<String>?,
    /** Null where nothing is selected: a folder picker. */
    val onTick: ((BrowsedItem) -> Unit)?,
    val onActions: ((BrowsedItem) -> Unit)?,
    /** Whether each List row displays a trailing ⋮ button; hidden while carrying. */
    val showMore: Boolean = true,
    /** A row ends with › instead of ⋮, where the page is there to choose. */
    val opens: Boolean = false,
    /** A tap, not selecting: the item opened ([Opening.tap]); in Trash, its sheet. */
    val onOpen: (BrowsedItem) -> Unit,
)

/**
 * What is listed, found and ordered (design/v2/entry/Files Redesign.html): optional [header] (pinned
 * folder pills at a place's top), then [groups] in [look]'s view — List, Small, or Grid — each under
 * its label; or, nothing listed, a centred v2 [empty] state. [focus] scrolls into view once listed.
 */
@Composable
internal fun FilesListing(
    groups: List<RowGroup>,
    look: FilesLook,
    taps: ListingTaps,
    detail: (BrowsedItem) -> String,
    empty: @Composable () -> Unit,
    compactDetail: (BrowsedItem) -> String = FilesRules::detail,
    detailTone: (BrowsedItem) -> IcodeTone = { IcodeTone.Neutral },
    header: (@Composable () -> Unit)? = null,
    focus: String? = null,
) {
    val listed = groups.any { it.rows.isNotEmpty() }
    if (!listed) {
        Column(Modifier.fillMaxSize()) {
            header?.invoke()
            empty()
        }
        return
    }
    val at = if (focus == null) -1 else buildList {
        if (header != null) add("header")
        groups.forEachIndexed { index, (label, rows) -> label?.let { add("group:$index") }; rows.forEach { add(it.location) } }
    }.indexOf(focus)
    val above = IcodeSpacing.Space1
    val below = IcodeKit.Edge
    if (look.view == FilesView.Grid) {
        val state = rememberLazyGridState()
        LaunchedEffect(focus, at >= 0) { if (at >= 0) state.scrollToItem(at) }
        LazyVerticalGrid(
            GridCells.Adaptive(IcodeSizes.GridTileMin),
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = IcodeSpacing.RowGutter, top = above, end = IcodeSpacing.RowGutter, bottom = below),
        ) {
            header?.let { item(key = "header", span = { GridItemSpan(maxLineSpan) }) { it() } }
            groups.forEachIndexed { index, (label, rows) ->
                label?.let { groupLabel(it, index) }
                items(rows, key = { it.location }) { item -> ItemTile(item, taps) }
            }
        }
    } else {
        val compact = look.view == FilesView.Compact
        val state = rememberLazyListState()
        LaunchedEffect(focus, at >= 0) { if (at >= 0) state.scrollToItem(at) }
        LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = above, bottom = below)) {
            header?.let { item(key = "header") { it() } }
            groups.forEachIndexed { index, (label, rows) ->
                label?.let { groupLabel(it, index, start = IcodeKit.Edge) }
                items(rows, key = { it.location }) { item ->
                    ItemRow(item, taps, compact, detail(item), compactDetail(item), detailTone(item))
                }
            }
        }
    }
}

private fun LazyListScope.groupLabel(label: String, index: Int, start: Dp) = item(key = "group:$index") { GroupLabel(label, start) }

private fun LazyGridScope.groupLabel(label: String, index: Int) = item(key = "group:$index", span = { GridItemSpan(maxLineSpan) }) { GroupLabel(label, IcodeSpacing.RowInset) }

@Composable
private fun GroupLabel(label: String, start: Dp) {
    SectionLabel(label, Modifier.padding(start = start, top = IcodeSpacing.Space3, bottom = IcodeSpacing.Space1))
}

/** Shown on the phone's side while Android's All Files Access is not granted; [words] says what it is for. */
@Composable
internal fun StorageAccessEmpty(words: String, onAllow: () -> Unit) =
    IcodeEmpty("iCode cannot see your files", words, PearState.Asking) { IcodeButton("Allow", onAllow) }

/** The folder that was shown is no longer there: [onUp] goes to the one above. */
@Composable
internal fun FolderGone(onUp: () -> Unit) =
    IcodeEmpty("This folder is gone", "It was moved or deleted outside iCode.", PearState.Confused) { IcodeButton("Go Up", onUp) }

/** Why a folder lists nothing: no workspaces yet, an empty folder, or nothing that matches. */
@Composable
internal fun FolderEmpty(browser: FilesBrowserState, query: String, carrying: Boolean) {
    val top = browser.place == StoragePlace.Private && browser.atRoot
    when {
        browser.items.isNotEmpty() && query.isNotBlank() -> NoMatch(query, browser.name, folder = true)
        top -> IcodeEmpty("No workspaces yet", "Clone one, copy a folder in, or start empty.", PearState.Hello)
        else -> IcodeEmpty("Nothing in here", if (carrying) "Place Here puts it in." else "+ makes a file or a folder.", PearState.Idle)
    }
}

/** Why a view lists nothing: empty Recent/Trash/scan, or no search matches. */
@Composable
internal fun ViewEmpty(view: ExplorerView, held: Boolean, query: String) = when {
    held && query.isNotBlank() -> NoMatch(query, view.title, folder = false)
    view == ExplorerView.Recent -> IcodeEmpty("Nothing opened yet", "Files you open in iCode come here.", PearState.Idle)
    view == ExplorerView.Trash -> IcodeEmpty("Trash is empty", "What you delete waits here for ${TrashRules.KEEP_DAYS} days.", PearState.Idle)
    else -> IcodeEmpty("Nothing in ${view.title}", "Nothing matched this view.", PearState.Idle)
}

@Composable
private fun NoMatch(query: String, where: String, folder: Boolean) =
    IcodeEmpty("Nothing called “${query.trim()}”", if (folder) "In $where. Folders inside are not searched." else "In $where.", PearState.Idle)
