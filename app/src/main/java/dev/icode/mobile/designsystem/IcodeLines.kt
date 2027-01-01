package dev.icode.mobile.designsystem

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/**
 * The lines everything stands on (design/v2/kit/iCode Design Kit.html, 11), one set for every page.
 * Outer icons align optically with [IcodeKit.Edge] (18 dp from both screen edges) inside full
 * [Lead] / [End] (48 dp) touch targets, and text starts at 58 dp ([Lead] + [LeadGap]).
 */
object IcodeLines {
    /** The room of a bar's first icon (and the left rail), 48 dp wide. */
    val Lead = 48.dp

    /** From there to the text. */
    val LeadGap = 10.dp

    /** The room of the last icon, in a bar and at the end of a line, 48 dp wide. */
    val End = 48.dp

    /** An icon beside the last one, and each of the tools in Home's bar. */
    val Beside = 44.dp
    val Tool = 52.dp

    /** The top line of a page and the field it turns into, the head of a settings page, tabs under another line, every bar at the bottom. */
    val Title = 52.dp
    val TopField = 36.dp
    val PageHead = 60.dp
    val Tabs = 40.dp
    val Bar = 46.dp

    /** What is typed into: a search, a value. */
    val Search = 40.dp
    val Field = 46.dp

    /** A card with two lines, one with a single line, and one in the sheet of an item. */
    val Row = 64.dp
    val ThinRow = 50.dp
    val SheetLine = 54.dp

    /** A file or a folder in a list. */
    val FileRow = 56.dp

    /** Inside a card, from its side to its icon; what stands first takes [CardLead], so the words of all cards start on one line. */
    val Card = 15.dp
    val CardLead = 22.dp

    /** Lines without a card: one of a list, one that opens something, a file as Layout has it, and the name over some of them. */
    val Line = 46.dp
    val LinkLine = 42.dp
    val FileLine = 38.dp
    val FileLineRoomy = 46.dp
    val Fold = 36.dp

    /** A file's step to the right for each folder it is in. */
    val Depth = 12.dp
}

/** How far text in a bar grows with the text size: what stands in a bar stays in sight. */
private const val BAR_TEXT_MOST = 1.15f

/** [content] of a bar, whose text grows a little only. */
@Composable
internal fun InBar(content: @Composable () -> Unit) {
    val now = LocalDensity.current
    val most = BAR_TEXT_MOST / LocalIcodeUiTextScale.current
    CompositionLocalProvider(LocalDensity provides Density(now.density, now.fontScale.coerceAtMost(most)), content = content)
}

/** Where a bar key's icon sits inside its touch box: centred, or flush with the outer [IcodeKit.Edge] margin. */
enum class BarKeyAlign { Center, Start, End }

/**
 * An icon to tap in a bar or at a line's end, as high as what it stands in: [IcodeLines.Lead] [wide] with
 * [BarKeyAlign.Start] as the first, [IcodeLines.End] with [BarKeyAlign.End] as the last so wide top-bar icons and
 * narrow ⋮ dots share one right optical edge at [IcodeKit.Edge]. It carries a [count], or a [dot] for something new.
 */
@Composable
fun IcodeBarKey(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    wide: Dp = IcodeLines.End,
    tint: Color = IcodeColors.TextSecondary,
    size: Dp = IcodeSizes.IconLg,
    enabled: Boolean = true,
    count: Int = 0,
    dot: Boolean = false,
    align: BarKeyAlign = BarKeyAlign.Center,
) {
    val edgePadding = when (align) {
        BarKeyAlign.Start -> Modifier.padding(start = IcodeKit.Edge - 2.dp)
        BarKeyAlign.End -> Modifier.padding(end = IcodeKit.Edge)
        BarKeyAlign.Center -> Modifier
    }
    val placement = when (align) {
        BarKeyAlign.Start -> Alignment.CenterStart
        BarKeyAlign.End -> Alignment.CenterEnd
        BarKeyAlign.Center -> Alignment.Center
    }
    val opticalEnd = if (align == BarKeyAlign.End && icon == Icons.Outlined.MoreVert) 7.dp else 0.dp
    Box(
        modifier.width(wide).fillMaxHeight().clickable(enabled = enabled, role = Role.Button, onClick = onClick).then(edgePadding),
        contentAlignment = placement,
    ) {
        Box(Modifier.offset(x = opticalEnd), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = description, tint = if (enabled) tint else IcodeColors.TextMuted, modifier = Modifier.size(size))
            if (count > 0) CountBadge(count, at = DpOffset(12.dp, (-10).dp)) else if (dot) IconDot()
        }
    }
}
