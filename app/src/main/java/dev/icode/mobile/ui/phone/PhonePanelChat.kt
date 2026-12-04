package dev.icode.mobile.ui.phone

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.LocalCodeTextScale
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantStepStatus
import dev.icode.mobile.domain.McpQuestion
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.markdown.MarkdownPlace
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.ui.copyText
import dev.icode.mobile.ui.markdown.MarkdownAnswer
import dev.icode.mobile.ui.screens.tools.AssistantThumbnail
import dev.icode.mobile.ui.screens.tools.McpQuestionCard

/**
 * Clean floating conversation body matching States 7, 8, 9, 12, 14, and 15:
 * user bubbles (with attachments), Markdown answers with inline Copy / Reading aloud / Try again,
 * shimmer Thinking…, clean step progress & summaries, inline clarifications/approvals, and failure
 * recovery actions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FloatingChatBody(
    state: AssistantState,
    voice: VoiceState,
    mcpQuestion: McpQuestion?,
    rows: List<AssistantEntry>,
    lookingWhileWorking: Boolean,
    actions: PanelActions,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val visible = remember(rows, state.clarification?.call?.id, state.approval?.call?.id) {
        rows.mapNotNull { row ->
            when (row) {
                is AssistantEntry.Said, is AssistantEntry.Answer -> row
                is AssistantEntry.Step -> visibleFloatingSteps(listOf(row), state).singleOrNull()
                is AssistantEntry.Steps -> visibleFloatingSteps(row.steps, state).takeIf { it.isNotEmpty() }?.let { row.copy(steps = it) }
                is AssistantEntry.Reasoning, is AssistantEntry.Compacted -> null
            }
        }
    }

    val hasFailure = state.failure != null
    val hasPendingAsk = state.runningHere && (state.clarification != null || state.approval != null || state.pause != null || mcpQuestion != null)
    val lastVisible = visible.lastOrNull()
    val hasActiveStep = when (lastVisible) {
        is AssistantEntry.Step -> lastVisible.status == AssistantStepStatus.Running || lastVisible.status == AssistantStepStatus.Asking
        is AssistantEntry.Steps -> lastVisible.steps.any { it.status == AssistantStepStatus.Running || it.status == AssistantStepStatus.Asking }
        else -> false
    }
    val hasLiveText = state.runningHere && !state.turn?.live?.text.isNullOrBlank()
    val showThinking = state.runningHere && !lookingWhileWorking && !hasPendingAsk && !hasActiveStep && !hasLiveText
    val lastAnswerIndex = visible.indexOfLast { it is AssistantEntry.Answer }
    val needsHeaderAtEnd = lastVisible == null || lastVisible is AssistantEntry.Said

    val isImeVisible = WindowInsets.isImeVisible
    LaunchedEffect(visible.size, state.turn?.step, state.turn?.live?.text?.length, state.failure, hasPendingAsk, lookingWhileWorking, isImeVisible) {
        val count = listState.layoutInfo.totalItemsCount
        if (count > 0) listState.animateScrollToItem(count - 1)
    }

    LazyColumn(state = listState, modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(visible, key = { _, row -> row.key }) { index, row ->
            val prev = visible.getOrNull(index - 1)
            val showHeader = prev == null || prev is AssistantEntry.Said
            when (row) {
                is AssistantEntry.Said -> UserBubble(row.text, row.attachments)
                is AssistantEntry.Step -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (showHeader) AssistantHeader(waiting = false)
                    FloatingStepRow(row)
                }
                is AssistantEntry.Steps -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (showHeader) AssistantHeader(waiting = false)
                    if (lookingWhileWorking && index == visible.lastIndex) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { row.steps.forEach { FloatingStepRow(it) } }
                    } else if (hasFailure && index == visible.lastIndex) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { row.steps.takeLast(3).forEach { FloatingStepRow(it) } }
                    } else {
                        CollapsibleStepsPill(row.steps)
                    }
                }
                is AssistantEntry.Answer -> {
                    val isLatest = index == lastAnswerIndex
                    val speaking = isLatest && voice.speaking && (voice.reading == null || voice.reading == row.key)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (showHeader) AssistantHeader(waiting = false)
                        AssistantAnswerBlock(
                            key = row.key,
                            text = row.text,
                            workspace = state.workspace,
                            streaming = isLatest && state.runningHere,
                            showActions = isLatest && !state.runningHere,
                            speaking = speaking,
                            actions = actions,
                        )
                    }
                }
                is AssistantEntry.Reasoning, is AssistantEntry.Compacted -> Unit
            }
        }

        if (showThinking) {
            item(key = "floating_thinking") {
                Column(Modifier.fillMaxWidth().padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (needsHeaderAtEnd) AssistantHeader(waiting = false)
                    ThinkingShimmerText()
                }
            }
        }

        state.clarification?.takeIf { state.runningHere }?.let { clarification ->
            item(key = "floating_clarification_${clarification.call.id}") { FloatingClarificationBlock(clarification, actions) }
        }
        state.approval?.takeIf { state.runningHere }?.let { approval ->
            item(key = "floating_approval_${approval.call.id}") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { ApprovalActionsContent(approval, state.workspace, actions) }
            }
        }
        state.pause?.takeIf { state.runningHere }?.let { pause ->
            item(key = "floating_pause") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { PauseActionsContent(pause, actions) }
            }
        }
        mcpQuestion?.takeIf { state.runningHere }?.let { question ->
            item(key = "floating_mcp_${question.id}") { McpQuestionCard(question, Modifier.fillMaxWidth()) }
        }

        if (lookingWhileWorking) {
            item(key = "floating_looking_banner") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (needsHeaderAtEnd) {
                        AssistantHeader(waiting = false)
                        state.turn?.step?.takeIf { it.isNotBlank() }?.let { ActiveStepLine(it) }
                    }
                    LookingBanner()
                }
            }
        }

        state.failure?.let { message ->
            item(key = "floating_failure") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (needsHeaderAtEnd) AssistantHeader(waiting = false)
                    CouldntFinishBlock(message, actions)
                }
            }
        }
    }
}

@Composable
private fun UserBubble(text: String, attachments: List<AssistantAttachment>) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Column(
            modifier = Modifier
                .widthIn(max = 296.dp)
                .clip(PhonePanelTokens.UserBubbleShape)
                .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_BUBBLE))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (attachments.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                    attachments.forEach { file -> AssistantThumbnail(file.file.orEmpty(), file.kind, Modifier.size(IcodeSizes.TabTile)) }
                }
            }
            if (text.isNotBlank()) Text(text, style = floatingText(16f))
        }
    }
}

/** State 7: Animated shimmer gradient on "Thinking…"; static when system animations are off. */
@Composable
private fun ThinkingShimmerText() {
    val moving = remember { ValueAnimator.areAnimatorsEnabled() }
    val shift by rememberInfiniteTransition(label = "thinking_shimmer").animateFloat(
        initialValue = -150f,
        targetValue = 350f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing)),
        label = "shift",
    )
    val style = if (moving) {
        val brush = Brush.linearGradient(listOf(IcodeColors.TextMuted, IcodeColors.TextPrimary, IcodeColors.TextMuted), Offset(shift, 0f), Offset(shift + 160f, 0f))
        floatingText(15f).copy(brush = brush)
    } else {
        floatingText(15f, color = IcodeColors.TextSecondary)
    }
    Text("Thinking…", style = style)
}

