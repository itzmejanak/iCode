package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.JumpToLatestButton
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
import kotlinx.coroutines.launch

/**
 * Clean floating conversation body matching States 7, 8, 9, 12, 14, and 15.
 * Uses a per-chat bottom-anchored `LazyColumn(reverseLayout = true)` so opening or switching to a
 * long chat lays out directly at the latest state on frame 0 without animating through history or
 * composing older replies until the user scrolls up.
 */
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
    val listState = remember(state.workspace, state.session) { LazyListState(0, 0) }
    val visible = remember(rows, state.clarification?.call?.id, state.approval?.call?.id) {
        floatingVisibleEntries(rows, state)
    }
    val reversed = remember(visible) { visible.asReversed() }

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
    val lastAnswerIndex = remember(visible) { visible.indexOfLast { it is AssistantEntry.Answer } }
    val needsHeaderAtEnd = lastVisible == null || lastVisible is AssistantEntry.Said

    // Snap instantly to the bottom only when the user sends a new message or a prompt/failure appears.
    val sent = remember(visible) { visible.lastOrNull { it is AssistantEntry.Said }?.key }
    var shownSent by remember(state.workspace, state.session) { mutableStateOf(sent) }
    LaunchedEffect(listState, sent) {
        if (sent == shownSent) return@LaunchedEffect
        shownSent = sent
        listState.scrollToItem(0)
    }
    var shownAlert by remember(state.workspace, state.session) { mutableStateOf(hasPendingAsk || hasFailure) }
    LaunchedEffect(listState, hasPendingAsk, hasFailure) {
        val alert = hasPendingAsk || hasFailure
        if (alert && !shownAlert) listState.scrollToItem(0)
        shownAlert = alert
    }

    val scrolledUp by remember(listState) { derivedStateOf { listState.canScrollBackward } }
    val scope = rememberCoroutineScope()

    Box(modifier = modifier.fillMaxWidth()) {
        key(state.workspace, state.session) {
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            state.failure?.let { message ->
                item(key = "floating_failure") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (needsHeaderAtEnd) AssistantHeader(waiting = false)
                        CouldntFinishBlock(message, actions)
                    }
                }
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

            mcpQuestion?.takeIf { state.runningHere }?.let { question ->
                item(key = "floating_mcp_${question.id}") { McpQuestionCard(question, Modifier.fillMaxWidth()) }
            }
            state.pause?.takeIf { state.runningHere }?.let { pause ->
                item(key = "floating_pause") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { PauseActionsContent(pause, actions) }
                }
            }
            state.approval?.takeIf { state.runningHere }?.let { approval ->
                item(key = "floating_approval_${approval.call.id}") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { ApprovalActionsContent(approval, state.workspace, actions) }
                }
            }
            state.clarification?.takeIf { state.runningHere }?.let { clarification ->
                item(key = "floating_clarification_${clarification.call.id}") { FloatingClarificationBlock(clarification, actions) }
            }

            if (showThinking) {
                item(key = "floating_thinking") {
                    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (needsHeaderAtEnd) AssistantHeader(waiting = false)
                        ThinkingShimmerText()
                    }
                }
            }

            itemsIndexed(reversed, key = { _, row -> row.key }) { revIndex, row ->
                val index = visible.lastIndex - revIndex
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
                            AssistantAnswerBlock(row.key, row.text, state.workspace, isLatest && state.runningHere, isLatest && !state.runningHere, speaking, actions)
                        }
                    }
                    is AssistantEntry.Reasoning, is AssistantEntry.Compacted -> Unit
                }
            }
            }
        }

        JumpToLatestButton(
            visible = scrolledUp,
            contentDescription = "Jump to the latest",
            onClick = { scope.launch { if (listState.firstVisibleItemIndex <= NEAR_END_ITEMS) listState.animateScrollToItem(0) else listState.scrollToItem(0) } },
            modifier = Modifier.align(Alignment.BottomEnd).padding(IcodeSpacing.Space2),
        )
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

/** State 8 & 14: Markdown answer with Copy, Reading aloud waveform pill, and Try again. */
@Composable
private fun AssistantAnswerBlock(key: String, text: String, workspace: String?, streaming: Boolean, showActions: Boolean, speaking: Boolean, actions: PanelActions) {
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
private const val NEAR_END_ITEMS = 2
