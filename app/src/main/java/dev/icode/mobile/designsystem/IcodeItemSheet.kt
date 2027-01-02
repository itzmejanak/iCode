package dev.icode.mobile.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private const val TILES = 4

/**
 * The sheet of an item (design/v2/kit/iCode Design Kit.html, 7): a file, a workspace, a chat, a terminal, or several of
 * them. What is done most often stands in front, [TILES] of them side by side; the rest are lines under it. An action closes
 * the sheet, but for one that opens a page of it.
 */
@Composable
fun IcodeItemSheet(
    title: String,
    words: String,
    tiles: List<IcodeMenuAction>,
    lines: List<IcodeMenuAction>,
    onClose: () -> Unit,
    held: (@Composable () -> Unit)? = null,
    lead: @Composable () -> Unit,
) {
    IcodeModalSheet(onClose) {
        IcodeAskBody(onClose, Modifier.align(Alignment.BottomCenter)) {
            IcodeAskHead(title, words, face = { Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) { lead() } })
            IcodeTiles(tiles, onClose)
            held?.invoke()
            IcodeAskList { Column { lines.forEach { IcodeSheetLine(it, onClose) } } }
        }
    }
}

/** Up to four actions side by side, each an icon over its word, all as wide whether there are four or fewer. */
@Composable
fun IcodeTiles(actions: List<IcodeMenuAction>, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        actions.take(TILES).forEach { action ->
            val ink = if (action.enabled) IcodeColors.TextPrimary else IcodeColors.TextMuted
            Column(
                Modifier.weight(1f).heightIn(min = 72.dp).clip(IcodeKit.Card).background(IcodeColors.SurfaceTrack).does(action, onClose).padding(horizontal = 4.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(action.icon, contentDescription = null, tint = ink, modifier = Modifier.size(IcodeSizes.IconLg))
                Text(action.label, style = IcodeType.Tile.copy(color = ink), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
        repeat(TILES - actions.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** One action of a sheet as a line: › where it opens a page of the sheet, ✓ where it is the one chosen. */
@Composable
fun IcodeSheetLine(action: IcodeMenuAction, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val ink = if (action.enabled) IcodeColors.TextPrimary else IcodeColors.TextMuted
    Row(
        modifier.fillMaxWidth().heightIn(min = IcodeLines.SheetLine).clip(IcodeKit.Button).does(action, onClose).semantics { if (action.checked) selected = true }.padding(start = 1.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Icon(action.icon, contentDescription = null, tint = if (action.enabled) IcodeColors.TextSecondary else ink, modifier = Modifier.size(IcodeSizes.IconLg))
        Column(Modifier.weight(1f)) {
            Text(action.label, style = IcodeType.Name.copy(color = ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
            action.detail?.let { Text(it, style = if (action.detailTone == IcodeTone.Neutral) IcodeType.Small else IcodeType.Small.copy(color = action.detailTone.tint()), maxLines = 1, overflow = TextOverflow.StartEllipsis) }
        }
        if (action.checked) Icon(Icons.Outlined.Check, contentDescription = null, tint = IcodeColors.Accent, modifier = Modifier.size(IcodeSizes.IconLg))
        if (action.opensPage) Chevron()
    }
}

private fun Modifier.does(action: IcodeMenuAction, onClose: () -> Unit) = clickable(enabled = action.enabled, role = Role.Button) {
    if (!action.opensPage) onClose()
    action.onClick()
}
