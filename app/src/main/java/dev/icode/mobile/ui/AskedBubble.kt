package dev.icode.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.LocalIcodeCardRaised
import dev.icode.mobile.domain.Asked
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.PhoneIntent
import dev.icode.mobile.ui.phone.floatingText

/**
 * The question that waits, small, over the app it is about (docs/voice-and-phone-control.md): what is asked, its
 * answers, and in live voice how to give one: [listens], with the words [heard] so far.
 */
@Composable
internal fun AskedBubble(asked: Asked, answer: (Asked.Does) -> Unit, modifier: Modifier = Modifier, listens: Boolean = false, heard: String = "", talks: Boolean = listens) {
    val shape = RoundedCornerShape(20.dp)
    val frame = modifier
        .padding(horizontal = 16.dp)
        .widthIn(max = 316.dp)
        .fillMaxWidth()
        .shadow(6.dp, shape)
        .clip(shape)
        .background(IcodeColors.SurfaceElevated.copy(alpha = LIVE_BUBBLE_FILL))
        .border(1.dp, IcodeColors.TextPrimary.copy(alpha = LIVE_BUBBLE_LINE), shape)
        .semantics { liveRegion = LiveRegionMode.Polite }
    // Its grey buttons are a shade lighter than the bubble they lie on.
    CompositionLocalProvider(LocalIcodeCardRaised provides true) {
        if (asked.aside) Aside(asked, answer, frame) else Question(asked, answer, frame, listens, heard, talks)
    }
}

@Composable
private fun Question(asked: Asked, answer: (Asked.Does) -> Unit, frame: Modifier, listens: Boolean, heard: String, talks: Boolean) {
    Column(
        frame.heightIn(max = (LocalConfiguration.current.screenHeightDp * MOST).dp).verticalScroll(rememberScrollState()).padding(start = 16.dp, top = 15.dp, end = 16.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(asked.title, style = floatingText(17f, FontWeight.SemiBold, lineHeightRatio = 1.3f))
        if (asked.detail.isNotBlank()) Text(asked.detail, style = floatingText(13.5f, color = IcodeColors.TextSecondary, lineHeightRatio = 1.4f), maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (asked.choices.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                asked.choices.forEach { choice -> IcodeButton(choice.label, { answer(choice.does) }, Modifier.fillMaxWidth(), ButtonTone.Other, leading = true) }
            }
        }
        YesNo(asked, answer, Modifier.fillMaxWidth(), mini = false)
        if (talks) How(asked, listens, heard)
    }
}

/** What the user does on the phone themselves: one line, out of their way, with the word that they are done. */
@Composable
private fun Aside(asked: Asked, answer: (Asked.Does) -> Unit, frame: Modifier) {
    Row(frame.padding(start = 15.dp, top = 8.dp, end = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            asked.detail.ifBlank { asked.title },
            Modifier.weight(1f),
            style = floatingText(14f, FontWeight.Medium, lineHeightRatio = 1.36f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        YesNo(asked, answer, Modifier, mini = true)
    }
}

@Composable
private fun YesNo(asked: Asked, answer: (Asked.Does) -> Unit, modifier: Modifier, mini: Boolean) {
    if (asked.no == null && asked.yes == null) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        asked.no?.let { IcodeButton(it.label, { answer(it.does) }, if (mini) Modifier else Modifier.weight(1f), ButtonTone.Other, mini = mini) }
        asked.yes?.let { IcodeButton(it.label, { answer(it.does) }, if (mini) Modifier else Modifier.weight(YES_SHARE), ButtonTone.Go, mini = mini) }
    }
}

/** How it is answered, or the answer as it is heard. */
@Composable
private fun How(asked: Asked, listens: Boolean, heard: String) {
    val byVoice = listens && !asked.tapOnly
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Icon(if (byVoice) Icons.Outlined.Mic else Icons.Outlined.TouchApp, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(15.dp))
        Text(howToAnswer(asked, listens, heard), style = floatingText(12.5f, color = IcodeColors.TextSecondary, lineHeightRatio = 1.36f), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Gives an answer from one of iCode's own pages; Android's question comes over it. */
internal fun ICodeGateway.give(does: Asked.Does, openChat: () -> Unit) = when (does) {
    is Asked.Does.Send -> does.intents.forEach(::dispatch)
    is Asked.Does.Allow -> dispatch(ICodeIntent.RequestSystemPermission(does.permission))
    Asked.Does.TurnOnPhone -> dispatch(PhoneIntent.TurnOn)
    Asked.Does.OpenChat -> openChat()
}

internal fun howToAnswer(asked: Asked, listens: Boolean, heard: String): String = when {
    listens && asked.here && heard.isNotBlank() -> heard
    !listens || asked.tapOnly -> "Tap to answer"
    asked.open || asked.choices.isNotEmpty() -> "Tap, or say it"
    else -> "Tap, or say “yes”"
}

/** The bubble over the pear, whatever stands in it. */
internal const val LIVE_BUBBLE_FILL = 0.95f
internal const val LIVE_BUBBLE_LINE = 0.2f

/** The coloured button beside No, which is one part wide. */
private const val YES_SHARE = 1.7f

/** The most of the screen a question takes; a longer one is scrolled. */
private const val MOST = 0.5f
