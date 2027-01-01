package dev.icode.mobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeLine
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpinner
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.busySemantics
import dev.icode.mobile.designsystem.rememberShownWhileBusy
import dev.icode.mobile.domain.BusyAction
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.RelativeTime
import dev.icode.mobile.domain.WorkspaceNow
import dev.icode.mobile.domain.WorkspaceSummary
import dev.icode.mobile.domain.WorkspaceWork
import dev.icode.mobile.domain.isBusy

/**
 * One workspace under Recent (design/v2/entry/Home Redesign.html): its folder, its name, its branch, and at the end what
 * goes on in it ([WorkspaceNow]), else when it was opened last. A tap opens it, the spinner in place of its folder while it
 * does; ⋮ and a long press ask for its sheet ([onMore]).
 */
@Composable
fun WorkspaceRow(item: WorkspaceSummary, onMore: () -> Unit, modifier: Modifier = Modifier) {
    val gateway = LocalICodeGateway.current
    val snapshot = LocalICodeSnapshot.current
    val opening = snapshot.isBusy(BusyAction.OpenWorkspace, item.location)
    val now = WorkspaceNow.of(item.location, snapshot)
    IcodeLine(
        item.name,
        onClick = { gateway.dispatch(ICodeIntent.OpenWorkspace(item.location)) },
        modifier = modifier.busySemantics(opening),
        sub = item.branch.orEmpty(),
        word = now?.words ?: RelativeTime.since(item.lastOpenedAt),
        tone = now?.work.tone(),
        busy = now?.busy == true,
        onLongClick = onMore,
        onMore = onMore,
    ) { if (rememberShownWhileBusy(opening)) IcodeSpinner() else WorkspaceFolder(item) }
}

/** The folder of a workspace, as Files draws it. */
@Composable
internal fun WorkspaceFolder(item: WorkspaceSummary) = FileTypeIcon(item.name, folder = true, size = IcodeSizes.IconLg, parent = parentName(item.location))

private fun WorkspaceWork?.tone(): IcodeTone = when (this) {
    WorkspaceWork.Asks, WorkspaceWork.Unsaved -> IcodeTone.Warning
    WorkspaceWork.Works, WorkspaceWork.Git -> IcodeTone.Accent
    WorkspaceWork.Serves, WorkspaceWork.Open, null -> IcodeTone.Neutral
}
