package dev.icode.mobile.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.AssistantLiveState
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ChatFeedRules
import dev.icode.mobile.domain.ChatFeedWindow
import dev.icode.mobile.domain.ChatRowCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Off-screen streaming pacing interval when the user scrolled up to read earlier messages. */
private const val OFF_SCREEN_PACE_MS = 250L

private data class FeedInput(
    val state: AssistantState,
    val liveState: AssistantLiveState,
    val windowLimit: Int,
)

/**
 * Derives and windows the active chat feed off the main thread ([Dispatchers.Default]), conflating
 * rapid token bursts, pacing off-screen updates at 250 ms while the user reads older messages, and
 * publishing via [referentialEqualityPolicy] so Compose never runs deep list equality checks.
 *
 * [liveState] and [windowLimit] are read inside the pipeline, never by the caller, so a streamed
 * token recomposes only the reader of the returned feed, once per conflated emission.
 */
@Composable
internal fun rememberChatFeed(
    state: AssistantState,
    liveState: State<AssistantLiveState>,
    windowLimit: State<Int>,
    nearEnd: () -> Boolean,
    cache: ChatRowCache = ChatRowCache.Shared,
): State<ChatFeedWindow> {
    val latestState by rememberUpdatedState(state)
    val isNearEnd by rememberUpdatedState(nearEnd)
    val output = remember(state.workspace, state.session) {
        val activeLive = liveState.value.forChat(state.workspace, state.session)
        mutableStateOf(
            ChatFeedRules.window(ChatFeedRules.rows(state, activeLive, cache), windowLimit.value),
            referentialEqualityPolicy(),
        )
    }
    LaunchedEffect(state.workspace, state.session, cache) {
        var lastEmitAt = 0L
        var lastMessages = latestState.messages
        var lastLimit = windowLimit.value
        snapshotFlow { FeedInput(latestState, liveState.value, windowLimit.value) }
            .conflate()
            .collect { input ->
                val structuralChange = input.state.messages !== lastMessages || input.windowLimit != lastLimit
                if (!structuralChange && !isNearEnd()) {
                    val elapsed = System.currentTimeMillis() - lastEmitAt
                    if (elapsed < OFF_SCREEN_PACE_MS) delay(OFF_SCREEN_PACE_MS - elapsed)
                }
                val next = withContext(Dispatchers.Default) {
                    val activeLive = input.liveState.forChat(input.state.workspace, input.state.session)
                    ChatFeedRules.window(ChatFeedRules.rows(input.state, activeLive, cache), input.windowLimit)
                }
                lastMessages = input.state.messages
                lastLimit = input.windowLimit
                lastEmitAt = System.currentTimeMillis()
                output.value = next
            }
    }
    return output
}

/**
 * Pins the end of a growing or newly laid-out chat whenever [shouldAutoScroll] is true and the user
 * is not actively scrolling. Stays active after a turn finishes so late committed rows, action bars,
 * and keyboard/viewport resizes still land cleanly at the bottom.
 */
@Composable
internal fun FollowTail(
    listState: LazyListState,
    shouldAutoScroll: () -> Boolean,
    isUserScrolling: () -> Boolean,
) {
    LaunchedEffect(listState) {
        snapshotFlow {
            if (!shouldAutoScroll() || isUserScrolling()) {
                0L
            } else {
                val info = listState.layoutInfo
                val last = info.visibleItemsInfo.lastOrNull()
                val below = ChatFeedRules.pixelsBelowViewport(
                    totalItems = info.totalItemsCount,
                    lastVisibleIndex = last?.index,
                    lastVisibleBottom = if (last != null) last.offset + last.size else 0,
                    viewportBottom = info.viewportEndOffset,
                    afterContentPadding = info.afterContentPadding,
                    canScrollForward = listState.canScrollForward,
                )
                if (below == 0) 0L else (info.totalItemsCount.toLong() shl 32) or (below.toLong() and 0xFFFF_FFFFL)
            }
        }.collect { packed ->
            if (packed != 0L && shouldAutoScroll() && !isUserScrolling()) {
                try {
                    listState.scrollToEnd()
                } catch (cancelled: CancellationException) {
                    if (!currentCoroutineContext().isActive) throw cancelled
                }
            }
        }
    }
}

/** Scrolls to the very bottom of the last item across up to [MAX_SCROLL_END_PASSES] layout passes. */
internal suspend fun LazyListState.scrollToEnd() {
    repeat(MAX_SCROLL_END_PASSES) {
        val count = layoutInfo.totalItemsCount
        if (count == 0 || !canScrollForward) return
        val last = layoutInfo.visibleItemsInfo.lastOrNull()
        if (last == null || last.index < count - 1) {
            scrollToItem(count - 1)
        } else {
            val below = ChatFeedRules.pixelsBelowViewport(
                totalItems = count,
                lastVisibleIndex = last.index,
                lastVisibleBottom = last.offset + last.size,
                viewportBottom = layoutInfo.viewportEndOffset,
                afterContentPadding = layoutInfo.afterContentPadding,
                canScrollForward = true,
            )
            if (below <= 0) return
            val consumed = scrollBy(below.toFloat())
            if (consumed <= 0f) return
        }
    }
}

private const val MAX_SCROLL_END_PASSES = 3

/** Compact pill at the top of a windowed chat revealing [hiddenCount] older rows on demand. */
@Composable
internal fun LoadEarlierButton(hiddenCount: Int, onLoadMore: () -> Unit, modifier: Modifier = Modifier) {
    val step = hiddenCount.coerceAtMost(ChatFeedRules.PAGE_STEP)
    val label = if (hiddenCount > step) {
        "Load $step earlier ($hiddenCount hidden)"
    } else {
        "Load $hiddenCount earlier"
    }
    Box(modifier.fillMaxWidth().padding(vertical = IcodeSpacing.Space1), contentAlignment = Alignment.Center) {
        Row(
            modifier = Modifier
                .clip(IcodeShapes.Small)
                .clickable(onClick = onLoadMore)
                .padding(horizontal = IcodeSpacing.Space3, vertical = IcodeSpacing.Space1),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
        ) {
            Icon(
                Icons.Outlined.ExpandLess,
                contentDescription = null,
                tint = IcodeColors.TextSecondary,
                modifier = Modifier.size(IcodeSizes.IconSm),
            )
            Text(label, style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary))
        }
    }
}
