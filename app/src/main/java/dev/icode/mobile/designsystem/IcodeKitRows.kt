package dev.icode.mobile.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

// The kit's parts for a page of rows (design/v2/Voice Settings Redesign.html).

/** What a page of rows holds, [IcodeKit.RowGap] apart; it scrolls over whatever stands at its foot. */
@Composable
fun IcodeRowsBody(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = IcodeKit.Edge, end = IcodeKit.Edge, top = 4.dp, bottom = IcodeKit.Edge),
    verticalArrangement = Arrangement.spacedBy(IcodeKit.RowGap),
    content = content,
)

/** The name of the rows under it, with room above to part them from those before. */
@Composable
fun IcodeRowsLabel(text: String, modifier: Modifier = Modifier) = SectionLabel(text, modifier.padding(top = if (LocalIcodeCardRaised.current) 4.dp else 12.dp))

/** A setting that is only on or off: a tap anywhere on it changes it. */
@Composable
fun IcodeSwitchRow(text: String, checked: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) = Row(
    modifier.fillMaxWidth().clip(IcodeKit.Card).clickable { onChange(!checked) }.heightIn(min = IcodeSizes.TouchTarget).padding(horizontal = IcodeKit.Gap),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f), style = IcodeType.Body)
    IcodeSwitch(checked, onChange = onChange)
}

/** A few short answers side by side, one of them chosen, as wide as the rows. */
@Composable
fun <T> IcodeSegments(values: List<T>, chosen: T, label: (T) -> String, modifier: Modifier = Modifier, onChoose: (T) -> Unit) = Row(
    modifier.fillMaxWidth().background(IcodeColors.Surface, IcodeKit.Card).padding(5.dp).selectableGroup(),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
) {
    values.forEach { value ->
        val on = value == chosen
        Box(
            Modifier.weight(1f).height(38.dp).clip(IcodeKit.Button).background(if (on) IcodeColors.SurfaceTrack else Color.Transparent)
                .selectable(on, role = Role.RadioButton) { onChoose(value) },
            contentAlignment = Alignment.Center,
        ) { Text(label(value), style = IcodeType.SmallAction.copy(color = if (on) IcodeColors.TextPrimary else IcodeColors.TextSecondary), maxLines = 1) }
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
) {
    var typing by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(wrong ?: label, style = IcodeType.Small.copy(color = if (wrong == null) IcodeColors.TextSecondary else IcodeColors.Error))
        Box(
            Modifier.fillMaxWidth().heightIn(min = 46.dp)
                .border(1.dp, if (wrong != null) IcodeColors.Error else if (typing) IcodeColors.Accent else IcodeColors.Outline, IcodeKit.Button)
                .padding(horizontal = 13.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            val input = Modifier.onFocusChanged { typing = it.isFocused }.semantics { contentDescription = label }
            TypedText(value, onValueChange, Modifier.fillMaxWidth(), placeholder, IcodeType.Body, singleLine = true, input, secret, literal)
        }
    }
}

/** Asked once before something goes: [yes] does it, [no] leaves all as it is. */
@Composable
fun IcodeAskOnce(title: String, words: String, yes: String, no: String, onYes: () -> Unit, onClose: () -> Unit, face: @Composable () -> Unit) =
    IcodeAskSheet(title, words, onClose, face) {
        IcodeButton(yes, onYes, Modifier.fillMaxWidth())
        IcodeButton(no, onClose, Modifier.fillMaxWidth(), tone = ButtonTone.Other)
    }
