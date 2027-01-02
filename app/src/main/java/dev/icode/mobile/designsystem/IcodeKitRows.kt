package dev.icode.mobile.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// The kit's parts for a page of rows (design/v2/settings/Voice Settings Redesign.html).

/** What a page of rows holds, [IcodeKit.RowGap] apart; it scrolls over whatever stands at its foot. */
@Composable
fun IcodeRowsBody(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = IcodeKit.Edge, end = IcodeKit.Edge, top = 4.dp, bottom = IcodeKit.Edge),
    verticalArrangement = Arrangement.spacedBy(IcodeKit.RowGap),
    content = content,
)

/** The name of the rows under it, with room above to part them from those before; the [first] of a page has none before it. */
@Composable
fun IcodeRowsLabel(text: String, modifier: Modifier = Modifier, first: Boolean = false) =
    SectionLabel(text, modifier.padding(top = if (first) 2.dp else if (LocalIcodeCardRaised.current) 6.dp else 12.dp))

/** A setting row with a label on the left and a compact control (such as [IcodeSegments]) at its end. */
@Composable
fun IcodeControlRow(text: String, modifier: Modifier = Modifier, end: @Composable RowScope.() -> Unit) = Row(
    modifier.fillMaxWidth().heightIn(min = IcodeSizes.TouchTarget).padding(horizontal = IcodeKit.Gap),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f), style = IcodeType.Body)
    end()
}

/** A setting that is only on or off: a tap anywhere on it changes it. */
@Composable
fun IcodeSwitchRow(text: String, checked: Boolean, modifier: Modifier = Modifier, card: Boolean = false, onChange: (Boolean) -> Unit) = Row(
    modifier.fillMaxWidth().clip(IcodeKit.Card).then(if (card) Modifier.background(IcodeColors.Surface) else Modifier).clickable { onChange(!checked) }
        .heightIn(min = if (card) IcodeLines.ThinRow else IcodeSizes.TouchTarget).padding(horizontal = if (card) IcodeLines.Card else IcodeKit.Gap),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f), style = if (card) IcodeType.Name else IcodeType.Body)
    IcodeSwitch(checked, onChange = onChange)
}

/** What something becomes, as a card: the new [title] over what it was, [muted] where nothing changes, or why it cannot be. */
@Composable
fun IcodeOutcome(title: String, words: String, modifier: Modifier = Modifier, tone: IcodeTone = IcodeTone.Neutral, muted: Boolean = false) = Column(
    modifier.fillMaxWidth().background(IcodeColors.Surface, IcodeKit.Card).heightIn(min = IcodeLines.ThinRow).padding(horizontal = IcodeLines.Card, vertical = 8.dp),
    verticalArrangement = Arrangement.Center,
) {
    Text(title, style = if (muted) IcodeType.Name.copy(color = IcodeColors.TextMuted) else IcodeType.Name)
    Text(words, style = IcodeType.Small.copy(color = if (tone == IcodeTone.Neutral) IcodeColors.TextSecondary else tone.tint()))
}

