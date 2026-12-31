package dev.icode.mobile.designsystem

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/**
 * iCode's design kit (design/v2/First Start and Setup.html): every part that page draws, once, in the
 * measures it draws them. A page is put together from these; it never measures for itself.
 */
object IcodeKit {
    /** A page's edge, and the space between its parts. */
    val Edge = 18.dp
    val Gap = 14.dp

    /** Between the rows of a list: a page of settings, or a sheet's answers. */
    val RowGap = 10.dp
    val Card = RoundedCornerShape(13.dp)
    val Button = RoundedCornerShape(9.dp)
    val Sheet = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    val TallSheet = 560.dp

    /** The assistant's face: on a page that only says something, greeting, working or asking above a page's rows, in a sheet's head, in the bar. */
    val PearState = 140.dp
    val PearSad = 132.dp
    val PearReady = 150.dp
    val PearHello = 128.dp
    val PearWork = 120.dp
    val PearAsk = 112.dp
    val PearHead = 58.dp
    val PearDock = 44.dp

    /** How far a row's fill reaches: the share done, in its tone. */
    const val FILL_ALPHA = 0.17f
    const val FILL_MILLIS = 500
}

/** What a button is for: the one to press, another way, a quiet word, or a quiet one that takes something away. */
enum class ButtonTone { Go, Other, Quiet, Remove }

/** The kit's button, its label as it is written; [mini] at the end of a row or a bar, [leading] with its label at the start, as one of a list. */
@Composable
fun IcodeButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, tone: ButtonTone = ButtonTone.Go, mini: Boolean = false, enabled: Boolean = true, busy: Boolean = false, leading: Boolean = false) {
    val ground = when (tone) {
        ButtonTone.Go -> if (enabled || busy) IcodeColors.AccentFill else IcodeColors.SurfaceElevated
        ButtonTone.Other -> if (LocalIcodeCardRaised.current || mini) IcodeColors.SurfaceTrack else IcodeColors.SurfaceElevated
        ButtonTone.Quiet, ButtonTone.Remove -> Color.Transparent
    }
    val ink = when {
        !enabled -> IcodeColors.TextMuted
        tone == ButtonTone.Go -> IcodeColors.OnAccent
        tone == ButtonTone.Other -> IcodeColors.TextPrimary
        tone == ButtonTone.Remove -> IcodeColors.Error
        else -> IcodeColors.Accent
    }
    val side = if (tone == ButtonTone.Quiet || tone == ButtonTone.Remove) 8.dp else if (mini) 13.dp else 18.dp
    Row(
        modifier.height(if (mini) 34.dp else 44.dp).clip(IcodeKit.Button).background(ground)
            .clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick).busySemantics(busy).padding(horizontal = side),
        horizontalArrangement = Arrangement.spacedBy(8.dp, if (leading) Alignment.Start else Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (rememberShownWhileBusy(busy)) IcodeSpinner(color = ink)
        Text(text, style = (if (mini) IcodeType.SmallAction else IcodeType.Action).copy(color = ink), maxLines = if (leading) 2 else 1, overflow = TextOverflow.Ellipsis, textAlign = if (leading) TextAlign.Start else TextAlign.Center)
    }
}

/** A key with only an icon at a row's end, as the one that plays a voice: easy to hit, and the row grows no taller for it. */
@Composable
fun IcodeIconKey(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = IcodeColors.Accent) {
    Box(
        modifier.layout { measurable, _ ->
            val key = measurable.measure(Constraints.fixed(44.dp.roundToPx(), 44.dp.roundToPx()))
            val over = 8.dp.roundToPx()
            layout(key.width - over, key.height - 2 * over) { key.place(0, -over) }
        }.clip(IcodeKit.Button).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(IcodeSizes.IconLg)) }
}

/** The kit's switch. */
@Composable
fun IcodeSwitch(checked: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    val at by animateDpAsState(if (checked) 22.dp else 3.dp, tween(150), label = "switch")
    Box(
        modifier.size(44.dp, 25.dp).clip(IcodeShapes.Pill).background(if (checked) IcodeColors.AccentFill else IcodeColors.SurfaceTrack)
            .toggleable(checked, role = Role.Switch, onValueChange = onChange),
    ) {
        Box(Modifier.offset { IntOffset(at.roundToPx(), 3.dp.roundToPx()) }.size(19.dp).background(if (checked) IcodeColors.TextPrimary else IcodeColors.TextSecondary, IcodeShapes.Pill))
    }
}

