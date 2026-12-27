package dev.icode.mobile.ui.screens.tools

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSelect
import dev.icode.mobile.designsystem.IcodeSelectVariant
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.AnswererSearchRules
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.ui.CONTENT_URI
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.MicButton

@Composable
internal fun ComposerAttachments(attached: List<DraftFile>, unreadable: String?, onDetach: (DraftFile) -> Unit) {
    if (attached.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
            attached.forEach { file -> AttachedFile(file) { onDetach(file) } }
        }
        unreadable?.let { Text(it, style = IcodeType.Caption.copy(color = IcodeColors.Amber)) }
    }
}

@Composable
internal fun ComposerModeChip(state: AssistantState, agents: CodingAgentsState) {
    if (agents.activeAgent != null) {
        ComposerAgentModeChip(agents)
    } else {
        val gateway = LocalICodeGateway.current
        val settings = state.settings
        IcodeSelect(
            options = AssistantMode.entries, selected = settings.mode, optionLabel = { it.label },
            onSelect = { gateway.dispatch(ICodeIntent.ChooseAssistantMode(it)) }, label = settings.mode.label,
            variant = IcodeSelectVariant.Chip, chipRole = "Mode", optionDescription = { it.description },
        )
    }
}

@Composable
internal fun ComposerPermissionChip(state: AssistantState, activeAgent: CodingAgentKind? = null) {
    val gateway = LocalICodeGateway.current
    IcodeSelect(
        options = AssistantPermission.entries, selected = state.permission, optionLabel = AssistantPermission::label,
        onSelect = { gateway.dispatch(ICodeIntent.SetAssistantPermission(it)) }, label = state.permission.label,
        variant = IcodeSelectVariant.Chip, chipIcon = Icons.Outlined.Shield, chipRole = "Permissions",
        optionDescription = { permissionLine(it, state.workspace?.let(AssistantPlace::name), activeAgent) },
    )
}

@Composable
internal fun ComposerReasoningPill(state: AssistantState, agents: CodingAgentsState) {
    val gateway = LocalICodeGateway.current
    val haptics = LocalHapticFeedback.current
    val active = agents.activeAgent
    val label: String
    val isAuto: Boolean
    val onCycle: () -> Unit
    if (active != null) {
        val variants = agents.models[active]?.firstOrNull { it.id == agents.selectedModel[active] }?.variants.orEmpty()
        if (variants.isEmpty()) return
        val activeWire = variants.firstOrNull { it.equals(agents.selectedEffort[active], ignoreCase = true) }
        isAuto = activeWire == null
        label = activeWire?.let(AnswererSearchRules::formatVariantLabel) ?: AUTO
        onCycle = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            gateway.dispatch(CodingAgentIntent.ChooseAgentEffort(active, AnswererSearchRules.nextVariant(variants, activeWire)))
        }
    } else {
        val efforts = state.settings.model?.efforts.orEmpty()
        if (efforts.isEmpty()) return
        val activeEffort = AssistantRules.effortFor(state.settings.effort, state.settings.model)
        isAuto = activeEffort == null
        label = activeEffort?.label ?: AUTO
        onCycle = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            gateway.dispatch(ICodeIntent.ChooseAssistantEffort(AnswererSearchRules.nextEffort(efforts, activeEffort)))
        }
    }
    val bg by animateColorAsState(if (isAuto) IcodeColors.SurfaceElevated else IcodeColors.Accent.copy(alpha = REASONING_TINT_ALPHA), label = "reasoningBg")
    val ink by animateColorAsState(if (isAuto) IcodeColors.TextSecondary else IcodeColors.Accent, label = "reasoningInk")
    Box(
        Modifier.clip(IcodeShapes.Small)
            .background(bg)
            .clickable(role = Role.Button, onClick = onCycle)
            .semantics(mergeDescendants = true) { contentDescription = "Reasoning: $label, tap to cycle" }
            .padding(horizontal = IcodeSpacing.Space2, vertical = IcodeSpacing.Space1),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
            Icon(Icons.Outlined.Psychology, contentDescription = null, tint = ink, modifier = Modifier.size(IcodeSizes.IconSm))
            Text(label, style = IcodeType.Caption.copy(color = ink, fontWeight = FontWeight.SemiBold), maxLines = 1)
        }
    }
}

