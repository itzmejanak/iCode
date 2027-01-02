package dev.icode.mobile.designsystem

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

// Lines without a card (design/v2/kit/iCode Design Kit.html, 2), for long lists and for files. They go from side to side and keep IcodeLines by themselves.

/**
 * One of a long list: its [lead], its name, a word beside it ([sub]), and at the end how it stands ([word], in its [tone],
 * with the spinner while it is [busy]) and ⋮.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IcodeLine(
    name: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    sub: String = "",
    word: String = "",
    tone: IcodeTone = IcodeTone.Neutral,
    busy: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    lead: @Composable () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = IcodeLines.Line).combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .padding(start = IcodeKit.Edge, end = if (onMore == null) IcodeKit.Edge else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(LINE_ICON), contentAlignment = Alignment.Center) { lead() }
        // The name stays whole as long as it can; what stands beside it gives way.
        Row(Modifier.weight(1f).padding(start = 12.dp, end = 12.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(name, Modifier.alignByBaseline(), style = IcodeType.Line.copy(color = IcodeColors.Accent), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, Modifier.alignByBaseline().weight(1f, fill = false), style = IcodeType.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (busy) IcodeSpinner(Modifier.padding(end = 6.dp), size = 13.dp)
        // What needs the user is seen without its colour, too.
        if (tone == IcodeTone.Warning && word.isNotEmpty()) Box(Modifier.padding(end = 4.dp)) { StatusDot(tone.tint(), 5.dp) }
        if (word.isNotEmpty()) Text(word, style = IcodeType.Small.copy(color = tone.tint()), maxLines = 1)
        if (onMore != null) {
            Spacer(Modifier.width(6.dp))
            IcodeBarKey(Icons.Outlined.MoreVert, "More for $name", onMore, tint = IcodeColors.TextMuted, align = BarKeyAlign.End)
        }
    }
}

/** A line that starts something, in the accent: New Workspace…, More…. Without an [icon] its text keeps its place. */
@Composable
fun IcodeLinkLine(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    Row(
        modifier.fillMaxWidth().heightIn(min = IcodeLines.LinkLine).clickable(role = Role.Button, onClick = onClick).padding(horizontal = IcodeKit.Edge),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = IcodeColors.Accent, modifier = Modifier.size(LINE_ICON)) else Spacer(Modifier.width(LINE_ICON))
        Text(text, style = IcodeType.Line.copy(color = IcodeColors.Accent, fontWeight = FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** What Git or the code says about a file: the letter at its end, the word it stands for, and the colour of both and of the name. */
data class FileMark(val letter: String, val word: String, val tone: IcodeTone)

/**
 * A file or a folder, in a tree or a list, as VS Code has them: a step to the right for each folder it is in ([depth]), with
 * the lines of those folders; the arrow of a folder that is [open] or not, whose place stays empty for a file (null).
 * [roomy] is Layout's choice, [sub] where it is, [weak] one that Git ignores.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IcodeFileLine(
    name: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    depth: Int = 0,
    open: Boolean? = null,
    picked: Boolean = false,
    roomy: Boolean = false,
    weak: Boolean = false,
    faded: Boolean = false,
    sub: String = "",
    mark: FileMark? = null,
    end: (@Composable RowScope.() -> Unit)? = null,
    onToggleFold: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    lead: @Composable () -> Unit,
) {
    val guide = IcodeColors.Outline.copy(alpha = GUIDE_ALPHA)
    val ink = if (mark != null) mark.tone.tint() else if (weak) IcodeColors.TextMuted else IcodeColors.TextPrimary
    val high = if (roomy) IcodeLines.FileLineRoomy else IcodeLines.FileLine
    Row(
        modifier.fillMaxWidth().height(high)
            .alpha(if (faded) MOVED_ALPHA else 1f)
            .background(if (picked) IcodeColors.Accent.copy(alpha = PICKED_ALPHA) else Color.Transparent)
            .drawBehind { repeat(depth) { at -> drawRect(guide, Offset((GUIDE_FIRST + IcodeLines.Depth * at).toPx(), 0f), Size(1.dp.toPx(), size.height)) } }
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .semantics { if (open != null) stateDescription = if (open) "Open" else "Closed" }
            .padding(start = FILE_START + IcodeLines.Depth * depth),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val foldBox = if (open != null && onToggleFold != null) {
            Modifier.size(FOLD_ICON).clickable(role = Role.Button, onClick = onToggleFold)
        } else {
            Modifier.size(FOLD_ICON)
        }
        Box(foldBox, contentAlignment = Alignment.Center) { if (open != null) FoldArrow(open) }
        Box(Modifier.padding(horizontal = 7.dp).width(LINE_ICON).alpha(if (weak) WEAK_ICON_ALPHA else 1f), contentAlignment = Alignment.Center) { lead() }
        Row(Modifier.weight(1f).padding(end = 6.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            val style = if (roomy) IcodeType.Body.copy(color = ink, fontSize = IcodeType.Name.fontSize) else IcodeType.Body.copy(color = ink)
            Text(name, Modifier.alignByBaseline(), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, Modifier.alignByBaseline().weight(1f, fill = false), style = IcodeType.Small, maxLines = 1, overflow = TextOverflow.StartEllipsis)
        }
        mark?.let {
            // Beside ⋮ or trailing content it moves closer; alone it stands on the last line.
            val word = it.letter.length > 2
            val hasTrailing = onMore != null || end != null
            val place = when {
                word && hasTrailing -> Modifier.padding(end = 2.dp)
                word -> Modifier.padding(end = IcodeKit.Edge)
                hasTrailing -> Modifier.offset(x = 2.dp).width(20.dp)
                else -> Modifier.width(IcodeLines.End)
            }
            Text(it.letter, place.semantics { contentDescription = it.word }, style = IcodeType.Small.copy(color = ink), textAlign = if (word) TextAlign.End else TextAlign.Center, maxLines = 1)
        }
        end?.invoke(this)
        if (onMore != null) IcodeBarKey(Icons.Outlined.MoreVert, "More for $name", onMore, align = BarKeyAlign.End)
    }
}

/** Inline create/rename row inside a file tree, keeping depth guides, live icon, confirm/cancel keys, and error caption. */
@Composable
fun IcodeInlineFileEdit(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    depth: Int,
    folder: Boolean,
    canConfirm: Boolean,
    busy: Boolean,
    error: String?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    roomy: Boolean = false,
    lead: @Composable () -> Unit,
) {
    val guide = IcodeColors.Outline.copy(alpha = GUIDE_ALPHA)
    val high = if (roomy) IcodeLines.FileLineRoomy else IcodeLines.FileLine
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(high)
                .background(IcodeColors.Accent.copy(alpha = PICKED_ALPHA))
                .drawBehind { repeat(depth) { at -> drawRect(guide, Offset((GUIDE_FIRST + IcodeLines.Depth * at).toPx(), 0f), Size(1.dp.toPx(), size.height)) } }
                .padding(start = FILE_START + IcodeLines.Depth * depth),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(FOLD_ICON), contentAlignment = Alignment.Center) { if (folder) FoldArrow(open = false) }
            Box(Modifier.padding(horizontal = 7.dp).width(LINE_ICON), contentAlignment = Alignment.Center) { lead() }
            TypedText(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.weight(1f).padding(end = 4.dp),
                placeholder = placeholder,
                textStyle = if (roomy) IcodeType.Body.copy(color = IcodeColors.TextPrimary, fontSize = IcodeType.Name.fontSize) else IcodeType.Body,
                singleLine = true,
                inputModifier = Modifier.focusRequester(focus).semantics { contentDescription = placeholder },
                secret = false,
                literal = true,
                onGo = { if (canConfirm && !busy) onConfirm() },
            )
            if (busy) {
                Box(Modifier.width(IcodeLines.Beside).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    IcodeSpinner(size = IcodeSizes.IconMd)
                }
            } else {
                IcodeBarKey(Icons.Outlined.Check, "Done", onConfirm, wide = IcodeLines.Beside, tint = IcodeColors.Accent, enabled = canConfirm)
            }
            IcodeBarKey(Icons.Outlined.Close, "Stop", onCancel, align = BarKeyAlign.End)
        }
        if (error != null) {
            Text(
                error,
                Modifier.padding(start = FILE_START + IcodeLines.Depth * depth + FOLD_ICON + 14.dp + LINE_ICON, end = IcodeKit.Edge, top = 2.dp, bottom = 6.dp),
                style = IcodeType.Caption.copy(color = IcodeColors.Error),
            )
        }
    }
}

