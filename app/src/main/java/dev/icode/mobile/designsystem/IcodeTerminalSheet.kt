package dev.icode.mobile.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * The terminal in a sheet (design/v2/kit/Terminal Sheet.html), one for all that runs in iCode: its [title], how it goes
 * ([words], in the colour of their [tone], and the line under them, [fraction] of it), its [screen], and the bar with the
 * one thing to do at the [end]. [onOpenTerminal] takes it to the Terminal page; a swipe on its head closes it.
 */
@Composable
fun IcodeTerminalSheet(
    title: String,
    words: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    tone: IcodeTone = IcodeTone.Neutral,
    fraction: Float? = null,
    onOpenTerminal: (() -> Unit)? = null,
    end: @Composable RowScope.() -> Unit = {},
    bar: @Composable RowScope.() -> Unit,
    screen: @Composable BoxScope.() -> Unit,
) {
    val swipe = rememberSheetSwipe(onClose)
    Column(modifier.padding(top = IcodeKit.Edge).fillMaxWidth().height(SHEET).then(swipe.modifier).clip(IcodeKit.Sheet).background(IcodeColors.BackgroundDeep).pointerInput(Unit) { detectTapGestures { } }) {
        Box(Modifier.fillMaxWidth().height(HEAD).background(IcodeColors.Surface)) {
            IcodeGrab(Modifier.align(Alignment.TopCenter).padding(top = 9.dp))
            InBar {
                Row(Modifier.padding(top = 6.dp).height(HEAD_ROW), verticalAlignment = Alignment.CenterVertically) {
                    Text("\$_", Modifier.width(IcodeLines.Lead).padding(start = IcodeKit.Edge), style = SheetMono.copy(color = if (tone == IcodeTone.Error) IcodeColors.Error else IcodeColors.Accent))
                    Column(Modifier.weight(1f).padding(start = IcodeLines.LeadGap)) {
                        Text(title, style = SheetMono, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (words.isNotBlank()) Text(words, style = IcodeType.Small.copy(color = tone.tint()), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (onOpenTerminal != null) {
                        IcodeBarKey(Icons.Outlined.Terminal, "Open in Terminal", { onClose(); onOpenTerminal() }, wide = 44.dp, tint = IcodeColors.Accent)
                    }
                    IcodeBarKey(Icons.Outlined.Close, "Close", onClose, align = BarKeyAlign.End)
                }
            }
            if (fraction != null) {
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(LINE).background(IcodeColors.Outline)) {
                    Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(LINE).background(if (tone == IcodeTone.Neutral) IcodeColors.Accent else tone.tint()))
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), content = screen)
        IcodeStatusBar(end = end) {
            Spacer(Modifier.width(8.dp))
            bar()
        }
    }
}

private val SheetMono @Composable get() = IcodeType.Mono.copy(fontSize = IcodeType.Body.fontSize, fontWeight = FontWeight.SemiBold)
private val SHEET = 532.dp
private val HEAD = 64.dp
private val HEAD_ROW = 56.dp
private val LINE = 2.dp
