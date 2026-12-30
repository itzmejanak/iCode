package dev.icode.mobile.ui.screens.tools

import androidx.compose.runtime.Composable
import dev.icode.mobile.designsystem.IcodeConfirmSheet
import dev.icode.mobile.domain.BusyAction
import dev.icode.mobile.domain.GitChange
import dev.icode.mobile.domain.GitDiscard
import dev.icode.mobile.domain.GitStatusCodes
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.countOf
import dev.icode.mobile.domain.isBusy
import dev.icode.mobile.ui.LocalICodeSnapshot

/**
 * Confirms a discard — one file's unstaged change, or all a folder holds — in the app's one
 * confirmation sheet, over whatever asked for it. An edit returns to its staged or committed
 * version and a new file is deleted: neither comes back, so the path and what happens to each
 * kind are said before the destructive button.
 */
@Composable
internal fun DiscardChangesSheet(discard: GitDiscard, gateway: ICodeGateway) {
    val single = if (discard.folder) null else discard.changes.single()
    val (title, confirm) = when {
        single == null -> "Discard ${countOf(discard.changes.size, "change")} in ${discard.name}?" to "Discard"
        single.status == GitStatusCodes.UNTRACKED -> "Delete ${discard.name}?" to "Delete"
        single.status == GitStatusCodes.DELETED -> "Restore ${discard.name}?" to "Restore"
        else -> "Discard changes to ${discard.name}?" to "Discard"
    }
    IcodeConfirmSheet(
        title = title,
        message = if (single == null) folderConsequence(discard.changes) else consequence(single),
        confirmLabel = confirm,
        onConfirm = { gateway.dispatch(ICodeIntent.ConfirmDiscardChanges) },
        onDismiss = { gateway.dispatch(ICodeIntent.CancelDiscardChanges) },
        detail = if (discard.folder) "${discard.path}/" else discard.path,
        // The backend holds the question until the discard is done.
        confirmBusy = LocalICodeSnapshot.current.isBusy(BusyAction.Discard),
    )
}

/** Says exactly what Git will do, because each status discards differently. */
private fun consequence(change: GitChange): String = when {
    // Git reports a folder whole — another repository inside this one — with its trailing slash.
    change.status == GitStatusCodes.UNTRACKED && change.path.endsWith('/') ->
        "Git has no copy of this folder: its files are deleted for good. Ignored files stay."
    change.status == GitStatusCodes.UNTRACKED ->
        "Git has no copy of this file: it is deleted for good."
    change.status == GitStatusCodes.DELETED ->
        "The file comes back as it was last staged or committed."
    else ->
        "The file goes back to its staged or last committed version. Newer edits are lost."
}

/** A folder's: what happens to each kind it holds, and that none of it comes back. */
private fun folderConsequence(changes: List<GitChange>): String {
    val new = changes.count { it.status == GitStatusCodes.UNTRACKED }
    val deleted = changes.count { it.status == GitStatusCodes.DELETED }
    val edited = changes.size - new - deleted
    return listOfNotNull(
        "${countOf(new, "new file")} deleted".takeIf { new > 0 },
        "${countOf(edited, "edited file")} put back".takeIf { edited > 0 },
        "${countOf(deleted, "deleted file")} restored".takeIf { deleted > 0 },
    ).joinToString(postfix = ". This can't be undone.")
}
