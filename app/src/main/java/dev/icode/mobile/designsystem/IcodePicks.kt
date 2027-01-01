package dev.icode.mobile.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// A list in a sheet that one searches and picks from, as the models and the chats (design/v2/tools/Assistant Chat Redesign.html, 3 and 6).

/**
 * What a list is narrowed to, one of [values] chosen: they scroll sideways from edge to edge of the sheet, and the chosen one
 * comes into sight. [more] is a quiet word behind them that leads on, as "+ Agents".
 */
@Composable
fun <T> IcodeFilters(
    values: List<T>,
    chosen: T,
    label: (T) -> String,
    onChoose: (T) -> Unit,
    modifier: Modifier = Modifier,
    icon: (T) -> ImageVector? = { null },
    more: String = "",
    onMore: () -> Unit = {},
) = InBar {
    val state = rememberLazyListState()
    val at = values.indexOf(chosen)
    LaunchedEffect(at) { if (state.layoutInfo.visibleItemsInfo.none { it.index == at && it.offset + it.size <= state.layoutInfo.viewportEndOffset }) state.animateScrollToItem(at.coerceAtLeast(0)) }
    LazyRow(modifier.reach(IcodeKit.Edge).fillMaxWidth().selectableGroup(), state, PaddingValues(horizontal = IcodeKit.Edge), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        items(values) { value ->
            val on = value == chosen
            val ink = if (on) IcodeColors.Accent else IcodeColors.TextSecondary
            Filter(label(value), ink, if (on) IcodeColors.AccentFill.copy(alpha = ON_ALPHA) else IcodeColors.SurfaceTrack, 13.dp, icon(value), Modifier.clip(IcodeKit.Button).selectable(on, role = Role.RadioButton) { onChoose(value) })
        }
        if (more.isNotEmpty()) item { Filter(more, IcodeColors.TextSecondary, Color.Transparent, 9.dp, null, Modifier.clip(IcodeKit.Button).clickable(role = Role.Button, onClick = onMore)) }
    }
}

@Composable
private fun Filter(text: String, ink: Color, ground: Color, edge: Dp, icon: ImageVector?, modifier: Modifier) =
    Row(modifier.background(ground).height(34.dp).padding(horizontal = edge), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        if (icon != null) Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
        Text(text, style = IcodeType.SmallAction.copy(color = ink), maxLines = 1)
    }

/**
 * One of such a list: its [lead], its name ([code] for a model's), what is true of it in its [tone], and ✓ at the one that is
 * [chosen]. Its ground reaches a little over the words, so that these stay on the sheet's line. [end] is a word or ⋮.
 */
@Composable
fun IcodePick(
    title: String,
    words: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    chosen: Boolean = false,
    tone: IcodeTone = IcodeTone.Neutral,
    code: Boolean = false,
    lead: (@Composable () -> Unit)? = null,
    end: @Composable RowScope.() -> Unit = {},
) = Row(
    modifier.reach(OVER).fillMaxWidth().clip(PickShape).background(if (chosen) IcodeColors.AccentFill.copy(alpha = PICKED_ALPHA) else Color.Transparent)
        .selectable(chosen, role = Role.RadioButton, onClick = onClick).heightIn(min = IcodeLines.SheetLine).padding(horizontal = OVER, vertical = 5.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    if (lead != null) Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { lead() }
    Column(Modifier.weight(1f)) {
        Text(title, style = (if (code) IcodeType.Mono else IcodeType.Line).copy(color = if (chosen && code) IcodeColors.Accent else IcodeColors.TextPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (words.isNotEmpty()) Text(words, style = IcodeType.Small.copy(color = if (tone == IcodeTone.Neutral) IcodeColors.TextSecondary else tone.tint()), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (chosen) Icon(Icons.Outlined.Check, contentDescription = null, tint = IcodeColors.Accent, modifier = Modifier.size(20.dp))
    end()
}

/** As wide as it may be and [by] more on both sides: over the edge that the sheet keeps. */
private fun Modifier.reach(by: Dp) = layout { measurable, limits ->
    val over = by.roundToPx()
    val placed = measurable.measure(limits.copy(minWidth = limits.maxWidth + 2 * over, maxWidth = limits.maxWidth + 2 * over))
    layout(limits.maxWidth, placed.height) { placed.place(-over, 0) }
}

private val OVER = 10.dp
private val PickShape = RoundedCornerShape(11.dp)
private const val ON_ALPHA = 0.17f
private const val PICKED_ALPHA = 0.14f
