package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantRetryPolicyTest {
    @Test fun `every kind of retry says what failed and when it tries again`() {
        assertEquals("Rate limited — retrying in 30s (1/5)…", AssistantRetryPolicy.stepText(AssistantRetryKind.RateLimited, 1, 30))
        assertEquals("Connection lost — retrying in 30s (2/5)…", AssistantRetryPolicy.stepText(AssistantRetryKind.Connection, 2, 30))
        assertEquals("Server error — retrying in 7s (1/5)…", AssistantRetryPolicy.stepText(AssistantRetryKind.Server, 1, 7))
        assertEquals("Server overloaded — retrying in 6s (3/10)…", AssistantRetryPolicy.stepText(AssistantRetryKind.Overloaded, 3, 6))
    }

    @Test fun `a countdown says whole seconds, and never none while it waits`() {
        assertEquals(listOf(30L, 2L, 1L, 0L), listOf(30_000L, 1_001L, 1L, 0L).map(AssistantRetryPolicy::seconds))
        assertEquals("Connection lost — retrying in 1s (1/5)…", AssistantRetryPolicy.stepText(AssistantRetryKind.Connection, 1, 0))
    }

    @Test fun `an agent's own new try is said in the same words, with its own numbers`() {
        assertEquals("Server overloaded — retrying in 2s (1/3)…", AssistantRetryPolicy.stepText(AssistantRetryPolicy.kindOf(529, "overloaded"), 1, 2, cap = 3))
        assertEquals("Rate limited — retrying in 9s (4)…", AssistantRetryPolicy.stepText(AssistantRetryPolicy.kindOf(null, "RATE-LIMITED"), 4, 9, cap = null))
        assertEquals(AssistantRetryKind.RateLimited, AssistantRetryPolicy.kindOf(429, null))
        assertEquals(AssistantRetryKind.Server, AssistantRetryPolicy.kindOf(500, "server_error"))
        assertEquals("no answer at all", AssistantRetryKind.Connection, AssistantRetryPolicy.kindOf(null, "unknown"))
    }

    @Test fun `a server error waits as an overloaded one does, and retries as often as the rest`() {
        val delay = AssistantRetryPolicy.delayMillis(AssistantRetryKind.Server, 1, null)
        assertTrue("$delay", delay in 5_000L..10_000L)
        assertEquals(5, AssistantRetryPolicy.maxRetries(AssistantRetryKind.Server))
    }
}
