package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for [ContextBudgetRules]: per-harness compaction thresholds, agent isolation, and runtime overrides. */
class ContextBudgetRulesTest {
    @Test fun `compaction thresholds match each harness formula`() {
        // OpenCode / LarpCode: usable = inputLimit ?: window; reserve = max(16k, 15% of usable)
        assertEquals(170_000L, ContextBudgetRules.compactThresholdTokens(200_000L, agent = CodingAgentKind.OpenCode))
        assertEquals(108_800L, ContextBudgetRules.compactThresholdTokens(200_000L, inputLimit = 128_000L, agent = CodingAgentKind.LarpCode))
        assertEquals(16_000L, ContextBudgetRules.compactThresholdTokens(32_000L, agent = CodingAgentKind.OpenCode))

        // Claude: min(85%, window - max(33k, min(maxOutput, window/3))), floored at 70%
        assertEquals(167_000L, ContextBudgetRules.compactThresholdTokens(200_000L, agent = CodingAgentKind.Claude))
        assertEquals(140_000L, ContextBudgetRules.compactThresholdTokens(200_000L, maxOutput = 64_000L, agent = CodingAgentKind.Claude))

        // Codex: 85%
        assertEquals(170_000L, ContextBudgetRules.compactThresholdTokens(200_000L, agent = CodingAgentKind.Codex))

        // DSH & Antigravity: 80%
        assertEquals(160_000L, ContextBudgetRules.compactThresholdTokens(200_000L, agent = CodingAgentKind.DeepSeekHarness))
        assertEquals(160_000L, ContextBudgetRules.compactThresholdTokens(200_000L, agent = CodingAgentKind.Antigravity))

        // Built-in iCode Assistant: policy share capped by (window - maxOutput) floored at window/2
        assertEquals(160_000L, ContextBudgetRules.compactThresholdTokens(200_000L, maxOutput = 16_000L, agent = null, policyShare = 0.80f))
        assertEquals(136_000L, ContextBudgetRules.compactThresholdTokens(200_000L, maxOutput = 64_000L, agent = null, policyShare = 0.80f))

        // Unknown / invalid window
        assertNull(ContextBudgetRules.compactThresholdTokens(null, agent = CodingAgentKind.OpenCode))
        assertNull(ContextBudgetRules.compactThresholdTokens(0L, agent = CodingAgentKind.Claude))
    }

    @Test fun `shouldAutoCompactNative respects maxOutput reserve`() {
        assertFalse(ContextBudgetRules.shouldAutoCompactNative(null, 200_000L))
        assertFalse(ContextBudgetRules.shouldAutoCompactNative(135_999L, 200_000L, maxOutput = 64_000L, policyShare = 0.80f))
        assertTrue(ContextBudgetRules.shouldAutoCompactNative(136_000L, 200_000L, maxOutput = 64_000L, policyShare = 0.80f))
    }

    @Test fun `meter isolates usage across agents and prefers runtime window and session total`() {
        val state = AssistantState(
            session = "s1",
            contextTokens = 76_400L,
            contextUsageAgent = CodingAgentKind.LarpCode.id,
        )
        val larpAgents = CodingAgentsState(
            activeAgent = CodingAgentKind.LarpCode,
            selectedModel = mapOf(CodingAgentKind.LarpCode to "m1"),
            models = mapOf(CodingAgentKind.LarpCode to listOf(AgentModelOption("m1", "M1", contextWindow = 200_000L, inputLimit = 180_000L))),
            sessionUsage = mapOf(
                ContextBudgetRules.usageKey(CodingAgentKind.LarpCode, "s1") to ContextUsageSnapshot(
                    contextTokens = 80_000L,
                    contextWindow = 256_000L,
                    sessionTotalTokens = 383_264L,
                ),
            ),
        )
        val larpMeter = ContextBudgetRules.meter(state, larpAgents, AgentPolicy())
        assertEquals(80_000L, larpMeter.contextTokens)
        assertEquals(256_000L, larpMeter.window)
        assertEquals("80k / 256k", larpMeter.label)
        assertEquals("31%", larpMeter.percentText)
        assertEquals("Compacts near 153k", larpMeter.thresholdLine)
        assertEquals("Session total: 383k", larpMeter.sessionTotalLabel)
        assertTrue(larpMeter.canCompact)

        // Switching to Codex must not leak LarpCode's persisted tokens or runtime snapshot.
        val codexAgents = larpAgents.copy(
            activeAgent = CodingAgentKind.Codex,
            selectedModel = mapOf(CodingAgentKind.Codex to "gpt"),
            models = mapOf(CodingAgentKind.Codex to listOf(AgentModelOption("gpt", "GPT", contextWindow = 200_000L))),
        )
        val codexMeter = ContextBudgetRules.meter(state, codexAgents, AgentPolicy())
        assertEquals(0L, codexMeter.contextTokens)
        assertEquals("0 / 200k", codexMeter.label)
        assertNull(codexMeter.sessionTotalLabel)

        // Antigravity disables manual Compact Chat.
        val agyMeter = ContextBudgetRules.meter(state, larpAgents.copy(activeAgent = CodingAgentKind.Antigravity), AgentPolicy())
        assertFalse(agyMeter.canCompact)
        assertEquals(0L, agyMeter.contextTokens)
    }

    @Test fun `sessionTotalLabel is omitted when not greater than contextTokens and withoutContext preserves limits`() {
        val merged = ContextUsageSnapshot(contextTokens = 10_000L, contextWindow = 200_000L, sessionTotalTokens = 10_000L)
            .merge(ContextUsageSnapshot(sessionTotalTokens = 5_000L))
        assertEquals(10_000L, merged.sessionTotalTokens)

        val cleared = merged.withoutContext()
        assertNull(cleared.contextTokens)
        assertEquals(200_000L, cleared.contextWindow)
        assertEquals(10_000L, cleared.sessionTotalTokens)

        val state = AssistantState(session = "s2")
        val agents = CodingAgentsState(
            activeAgent = CodingAgentKind.Codex,
            sessionUsage = mapOf(ContextBudgetRules.usageKey(CodingAgentKind.Codex, "s2") to merged),
        )
        assertNull(ContextBudgetRules.meter(state, agents, AgentPolicy()).sessionTotalLabel)
    }
}
