package dev.icode.mobile.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeDock
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.files.CarryWork
import dev.icode.mobile.domain.files.Carried

/**
 * What the user carries to another folder (docs/workspaces-and-files.md): its name, what happens at
 * [folder] (or why it cannot go there), Place Here, and × to put it down. Shown across Files and
 * the workspace Explorer so an item picked up on one place can be put down on the other.
 */
@Composable
internal fun CarryBar(
    carried: Carried,
    folder: String,
    name: String,
    top: Boolean,
    onPlace: () -> Unit,
    last: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val gateway = LocalICodeGateway.current
    val refused = carried.refusal(folder, top)
    val words = refused ?: carried.there(folder, name, top)
    val icon = when (carried.work) {
        CarryWork.Copy -> Icons.Outlined.ContentCopy
        CarryWork.Move -> Icons.AutoMirrored.Outlined.DriveFileMove
        is CarryWork.Pack -> Icons.Outlined.Archive
        CarryWork.Unpack -> Icons.Outlined.Unarchive
    }
    IcodeDock(
        title = carried.title,
        words = words,
        modifier = modifier,
        fraction = 1f,
        wordsTone = if (refused != null) IcodeTone.Warning else IcodeTone.Neutral,
        onLeave = { gateway.dispatch(FilesIntent.PutDown) },
        last = last,
        lead = { KitIcon(icon, IcodeColors.TextSecondary) },
        end = { IcodeButton("Place Here", onPlace, enabled = refused == null, mini = true) },
    )
}
