package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ICodeEffect
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.ui.HeardLine
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.OnHeard

/**
 * Assistant composer (A4 · Card First + Quiet Sub-Rail):
 * A standard iCode card sits directly under the chat with inline Model capsule, tap-to-cycle
 * Reasoning pill, attachments, dictation, and morphing primary orb; Mode, Permissions, workspace
 * shortcut, and ContextMeter stay tucked in a quiet sub-rail below.
 */
@Composable
internal fun AssistantComposer(
    state: AssistantState,
    draft: String,
    onDraft: (String) -> Unit,
    attached: List<DraftFile>,
    onDetach: (DraftFile) -> Unit,
    onAttach: () -> Unit,
    onModels: () -> Unit,
    onSend: () -> Unit,
    onWorkspace: () -> Unit,
) {
    val gateway = LocalICodeGateway.current
    val snapshot = LocalICodeSnapshot.current
    val voice = snapshot.voice
    val agents = snapshot.codingAgents
    val externalAgent = agents.activeAgent != null
    var pendingVoice by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(gateway) {
        gateway.effects.collect { effect ->
            if (effect !is ICodeEffect.SystemPermissionResolved || effect.permission != SystemPermission.Microphone) return@collect
            val next = pendingVoice ?: return@collect
            pendingVoice = null
            if (!effect.granted) return@collect
            when (next) {
                PENDING_LISTEN -> gateway.dispatch(VoiceIntent.Listen(VoiceFrom.Chat))
                PENDING_LIVE -> gateway.dispatch(LiveVoiceIntent.Start(VoiceFrom.Chat))
            }
        }
    }
    OnHeard(voice, VoiceFrom.Chat) { words ->
        if (voice.live.active) return@OnHeard
        onDraft(listOf(draft, words).filter { it.isNotBlank() }.joinToString(" "))
        if (!state.running || state.replying && attached.isEmpty()) onSend()
    }

    val unreadable = if (externalAgent) null else AssistantRules.attachmentProblem(attached.map { it.kind }, state.settings.model)
    val canSend = sendable(state, draft, attached, externalAgent)
    val onLiveVoice = {
        when {
            voice.live.active -> gateway.dispatch(LiveVoiceIntent.Stop)
            !voice.microphone -> { pendingVoice = PENDING_LIVE; gateway.dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Microphone)) }
            else -> gateway.dispatch(LiveVoiceIntent.Start(VoiceFrom.Chat))
        }
    }
    val onAskMic = {
        pendingVoice = PENDING_LISTEN
        gateway.dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Microphone))
    }

    Column(
        Modifier.fillMaxWidth().padding(horizontal = IcodeSpacing.Gutter, vertical = IcodeSpacing.Space2),
        verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro),
    ) {
        IcodeCard(
            modifier = Modifier.fillMaxWidth(),
            padding = PaddingValues(horizontal = IcodeSpacing.Space3, vertical = IcodeSpacing.Space2),
        ) {
            ComposerAttachments(attached, unreadable, onDetach)
            ComposerInputField(state, agents, draft, onDraft)
            HeardLine(voice, VoiceFrom.Chat, Modifier.padding(horizontal = IcodeSpacing.Space1))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
            ) {
                ComposerAttachButton(attached.size < AssistantRules.MAX_ATTACHMENTS, onAttach)
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
                ) {
                    IcodeCard(
                        modifier = Modifier.weight(1f, fill = false),
                        elevated = true,
                        shape = IcodeShapes.Small,
                        padding = PaddingValues(horizontal = IcodeSpacing.Space2, vertical = IcodeSpacing.Space1),
                        onClick = onModels,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
                        ) {
                            ComposerAnswererIcon(state, agents)
                            Text(
                                composerAnswererLabel(state, agents),
                                style = IcodeType.Caption.copy(color = IcodeColors.TextPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = IcodeColors.TextMuted, modifier = Modifier.size(IcodeSizes.IconSm))
                        }
                    }
                    ComposerReasoningPill(state, agents)
                }
                ComposerMorphActions(state, voice, externalAgent, draft, canSend, onLiveVoice, onAskMic, onSend)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = IcodeSpacing.Space1),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro),
            ) {
                state.workspace?.let { ws ->
                    Box(
                        Modifier
                            .heightIn(min = IcodeSizes.BarChoice)
                            .clip(IcodeShapes.Small)
                            .clickable(onClickLabel = "Open ${AssistantPlace.name(ws)} files", onClick = onWorkspace)
                            .padding(horizontal = IcodeSpacing.Space1, vertical = IcodeSpacing.Space1),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.FolderOpen,
                            contentDescription = "Open ${AssistantPlace.name(ws)} files",
                            tint = IcodeColors.TextMuted,
                            modifier = Modifier.size(IcodeSizes.IconSm),
                        )
                    }
                }
                ComposerModeChip(state, agents)
                ComposerPermissionChip(state, agents.activeAgent)
            }
            ContextMeter(state)
        }
    }
}

