package dev.icode.mobile.ui.screens.entry

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import dev.icode.mobile.designsystem.IcodeCheckbox
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeFileRow
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeSpinner
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.busySemantics
import dev.icode.mobile.designsystem.rememberShownWhileBusy
import dev.icode.mobile.designsystem.tint
import dev.icode.mobile.domain.FileTypes
import dev.icode.mobile.domain.FileViewer
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.files.BrowsedItem
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.domain.isOpening
import dev.icode.mobile.ui.FileTypeIcon
import dev.icode.mobile.ui.FileViewerState
import dev.icode.mobile.ui.LocalFileViewer
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.SharedFiles
import dev.icode.mobile.ui.ThumbnailKind
import dev.icode.mobile.ui.parentName
import dev.icode.mobile.ui.rememberThumbnail

/**
 * One folder or file in Files (design/v2/entry/Files Redesign.html): in List view, icon (tap to
 * start choosing), name over its [detail] (in [detailColor]), and ⋮ for its sheet when not choosing
 * or carrying; in Small view ([compact]), one line with a smaller icon and [compactDetail] at the
 * end. Long-press always opens its sheet (or toggles it while choosing).
 */
@Composable
internal fun ItemRow(
    item: BrowsedItem,
    taps: ListingTaps,
    compact: Boolean,
    detail: String,
    compactDetail: String = detail,
    detailTone: IcodeTone = IcodeTone.Neutral,
) {
    val acts = itemActs(item, taps)
    val size = if (compact) IcodeSizes.IconMd else IcodeSizes.IconXl
    val opening = LocalICodeSnapshot.current.isOpening(item.location)
    val detailColor = if (detailTone == IcodeTone.Neutral) IcodeColors.TextSecondary else detailTone.tint()
    val showSpinner = rememberShownWhileBusy(opening)
    val canMore = !compact && acts.ticked == null && taps.showMore && taps.onActions != null
    IcodeFileRow(
        name = item.name,
        leading = {
            when {
                acts.ticked != null -> IcodeCheckbox(acts.ticked, onCheckedChange = null, modifier = Modifier.size(IcodeSizes.IconMd))
                showSpinner -> IcodeSpinner()
                else -> FileIcon(item, size)
            }
        },
        modifier = Modifier.busySemantics(opening),
        detail = detail,
        detailColor = detailColor,
        selected = acts.ticked == true,
        selectionBackground = IcodeColors.Accent.copy(alpha = IcodeKit.FILL_ALPHA),
        compact = compact,
        onLeadingClick = if (acts.ticked == null && !showSpinner) acts.onIcon else null,
        leadingClickLabel = "Choose ${item.name}",
        beforeTitle = if (acts.ticked != null) ({ if (showSpinner) IcodeSpinner() else FileIcon(item, size) }) else null,
        onClick = acts.onClick,
        onLongClick = acts.onLongClick,
        onMore = if (canMore) ({ taps.onActions!!.invoke(item) }) else null,
        opens = taps.opens && item.folder && acts.ticked == null,
        trailing = if (compact) ({ Text(compactDetail, style = IcodeType.Small.copy(color = detailColor), maxLines = 1) }) else null,
    )
}

/** One item as a grid's tile: its icon or thumbnail, and its name on two lines; highlighted when chosen. */
@Composable
internal fun ItemTile(item: BrowsedItem, taps: ListingTaps) {
    val acts = itemActs(item, taps)
    FileTile(
        picture = {
            val opening = LocalICodeSnapshot.current.isOpening(item.location)
            Box(Modifier.busySemantics(opening), contentAlignment = Alignment.TopEnd) {
                FileIcon(item, IcodeSizes.GridTilePicture, Modifier.then(acts.onIcon?.let { Modifier.clickable(onClickLabel = "Choose ${item.name}", onClick = it) } ?: Modifier))
                if (acts.ticked != null) IcodeCheckbox(acts.ticked, onCheckedChange = null)
                else if (rememberShownWhileBusy(opening)) IcodeSpinner()
            }
        },
        name = item.name,
        selected = acts.ticked == true,
        onClick = acts.onClick,
        onLongClick = acts.onLongClick,
    )
}

/** What [item]'s row or tile does with a tap, a long press, and a tap on its icon; whether it is ticked. */
private class ItemActs(val ticked: Boolean?, val onClick: () -> Unit, val onLongClick: (() -> Unit)?, val onIcon: (() -> Unit)?)

private fun itemActs(item: BrowsedItem, taps: ListingTaps): ItemActs {
    val ticked = taps.selection?.let { item.location in it }
    val tick = taps.onTick?.let { { it(item) } }
    return ItemActs(
        ticked = ticked,
        onClick = if (ticked != null && tick != null) tick else ({ taps.onOpen(item) }),
        onLongClick = if (ticked != null) tick else taps.onActions?.let { { it(item) } } ?: tick,
        onIcon = tick.takeIf { ticked == null },
    )
}

/**
 * [item]'s picture: a thumbnail of a picture, a drawing, a video or an app package once made;
 * else its icon. Its kind is what a scan found it is ([BrowsedItem.type]), or what its name says.
 */
@Composable
internal fun FileIcon(item: BrowsedItem, size: Dp, modifier: Modifier = Modifier) {
    val kind = if (item.folder) null else ThumbnailKind.of(item.name, item.type ?: FileTypes.of(item.name))
    val thumbnail = rememberThumbnail(item.location, kind, item.changedAt)
    if (thumbnail != null) {
        Image(thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier.size(size).clip(IcodeShapes.Small))
    } else {
        FileTypeIcon(item.name, item.folder, modifier, size, parent = parentName(item.location), type = item.type)
    }
}

/**
 * What opening an item does, wherever it is listed: a folder goes into the list; a file of a
 * workspace into the editor; one on phone storage into iCode's viewer when it has one for it, and
 * into Recent. [inIcode] is null for a file with nowhere in iCode to open, which [tap] hands to
 * another app.
 */
internal class Opening(
    private val context: Context,
    private val gateway: ICodeGateway,
    private val viewer: FileViewerState,
    private val browse: (String) -> Unit,
) {
    fun inIcode(item: BrowsedItem): (() -> Unit)? = when {
        item.folder -> { { browse(item.location) } }
        item.place == StoragePlace.Private -> { { gateway.dispatch(ICodeIntent.OpenFile(item.location)) } }
        else -> FileViewer.of(item.type ?: FileTypes.of(item.name))?.let { kind ->
            {
                viewer.show(item.location, item.name, kind)
                gateway.dispatch(FilesIntent.Opened(item.location))
            }
        }
    }

    fun tap(item: BrowsedItem) = (inIcode(item) ?: { SharedFiles.open(context, item.location, gateway::dispatch) }).invoke()
}

/** [Opening] on this screen's own: a folder opened goes to [browse]. */
@Composable
internal fun opening(browse: (String) -> Unit) =
    Opening(LocalContext.current, LocalICodeGateway.current, requireNotNull(LocalFileViewer.current) { "FileViewerState was not provided" }, browse)

/** A grid's tile: [picture] over the name on two lines, highlighted when [selected]. */
@Composable
private fun FileTile(picture: @Composable () -> Unit, name: String, selected: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    Column(
        Modifier
            .padding(IcodeSpacing.Space1)
            .clip(IcodeShapes.Small)
            .background(if (selected) IcodeColors.Accent.copy(alpha = IcodeKit.FILL_ALPHA) else Color.Transparent)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .padding(IcodeSpacing.Space2),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
    ) {
        picture()
        Text(name, style = IcodeType.Small.copy(color = IcodeColors.TextPrimary), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
