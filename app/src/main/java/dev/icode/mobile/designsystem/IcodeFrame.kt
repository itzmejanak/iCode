package dev.icode.mobile.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// The frame of a page and its bars (design/v2/kit/iCode Design Kit.html, 1 and 3), all on IcodeLines.

/** Where the tools of a workspace stand, as its Layout has it. */
enum class ToolsPlace { Left, Right, Bottom }

/**
 * What every page is put into: its [head], the [tools] beside or under what it shows, one line of [news], and the [bar]
 * at the bottom. A page that has no such part leaves it out; the others keep their places.
 *
 * Nothing stands over the tools: they begin at the top edge, with the way back at their head. Where they are not on the left,
 * the way back is handed to the [head], which has it first ([IcodeTop], or [IcodeTabStrip] where files are open).
 */
@Composable
fun IcodeFrame(
    head: @Composable (back: @Composable () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    leaving: BarLeave = BarLeave.Back,
    tools: (@Composable () -> Unit)? = null,
    place: ToolsPlace = ToolsPlace.Left,
    news: (@Composable () -> Unit)? = null,
    bar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val back: @Composable () -> Unit = { if (onBack != null) IcodeBarKey(leaving.icon, leaving.label, onBack, wide = IcodeLines.Lead, tint = IcodeColors.TextPrimary) }
    val atTools = tools != null && place == ToolsPlace.Left
    Column(modifier.fillMaxSize().background(IcodeColors.Background)) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            if (tools != null && atTools) Column(Modifier.width(IcodeLines.Lead).fillMaxHeight().toTheEdge()) {
                if (onBack != null) Box(Modifier.height(IcodeLines.Title)) { back() }
                Box(Modifier.weight(1f)) { tools() }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                head(if (atTools) ({}) else back)
                content()
            }
            if (tools != null && place == ToolsPlace.Right) Box(Modifier.toTheEdge()) { tools() }
        }
        news?.invoke()
        if (place == ToolsPlace.Bottom) tools?.invoke()
        bar?.invoke()
    }
}

/** The ground of what stands at the top edge, continued behind the phone's own status bar. */
@Composable
internal fun Modifier.toTheEdge(ground: Color = IcodeColors.Surface): Modifier {
    val above = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
    return drawBehind { drawRect(ground, Offset(0f, -above), Size(size.width, size.height + above)) }
}

/**
 * The top line of a page: no bar, it stands on the page's own ground. Its [name], where it is ([sub]) if the name does not say
 * so, and at its [end] the two or three things needed most; the rest is behind the last of them.
 */
@Composable
fun IcodeTop(name: String, back: @Composable () -> Unit, modifier: Modifier = Modifier, sub: String = "", end: @Composable RowScope.() -> Unit = {}) = InBar {
    Row(modifier.fillMaxWidth().height(IcodeLines.Title), verticalAlignment = Alignment.CenterVertically) {
        back()
        Row(Modifier.weight(1f).padding(start = IcodeLines.LeadGap), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, (if (sub.isEmpty()) Modifier.weight(1f) else Modifier).alignByBaseline(), style = IcodeType.SheetTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, Modifier.weight(1f).alignByBaseline(), style = IcodeType.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        end()
    }
}

/** Home's top line: its large name, which scrolls away with the page. */
@Composable
fun IcodeHomeTop(end: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = IcodeLines.Title).height(IntrinsicSize.Min).padding(start = IcodeKit.Edge), verticalAlignment = Alignment.CenterVertically) {
        Text("iCode", Modifier.weight(1f), style = IcodeType.Hero, maxLines = 1)
        InBar { end() }
    }
}

/**
 * The top line while one searches: the field takes the name's place, and what is found that of the page. Its text stands on the
 * line of the names under it, [beside] the tools or without them.
 */
@Composable
fun IcodeTopSearch(value: String, onValueChange: (String) -> Unit, placeholder: String, onLeave: () -> Unit, modifier: Modifier = Modifier, beside: Boolean = true, inputModifier: Modifier = Modifier) = InBar {
    Row(modifier.fillMaxWidth().height(IcodeLines.Title).padding(start = if (beside) IcodeLines.LeadGap else IcodeKit.Edge), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).height(IcodeLines.TopField).background(IcodeColors.Surface, IcodeKit.Button).padding(start = if (beside) 22.dp else 7.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (beside) 8.dp else 7.dp),
        ) {
            Icon(Icons.Outlined.Search, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
            TypedText(value, onValueChange, Modifier.weight(1f), placeholder, IcodeType.Body, singleLine = true, inputModifier.semantics { contentDescription = placeholder }, secret = false, literal = true)
        }
        IcodeBarKey(Icons.Outlined.Close, "Stop searching", onLeave)
    }
}

/** The top line of the terminal: its [tabs], drawn as the entries of the bar below, only the open one in the accent. */
@Composable
fun IcodeTopTabs(tabs: List<BottomBarItem>, back: @Composable () -> Unit, modifier: Modifier = Modifier, end: @Composable RowScope.() -> Unit = {}) = InBar {
    Row(modifier.fillMaxWidth().height(IcodeLines.Title), verticalAlignment = Alignment.CenterVertically) {
        back()
        Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()).padding(start = IcodeLines.LeadGap), horizontalArrangement = Arrangement.spacedBy(17.dp)) {
            tabs.forEach { BottomBarEntry(it) }
        }
        end()
    }
}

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
    ) { IcodeMark(description, tint = IcodeColors.OnAccent, modifier = Modifier.size(27.dp)) }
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

/** The branch in the bottom bar: a long name gives way to what stands beside it. */
@Composable
fun RowScope.IcodeBarName(text: String, description: String, icon: ImageVector, onClick: () -> Unit) =
    IcodeBarItem(text, description, onClick, Modifier.weight(1f, fill = false).widthIn(max = 112.dp), icon)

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
