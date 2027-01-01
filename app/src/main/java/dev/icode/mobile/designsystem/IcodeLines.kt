package dev.icode.mobile.designsystem

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
 * The lines everything stands on (design/v2/kit/iCode Design Kit.html, 11), one set for every page. In a bar the first
 * icon's middle is 24 from the side and its text starts at 58; the last icon's middle is 18 from the other side. What a
 * page holds is [IcodeKit.Edge] from both.
 */
object IcodeLines {
    /** The room of a bar's first icon, which stands in its middle. The rail is as wide, so its icons stand on the same line. */
    val Lead = 48.dp

    /** From there to the text. */
    val LeadGap = 10.dp

    /** The room of the last icon, in a bar and at the end of a line. */
    val End = 36.dp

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

/**
 * An icon to tap in a bar or at a line's end, as high as what it stands in: [IcodeLines.Lead] [wide] as the first,
 * [IcodeLines.End] as the last, so that it stands on its line. It carries a [count], or a [dot] for something new.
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
) {
    Box(
        modifier.width(wide).fillMaxHeight().clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = if (enabled) tint else IcodeColors.TextMuted, modifier = Modifier.size(size))
        if (count > 0) CountBadge(count, at = DpOffset(12.dp, (-10).dp)) else if (dot) IconDot()
    }
}