/** One of a few answers, one of them chosen, or [many]; [lead] is its mark, a ring or a tick where it has none of its own, and [end] says that it opens more. */
@Composable
fun IcodeOption(
    title: String,
    words: String,
    chosen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    many: Boolean = false,
    tone: IcodeTone = IcodeTone.Neutral,
    lead: @Composable () -> Unit = { if (many) IcodeCheckbox(chosen, null, Modifier.size(20.dp)) else OptionRing(chosen) },
    end: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().clip(IcodeKit.Card).background(IcodeColors.Surface)
            .border(1.5.dp, if (chosen) IcodeColors.Accent else Color.Transparent, IcodeKit.Card)
            .then(if (many) Modifier.toggleable(chosen, role = Role.Checkbox) { onClick() } else Modifier.selectable(chosen, role = Role.RadioButton, onClick = onClick))
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        lead()
        Words(title, words, tone)
        end()
    }
}

/** What an answer takes, at its end: its size, or that it is ready. */
@Composable
fun OptionEnd(text: String, good: Boolean = false) =
    Text(text, style = IcodeType.Small.copy(color = if (good) IcodeColors.Green else IcodeColors.TextSecondary), maxLines = 1)

@Composable
private fun OptionRing(chosen: Boolean) =
    Box(Modifier.size(20.dp).border(if (chosen) 6.dp else 2.dp, if (chosen) IcodeColors.Accent else IcodeColors.TextMuted, IcodeShapes.Pill))

/** A setting or a choice as a card: what it is, how it stands ([tone]: amber where it does not fit), and at its [end] what changes it. */
@Composable
fun IcodeChoice(icon: ImageVector, title: String, words: String, modifier: Modifier = Modifier, tone: IcodeTone = IcodeTone.Neutral, titleLines: Int = 1, onClick: (() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().clip(IcodeKit.Card).background(IcodeColors.Surface)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Icon(icon, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconLg))
        Words(title, words, tone, titleLines)
        end()
    }
}

/** A part at work: its row fills from the left as it comes, in its [tone]; a tap on it ([onClick]) shows more, which it says with a › unless its [end] has the one thing to do. */
@Composable
fun IcodeJob(
    icon: ImageVector,
    title: String,
    words: String,
    fraction: Float?,
    modifier: Modifier = Modifier,
    tone: IcodeTone = IcodeTone.Accent,
    onClick: (() -> Unit)? = null,
    opens: Boolean = onClick != null,
    end: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().clip(IcodeKit.Card).background(IcodeColors.Surface).filled(fraction, tone)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tone.tint(), modifier = Modifier.size(IcodeSizes.IconLg))
        Words(title, words, tone)
        end()
        if (opens) Chevron()
    }
}

/**
 * The one bar of what goes on, above a page's bottom bar or its message field: one line, one action; a tap
 * on it opens the whole page. The floating stack and the pear stand clear of it.
 */
@Composable
fun IcodeDock(
    title: String,
    words: String,
    modifier: Modifier = Modifier,
    fraction: Float? = null,
    tone: IcodeTone = IcodeTone.Accent,
    onClick: (() -> Unit)? = null,
    /** Nothing stands under it. */
    last: Boolean = false,
    lead: @Composable () -> Unit,
    end: @Composable RowScope.() -> Unit = { if (onClick != null) Chevron() },
) {
    Column(modifier.floor().fillMaxWidth().background(IcodeColors.Surface)) {
        EdgeLine()
        Row(
            Modifier.fillMaxWidth().filled(fraction, tone).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                .defaultMinSize(minHeight = 64.dp).padding(start = 14.dp, end = 14.dp, top = 9.dp, bottom = if (last) IcodeKit.Edge else 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            lead()
            // What was heard stands here too, and is longer than a name.
            Words(title, words, tone, titleLines = 2)
            end()
        }
        if (!last) EdgeLine()
    }
}

/** A row or a bar that opens another page. */
@Composable
internal fun Chevron() = Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = IcodeColors.TextSecondary)

