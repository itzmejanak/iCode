package dev.icode.mobile.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.HighlightOff
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.icode.mobile.domain.countOf

// The bar at the bottom of a page (design/v2/kit/iCode Design Kit.html, 3), on IcodeLines.

/**
 * The bar at the bottom of every page: its [content] from the left, the one thing to do next ([IcodeCorner]) or the bell
 * at its [end]. What has no room is cut off at the right, a branch's name first.
 */
@Composable
fun IcodeStatusBar(modifier: Modifier = Modifier, end: @Composable RowScope.() -> Unit = {}, content: @Composable RowScope.() -> Unit) = InBar {
    Row(modifier.floor().fillMaxWidth().height(IcodeLines.Bar).background(IcodeColors.Surface), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).fillMaxHeight().clipToBounds(), verticalAlignment = Alignment.CenterVertically, content = content)
        end()
    }
}

/** iCode's mark at the start of the bottom bar: Linux, and amber while it is not [ready]. */
@Composable
fun IcodeMarkKey(description: String, onClick: () -> Unit, modifier: Modifier = Modifier, ready: Boolean = true) {
    Box(
        modifier.width(IcodeLines.Lead).fillMaxHeight().background(if (ready) IcodeColors.AccentFill else IcodeColors.Amber).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { IcodeMark(description, tint = IcodeColors.OnAccent, modifier = Modifier.size(24.dp)) }
}

/** One thing in the bottom bar and how it stands: a branch, what to pull and push, problems. [opens]: it shows ▾, for a choice. */
@Composable
fun IcodeBarItem(text: String, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, tone: IcodeTone = IcodeTone.Neutral, strong: Boolean = false, opens: Boolean = false, enabled: Boolean = true) {
    val ink = if (!enabled) IcodeColors.TextMuted else if (strong) IcodeColors.TextPrimary else tone.tint()
    Row(
        modifier.fillMaxHeight().clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = description }.padding(horizontal = if (strong) 10.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        icon?.let { Icon(it, contentDescription = null, tint = if (strong) IcodeColors.TextSecondary else ink, modifier = Modifier.size(17.dp)) }
        if (text.isNotEmpty()) Text(text, Modifier.weight(1f, fill = false), style = (if (strong) IcodeType.Tile else IcodeType.Bar).copy(color = ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (opens) Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, tint = ink, modifier = Modifier.size(IcodeSizes.IconSm))
    }
}

/**
 * Git in a workspace's bar: the [branch], which gives way when there is no room, and beside it what to pull and push, or a cloud
 * while it is not [published]. Its icon stands on the line of the names above. Without [onSync] the branch stands alone:
 * beside an [IcodeCorner], which needs the room, and on a commit without a branch.
 */
@Composable
fun RowScope.IcodeBarGit(branch: String, onBranch: () -> Unit, behind: Int = 0, ahead: Int = 0, published: Boolean = true, onSync: (() -> Unit)? = null) {
    BarCounts("Branch $branch", onBranch, Modifier.weight(1f, fill = false), start = IcodeLines.LeadGap) {
        BarIcon(IcodeIcons.Branch)
        Text(branch, Modifier.widthIn(max = 92.dp), style = IcodeType.Bar.copy(color = IcodeColors.TextPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (onSync != null) BarCounts(syncSpoken(behind, ahead, published), onSync) {
        BarIcon(if (published) Icons.Outlined.Sync else Icons.Outlined.Cloud)
        if (behind > 0) BarCount(Icons.Outlined.ArrowDownward, behind, size = 13.dp)
        if (ahead > 0) BarCount(Icons.Outlined.ArrowUpward, ahead, size = 13.dp)
    }
    Spacer(Modifier.width(5.dp))
}

/** The problems in a workspace's bar: errors in red, warnings in amber, and a tick when there is neither. Without Git they stand on its line. */
@Composable
fun IcodeBarProblems(errors: Int, warnings: Int, onClick: () -> Unit) {
    val none = errors == 0 && warnings == 0
    BarCounts(if (none) "No problems" else "${countOf(errors, "error")}, ${countOf(warnings, "warning")}", onClick, start = IcodeLines.LeadGap, between = 9.dp) {
        if (none) BarCount(Icons.Outlined.CheckCircle, 0)
        if (errors > 0) BarCount(Icons.Outlined.HighlightOff, errors, IcodeColors.Error)
        if (warnings > 0) BarCount(Icons.Outlined.WarningAmber, warnings, IcodeColors.Amber)
    }
}

private fun syncSpoken(behind: Int, ahead: Int, published: Boolean): String =
    if (!published) "Publish Branch" else if (behind == 0 && ahead == 0) "Pull and push" else "Pull and push, $behind to pull, $ahead to push"

@Composable
private fun BarCounts(description: String, onClick: () -> Unit, modifier: Modifier = Modifier, start: Dp = 7.dp, between: Dp = 5.dp, content: @Composable RowScope.() -> Unit) = Row(
    modifier.fillMaxHeight().clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description }.padding(start = start, end = 7.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(between),
    content = content,
)

@Composable
private fun BarIcon(icon: ImageVector, tint: Color = IcodeColors.TextSecondary, size: Dp = 17.dp) = Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size))

/** An icon and how many of it: numbers of one width, so nothing moves while they count. */
@Composable
private fun BarCount(icon: ImageVector, count: Int, tint: Color = IcodeColors.TextSecondary, size: Dp = 17.dp) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (size < 17.dp) 1.dp else 4.dp)) {
    BarIcon(icon, tint, size)
    Text(count.toString(), style = IcodeType.Bar.copy(fontFamily = PlexMono, fontWeight = FontWeight.Medium, color = tint), maxLines = 1)
}

/** The next step, always in the bottom bar's corner: Save, Stage, Commit — and Stop, with its own icon, while it [runs]. */
@Composable
fun IcodeCorner(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, runs: Boolean = false, busy: Boolean = false) {
    val ground = if (runs) IcodeColors.SurfaceTrack else if (enabled || busy) IcodeColors.AccentFill else Color.Transparent
    val ink = if (runs) IcodeColors.TextPrimary else if (enabled || busy) IcodeColors.OnAccent else IcodeColors.TextMuted
    Row(
        modifier.fillMaxHeight().background(ground).clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick).busySemantics(busy).padding(start = 12.dp, end = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (rememberShownWhileBusy(busy)) IcodeSpinner(color = ink)
        else Icon(if (runs) Icons.Rounded.Stop else icon, contentDescription = null, tint = if (runs) IcodeColors.Error else ink, modifier = Modifier.size(19.dp))
        Text(text, style = IcodeType.Action.copy(color = ink), maxLines = 1)
    }
}
