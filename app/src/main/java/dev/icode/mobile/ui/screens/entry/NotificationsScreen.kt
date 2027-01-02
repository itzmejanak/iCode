package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeDock
import dev.icode.mobile.designsystem.IcodeEmpty
import dev.icode.mobile.designsystem.IcodeFilterKey
import dev.icode.mobile.designsystem.IcodeFrame
import dev.icode.mobile.designsystem.IcodeHeadAction
import dev.icode.mobile.designsystem.IcodeJob
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeOption
import dev.icode.mobile.designsystem.IcodeRowsLabel
import dev.icode.mobile.designsystem.IcodeSegments
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.NoticeIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.countOf
import dev.icode.mobile.domain.notices.NoticeFilter
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.LocalNotices
import dev.icode.mobile.ui.NoticeRow

/**
 * What iCode has told the user (design/v2/entry/Home Redesign.html, 6): what came since the last visit, then what is older;
 * all, what needs them, or what was done, and of one place. Opening the page marks it all seen, a tap opens one, and Clear
 * takes away what is shown.
 */
@Composable
fun NotificationsScreen(actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val notices = LocalNotices.current
    // New when the page opened: they stay in their group for this visit.
    val newIds = remember { state.notices.filterNot { it.read }.map { it.id }.toSet() }
    LaunchedEffect(Unit) { gateway.dispatch(NoticeIntent.MarkAllRead) }
    var kind by rememberSaveable { mutableStateOf(NoticeKind.All) }
    var place by rememberSaveable { mutableStateOf<String?>(null) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val filter = NoticeFilter.Both(kind.filter, place?.let { if (it == FROM_ICODE) NoticeFilter.Elsewhere else NoticeFilter.At(it) } ?: NoticeFilter.All)
    val shown = state.notices.filter(filter::matches)
    val (new, earlier) = shown.partition { it.id in newIds }
    // Work that waits, not something that happened: no place has it, and nothing clears it.
    val unsaved = state.recoverableDrafts.size.takeIf { it > 0 && kind != NoticeKind.Done && place == null }
    val empty = shown.isEmpty() && unsaved == null

    IcodeFrame(
        head = {
            IcodeTopBar("Notifications", onBack = actions.back, actions = { if (shown.isNotEmpty()) IcodeHeadAction("Clear") { gateway.dispatch(NoticeIntent.Clear(filter)) } })
        },
        news = {
            if (state.systemAccess?.notifications == false) {
                IcodeDock("Android hides them", "You see them only in iCode", fraction = 1f, tone = IcodeTone.Warning, last = true, lead = { KitIcon(Icons.Outlined.Notifications, IcodeColors.Amber) }) {
                    IcodeButton("Turn On", { gateway.dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Notifications)) }, mini = true)
                }
            }
        },
    ) {
        LazyColumn(
            (if (empty) Modifier else Modifier.weight(1f)).fillMaxWidth(),
            contentPadding = PaddingValues(start = IcodeKit.Edge, end = IcodeKit.Edge, bottom = IcodeKit.Edge),
            verticalArrangement = Arrangement.spacedBy(IcodeKit.RowGap),
        ) {
            item { IcodeSegments(NoticeKind.entries, kind, { it.label }) { kind = it } }
            item { IcodeFilterKey(place ?: EVERY_PLACE, Icons.Outlined.Folder, filters = place != null, { choosing = true }) }
            unsaved?.let { count ->
                item(key = "unsaved") {
                    IcodeJob(Icons.Outlined.Description, "${countOf(count, "file")} ${if (count == 1) "was" else "were"} not saved", "iCode was closed before", 1f, tone = IcodeTone.Warning) {
                        IcodeButton("Show", { actions.navigate(Route.DocumentRecovery) }, mini = true)
                    }
                }
            }
            listOf("New" to new, "Earlier" to earlier).forEach { (name, group) ->
                if (group.isNotEmpty()) item(key = name) { IcodeRowsLabel(name) }
                items(group, key = { it.id }) { NoticeRow(it, onOpen = { notices.open(it.id) }, modifier = Modifier.fillMaxWidth()) }
            }
        }
        if (empty) {
            val none = state.notices.isEmpty()
            IcodeEmpty(
                if (none) "No notifications" else "Nothing here",
                if (none) "What iCode tells you stays here." else "Look under All, or at every place.",
                PearState.Idle,
                Modifier.weight(1f).padding(bottom = IcodeKit.PearHead),
            )
        }
    }
    if (choosing) {
        PlaceSheet(NoticeFilter.placesOf(state.notices) + listOfNotNull(FROM_ICODE.takeIf { state.notices.any(NoticeFilter.Elsewhere::matches) }), place, onClose = { choosing = false }) { place = it; choosing = false }
    }
}

/** Where they come from: only places that said something. */
@Composable
private fun PlaceSheet(places: List<String>, chosen: String?, onClose: () -> Unit, onChoose: (String?) -> Unit) =
    IcodeAskSheet("From where?", "", onClose, face = { Pear(PearState.Hello, Modifier.size(IcodeKit.PearHead)) }) {
        IcodeAskList { (listOf<String?>(null) + places).forEach { IcodeOption(it ?: EVERY_PLACE, "", it == chosen, { onChoose(it) }) } }
    }

private enum class NoticeKind(val label: String, val filter: NoticeFilter) {
    All("All", NoticeFilter.All),
    NeedsYou("Needs you", NoticeFilter.NeedsYou),
    Done("Done", NoticeFilter.Done),
}

private const val EVERY_PLACE = "Every place"

/** What no workspace and no place on the phone said. */
private const val FROM_ICODE = "From iCode"