/** The name over some files, which opens and closes them: how many they are (or a [badge]), and its [keys] at the end. */
@Composable
fun IcodeFold(
    title: String,
    open: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int? = null,
    badge: String? = count?.toString(),
    keys: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().height(IcodeLines.Fold).clickable(role = Role.Button, onClick = onToggle).semantics { stateDescription = if (open) "Open" else "Closed" }.padding(start = FILE_START),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FoldArrow(open)
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(title.uppercase(), Modifier.padding(start = 6.dp).weight(1f, fill = false), style = IcodeType.Group.copy(color = IcodeColors.TextPrimary, fontWeight = FontWeight.Bold, letterSpacing = 0.03.em), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (badge != null) Text(badge, Modifier.padding(start = 9.dp).background(IcodeColors.SurfaceTrack, IcodeKit.Button).padding(horizontal = 8.dp, vertical = 1.dp), style = IcodeType.PageWords.copy(color = IcodeColors.TextPrimary, fontWeight = FontWeight.Medium))
        }
        keys()
    }
}

@Composable
private fun FoldArrow(open: Boolean) = Icon(
    if (open) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
    contentDescription = null,
    tint = IcodeColors.TextSecondary,
    modifier = Modifier.size(FOLD_ICON),
)

private val LINE_ICON = 20.dp
private val FOLD_ICON = 18.dp
private val FILE_START = 6.dp

/** The line under a folder's arrow: its middle, where the next file's arrow begins. */
private val GUIDE_FIRST: Dp = FILE_START + FOLD_ICON / 2
private const val GUIDE_ALPHA = 0.55f
private const val PICKED_ALPHA = 0.15f
private const val WEAK_ICON_ALPHA = 0.5f
private const val MOVED_ALPHA = 0.45f
