package dev.icode.mobile.ui.phone

import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.JumpToLatestButton
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantStepStatus
import dev.icode.mobile.domain.ChatFeedRules
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.McpQuestion
import dev.icode.mobile.domain.phone.FloatingPanelRoute
import dev.icode.mobile.domain.phone.PanelMenuTarget
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.ui.screens.tools.AgentPendingActionCards
import dev.icode.mobile.ui.screens.tools.AgentRunningCommandsBar
import dev.icode.mobile.ui.screens.tools.McpQuestionCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Floating conversation body with bottom-anchored `LazyColumn(reverseLayout = true)` and unified
 * tap/long-press row gestures on every user message, assistant reply, single step, and step run.
 */
@Composable
internal fun FloatingChatBody(
    state: AssistantState,
    voice: VoiceState,
    mcpQuestion: McpQuestion?,
    agents: CodingAgentsState,
    lastAppLabel: String?,
    rows: List<AssistantEntry>,
    lookingWhileWorking: Boolean,
    presence: PhonePresence,
    actions: PanelActions,
    modifier: Modifier = Modifier,
) {
    val listState = remember(state.workspace, state.session) { LazyListState(0, 0) }
    val visible = remember(rows, state.clarification?.call?.id, state.approval?.call?.id) {
        floatingVisibleEntries(rows, state)
    }
    val reversed = remember(visible) { visible.asReversed() }
    val unansweredKey = remember(state) { AssistantRules.unanswered(state) }

    val hasFailure = state.failure != null
    val hasPendingAsk = state.runningHere && (state.clarification != null || state.approval != null || state.pause != null || mcpQuestion != null)
    val lastVisible = visible.lastOrNull()
    val hasActiveStep = when (lastVisible) {
        is AssistantEntry.Step -> lastVisible.status == AssistantStepStatus.Running || lastVisible.status == AssistantStepStatus.Asking
        is AssistantEntry.Steps -> lastVisible.steps.any { it.status == AssistantStepStatus.Running || it.status == AssistantStepStatus.Asking }
        else -> false
    }
    val hasLiveText = state.runningHere && rows.any { it.key == AssistantRules.LIVE_ANSWER }
    val showThinking = state.runningHere && !lookingWhileWorking && !hasPendingAsk && !hasActiveStep && !hasLiveText
    val lastAnswerIndex = remember(visible) { visible.indexOfLast { it is AssistantEntry.Answer } }
    val needsHeaderAtEnd = lastVisible == null || lastVisible is AssistantEntry.Said

    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    val userScrolling = remember(listState) { mutableStateOf(false) }
    var following by remember(listState) { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { Triple(isDragged, listState.isScrollInProgress, listState.canScrollBackward) }.collect { (dragged, inProgress, canBackward) ->
            if (dragged) userScrolling.value = true else if (!inProgress) userScrolling.value = false
            following = ChatFeedRules.nextFollowingState(following, userScrolling.value, inProgress, canBackward)
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow {
            if (!following || userScrolling.value || !listState.canScrollBackward) {
                0L
            } else {
                val total = listState.layoutInfo.totalItemsCount.toLong()
                val idx = listState.firstVisibleItemIndex.toLong()
                val off = listState.firstVisibleItemScrollOffset.toLong()
                (total shl 32) or ((idx and 0xFFFFL) shl 16) or (off and 0xFFFFL)
            }
        }.collect { anchor ->
            if (anchor != 0L && following && !userScrolling.value && listState.canScrollBackward) {
                try {
                    listState.scrollToItem(0)
                } catch (cancelled: CancellationException) {
                    if (!currentCoroutineContext().isActive) throw cancelled
                }
            }
        }
    }

    val sent = remember(visible) { visible.lastOrNull { it is AssistantEntry.Said }?.key }
    var shownSent by remember(state.workspace, state.session) { mutableStateOf(sent) }
    LaunchedEffect(listState, sent) {
        if (sent == shownSent) return@LaunchedEffect
        shownSent = sent
        following = true
        try {
            listState.scrollToItem(0)
        } catch (cancelled: CancellationException) {
            if (!currentCoroutineContext().isActive) throw cancelled
        }
    }
    var shownAlert by remember(state.workspace, state.session) { mutableStateOf(hasPendingAsk || hasFailure) }
    LaunchedEffect(listState, hasPendingAsk, hasFailure) {
        val alert = hasPendingAsk || hasFailure
        if (alert && !shownAlert) {
            following = true
            try {
                listState.scrollToItem(0)
            } catch (cancelled: CancellationException) {
                if (!currentCoroutineContext().isActive) throw cancelled
            }
        }
        shownAlert = alert
    }

    val scrolledUp by remember(listState) { derivedStateOf { listState.canScrollBackward } }
    val scope = rememberCoroutineScope()

    Box(modifier = modifier.fillMaxWidth()) {
        FloatingPinchSurface(Modifier.fillMaxWidth()) {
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
                            CouldntFinishBlock(message, lastAppLabel, actions)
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
                if (agents.pendingActions.isNotEmpty()) {
                    item(key = "floating_agent_actions") { AgentPendingActionCards(agents.pendingActions, sessionId = state.session) }
                }
                if (agents.runningCommands.isNotEmpty()) {
                    item(key = "floating_agent_cmds") { AgentRunningCommandsBar(agents, state.session) }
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
                    item(key = "floating_clarification_${clarification.call.id}") {
                        FloatingClarificationBlock(clarification, actions) { presence.typing = true }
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

                itemsIndexed(reversed, key = { _, row -> row.key }) { revIndex, row ->
                    val index = visible.lastIndex - revIndex
                    val prev = visible.getOrNull(index - 1)
                    val showHeader = prev == null || prev is AssistantEntry.Said
                    when (row) {
                        is AssistantEntry.Said -> FloatingUserBubble(
                            text = row.text,
                            attachments = row.attachments,
                            unanswered = row.key == unansweredKey,
                            onHold = { presence.openMenu(PanelMenuTarget.UserMessage(row.key)) },
                        )
                        is AssistantEntry.Step -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (showHeader) AssistantHeader(waiting = false)
                            FloatingStepRow(
                                step = row,
                                onTap = { presence.pushRoute(FloatingPanelRoute.StepDetail(row.key, row.key)) },
                                onHold = { presence.openMenu(PanelMenuTarget.Step(row.key, row.key)) },
                            )
                        }
                        is AssistantEntry.Steps -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (showHeader) AssistantHeader(waiting = false)
                            val inlineSteps = when {
                                lookingWhileWorking && index == visible.lastIndex -> row.steps
                                hasFailure && index == visible.lastIndex -> row.steps.takeLast(3)
                                else -> null
                            }
                            if (inlineSteps != null) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    inlineSteps.forEach { step ->
                                        FloatingStepRow(
                                            step = step,
                                            onTap = { presence.pushRoute(FloatingPanelRoute.StepDetail(row.key, step.key)) },
                                            onHold = { presence.openMenu(PanelMenuTarget.Step(row.key, step.key)) },
                                        )
                                    }
                                }
                            } else {
                                CollapsibleStepsPill(
                                    steps = row.steps,
                                    onOpenRun = {
                                        val single = row.steps.singleOrNull()
                                        if (single != null) presence.pushRoute(FloatingPanelRoute.StepDetail(row.key, single.key))
                                        else presence.pushRoute(FloatingPanelRoute.StepsRun(row.key))
                                    },
                                    onHold = {
                                        val single = row.steps.singleOrNull()
                                        if (single != null) presence.openMenu(PanelMenuTarget.Step(row.key, single.key))
                                        else presence.pushRoute(FloatingPanelRoute.StepsRun(row.key))
                                    },
                                )
                            }
                        }
                        is AssistantEntry.Answer -> {
                            val isLatest = index == lastAnswerIndex
                            val streaming = isLatest && state.runningHere
                            val speaking = isLatest && voice.speaking && (voice.reading == null || voice.reading == row.key)
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (showHeader) AssistantHeader(waiting = false)
                                FloatingAnswerBlock(
                                    key = row.key,
                                    text = row.text,
                                    workspace = state.workspace,
                                    streaming = streaming,
                                    showActions = isLatest && !state.runningHere,
                                    speaking = speaking,
                                    onHold = if (!streaming) ({ presence.openMenu(PanelMenuTarget.Answer(row.key)) }) else null,
                                    actions = actions,
                                )
                            }
                        }
                        is AssistantEntry.Reasoning, is AssistantEntry.Compacted -> Unit
                    }
                }
            }
        }
        }

        JumpToLatestButton(
            visible = scrolledUp && !following,
            contentDescription = "Jump to the latest",
            onClick = {
                following = true
                scope.launch {
                    try {
                        if (listState.firstVisibleItemIndex <= NEAR_END_ITEMS) listState.animateScrollToItem(0) else listState.scrollToItem(0)
                    } catch (cancelled: CancellationException) {
                        if (!currentCoroutineContext().isActive) throw cancelled
                    }
                }
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(IcodeSpacing.Space2),
        )
    }
}

private const val NEAR_END_ITEMS = 2