@Composable
internal fun ComposerAttachButton(enabled: Boolean, onAttach: () -> Unit) {
    IconButton(onClick = onAttach, enabled = enabled, modifier = Modifier.size(IcodeSizes.CornerAction)) {
        Box(Modifier.size(IcodeSizes.BadgeSm).clip(IcodeShapes.Pill).background(IcodeColors.SurfaceElevated), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Add, contentDescription = "Attach files", tint = if (enabled) IcodeColors.TextSecondary else IcodeColors.TextMuted, modifier = Modifier.size(IcodeSizes.IconMd))
        }
    }
}

@Composable
internal fun ComposerMorphActions(
    state: AssistantState,
    voice: VoiceState,
    externalAgent: Boolean,
    draft: String,
    canSend: Boolean,
    onLiveVoice: () -> Unit,
    onAskMic: () -> Unit,
    onSend: () -> Unit,
) {
    val gateway = LocalICodeGateway.current
    val stopBg = IcodeColors.Error.copy(alpha = STOP_TINT_ALPHA)
    Row(verticalAlignment = Alignment.CenterVertically) {
        MicButton(voice, VoiceFrom.Chat, gateway::dispatch, modifier = Modifier.size(IcodeSizes.CornerAction), askMicrophone = onAskMic)
        when {
            state.runningHere && externalAgent -> {
                MorphOrb(Icons.Outlined.Stop, "Stop", stopBg, IcodeColors.Error) { gateway.dispatch(ICodeIntent.StopAssistant) }
                if (canSend) {
                    MorphOrb(Icons.Outlined.ArrowUpward, "Queue", IcodeColors.Accent, IcodeColors.OnAccent, onClick = onSend)
                }
            }
            state.runningHere && !(state.replying && draft.isNotBlank()) ->
                MorphOrb(Icons.Outlined.Stop, "Stop", stopBg, IcodeColors.Error) { gateway.dispatch(ICodeIntent.StopAssistant) }
            voice.speaking && draft.isBlank() ->
                MorphOrb(Icons.Outlined.StopCircle, "Stop reading aloud", IcodeColors.SurfaceElevated, IcodeColors.Accent) { gateway.dispatch(VoiceIntent.Silence) }
            canSend ->
                MorphOrb(Icons.Outlined.ArrowUpward, "Send", IcodeColors.Accent, IcodeColors.OnAccent, onClick = onSend)
            voice.live.active ->
                MorphOrb(Icons.Outlined.GraphicEq, "End live voice", IcodeColors.Accent, IcodeColors.OnAccent, onClick = onLiveVoice)
            else ->
                MorphOrb(Icons.Outlined.GraphicEq, "Live voice conversation", IcodeColors.SurfaceElevated, IcodeColors.TextPrimary, onClick = onLiveVoice)
        }
    }
}

@Composable
private fun MorphOrb(icon: ImageVector, description: String, background: Color, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(IcodeSizes.CornerAction).clip(IcodeShapes.Pill)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(IcodeSizes.BadgeMd).clip(IcodeShapes.Pill).background(background), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(IcodeSizes.IconMd))
        }
    }
}

@Composable
internal fun AttachedFile(file: DraftFile, onRemove: () -> Unit) {
    val open = attachmentOpener(file.name, file.kind, file.location, file.location.takeUnless { it.startsWith(CONTENT_URI) })
    Row(
        Modifier.background(IcodeColors.SurfaceElevated, IcodeShapes.Small).tappable(open),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
    ) {
        AssistantThumbnail(file.location, file.kind, Modifier.size(DRAFT_THUMBNAIL))
        Text(file.name, style = IcodeType.MonoSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = IcodeSizes.MenuWidth))
        IconButton(onClick = onRemove, modifier = Modifier.size(IcodeSizes.BadgeSm)) {
            Icon(Icons.Outlined.Close, contentDescription = "Remove ${file.name}", tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconSm))
        }
    }
}

private const val STOP_TINT_ALPHA = 0.16f
private const val REASONING_TINT_ALPHA = 0.14f
