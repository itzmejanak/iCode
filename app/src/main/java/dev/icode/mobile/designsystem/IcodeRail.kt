package dev.icode.mobile.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/** One tool of a workspace: an icon on the rail, or an icon with its name where the tools stand at the bottom. */
@Immutable
data class ActivityRailEntry(
    val icon: ImageVector,
    val label: String,
    val active: Boolean = false,
    /** Count shown over the icon, as VS Code marks pending changes. Zero hides it. */
    val badge: Int = 0,
    /** Keep a primary shortcut accented even while another rail item is selected. */
    val accented: Boolean = false,
    /** Its icon's colour where its state gives one (the assistant waiting for you), over the accent's. */
    val tint: Color? = null,
    /** A ring around it while something runs there. */
    val dot: Color? = null,
    /** What the count says: problems are red. */
    val tone: IcodeTone = IcodeTone.Accent,
    /** Its name under the icon, where [label] is too long for it. */
    val short: String = label,
    val onClick: () -> Unit = {},
)

/**
 * The tools of a workspace (design/v2/workspace/Tree Redesign.html): a rail [IcodeLines.Lead] wide beside what they show,
 * the open one with the accent at the page's edge; or one bar under it, each with its name, without [bottomEntries].
 */
@Composable
fun ActivityRail(
    entries: List<ActivityRailEntry>,
    modifier: Modifier = Modifier,
    bottomEntries: List<ActivityRailEntry> = emptyList(),
    place: ToolsPlace = ToolsPlace.Left,
) {
    if (place == ToolsPlace.Bottom) return NamedTools(entries, modifier)
    Column(modifier.rail().width(IcodeLines.Lead).fillMaxHeight().background(IcodeColors.Surface)) {
        entries.forEach { RailItem(it, place) }
        if (bottomEntries.isNotEmpty()) {
            Spacer(Modifier.weight(1f))
            bottomEntries.forEach { RailItem(it, place) }
        }
    }
}

@Composable
private fun RailItem(entry: ActivityRailEntry, place: ToolsPlace) {
    Box(Modifier.size(IcodeLines.Lead).selectable(entry.active, role = Role.Tab, onClick = entry.onClick), contentAlignment = Alignment.Center) {
        if (entry.active) Box(Modifier.align(if (place == ToolsPlace.Right) Alignment.CenterEnd else Alignment.CenterStart).width(ACTIVE_LINE).fillMaxHeight().background(IcodeColors.Accent))
        ToolIcon(entry, off = IcodeColors.TextMuted, on = IcodeColors.TextPrimary)
        if (entry.badge > 0) CountBadge(entry.badge, at = DpOffset(11.dp, 8.dp), tone = entry.tone)
    }
}

@Composable
private fun NamedTools(entries: List<ActivityRailEntry>, modifier: Modifier) = InBar {
    Row(modifier.floor().fillMaxWidth().background(IcodeColors.Surface).padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 8.dp)) {
        entries.forEach { entry ->
            Column(
                Modifier.weight(1f).selectable(entry.active, role = Role.Tab, onClick = entry.onClick).defaultMinSize(minHeight = IcodeLines.Title),
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    ToolIcon(entry, off = IcodeColors.TextSecondary, on = IcodeColors.Accent)
                    if (entry.badge > 0) CountBadge(entry.badge, at = DpOffset(17.dp, (-7).dp), tone = entry.tone)
                }
                Text(entry.short, style = IcodeType.PageWords.copy(color = if (entry.active) IcodeColors.Accent else IcodeColors.TextSecondary), maxLines = 1, modifier = Modifier.clearAndSetSemantics { })
            }
        }
    }
}

@Composable
private fun ToolIcon(entry: ActivityRailEntry, off: Color, on: Color) {
    val ring = entry.dot
    Box(Modifier.then(if (ring != null) Modifier.size(38.dp).border(1.5.dp, ring, RING) else Modifier), contentAlignment = Alignment.Center) {
        Icon(entry.icon, contentDescription = entry.label, tint = entry.tint ?: if (entry.active) on else if (entry.accented) IcodeColors.Accent else off, modifier = Modifier.size(25.dp))
    }
}

private val ACTIVE_LINE = 2.5.dp
private val RING = RoundedCornerShape(6.dp)

/** One entry in a bottom tab or action bar (design/v2/entry/Files Redesign.html, `.tabs4`). */
@Immutable
data class BottomTabEntry(
    val icon: ImageVector,
    val label: String,
    val active: Boolean = false,
    val enabled: Boolean = true,
    val strong: Boolean = false,
    val onClick: () -> Unit,
)

/** Equal-width bottom bar with icon over short label: Files' four places and selection actions. */
@Composable
fun IcodeBottomTabs(entries: List<BottomTabEntry>, modifier: Modifier = Modifier, tabs: Boolean = true) = InBar {
    Row(modifier.floor().fillMaxWidth().background(IcodeColors.Surface).padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 8.dp)) {
        entries.forEach { entry ->
            val ink = when {
                entry.active -> IcodeColors.Accent
                entry.strong && entry.enabled -> IcodeColors.TextPrimary
                else -> IcodeColors.TextSecondary
            }
            val tap = if (tabs) Modifier.selectable(entry.active, enabled = entry.enabled, role = Role.Tab, onClick = entry.onClick)
            else Modifier.clickable(enabled = entry.enabled, role = Role.Button, onClick = entry.onClick)
            Column(
                Modifier.weight(1f).alpha(if (entry.enabled) 1f else IcodeKit.OFF_ALPHA).then(tap).defaultMinSize(minHeight = IcodeLines.Title),
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(entry.icon, contentDescription = entry.label, tint = ink, modifier = Modifier.size(IcodeSizes.IconLg))
                Text(entry.label, style = IcodeType.PageWords.copy(color = ink), maxLines = 1, modifier = Modifier.clearAndSetSemantics { })
            }
        }
    }
}
