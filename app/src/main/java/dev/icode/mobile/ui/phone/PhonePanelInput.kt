package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.ComposerRules
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.ui.LiveVoicePanelStrip

/**
 * Floating panel composer pill matching States 2, 3, 4, 7, 8, 9, 12, 14, and 15:
 * - State 2 (Listening): glowing accent top line, Talk, "I'm listening…", Keyboard, +
 * - State 3 (Typing): text field with accent cursor, Mic, circular accent ↑ Send button
 * - State 4 (Add open): Talk, "Ask iCode anything…", Mic, × (Close add)
 * - State 7 (Thinking): Talk, "Ask iCode anything…", +, accent StopCircle
 * - State 9 (Asking you): Talk, "Or say your answer…", Mic, accent StopCircle (or ↑ Send when typed)
 * - State 12 (Looking in while working): "Working on it…" + red-tinted Stop pill
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhonePanelInput(view: PanelView, actions: PanelActions) {
    val state = view.snapshot.assistant
    val voice = view.snapshot.voice
    val presence = view.presence
    val listening = voice.listening(VoiceFrom.Bubble)
    val working = view.overlay.working
    val externalAgent = view.snapshot.codingAgents.activeAgent != null
    val lookingWhileWorking = presence.looking && working
    val draft = presence.draft
    val hasInput = draft.isNotBlank() || presence.attached.isNotEmpty()
    val typingLayout = !listening && !lookingWhileWorking && (presence.typing || hasInput)
    val field = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val imeVisible = WindowInsets.isImeVisible
    var wasImeVisible by remember { mutableStateOf(false) }

    LaunchedEffect(presence.typing, listening) {
        if (presence.typing && !listening) runCatching { field.requestFocus() }
        else if (!presence.typing) focusManager.clearFocus(force = true)
    }
    LaunchedEffect(imeVisible) {
        if (wasImeVisible && !imeVisible && draft.isEmpty() && presence.typing) presence.typing = false
        wasImeVisible = imeVisible
    }

    val pillFill = IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_PILL)
    if (lookingWhileWorking) return LookingFooter(pillFill, actions.stop)
    if (voice.live.active) {
        LiveVoicePanelStrip(voice.live, onCollapse = actions.close)
        return
    }

    Box(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = PhonePanelTokens.ComposerHeight)
                .clip(PhonePanelTokens.ComposerShape)
                .background(pillFill)
                .padding(start = if (typingLayout) 20.dp else 6.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!typingLayout) {
                FloatingIconButton(
                    icon = Icons.Outlined.GraphicEq,
                    description = "Start live voice conversation",
                    enabled = !working,
                    tint = if (voice.live.active) IcodeColors.Accent else iconButtonTint(),
                    containerColor = if (voice.live.active) IcodeColors.Accent.copy(alpha = 0.20f) else pillFill,
                    iconSize = 20.dp,
                    onClick = actions.talk,
                )
            }

            Box(
                modifier = Modifier.weight(1f).padding(start = if (typingLayout) 0.dp else 8.dp, end = 4.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (listening) {
                    Text(
                        text = voice.heard?.text?.ifBlank { null } ?: "I'm listening…",
                        style = floatingText(17f, color = IcodeColors.TextSecondary),
                        maxLines = MAX_LINES,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "Type instead", onClick = actions.type),
                    )
                } else {
                    if (draft.isEmpty()) {
                        Text(
                            text = if (state.replying) "Or say your answer…" else "Ask iCode anything…",
                            style = floatingText(17f, color = IcodeColors.TextMuted),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = {
                            presence.draft = it
                            if (it.isEmpty() && presence.attached.isEmpty()) presence.clearEditBanner()
                            if (it.isNotEmpty()) {
                                presence.addOpen = false
                                presence.voiceProblemSeenId = voice.heard?.id ?: presence.voiceProblemSeenId
                            }
                            actions.persistDraft()
                        },
                        modifier = Modifier.fillMaxWidth().focusRequester(field).onFocusChanged {
                            if (it.isFocused) {
                                presence.typing = true
                                presence.addOpen = false
                                presence.voiceProblemSeenId = voice.heard?.id ?: presence.voiceProblemSeenId
                            }
                        },
                        textStyle = floatingText(17f),
                        maxLines = MAX_LINES,
                        cursorBrush = SolidColor(IcodeColors.Accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submitFloatingDraft(draft, view, actions) }),
                    )
                }
            }

            when {
                listening -> {
                    FloatingIconButton(Icons.Outlined.Keyboard, "Type instead", onClick = actions.type)
                    FloatingIconButton(
                        icon = if (presence.addOpen) Icons.Outlined.Close else Icons.Outlined.Add,
                        description = if (presence.addOpen) "Close add" else "Add",
                        onClick = actions.toggleAdd,
                    )
                }
                working && !(state.replying && draft.isNotBlank()) && !(externalAgent && draft.isNotBlank()) -> {
                    if (state.replying) FloatingIconButton(Icons.Outlined.Mic, "Speak", onClick = actions.listen)
                    else FloatingIconButton(Icons.Outlined.Add, "Add", enabled = false, onClick = {})
                    FloatingIconButton(Icons.Outlined.StopCircle, "Stop", tint = IcodeColors.Accent, iconSize = 26.dp, onClick = actions.stop)
                }
                hasInput -> {
                    val canSend = ComposerRules.sendable(state, view.snapshot.codingAgents, draft, presence.attached.map { it.kind })
                    if (working && externalAgent) FloatingIconButton(Icons.Outlined.StopCircle, "Stop", tint = IcodeColors.Error, iconSize = 22.dp, onClick = actions.stop)
                    else FloatingIconButton(Icons.Outlined.Mic, "Speak", onClick = actions.listen)
                    FloatingIconButton(
                        icon = Icons.Outlined.ArrowUpward,
                        description = if (working) "Queue" else "Send",
                        enabled = canSend,
                        tint = if (canSend) IcodeColors.OnAccent else IcodeColors.TextMuted,
                        containerColor = if (canSend) IcodeColors.Accent else pillFill,
                        iconSize = 20.dp,
                        onClick = { submitFloatingDraft(draft, view, actions) },
                    )
                }
                else -> {
                    FloatingIconButton(Icons.Outlined.Mic, "Speak", onClick = actions.listen)
                    FloatingIconButton(
                        icon = if (presence.addOpen) Icons.Outlined.Close else Icons.Outlined.Add,
                        description = if (presence.addOpen) "Close add" else "Add",
                        enabled = presence.addOpen || presence.attached.size < AssistantRules.MAX_ATTACHMENTS,
                        onClick = actions.toggleAdd,
                    )
                }
            }
        }

        if (listening) ListeningWaveLine(voice.heard?.text, Modifier.align(Alignment.TopCenter))
    }
}

/** State 12: Simplified footer while looking in on hands-off phone work. */
@Composable
private fun LookingFooter(pillFill: Color, onStop: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(PhonePanelTokens.ComposerHeight)
            .clip(PhonePanelTokens.ComposerShape)
            .background(pillFill)
            .padding(start = 20.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("Working on it…", style = floatingText(17f, color = IcodeColors.TextMuted), maxLines = 1, modifier = Modifier.weight(1f))
        Box(
            modifier = Modifier
                .height(44.dp)
                .clip(IcodeShapes.Pill)
                .background(IcodeColors.Error.copy(alpha = PhonePanelTokens.STOP_ALPHA))
                .clickable(role = Role.Button, onClickLabel = "Stop the work", onClick = onStop)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("Stop", style = floatingText(14f, FontWeight.SemiBold, color = IcodeColors.Error))
        }
    }
}

