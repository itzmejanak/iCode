package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskOnce
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.files.FileProperties
import dev.icode.mobile.domain.files.FileWords
import dev.icode.mobile.domain.files.FilesRules
import dev.icode.mobile.domain.files.TrashRules
import dev.icode.mobile.domain.files.TrashedItem
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.PropertyLine
import dev.icode.mobile.ui.SheetIcon

/**
 * One of Trash's items (design/v2/entry/Files Redesign.html): where it came from, its facts,
 * Bring Back to restore it, and Delete for Good (which asks once via [onForGood]).
 */
@Composable
internal fun TrashSheet(item: TrashedItem, onForGood: () -> Unit, onClose: () -> Unit) {
    val gateway = LocalICodeGateway.current
    IcodeAskSheet(
        title = item.name,
        words = "From ${FilesRules.inside(item.path)}",
        onClose = onClose,
        face = { SheetIcon(item.row.name, item.row.folder) },
    ) {
        IcodeAskList {
            FileProperties.trashed(item, System.currentTimeMillis()).forEach { PropertyLine(it) }
        }
        IcodeButton(
            "Bring Back",
            {
                gateway.dispatch(FilesIntent.Restore(listOf(item.id)))
                onClose()
            },
            Modifier.fillMaxWidth(),
        )
        IcodeButton(
            "Delete for Good",
            {
                onClose()
                onForGood()
            },
            Modifier.fillMaxWidth(),
            tone = ButtonTone.Other,
        )
    }
}

/**
 * Delete for good, or with [all] Empty Trash, asked once: [items] cannot be brought back.
 * Confirmed, any selection it came from ends ([onActed]).
 */
@Composable
internal fun ForGoodSheet(items: List<TrashedItem>, all: Boolean, onActed: () -> Unit, onDismiss: () -> Unit) {
    val gateway = LocalICodeGateway.current
    val what = FileWords.subject(items.map { it.name })
    val words = if (all) {
        "$what, ${ByteSize.format(TrashRules.summary(items).bytes)}. They cannot be brought back."
    } else {
        if (items.size == 1) "It cannot be brought back." else "They cannot be brought back."
    }
    IcodeAskOnce(
        title = if (all) "Empty Trash?" else "Delete $what for good?",
        words = words,
        yes = if (all) "Empty Trash" else "Delete for Good",
        no = "Keep",
        onYes = {
            gateway.dispatch(if (all) FilesIntent.EmptyTrash else FilesIntent.DeleteForGood(items.map { it.id }))
            onActed()
            onDismiss()
        },
        onClose = onDismiss,
        face = { Pear(PearState.Asking, Modifier.size(IcodeKit.PearHead)) },
    )
}
