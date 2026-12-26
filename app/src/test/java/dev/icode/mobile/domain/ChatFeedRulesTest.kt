package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatFeedRulesTest {
    private val turn = AssistantTurn(workspace = "w", workspaceName = "w", session = "s", step = "Thinking…")
    private fun chat(messages: List<AssistantMessage>, running: Boolean = true) = AssistantState(
        opened = true, workspace = "w", session = "s", messages = messages,
        turn = if (running) turn else null,
    )

    private val asked = listOf<AssistantMessage>(AssistantMessage.User("hi"))

    @Test fun `the reply being written is the feed's last rows, after what was recorded`() {
        val rows = ChatFeedRules.rows(chat(asked), AssistantLive("Thinking it over.", "Hel"), ChatRowCache())
        assertEquals(listOf("m0", AssistantRules.LIVE_REASONING, AssistantRules.LIVE_ANSWER), rows.map { it.key })
        assertEquals(AssistantEntry.Answer(AssistantRules.LIVE_ANSWER, "Hel"), rows.last())
    }

    @Test fun `a feed with no live text has none of its rows, and a finished turn shows none`() {
        val cache = ChatRowCache()
        assertEquals(listOf("m0"), ChatFeedRules.rows(chat(asked), AssistantLive("", ""), cache).map { it.key })
        assertEquals(listOf("m0"), ChatFeedRules.rows(chat(asked, running = false), AssistantLive("", "late"), cache).map { it.key })
    }

    @Test fun `tokens do not rebuild the finished rows`() {
        val cache = ChatRowCache()
        val state = chat(asked)
        val first = cache.completedRows(state)
        // Same messages, the reply growing: the very same finished rows come back.
        assertSame(first, cache.completedRows(state.copy(turn = turn.copy(step = "Reading"))))
        assertSame(first, cache.completedRows(state))
        // A recorded message is a new list: rows are made again.
        val next = state.copy(messages = asked + AssistantMessage.Reply("hello"))
        assertEquals(listOf("m0", "m1"), cache.completedRows(next).map { it.key })
    }

    @Test fun `only the chats read last stay cached`() {
        val cache = ChatRowCache(maxChats = 2)
        val a = chat(asked).copy(session = "a")
        val b = chat(asked).copy(session = "b")
        val c = chat(asked).copy(session = "c")
        val rowsA = cache.completedRows(a)
        cache.completedRows(b)
        cache.completedRows(c)
        assertFalse(rowsA === cache.completedRows(a))
    }

    @Test fun `a long chat shows its newest rows and says how many it hides`() {
        val all = (0 until 100).map { AssistantEntry.Answer("m$it", "text $it") }
        val window = ChatFeedRules.window(all, 60)
        assertEquals(60, window.rows.size)
        assertEquals("m40", window.rows.first().key)
        assertEquals("m99", window.rows.last().key)
        assertEquals(40, window.hiddenCount)
        assertTrue(window.hasOlder)
        assertEquals(0, ChatFeedRules.window(all, 100).hiddenCount)
        assertFalse(ChatFeedRules.window(all.take(5), 60).hasOlder)
    }

    @Test fun `live text belongs to its own chat only`() {
        val live = AssistantLive("", "x")
        val state = AssistantLiveState("w", "s", live)
        assertEquals(live, state.forChat("w", "s"))
        assertNull(state.forChat("w", "other"))
        assertNull(state.forChat(null, "s"))
        assertEquals(1, state.length)
    }

    @Test fun `nextFollowingState ignores programmatic scrolls and tracks user drags`() {
        // Programmatic scroll while new content sits below must never disable following.
        assertTrue(ChatFeedRules.nextFollowingState(following = true, userScrolling = false, inProgress = true, canScrollToEnd = true))
        // New content arriving at rest keeps following enabled.
        assertTrue(ChatFeedRules.nextFollowingState(following = true, userScrolling = false, inProgress = false, canScrollToEnd = true))
        // User dragging or flinging away from the end pauses following.
        assertFalse(ChatFeedRules.nextFollowingState(following = true, userScrolling = true, inProgress = true, canScrollToEnd = true))
        // User dragging back to the very end resumes following.
        assertTrue(ChatFeedRules.nextFollowingState(following = false, userScrolling = true, inProgress = true, canScrollToEnd = false))
        // Resting mid-list stays paused; resting at the end resumes following.
        assertFalse(ChatFeedRules.nextFollowingState(following = false, userScrolling = false, inProgress = false, canScrollToEnd = true))
        assertTrue(ChatFeedRules.nextFollowingState(following = false, userScrolling = false, inProgress = false, canScrollToEnd = false))
    }

    @Test fun `pixelsBelowViewport handles empty, unmeasured, partial, and padding-only slack`() {
        assertEquals(0, ChatFeedRules.pixelsBelowViewport(0, null, 0, 1000, 48, canScrollForward = true))
        assertEquals(0, ChatFeedRules.pixelsBelowViewport(5, 4, 952, 1000, 48, canScrollForward = false))
        assertEquals(Int.MAX_VALUE, ChatFeedRules.pixelsBelowViewport(5, null, 0, 1000, 48, canScrollForward = true))
        assertEquals(Int.MAX_VALUE, ChatFeedRules.pixelsBelowViewport(5, 3, 950, 1000, 48, canScrollForward = true))
        assertEquals(120, ChatFeedRules.pixelsBelowViewport(5, 4, 1072, 1000, 48, canScrollForward = true))
        assertEquals(48, ChatFeedRules.pixelsBelowViewport(5, 4, 940, 1000, 48, canScrollForward = true))
    }
}