@Composable
private fun ComposerInputField(
    state: AssistantState,
    agents: CodingAgentsState,
    draft: String,
    onDraft: (String) -> Unit,
) {
    val active = agents.activeAgent
    val settings = state.settings
    Box(Modifier.fillMaxWidth().padding(horizontal = IcodeSpacing.Space1, vertical = IcodeSpacing.Space1)) {
        if (draft.isEmpty()) {
            Text(
                when {
                    state.runningHere && active != null -> "Add a follow-up to queue…"
                    state.replying -> "Or answer in your own words"
                    active != null -> "Ask ${active.displayName} or type /"
                    settings.mode == AssistantMode.Ask -> state.workspace?.let { "Ask about ${AssistantPlace.name(it)}" } ?: "Ask anything"
                    settings.mode == AssistantMode.Plan -> "Plan what to build"
                    settings.mode == AssistantMode.Code -> "Describe what to build"
                    else -> "What would you like to build?"
                },
                style = IcodeType.Body.copy(color = IcodeColors.TextMuted),
            )
        }
        BasicTextField(
            value = draft,
            onValueChange = onDraft,
            modifier = Modifier.fillMaxWidth().heightIn(min = IcodeSizes.BadgeSm),
            textStyle = IcodeType.Body,
            maxLines = MAX_LINES,
            cursorBrush = SolidColor(IcodeColors.Accent),
        )
    }
}

internal fun sendable(state: AssistantState, draft: String, attached: List<DraftFile>, externalAgent: Boolean = false): Boolean = when {
    state.replying -> draft.isNotBlank() && attached.isEmpty()
    externalAgent -> draft.isNotBlank() || attached.isNotEmpty()
    else -> (draft.isNotBlank() || attached.isNotEmpty()) && !state.running && AssistantRules.attachmentProblem(attached.map { it.kind }, state.settings.model) == null
}

internal fun permissionLine(permission: AssistantPermission, workspace: String?, activeAgent: CodingAgentKind? = null): String {
    val base = when {
        workspace == null && permission == AssistantPermission.FullAccess -> "Changes and commands run without asking"
        workspace == null -> "Changes and commands wait for Allow: there is no workspace to run in without asking"
        permission == AssistantPermission.AskFirst -> "Changes, commands and anything outside $workspace wait for Allow"
        permission == AssistantPermission.AutoInWorkspace -> "Runs in $workspace without asking; anything outside it waits for Allow"
        else -> "Changes, commands and anything outside $workspace run without asking"
    }
    val note = if (permission != AssistantPermission.FullAccess) activeAgent?.capabilities?.permissionBoundaryNote else null
    return if (note != null) "$base\n$note" else base
}

internal fun modelLabel(state: AssistantState): String = state.settings.model?.id.orEmpty()

internal const val AUTO = "Auto"
private const val PENDING_LISTEN = "listen"
private const val PENDING_LIVE = "live"
private const val MAX_LINES = 8