/** One fact as a card: what it is, and what it says at the end, or [below] where that is long, with a key of its own. */
@Composable
fun IcodeFactRow(label: String, value: String, modifier: Modifier = Modifier, below: Boolean = false, end: @Composable RowScope.() -> Unit = {}) = Row(
    modifier.fillMaxWidth().background(IcodeColors.Surface, IcodeKit.Card).heightIn(min = if (below) IcodeLines.Row else IcodeLines.ThinRow).padding(horizontal = IcodeLines.Card, vertical = if (below) 12.dp else 8.dp),
    horizontalArrangement = Arrangement.spacedBy(13.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (below) {
        Column(Modifier.weight(1f)) {
            Text(label, style = IcodeType.Name)
            Text(value, style = IcodeType.Small)
        }
    } else {
        Text(label, style = IcodeType.Name)
        Text(value, Modifier.weight(1f), style = IcodeType.Small, textAlign = TextAlign.End)
    }
    end()
}

/**
 * A few short answers side by side, one of them chosen: as wide as the rows, or at the end of one ([inRow]), only as wide
 * as its words. What has no room for its words in large text takes a second line.
 */
@Composable
fun <T> IcodeSegments(
    values: List<T>,
    chosen: T?,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    inRow: Boolean = false,
    enabled: Boolean = true,
    trailing: (@Composable (T) -> Unit)? = null,
    onChoose: (T) -> Unit,
) = Row(
    modifier.alpha(if (enabled) 1f else IcodeKit.OFF_ALPHA).then(if (inRow) Modifier.background(IcodeColors.SurfaceTrack, InRowShape).padding(3.dp) else Modifier.fillMaxWidth().background(IcodeColors.Surface, IcodeKit.Card).padding(5.dp))
        .height(IntrinsicSize.Min).selectableGroup(),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
) {
    values.forEach { value ->
        val on = value == chosen
        val ground = if (!on) Color.Transparent else if (inRow) IcodeColors.AccentFill else IcodeColors.SurfaceTrack
        val ink = if (!on) IcodeColors.TextSecondary else if (inRow) IcodeColors.OnAccent else IcodeColors.TextPrimary
        Row(
            (if (inRow) Modifier.heightIn(min = 32.dp) else Modifier.weight(1f).heightIn(min = 38.dp)).fillMaxHeight().clip(IcodeKit.Button).background(ground)
                .selectable(on, enabled = enabled, role = Role.RadioButton) { onChoose(value) }.padding(horizontal = if (inRow) 12.dp else 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label(value), style = IcodeType.SmallAction.copy(color = ink), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            trailing?.invoke(value)
        }
    }
}

private val InRowShape = RoundedCornerShape(10.dp)

/** What one looks for in a list, the same everywhere: flat, as the rows under it, with × to start again. */
@Composable
fun IcodeSearch(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    literal: Boolean = false,
    inputModifier: Modifier = Modifier,
    icon: ImageVector = Icons.Outlined.Search,
    /** What stands before the ×: how many were found. */
    end: @Composable RowScope.() -> Unit = {},
) {
    Row(modifier.fillMaxWidth().heightIn(min = IcodeLines.Search).height(IntrinsicSize.Min).background(IcodeColors.Surface, IcodeKit.Button).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconLg))
        TypedText(value, onValueChange, Modifier.weight(1f).padding(start = 10.dp, end = 8.dp), placeholder, IcodeType.Body, singleLine = true, inputModifier.semantics { contentDescription = placeholder }, secret = false, literal = literal)
        end()
        // Its middle stands under what the rows have at their end.
        if (value.isNotEmpty()) IcodeBarKey(Icons.Outlined.Close, "Clear", { onValueChange("") }, wide = IcodeLines.Lead + 4.dp) else Spacer(Modifier.width(4.dp))
    }
}

/** A value that is typed, with its name above it; what is [wrong] with it stands there instead. */
@Composable
fun IcodeField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    wrong: String? = null,
    /** See [IcodeTextField]. */
    secret: Boolean = false,
    literal: Boolean = false,
    /** What fills or shows it, at its end: an [IcodeBarKey]. */
    end: @Composable RowScope.() -> Unit = {},
) {
    var typing by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(wrong ?: label, style = IcodeType.Small.copy(color = if (wrong == null) IcodeColors.TextSecondary else IcodeColors.Error))
        Row(
            Modifier.fillMaxWidth().heightIn(min = IcodeLines.Field).height(IntrinsicSize.Min)
                .border(1.dp, if (wrong != null) IcodeColors.Error else if (typing) IcodeColors.Accent else IcodeColors.Outline, IcodeKit.Button),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val input = Modifier.onFocusChanged { typing = it.isFocused }.semantics { contentDescription = label }
            TypedText(value, onValueChange, Modifier.weight(1f).padding(horizontal = 13.dp, vertical = 12.dp), placeholder, IcodeType.Body, singleLine = true, input, secret, literal)
            end()
        }
    }
}

/** Which of many a list shows, over that list: it opens the choices, and stands in the accent while it is not all of them. */
@Composable
fun IcodeFilterKey(text: String, icon: ImageVector, filters: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val ink = if (filters) IcodeColors.OnAccent else IcodeColors.TextPrimary
    Row(
        modifier.heightIn(min = 36.dp).clip(IcodeKit.Button).background(if (filters) IcodeColors.AccentFill else IcodeColors.Surface)
            .clickable(role = Role.DropdownList, onClick = onClick).padding(horizontal = 13.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(IcodeSizes.IconSm))
        Text(text, Modifier.weight(1f, fill = false), style = IcodeType.Bar.copy(color = ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = ink, modifier = Modifier.size(IcodeSizes.IconSm))
    }
}

/** A pinned folder pill in a horizontal strip above a list (design/v2/entry/Files Redesign.html). */
@Composable
fun IcodePinPill(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) = Row(
    modifier.heightIn(min = 36.dp).clip(IcodeKit.Button).background(IcodeColors.Surface)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 13.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(7.dp),
) {
    Icon(icon, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconSm))
    Text(text, style = IcodeType.Bar.copy(color = IcodeColors.TextPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Asked once before something goes: [yes] does it, [no] leaves all as it is. */
@Composable
fun IcodeAskOnce(title: String, words: String, yes: String, no: String, onYes: () -> Unit, onClose: () -> Unit, face: @Composable () -> Unit) =
    IcodeAskSheet(title, words, onClose, face) {
        IcodeButton(yes, onYes, Modifier.fillMaxWidth())
        IcodeButton(no, onClose, Modifier.fillMaxWidth(), tone = ButtonTone.Other)
    }
