package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.IcodeBrandMark
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeSpinner
import dev.icode.mobile.designsystem.IcodeTextButton
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantStepRules
import dev.icode.mobile.ui.screens.tools.AssistantAsking

// What the panel's window shows while a turn works hands-off on the phone, and once it is done
// (docs/voice-and-phone-control.md; owner's design, 2026-12-03).

/**
 * What the hands-off turn waits on — an approval, a pause, its questions — on a card of its own, with
 * the chat page's own cards ([AssistantAsking]): the app stays in sight above it, to decide by.
 */
@Composable
internal fun AskingCard(state: AssistantState) {
    val rows = remember(state) { AssistantStepRules.rows(AssistantRules.entries(state)) }
    Column(
        Modifier.widthIn(max = IcodeSizes.ContentMaxWidth).fillMaxWidth().padding(IcodeSpacing.Space2)
            .clip(IcodeShapes.Panel).background(IcodeColors.SurfaceElevated.copy(alpha = GLASS)).padding(bottom = IcodeSpacing.Space3),
    ) {
        AssistantAsking(state, rows, onOpen = { _, _ -> })
    }
}

/** What the turn does while it works hands-off: a line at the bottom, which takes no touch. */
@Composable
internal fun WorkingLine(step: String?) {
    Row(
        Modifier.padding(IcodeSpacing.Space3).clip(IcodeShapes.Pill).background(IcodeColors.SurfaceElevated.copy(alpha = GLASS))
            .padding(horizontal = IcodeSpacing.Space3, vertical = IcodeSpacing.Space2)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
    ) {
        IcodeSpinner(Modifier.size(IcodeSizes.IconSm), size = null, color = IcodeColors.Accent, strokeWidth = IcodeSizes.BubbleRing)
        Text(step ?: "Working…", style = IcodeType.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = IcodeSizes.ContentMaxWidth / 2))
    }
}

/** Done, its result on screen: the reply's first line, and Chat for the rest. It goes after a moment. */
@Composable
internal fun DoneNote(note: String, onChat: () -> Unit) {
    Row(
        Modifier.padding(IcodeSpacing.Space3).clip(IcodeShapes.Pill).background(IcodeColors.SurfaceElevated.copy(alpha = GLASS))
            .padding(start = IcodeSpacing.Space2, end = IcodeSpacing.Space1)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
    ) {
        IcodeBrandMark(Modifier.size(IcodeSizes.BadgeMd).clip(IcodeShapes.Pill))
        Text("Done", style = IcodeType.Body.copy(color = IcodeColors.Accent, fontWeight = FontWeight.SemiBold))
        if (note.isNotBlank()) {
            Text(note, style = IcodeType.Body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = IcodeSizes.ContentMaxWidth / 2))
        }
        IcodeTextButton("Chat", onChat)
    }
}
