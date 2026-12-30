package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswererSearchRulesTest {
    private val anthropic = AssistantProvider(
        id = "anth",
        kind = AssistantProviderKind.Anthropic,
        name = "Anthropic",
        baseUrl = null,
        hasKey = true,
        models = listOf(
            AssistantModel("claude-sonnet-4", contextWindow = 200_000, reasons = true, images = true),
        ),
    )
    private val assistant = AssistantState(
        settings = AssistantSettings(
            providers = listOf(anthropic),
            choice = AssistantChoice("anth", "claude-sonnet-4"),
        ),
    )
    private val agents = CodingAgentsState(
        statuses = mapOf(
            CodingAgentKind.OpenCode to CodingAgentStatus(CodingAgentKind.OpenCode, installed = true, providerCount = 1),
            CodingAgentKind.Codex to CodingAgentStatus(CodingAgentKind.Codex, installed = true, signedIn = false, providerCount = 0),
            CodingAgentKind.Claude to CodingAgentStatus(CodingAgentKind.Claude, installed = false),
        ),
        activeAgent = CodingAgentKind.OpenCode,
        models = mapOf(
            CodingAgentKind.OpenCode to listOf(
                AgentModelOption("opencode/deepseek-v4.1-flash-free", "DeepSeek V4.1 Flash Free", provider = "OpenCode", reasoning = true, contextWindow = 200_000),
                AgentModelOption("icode-apmix/hy4.1-flash-free", "hy4.1-flash-free", provider = "APMIX", contextWindow = 1_000_000),
            ),
            CodingAgentKind.Codex to listOf(
                AgentModelOption("gpt-6-luna", "GPT-6-Luna", provider = "Codex"),
            ),
            CodingAgentKind.Claude to listOf(
                AgentModelOption("claude-hidden", "Hidden Uninstalled Model"),
            ),
        ),
        selectedModel = mapOf(CodingAgentKind.OpenCode to "opencode/deepseek-v4.1-flash-free"),
    )

    @Test fun `installedAgents excludes uninstalled agents and items ignores their models`() {
        assertEquals(listOf(CodingAgentKind.OpenCode, CodingAgentKind.Codex), AnswererSearchRules.installedAgents(agents))
        val all = AnswererSearchRules.items(assistant, agents, AnswererFilter.All, "")
        assertFalse(all.any { it.modelId == "claude-hidden" })
        assertEquals(4, all.size)
        assertEquals("opencode/deepseek-v4.1-flash-free", all.first().modelId)
        assertTrue(all.first().selected)
    }

    @Test fun `cross-source token search matches model, provider, and agent name`() {
        val byAgent = AnswererSearchRules.items(assistant, agents, AnswererFilter.All, "codex luna")
        assertEquals(listOf("gpt-6-luna"), byAgent.map { it.modelId })
        assertTrue(byAgent.single().needsAuth)
        assertTrue("Sign in to use" in byAgent.single().subtitle)

        val byProvider = AnswererSearchRules.items(assistant, agents, AnswererFilter.All, "apmix flash")
        assertEquals(listOf("icode-apmix/hy4.1-flash-free"), byProvider.map { it.modelId })
        assertTrue("1M" in byProvider.single().subtitle)

        val builtInOnly = AnswererSearchRules.items(assistant, agents, AnswererFilter.BuiltIn, "")
        assertEquals(listOf("claude-sonnet-4"), builtInOnly.map { it.modelId })
    }

    @Test fun `for commit messages the list marks their model, not the chat's, and says images in one word`() {
        fun marked(state: AssistantState) = AnswererSearchRules.items(state, agents, AnswererFilter.All, "", ModelPurpose.Commits).filter { it.selected }.map { it.title }
        assertEquals("nothing chosen: the first row has the tick", emptyList<String>(), marked(assistant))
        val row = AnswererSearchRules.sameAsChat(assistant, agents)!!
        assertTrue(row.selected)
        assertEquals("Now DeepSeek V4.1 Flash Free · OpenCode", row.subtitle)

        val own = assistant.copy(settings = assistant.settings.copy(commitChoice = AssistantChoice("anth", "claude-sonnet-4")))
        assertEquals(listOf("claude-sonnet-4"), marked(own))
        assertFalse(AnswererSearchRules.sameAsChat(own, agents)!!.selected)
        assertEquals("the chat's is as it was", listOf("DeepSeek V4.1 Flash Free"), AnswererSearchRules.items(own, agents, AnswererFilter.All, "").filter { it.selected }.map { it.title })
        val agent = assistant.copy(settings = assistant.settings.copy(commitChoice = AgentChoice(CodingAgentKind.OpenCode, "icode-apmix/hy4.1-flash-free")))
        assertEquals(listOf("hy4.1-flash-free"), marked(agent))
        // What a row chooses is what it shows.
        val items = AnswererSearchRules.items(assistant, agents, AnswererFilter.All, "")
        assertEquals(AssistantChoice("anth", "claude-sonnet-4"), items.first { it.source == AnswererFilter.BuiltIn }.choice)
        assertEquals(AgentChoice(CodingAgentKind.Codex, "gpt-6-luna"), items.first { it.needsAuth }.choice)
        assertEquals("iCode · Anthropic · 200K · Reasoning · Images", items.first { it.source == AnswererFilter.BuiltIn }.subtitle)
        assertNull("a chat without a model has no such row", AnswererSearchRules.sameAsChat(AssistantState(), CodingAgentsState()))
    }

    @Test fun `needsAuth is true only when signedIn is false and no synced providers exist`() {
        assertTrue(AnswererSearchRules.needsAuth(CodingAgentStatus(CodingAgentKind.Codex, installed = true, signedIn = false, providerCount = 0)))
        assertFalse(AnswererSearchRules.needsAuth(CodingAgentStatus(CodingAgentKind.Codex, installed = true, signedIn = false, providerCount = 2)))
        assertFalse(AnswererSearchRules.needsAuth(CodingAgentStatus(CodingAgentKind.Codex, installed = true, signedIn = true, providerCount = 0)))
        assertFalse(AnswererSearchRules.needsAuth(CodingAgentStatus(CodingAgentKind.OpenCode, installed = true, signedIn = null, providerCount = 0)))
    }

    @Test fun `formatVariantLabel and formatContextWindow cover common cases`() {
        assertEquals("High", AnswererSearchRules.formatVariantLabel("high"))
        assertEquals("Very high", AnswererSearchRules.formatVariantLabel("very_high"))
        assertEquals("Extra high", AnswererSearchRules.formatVariantLabel("extra-high"))
        assertNull(AnswererSearchRules.formatContextWindow(null))
        assertNull(AnswererSearchRules.formatContextWindow(500L))
        assertEquals("200K", AnswererSearchRules.formatContextWindow(200_000L))
        assertEquals("1M", AnswererSearchRules.formatContextWindow(1_000_000L))
        assertEquals("1.5M", AnswererSearchRules.formatContextWindow(1_500_000L))
    }

    @Test fun `nextVariant and nextEffort cycle from Auto through levels and wrap back`() {
        val variants = listOf("low", "medium", "high")
        assertEquals("low", AnswererSearchRules.nextVariant(variants, null))
        assertEquals("low", AnswererSearchRules.nextVariant(variants, ""))
        assertEquals("low", AnswererSearchRules.nextVariant(variants, "unknown"))
        assertEquals("medium", AnswererSearchRules.nextVariant(variants, "LOW"))
        assertEquals("high", AnswererSearchRules.nextVariant(variants, "medium"))
        assertEquals("", AnswererSearchRules.nextVariant(variants, "high"))
        assertEquals("", AnswererSearchRules.nextVariant(emptyList(), "low"))

        val efforts = listOf(AssistantEffort.Low, AssistantEffort.Medium, AssistantEffort.High)
        assertEquals(AssistantEffort.Low, AnswererSearchRules.nextEffort(efforts, null))
        assertEquals(AssistantEffort.Medium, AnswererSearchRules.nextEffort(efforts, AssistantEffort.Low))
        assertEquals(AssistantEffort.High, AnswererSearchRules.nextEffort(efforts, AssistantEffort.Medium))
        assertNull(AnswererSearchRules.nextEffort(efforts, AssistantEffort.High))
        assertEquals(AssistantEffort.Low, AnswererSearchRules.nextEffort(efforts, AssistantEffort.Max))
        assertNull(AnswererSearchRules.nextEffort(emptyList(), AssistantEffort.Low))
    }
}
