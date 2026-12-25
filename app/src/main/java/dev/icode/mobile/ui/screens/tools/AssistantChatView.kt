package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.IndeterminateProgressTrack
import dev.icode.mobile.designsystem.JumpToLatestButton
import dev.icode.mobile.designsystem.LocalCodeTextScale
import dev.icode.mobile.designsystem.NoticeCard
import dev.icode.mobile.designsystem.PinchToScaleText
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.designsystem.scaledBy
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ChatFeedRules
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ZoomSurface
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.ui.LocalWorkspacePreferencesRepository
import dev.icode.mobile.ui.chat.FollowTail
import dev.icode.mobile.ui.chat.LoadEarlierButton
import dev.icode.mobile.ui.chat.rememberChatFeed
import kotlinx.coroutines.launch

/**
 * The chat: what was said and done — its feed, each run of steps one row — pinched larger or smaller with
 * two fingers as the editor is; then what the turn is doing and what it waits on ([AssistantAsking]). A row with
 * more behind it [onOpen]s it in a sheet, at a step for the question's details; a long press on one
 * that offers actions [onHold]s it, for its actions' sheet. A chat with nothing
 * in it yet is the home screen's: the logo, and what to ask.
 *
 * The feed is derived off the main thread and windowed to its newest rows ([rememberChatFeed]); the
 * reply being written comes from the gateway's own stream, so a streamed token redraws this list
 * alone, once per frame at most — never the screen around it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssistantChatView(
    state: AssistantState,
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
            AssistantWelcome(state, Modifier.weight(1f), onSuggestion)
        } else {
            val failureItems = if (state.failure != null) 1 else 0
            val olderItem = if (feed.hasOlder) 1 else 0
            // Each chat opens laid out at its end: never scrolled down through all it holds, drawing
            // every reply on the way, as it was. Left for another tool and come back to, it is where it
            // was read to (docs/design-and-navigation.md): its place, and whether it follows, are kept.
            val list = rememberSaveable(state.workspace, state.session, saver = LazyListState.Saver) {
                LazyListState((rows.size + failureItems + olderItem - 1).coerceAtLeast(0))
            }
            // At the end, the list follows what comes; scrolled up to read, it stays, and ↓ brings it back.
            // The list's own glide to the end is not the user scrolling away from it.
            var gliding by remember(list) { mutableStateOf(false) }
            LaunchedEffect(list) {
                snapshotFlow { list.isScrollInProgress to list.canScrollForward }.collect { (moving, more) ->
                    when {
                        gliding -> Unit
                        moving -> following.value = !more
                        // At rest at the end: whatever brought it there, what comes next is followed.
                        !more -> following.value = true
                    }
                }
            }
            // While the turn works, the end stays in view as rows and the reply grow: one request per
            // new layout, to a zero-height tail row, so a long last row shows its end too.
            FollowTail(
                listState = list,
                rows = rows,
                extraTailItems = failureItems + olderItem + 1,
                working = state.runningHere,
                shouldAutoScroll = { following.value },
                isUserDragging = { list.isScrollInProgress && !gliding },
            )
            // What the user just sent is shown, wherever they were, and what answers it followed — once:
            // coming back to the chat is not sending it again.
            val sent = rows.lastOrNull { it is AssistantEntry.Said }?.key
            var shownSent by rememberSaveable(state.workspace, state.session) { mutableStateOf(sent) }
            LaunchedEffect(list, sent) {
                if (sent == shownSent) return@LaunchedEffect
                shownSent = sent
                following.value = true
                list.scrollToEnd()
            }
            // The keyboard's arrival shrinks the viewport; scroll to the end once, on each time it
            // appears, so the latest stays visible. Its insets animate — only the on-going state
            // is watched, or the list would be re-jumped to the end at every frame of the rise.
            val isImeVisible = WindowInsets.isImeVisible
            LaunchedEffect(isImeVisible) {
                if (isImeVisible && following.value) list.scrollToEnd()
            }
            val scope = rememberCoroutineScope()
            val chatZoom = LocalWorkspacePreferences.current.zoom.chat
            val prefsRepo = LocalWorkspacePreferencesRepository.current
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
                        contentPadding = PaddingValues(IcodeSpacing.Gutter),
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
                        state.failure?.let { failure ->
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
                        // Zero height, only while the turn works: the end FollowTail scrolls to, so a long last row shows its end.
                        if (state.runningHere) item(key = "tail") { Spacer(Modifier.height(IcodeSpacing.None)) }
                    }
                }
                JumpToLatestButton(
                    visible = !following.value,
                    contentDescription = "Jump to the latest",
                    onClick = {
                        following.value = true
                        scope.launch {
                            gliding = true
                            try {
                                list.glideToEnd()
                            } finally {
                                gliding = false
                            }
                        }
                    },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(IcodeSpacing.Space3),
                )
            }
        }
        state.turn?.let { turn ->
            Column(
                Modifier.fillMaxWidth().padding(horizontal = IcodeSpacing.Gutter, vertical = IcodeSpacing.Space1),
                verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
            ) {
                if (state.runningHere) IndeterminateProgressTrack(Modifier.fillMaxWidth())
                Text(
                    if (state.runningHere) turn.step else "Working in another chat of ${turn.workspaceName}: ${turn.step}",
                    style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary),
                    maxLines = 1,
                )
            }
        }
        if (state.runningHere) AssistantAsking(state, rows, onOpen)
    }
}

/**
 * To the end, smoothly: a glide when the last item is in view, a jump from further up, where a glide
 * would draw everything between.
 */
private suspend fun LazyListState.glideToEnd() {
    val last = layoutInfo.visibleItemsInfo.lastOrNull()
    if (last == null || last.index != layoutInfo.totalItemsCount - 1) return scrollToEnd()
    val below = last.offset + last.size - (layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding)
    if (below > 0) animateScrollBy(below.toFloat())
}

/** To the end of the last item: a long one shows its end, not its start. Each step measures the list anew. */
private suspend fun LazyListState.scrollToEnd() {
    val count = layoutInfo.totalItemsCount
    if (count == 0) return
    scrollToItem(count - 1)
    val last = layoutInfo.visibleItemsInfo.lastOrNull() ?: return
    val below = last.offset + last.size - (layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding)
    if (below > 0) scrollBy(below.toFloat())
}
