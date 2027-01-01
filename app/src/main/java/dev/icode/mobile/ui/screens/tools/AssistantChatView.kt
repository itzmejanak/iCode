package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.IndeterminateProgressTrack
import dev.icode.mobile.designsystem.JumpToLatestButton
import dev.icode.mobile.designsystem.LocalCodeTextScale
import dev.icode.mobile.designsystem.NoticeCard
import dev.icode.mobile.designsystem.PinchToScaleText
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.designsystem.floor
import dev.icode.mobile.designsystem.scaledBy
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ChatFeedRules
import dev.icode.mobile.domain.FreeLimit
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ZoomSurface
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.ui.LocalWorkspacePreferencesRepository
import dev.icode.mobile.ui.chat.FollowTail
import dev.icode.mobile.ui.chat.LoadEarlierButton
import dev.icode.mobile.ui.chat.rememberChatFeed
import dev.icode.mobile.ui.chat.scrollToEnd
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The chat: what was said and done — its feed, each run of steps one row — pinched larger or smaller with
 * two fingers as the editor is; then what the turn is doing and what it waits on ([AssistantAsking]). A row with
 * more behind it [onOpen]s it in a sheet, at a step for the question's details; a long press on one
 * that offers actions [onHold]s it, for its actions' sheet. A chat with nothing
 * in it yet shows the assistant, large, and what to ask; else its [pear] stands on what is under the conversation: the
 * message field, or the card of what the turn waits on.
 *
 * The feed is derived off the main thread and windowed to its newest rows ([rememberChatFeed]); the
 * reply being written comes from the gateway's own stream, so a streamed token redraws this list
 * alone, once per frame at most — never the screen around it.
 */
