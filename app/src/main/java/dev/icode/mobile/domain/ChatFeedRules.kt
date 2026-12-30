package dev.icode.mobile.domain

/**
 * Cached, windowed chat-feed derivation for high-FPS streaming (Phase 1).
 *
 * Historical messages are derived and grouped into [AssistantEntry] rows once per distinct
 * message list (checked via referential equality first), cached for the 3 most recently viewed
 * chats, and combined in O(1) with the active streaming [AssistantLive] tail. Large chats are
 * sliced to a trailing [ChatFeedWindow] so opening a 500-message agent transcript stays instant.
 */
object ChatFeedRules {
    /** Number of newest feed rows shown initially before paging older history. */
    const val INITIAL_WINDOW = 60

    /** Additional rows revealed each time the user loads older history. */
    const val PAGE_STEP = 60

    /** Maximum number of chats whose parsed completed rows stay warm in memory. */
    const val MAX_CACHED_CHATS = 3

    /**
     * Builds the full feed rows for [state] + optional [live] tail, reusing cached historical rows
     * from [cache] whenever [state]'s committed messages and active prompt IDs are unchanged.
     */
    fun rows(
        state: AssistantState,
        live: AssistantLive? = state.turn?.live,
        cache: ChatRowCache = ChatRowCache.Shared,
    ): List<AssistantEntry> {
        val base = cache.completedRows(state)
        val activeLive = if (state.runningHere) live ?: state.turn?.live else null
        if (activeLive == null || (activeLive.reasoning.isBlank() && activeLive.text.isBlank())) {
            return base
        }
        val extra = (if (activeLive.reasoning.isNotBlank()) 1 else 0) + (if (activeLive.text.isNotBlank()) 1 else 0)
        return ArrayList<AssistantEntry>(base.size + extra).apply {
            addAll(base)
            if (activeLive.reasoning.isNotBlank()) {
                add(AssistantEntry.Reasoning(AssistantRules.LIVE_REASONING, activeLive.reasoning, live = true))
            }
            if (activeLive.text.isNotBlank()) {
                add(AssistantEntry.Answer(AssistantRules.LIVE_ANSWER, activeLive.text))
            }
        }
    }

    /** The newest step of [rows] that is the one [wanted]: its row's key, and its own. */
    fun step(rows: List<AssistantEntry>, wanted: (AssistantEntry.Step) -> Boolean): Pair<String, String>? =
        rows.asReversed().firstNotNullOfOrNull { row -> (row as? AssistantEntry.Steps)?.steps?.lastOrNull(wanted)?.let { row.key to it.key } }

    /** Slices [all] to its newest [limit] rows, reporting how many earlier rows stay hidden. */
    fun window(all: List<AssistantEntry>, limit: Int = INITIAL_WINDOW): ChatFeedWindow {
        val bounded = limit.coerceAtLeast(1)
        if (all.size <= bounded) {
            return ChatFeedWindow(rows = all, hiddenCount = 0, totalCount = all.size)
        }
        val start = all.size - bounded
        return ChatFeedWindow(
            rows = all.subList(start, all.size),
            hiddenCount = start,
            totalCount = all.size,
        )
    }

    /**
     * Resolves whether the chat should keep following the newest message.
     * Programmatic scrolls never pause following; only an active user drag/fling away from the end
     * turns it off, and resting at the end turns it back on.
     */
    fun nextFollowingState(
        following: Boolean,
        userScrolling: Boolean,
        inProgress: Boolean,
        canScrollToEnd: Boolean,
    ): Boolean = when {
        userScrolling -> !canScrollToEnd
        !inProgress && !canScrollToEnd -> true
        else -> following
    }

    /**
     * How many pixels remain below the visible viewport for a forward-laid-out chat list.
     * Returns `0` when already at the end, `Int.MAX_VALUE` when the last item is not yet measured,
     * and at least `afterContentPadding` (or `1`) when Compose still reports scrollable slack.
     */
    fun pixelsBelowViewport(
        totalItems: Int,
        lastVisibleIndex: Int?,
        lastVisibleBottom: Int,
        viewportBottom: Int,
        afterContentPadding: Int,
        canScrollForward: Boolean,
    ): Int {
        if (totalItems <= 0 || !canScrollForward) return 0
        if (lastVisibleIndex == null || lastVisibleIndex < totalItems - 1) return Int.MAX_VALUE
        val gap = lastVisibleBottom - (viewportBottom - afterContentPadding)
        return if (gap > 0) gap else afterContentPadding.coerceAtLeast(1)
    }
}

/** Trailing slice of feed rows rendered in a chat list, with [hiddenCount] older rows available on demand. */
data class ChatFeedWindow(
    val rows: List<AssistantEntry>,
    val hiddenCount: Int,
    val totalCount: Int,
) {
    val hasOlder: Boolean get() = hiddenCount > 0

    companion object {
        val Empty = ChatFeedWindow(emptyList(), 0, 0)
    }
}

/**
 * Bounded LRU cache of completed (non-streaming) grouped [AssistantEntry] rows per chat.
 *
 * Uses referential equality on [AssistantState.messages] as its fast path so 60 Hz token deltas
 * never scan or regroup historical messages.
 */
class ChatRowCache(private val maxChats: Int = ChatFeedRules.MAX_CACHED_CHATS) {
    private data class ChatKey(val workspace: String?, val session: String?)

    private class Slot(
        val messages: List<AssistantMessage>,
        val runningHere: Boolean,
        val approvalCallId: String?,
        val clarificationCallId: String?,
        val rows: List<AssistantEntry>,
        var usedAt: Long,
    )

    private val lock = Any()
    private val slots = HashMap<ChatKey, Slot>(maxChats + 1)
    private var clock = 0L

    fun completedRows(state: AssistantState): List<AssistantEntry> {
        val key = ChatKey(state.workspace, state.session)
        val approvalId = state.approval?.call?.id
        val clarificationId = state.clarification?.call?.id
        synchronized(lock) {
            val hit = slots[key]
            if (
                hit != null &&
                hit.messages === state.messages &&
                hit.runningHere == state.runningHere &&
                hit.approvalCallId == approvalId &&
                hit.clarificationCallId == clarificationId
            ) {
                hit.usedAt = ++clock
                return hit.rows
            }
        }
        val turn = state.turn
        val withoutLive = if (turn?.live == null) state else state.copy(turn = turn.copy(live = null))
        val built = AssistantStepRules.rows(AssistantRules.entries(withoutLive))
        synchronized(lock) {
            slots[key] = Slot(
                messages = state.messages,
                runningHere = state.runningHere,
                approvalCallId = approvalId,
                clarificationCallId = clarificationId,
                rows = built,
                usedAt = ++clock,
            )
            while (slots.size > maxChats) {
                val victim = slots.entries.filter { it.key != key }.minByOrNull { it.value.usedAt }?.key ?: break
                slots.remove(victim)
            }
        }
        return built
    }

    fun clear() = synchronized(lock) { slots.clear() }

    companion object {
        val Shared = ChatRowCache()
    }
}