/** Compact banner above the composer showing that a held message was loaded for editing. */
@Composable
internal fun EditingBanner(label: String, onCancel: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(IcodeColors.Accent.copy(alpha = 0.12f))
            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Outlined.Edit, contentDescription = null, tint = IcodeColors.Accent, modifier = Modifier.size(15.dp))
        Text(label, style = floatingText(13f, FontWeight.Medium, color = IcodeColors.Accent), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(
            "Cancel",
            style = floatingText(12.5f, FontWeight.SemiBold, color = IcodeColors.TextSecondary),
            modifier = Modifier.clip(IcodeShapes.Pill).clickable(role = Role.Button, onClick = onCancel).padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

private fun submitFloatingDraft(draft: String, view: PanelView, actions: PanelActions) {
    val cmd = if (view.presence.attached.isEmpty()) draft.trim().lowercase() else ""
    when (cmd) {
        "/model" -> {
            view.presence.draft = ""
            actions.persistDraft()
            actions.openModel()
        }
        "/new" -> {
            view.presence.draft = ""
            actions.persistDraft()
            actions.dispatch(ICodeIntent.NewAssistantChat)
        }
        "/chats" -> {
            view.presence.draft = ""
            actions.persistDraft()
            actions.openChats()
        }
        else -> actions.send(draft)
    }
}

private const val MAX_LINES = 4