@Composable
internal fun AssistantChatView(
    state: AssistantState,
    pear: ChatPear,
    modifier: Modifier,
    onSuggestion: (String) -> Unit,
    onOpen: (row: String, step: String?) -> Unit,
    onHold: (row: String) -> Unit,
) {
    val gateway = LocalICodeGateway.current
    val liveState = gateway.assistantLive.collectAsStateWithLifecycle()
    val following = rememberSaveable(state.workspace, state.session) { mutableStateOf(true) }
    val windowLimit = rememberSaveable(state.workspace, state.session) { mutableIntStateOf(ChatFeedRules.INITIAL_WINDOW) }
    val feed by rememberChatFeed(state, liveState, windowLimit, nearEnd = { following.value })
    val rows = feed.rows
    Column(modifier) {
        if (rows.isEmpty() && state.failure == null) {
            AssistantWelcome(state, { ChatPearFace(pear, rows, IcodeKit.PearState, onOpen, onNewest = {}) }, Modifier.weight(1f), onSuggestion)
            TurnLine(state)
        } else {
            val failureItems = if (state.failure != null) 1 else 0
            val olderItem = if (feed.hasOlder) 1 else 0
            // Each chat opens laid out at its end: never scrolled down through all it holds, drawing
            // every reply on the way, as it was. Left for another tool and come back to, it is where it
            // was read to (docs/design-and-navigation.md): its place, and whether it follows, are kept.
            val list = rememberSaveable(state.workspace, state.session, saver = LazyListState.Saver) {
                LazyListState((rows.size + failureItems + olderItem - 1).coerceAtLeast(0))
            }
            // At the end, the list follows what comes; only a user drag/fling away from the end pauses it, and ↓ brings it back.
            val isDragged by list.interactionSource.collectIsDraggedAsState()
            val userScrolling = remember(list) { mutableStateOf(false) }
            LaunchedEffect(list) {
                snapshotFlow { Triple(isDragged, list.isScrollInProgress, list.canScrollForward) }.collect { (dragged, inProgress, canForward) ->
                    if (dragged) userScrolling.value = true else if (!inProgress) userScrolling.value = false
                    following.value = ChatFeedRules.nextFollowingState(following.value, userScrolling.value, inProgress, canForward)
                }
            }
            // Keeps the bottom pinned through streaming, committed replies, Copy/Play bars, and viewport resizes.
            FollowTail(
                listState = list,
                shouldAutoScroll = { following.value },
                isUserScrolling = { userScrolling.value },
            )
            // What the user just sent is shown, wherever they were, and what answers it followed — once:
            // coming back to the chat is not sending it again.
            val sent = rows.lastOrNull { it is AssistantEntry.Said }?.key
            var shownSent by rememberSaveable(state.workspace, state.session) { mutableStateOf(sent) }
            LaunchedEffect(list, sent) {
                if (sent == shownSent) return@LaunchedEffect
                shownSent = sent
                following.value = true
                try {
                    list.scrollToEnd()
                } catch (cancelled: CancellationException) {
                    if (!currentCoroutineContext().isActive) throw cancelled
                }
            }
            val scope = rememberCoroutineScope()
            val chatZoom = LocalWorkspacePreferences.current.zoom.chat
            val prefsRepo = LocalWorkspacePreferencesRepository.current
            val toNewest: () -> Unit = {
                following.value = true
                scope.launch {
                    try {
                        list.glideToEnd()
                    } catch (cancelled: CancellationException) {
                        if (!currentCoroutineContext().isActive) throw cancelled
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        PinchToScaleText(
                            modifier = Modifier.fillMaxSize(),
                            scale = chatZoom,
                            onScaleCommit = { scale -> scope.launch { prefsRepo.setContentZoom(ZoomSurface.Chat, scale) } },
                        ) {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                state = list,
                                // The page's gutter; its entries a conversation's, not a page's groups.
                                contentPadding = PaddingValues(IcodeSpacing.Gutter, IcodeSpacing.Gutter, IcodeSpacing.Gutter, chatFoot(pear, state, rows.lastOrNull())),
                                verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
                            ) {
                                if (feed.hasOlder) {
                                    item(key = "load-earlier") {
                                        LoadEarlierButton(feed.hiddenCount, onLoadMore = { windowLimit.intValue += ChatFeedRules.PAGE_STEP })
                                    }
                                }
                                itemsIndexed(rows, key = { _, row -> row.key }, contentType = { _, row -> row::class }) { index, row ->
                                    // The answer a turn ends on; one still being worked on may yet go on to a step.
                                    val ends = rows.getOrNull(index + 1) !is AssistantEntry.Steps && !(index == rows.lastIndex && state.runningHere)
                                    AssistantEntryRow(
                                        row,
                                        copyable = ends,
                                        streaming = index == rows.lastIndex && state.runningHere,
                                        onOpen = { onOpen(row.key, null) },
                                        onHold = { onHold(row.key) },
                                    )
                                }
                                // The free limit is said on the message field ([AssistantDock]); here is only the way to try again.
                                if (FreeLimit.reached(state.failure)) {
                                    item(key = "failure") {
                                        if (!state.running && state.messages.lastOrNull() is AssistantMessage.User) {
                                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                                IcodeButton("Try Again", { gateway.dispatch(ICodeIntent.RetryAssistantMessage) }, tone = ButtonTone.Quiet, mini = true)
                                            }
                                        }
                                    }
                                } else state.failure?.let { failure ->
                                    item(key = "failure") {
                                        val rateLimited = failure.contains("limiting requests", ignoreCase = true) || failure.contains("rate limit", ignoreCase = true)
                                        val tone = if (rateLimited) IcodeTone.Warning else IcodeTone.Error
                                        val title = if (rateLimited) "Rate limited — retried" else "The assistant stopped"
                                        val icon = Icons.Outlined.ErrorOutline
                                        NoticeCard(tone, Modifier.fillMaxWidth(), title = title, icon = icon) {
                                            Text(failure, style = IcodeType.Caption.scaledBy(LocalCodeTextScale.current))
                                            if (!state.running && state.messages.lastOrNull() is AssistantMessage.User) {
                                                SecondaryButton("Try Again", { gateway.dispatch(ICodeIntent.RetryAssistantMessage) })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        JumpToLatestButton(
                            visible = !following.value,
                            contentDescription = "Jump to the latest",
                            onClick = toNewest,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(IcodeSpacing.Space3),
                        )
                    }
                    TurnLine(state, beside = if (pear.onField) IcodeSizes.Bubble else IcodeSpacing.None)
                }
                // Down by the gap above what is under it: it stands on that.
                if (pear.onField) {
                    ChatPearFace(
                        pear, rows, IcodeSizes.Bubble, onOpen, toNewest,
                        Modifier.align(Alignment.BottomEnd).padding(end = IcodeSpacing.Gutter).offset(y = IcodeSpacing.Space2).floor(),
                    )
                }
            }
        }
        if (state.runningHere) AssistantAsking(state, rows, onOpen)
        val agents = LocalICodeSnapshot.current.codingAgents
        AgentRunningCommandsBar(agents, state.session, Modifier.padding(horizontal = IcodeSpacing.Space3, vertical = IcodeSpacing.Space1))
        AgentPendingActionCards(agents.pendingActions, Modifier.padding(horizontal = IcodeSpacing.Space3, vertical = IcodeSpacing.Space1), state.session)
    }
}

/** What the turn in hand does, in its own words, in this chat or in another; they leave [beside] free at their end. */
@Composable
private fun TurnLine(state: AssistantState, beside: Dp = IcodeSpacing.None) {
    val turn = state.turn ?: return
    Column(
        Modifier.fillMaxWidth().padding(horizontal = IcodeSpacing.Gutter, vertical = IcodeSpacing.Space1),
        verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
    ) {
        if (state.runningHere) IndeterminateProgressTrack(Modifier.fillMaxWidth())
        Text(
            when {
                state.runningHere -> turn.step
                turn.workspace == state.workspace -> "In another chat: ${turn.step}"
                else -> "In ${turn.workspaceName}: ${turn.step}"
            },
            Modifier.padding(end = beside),
            style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * To the end, smoothly: a glide when the last item is in view, a jump from further up, where a glide
 * would draw everything between.
 */
private suspend fun LazyListState.glideToEnd() {
    val last = layoutInfo.visibleItemsInfo.lastOrNull()
    if (last == null || last.index != layoutInfo.totalItemsCount - 1) return scrollToEnd()
    val below = ChatFeedRules.pixelsBelowViewport(
        totalItems = layoutInfo.totalItemsCount,
        lastVisibleIndex = last.index,
        lastVisibleBottom = last.offset + last.size,
        viewportBottom = layoutInfo.viewportEndOffset,
        afterContentPadding = layoutInfo.afterContentPadding,
        canScrollForward = canScrollForward,
    )
    if (below > 0) animateScrollBy(below.toFloat())
}