/** The icon a bar or a row leads with. */
@Composable
fun KitIcon(icon: ImageVector, tint: Color, modifier: Modifier = Modifier) = Icon(icon, contentDescription = null, tint = tint, modifier = modifier.size(IcodeSizes.IconLg))

/** A page's foot: what it takes on the left, its buttons on the right. */
@Composable
fun IcodeFoot(words: String?, modifier: Modifier = Modifier, wordsColor: Color = IcodeColors.TextSecondary, buttons: @Composable RowScope.() -> Unit) {
    Row(
        modifier.floor().fillMaxWidth().padding(start = IcodeKit.Edge, end = IcodeKit.Edge, top = 12.dp, bottom = IcodeKit.Edge),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (words != null) Text(words, Modifier.weight(1f), style = IcodeType.Small.copy(color = wordsColor))
        buttons()
    }
}

/**
 * A short question over the page: its face and words, then its ways on, each as wide as the sheet. One with a
 * list to search is [tall]: it keeps its height however short the list gets, and only the keyboard lifts it.
 */
@Composable
fun IcodeAskSheet(title: String, words: String, onClose: () -> Unit, face: @Composable () -> Unit, tall: Boolean = false, ways: @Composable ColumnScope.() -> Unit) {
    IcodeModalSheet(onClose = onClose) {
        val height = if (tall) Modifier.padding(top = IcodeKit.Edge).heightIn(max = IcodeKit.TallSheet).fillMaxHeight() else Modifier
        IcodeAskBody(onClose, Modifier.align(Alignment.BottomCenter).then(height)) {
            IcodeAskHead(title, words, face = face)
            ways()
        }
    }
}

/** The answers of a sheet, one under the other; they scroll where the phone is small or the text large. */
@Composable
fun ColumnScope.IcodeAskList(modifier: Modifier = Modifier.weight(1f, fill = false), content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(IcodeKit.RowGap), content = content)

/** The sheet itself, a swipe down closing it: in iCode, and in the floating panel's window. */
@Composable
fun IcodeAskBody(onClose: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val swipe = rememberSheetSwipe(onClose)
    CompositionLocalProvider(LocalIcodeCardRaised provides true) {
        Column(
            modifier.fillMaxWidth().then(swipe.modifier).background(IcodeColors.SurfaceElevated, IcodeKit.Sheet).pointerInput(Unit) { detectTapGestures { } }
                .padding(start = IcodeKit.Edge, end = IcodeKit.Edge, top = 9.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 4.dp).size(34.dp, 4.dp).background(IcodeColors.TextMuted, IcodeShapes.Track))
            content()
        }
    }
}

/** The head of a short question: the assistant's face beside what it is about. */
@Composable
fun IcodeAskHead(title: String, words: String, modifier: Modifier = Modifier, face: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        face()
        Column(Modifier.weight(1f)) {
            Text(title, style = IcodeType.Title)
            Text(words, style = IcodeType.Small)
        }
    }
}

/** One line each, so rows stand evenly; with larger text the second goes on in another line instead of being cut. */
@Composable
private fun RowScope.Words(title: String, words: String, tone: IcodeTone = IcodeTone.Neutral, titleLines: Int = 1) {
    val lines = if (LocalIcodeUiTextScale.current * LocalDensity.current.fontScale > 1f) 2 else 1
    Column(Modifier.weight(1f)) {
        Text(title, style = IcodeType.Name, maxLines = titleLines, overflow = TextOverflow.Ellipsis)
        if (words.isNotEmpty()) Text(words, style = IcodeType.Small.copy(color = if (tone == IcodeTone.Error || tone == IcodeTone.Warning) tone.tint() else IcodeColors.TextSecondary), maxLines = lines, overflow = TextOverflow.Ellipsis)
    }
}

/** Filled from the left by [fraction], behind the row's words. */
@Composable
private fun Modifier.filled(fraction: Float?, tone: IcodeTone): Modifier {
    if (fraction == null) return this
    val done by animateFloatAsState(fraction.coerceIn(0f, 1f), tween(IcodeKit.FILL_MILLIS), label = "fill")
    val color = tone.tint().copy(alpha = IcodeKit.FILL_ALPHA)
    return semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f) }
        .drawBehind { drawRect(color, size = Size(size.width * done, size.height)) }
}
