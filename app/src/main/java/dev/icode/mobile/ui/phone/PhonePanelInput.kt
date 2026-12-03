package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.ui.HeardLine
import dev.icode.mobile.ui.screens.tools.sendable

/**
 * What the panel sends (docs/voice-and-phone-control.md; owner's design, 2026-12-03), one pill: Talk at its
 * start; the field — or, while the microphone listens, the words heard so far under a line of light —
 * then what fits the moment: Stop while the turn works, Stop reading while an answer is read aloud,
 * Send once there is something to send by the composer's own rule ([sendable]), else the microphone;
 * the keyboard while it listens; and + for what goes with the message. Why nothing was heard shows above.
 */
@Composable
internal fun PhonePanelInput(view: PanelView, actions: PanelActions, onAttach: () -> Unit) {
    val state = view.snapshot.assistant
    val voice = view.snapshot.voice
    val presence = view.presence
    val listening = voice.listening(VoiceFrom.Bubble)
    val working = view.overlay.working
    val draft = presence.draft
    val field = remember { FocusRequester() }
    // Typing chosen over listening: the field takes the keyboard.
    LaunchedEffect(presence.typing, listening) { if (presence.typing && !listening) runCatching { field.requestFocus() } }
    Column(Modifier.fillMaxWidth().padding(IcodeSpacing.Space2), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
        if (!listening) HeardLine(voice, VoiceFrom.Bubble, Modifier.padding(horizontal = IcodeSpacing.Space3))
        Box(Modifier.fillMaxWidth().height(IcodeSizes.ListeningLine).padding(horizontal = IcodeSpacing.Space5)) {
            if (listening) Box(Modifier.fillMaxWidth().height(IcodeSizes.ListeningLine).background(Brush.horizontalGradient(listOf(Color.Transparent, IcodeColors.Accent, Color.Transparent)), IcodeShapes.Pill))
        }
        Row(
            Modifier.fillMaxWidth().clip(IcodeShapes.Panel).background(IcodeColors.Background.copy(alpha = GLASS / 2)).padding(IcodeSpacing.Micro),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PanelIcon(
                Icons.Outlined.GraphicEq,
                if (presence.talk) "Talk is on: tap to stop" else "Talk: keep talking, hands free",
                Modifier.clip(IcodeShapes.Pill).background(if (presence.talk) IcodeColors.Accent.copy(alpha = GLASS / 4) else Color.Transparent),
                enabled = !working,
                tint = if (presence.talk) IcodeColors.Accent else IcodeColors.TextSecondary,
                onClick = actions.talk,
            )
            Box(Modifier.weight(1f).padding(horizontal = IcodeSpacing.Space2)) {
                if (listening) {
                    Text(voice.heard?.text?.ifBlank { null } ?: "I'm listening…", style = IcodeType.Body.copy(color = IcodeColors.TextSecondary), maxLines = MAX_LINES)
                } else {
                    if (draft.isEmpty()) {
                        Text(if (state.replying) "Or answer in your own words" else "Ask iCode anything…", style = IcodeType.Body.copy(color = IcodeColors.TextMuted), maxLines = 1)
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = { presence.draft = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(field),
                        textStyle = IcodeType.Body.copy(color = IcodeColors.TextPrimary),
                        maxLines = MAX_LINES,
                        cursorBrush = SolidColor(IcodeColors.Accent),
                    )
                }
            }
            when {
                listening -> PanelIcon(Icons.Outlined.Keyboard, "Type instead", onClick = actions.type)
                working && !(state.replying && draft.isNotBlank()) -> PanelIcon(Icons.Outlined.StopCircle, "Stop", tint = IcodeColors.Error, onClick = actions.stop)
                voice.speaking && draft.isBlank() -> PanelIcon(Icons.Outlined.StopCircle, "Stop reading aloud", tint = IcodeColors.Accent) { actions.dispatch(VoiceIntent.Silence) }
                draft.isNotBlank() || presence.attached.isNotEmpty() -> {
                    val canSend = sendable(state, draft, presence.attached)
                    PanelIcon(Icons.AutoMirrored.Outlined.Send, "Send", enabled = canSend, tint = IcodeColors.Accent) { actions.send(draft) }
                }
                else -> PanelIcon(Icons.Outlined.Mic, "Speak", onClick = actions.listen)
            }
            if (!listening && !working) {
                PanelIcon(Icons.Outlined.Add, "Attach files", enabled = presence.attached.size < AssistantRules.MAX_ATTACHMENTS, onClick = onAttach)
            }
        }
    }
}

/** The lines the field and the words heard grow to before they scroll or are cut short. */
private const val MAX_LINES = 4