/** State 8 & 14: Markdown answer with Copy, Reading aloud waveform pill, and Try again. */
@Composable
private fun AssistantAnswerBlock(
    key: String,
    text: String,
    workspace: String?,
    streaming: Boolean,
    showActions: Boolean,
    speaking: Boolean,
    actions: PanelActions,
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CompositionLocalProvider(LocalCodeTextScale provides ANSWER_SCALE) {
            MarkdownAnswer(text = text, streaming = streaming, place = MarkdownPlace.ofAnswer(workspace))
        }
        if (showActions || speaking) {
            Row(
                modifier = Modifier.offset(x = if (showActions) (-10).dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (showActions) {
                    FloatingIconButton(Icons.Outlined.ContentCopy, "Copy", iconSize = 20.dp) {
                        copyText(context, "Answer", text, "Answer copied", actions.dispatch)
                    }
                }
                if (speaking) {
                    Row(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_PILL))
                            .clickable(role = Role.Button, onClickLabel = "Reading aloud, tap to stop") { actions.dispatch(VoiceIntent.Silence) }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Waveform(color = IcodeColors.Accent, height = 14.dp, barWidth = 3.dp)
                        Text("Reading aloud", style = floatingText(13f, FontWeight.Medium, color = IcodeColors.Accent))
                    }
                } else if (showActions) {
                    FloatingIconButton(Icons.AutoMirrored.Outlined.VolumeUp, "Read aloud", iconSize = 20.dp) {
                        actions.dispatch(VoiceIntent.Read(key, text))
                    }
                }
                if (showActions) {
                    FloatingIconButton(Icons.Outlined.Refresh, "Try again", iconSize = 20.dp, onClick = actions.retry)
                }
            }
        }
    }
}

private const val ANSWER_SCALE = 16f / 14f
