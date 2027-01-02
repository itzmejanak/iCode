package dev.icode.mobile.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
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
    val back: @Composable () -> Unit = { if (onBack != null) IcodeBarKey(leaving.icon, leaving.label, onBack, wide = IcodeLines.Lead, tint = IcodeColors.TextPrimary, align = BarKeyAlign.Start) }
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

/** The name over some lines of Home: Start, Recent. */
@Composable
fun IcodeHomeLabel(text: String, modifier: Modifier = Modifier, first: Boolean = false) =
    Text(text, modifier.padding(start = IcodeKit.Edge, top = if (first) 8.dp else 20.dp, bottom = 4.dp).semantics { heading() }, style = IcodeType.SheetTitle)

/**
 * The top line while one searches: the field takes the name's place, and what is found that of the page. Its text stands on the
 * line of the names under it, [beside] the tools or without them. [onGo]: what the keyboard's Go does, the first that was found.
 */
@Composable
fun IcodeTopSearch(value: String, onValueChange: (String) -> Unit, placeholder: String, onLeave: () -> Unit, modifier: Modifier = Modifier, beside: Boolean = true, inputModifier: Modifier = Modifier, onGo: (() -> Unit)? = null) = InBar {
    Row(modifier.fillMaxWidth().height(IcodeLines.Title).padding(start = if (beside) IcodeLines.LeadGap else IcodeKit.Edge), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).height(IcodeLines.TopField).background(IcodeColors.Surface, IcodeKit.Button).padding(start = if (beside) 22.dp else 7.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (beside) 8.dp else 7.dp),
        ) {
            Icon(Icons.Outlined.Search, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
            TypedText(value, onValueChange, Modifier.weight(1f), placeholder, IcodeType.Body, singleLine = true, inputModifier.semantics { contentDescription = placeholder }, secret = false, literal = true, onGo = onGo)
        }
        IcodeBarKey(Icons.Outlined.Close, "Stop searching", onLeave, align = BarKeyAlign.End)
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

/** One choice in the Layout sheet: a miniature preview of the tools on the left, right, or bottom. */
@Composable
fun IcodeLayoutTile(label: String, place: ToolsPlace, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val accent = IcodeColors.Accent
    val body = IcodeColors.Background
    val line = IcodeColors.TextMuted.copy(alpha = 0.6f)
    Column(
        modifier.heightIn(min = 104.dp).clip(IcodeKit.Card).background(IcodeColors.SurfaceTrack)
            .border(1.5.dp, if (selected) accent else Color.Transparent, IcodeKit.Card)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier.size(42.dp, 58.dp).clip(RoundedCornerShape(6.dp)).background(body).drawBehind {
                val strip = if (place == ToolsPlace.Bottom) 10.dp.toPx() else 9.dp.toPx()
                when (place) {
                    ToolsPlace.Left -> drawRect(accent, Offset.Zero, Size(strip, size.height))
                    ToolsPlace.Right -> drawRect(accent, Offset(size.width - strip, 0f), Size(strip, size.height))
                    ToolsPlace.Bottom -> drawRect(accent, Offset(0f, size.height - strip), Size(size.width, strip))
                }
                val startX = when (place) {
                    ToolsPlace.Left -> 14.dp.toPx()
                    ToolsPlace.Right -> 6.dp.toPx()
                    ToolsPlace.Bottom -> 8.dp.toPx()
                }
                val width = if (place == ToolsPlace.Bottom) 26.dp.toPx() else 20.dp.toPx()
                val step = 9.dp.toPx()
                val top = if (place == ToolsPlace.Bottom) 7.dp.toPx() else 9.dp.toPx()
                repeat(4) { i ->
                    drawRect(line, Offset(startX, top + i * step), Size(width, 3.dp.toPx()))
                }
            },
        )
        Text(label, style = IcodeType.Tile.copy(color = if (selected) IcodeColors.TextPrimary else IcodeColors.TextSecondary), maxLines = 1)
    }
}
