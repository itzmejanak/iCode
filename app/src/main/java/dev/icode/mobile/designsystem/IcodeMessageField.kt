package dev.icode.mobile.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// What one writes to the assistant, and what it asks (design/v2/kit/iCode Design Kit.html, 4). The same in the chat, on a page and in the floating panel.

/**
 * The message field as a card: what goes with the message [above] it, the assistant's [face] where there is a chat, the
 * [field] itself, and under it the [keys] — add, the model, and at the end the microphone and the round one.
 */
@Composable
fun IcodeMessageCard(modifier: Modifier = Modifier, above: @Composable ColumnScope.() -> Unit = {}, face: (@Composable () -> Unit)? = null, keys: @Composable RowScope.() -> Unit, field: @Composable () -> Unit) {
    Column(modifier.padding(start = IcodeKit.Edge, end = IcodeKit.Edge, top = 10.dp).fillMaxWidth().background(IcodeColors.Surface, IcodeKit.Card)) {
        above()
        Row(Modifier.fillMaxWidth().heightIn(min = IcodeLines.Field).padding(start = if (face == null) IcodeKit.Gap else 6.dp, end = IcodeKit.Gap), verticalAlignment = Alignment.Bottom) {
            if (face != null) Box(Modifier.padding(end = 7.dp).width(IcodeKit.PearDock).height(IcodeLines.Field), contentAlignment = Alignment.Center) { face() }
            Box(Modifier.weight(1f).heightIn(min = IcodeLines.Field), contentAlignment = Alignment.CenterStart) { field() }
        }
        InBar { Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 5.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), content = keys) }
    }
}

/** What a round key of the message field does: what one wants now (Send), talking while nothing is written, one thing to add, a quiet one, or an end (Stop, hang up). */
enum class RoundTone { Go, Talk, Add, Quiet, End }

/** A round key of the message field: [RoundTone.Go], [RoundTone.Talk] and [RoundTone.End] stand last, a little larger. */
@Composable
fun IcodeRoundKey(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, tone: RoundTone = RoundTone.Go, tint: Color? = null, enabled: Boolean = true) {
    val (ground, ink) = when (tone) {
        RoundTone.Go -> IcodeColors.AccentFill to IcodeColors.OnAccent
        RoundTone.Add, RoundTone.Talk -> IcodeColors.SurfaceTrack to IcodeColors.TextPrimary
        RoundTone.Quiet -> Color.Transparent to IcodeColors.TextSecondary
        RoundTone.End -> IcodeColors.Error.copy(alpha = END_ALPHA) to IcodeColors.Error
    }
    Box(
        modifier.size(if (tone == RoundTone.Add || tone == RoundTone.Quiet) 38.dp else 40.dp).alpha(if (enabled) 1f else IcodeKit.OFF_ALPHA).clip(IcodeShapes.Pill).background(ground)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = description, tint = tint ?: ink, modifier = Modifier.size(IcodeSizes.IconLg)) }
}

/**
 * Who answers: the model's [badge] and name, and a tap to choose another. Beside it how long it thinks ([level]), where a tap
 * takes the next: quiet while the model decides, in the accent once it is [chosen]. Both have the room up to the keys at the end;
 * with little of it the badge goes, so that the name stays.
 */
@Composable
fun RowScope.IcodeModelKey(name: String, onClick: () -> Unit, level: String = "", chosen: Boolean = false, onLevel: () -> Unit = {}, badge: @Composable () -> Unit) = BoxWithConstraints(Modifier.weight(1f)) {
    val tight = level.isNotEmpty() && maxWidth < MODEL_ROOM
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.weight(1f, fill = false).height(38.dp).clip(IcodeKit.Button).background(IcodeColors.SurfaceTrack).clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = "Answers: $name" }.padding(start = if (tight) 9.dp else 7.dp, end = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (!tight) Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { badge() }
            Text(name, style = IcodeType.Tile, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (level.isNotEmpty()) LevelKey(level, chosen, onLevel, if (tight) 8.dp else 10.dp)
    }
}

@Composable
private fun LevelKey(level: String, chosen: Boolean, onNext: () -> Unit, edge: Dp) {
    val ground by animateColorAsState(if (chosen) IcodeColors.AccentFill.copy(alpha = LEVEL_ALPHA) else IcodeColors.SurfaceTrack, label = "level")
    val ink by animateColorAsState(if (chosen) IcodeColors.Accent else IcodeColors.TextSecondary, label = "levelText")
    Box(
        Modifier.height(38.dp).clip(IcodeKit.Button).background(ground).clickable(role = Role.Button, onClick = onNext)
            .semantics(mergeDescendants = true) { contentDescription = "It thinks: $level. A tap takes the next" }.padding(horizontal = edge),
        contentAlignment = Alignment.Center,
    ) { Text(level, style = IcodeType.Tile.copy(color = ink, fontWeight = FontWeight.SemiBold), maxLines = 1) }
}

/** Under the message field: how it works, what runs, how much room is left. Made of [IcodeBarKey] and [IcodeBarItem]. */
@Composable
fun IcodeMessageFoot(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = InBar {
    Row(modifier.fillMaxWidth().height(44.dp).padding(start = 27.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

/**
 * What the assistant asks, on the message field with its answers at the thumb: what it wants to do and with what
 * ([mono]: a command), No and Yes, and under them the answer that holds for longer ([always]). A tap on its head shows all of it.
 */
@Composable
fun IcodeAskCard(
    icon: ImageVector,
    title: String,
    words: String,
    no: String,
    yes: String,
    onNo: () -> Unit,
    onYes: () -> Unit,
    modifier: Modifier = Modifier,
    mono: Boolean = false,
    always: String? = null,
    onAlways: () -> Unit = {},
    onOpen: (() -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth().background(IcodeColors.Amber.copy(alpha = IcodeKit.FILL_ALPHA).compositeOver(IcodeColors.Surface)).padding(bottom = 9.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 58.dp).then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(IcodeLines.Lead), contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, tint = IcodeColors.Amber, modifier = Modifier.size(18.dp)) }
            Column(Modifier.weight(1f).padding(start = IcodeLines.LeadGap, end = if (onOpen == null) 10.dp else 0.dp)) {
                Text(title, style = IcodeType.Name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (words.isNotEmpty()) Text(words, style = if (mono) IcodeType.MonoSmall.copy(fontSize = IcodeType.Small.fontSize) else IcodeType.Small, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (onOpen != null) Box(Modifier.width(IcodeLines.End), contentAlignment = Alignment.Center) { Chevron() }
        }
        Row(Modifier.fillMaxWidth().padding(start = IcodeLines.Lead + IcodeLines.LeadGap, end = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IcodeButton(no, onNo, Modifier.weight(1f), tone = ButtonTone.Over)
            IcodeButton(yes, onYes, Modifier.weight(1f))
        }
        if (always != null) {
            Text(
                always,
                Modifier.padding(start = IcodeLines.Lead + IcodeLines.LeadGap, end = 10.dp, top = 3.dp).clip(IcodeKit.Button).clickable(role = Role.Button, onClick = onAlways).heightIn(min = 38.dp).padding(vertical = 9.dp),
                style = IcodeType.Tab,
            )
        }
    }
}

private const val END_ALPHA = 0.24f
private const val LEVEL_ALPHA = 0.17f

/** What a model with its badge and its level needs at least. */
private val MODEL_ROOM = 150.dp
