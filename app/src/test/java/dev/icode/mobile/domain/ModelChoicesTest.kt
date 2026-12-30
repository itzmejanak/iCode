package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelChoicesTest {
    private val anthropic = AssistantProvider("anth", AssistantProviderKind.Anthropic, "Anthropic", null, hasKey = true, models = listOf(AssistantModel("sonnet"), AssistantModel("haiku")))
    private val withProvider = AssistantSettings(listOf(anthropic), AssistantChoice("anth", "sonnet"))
    private val larp = CodingAgentKind.LarpCode
    private val withAgent = CodingAgentsState(
        checked = true,
        statuses = mapOf(larp to CodingAgentStatus(larp, installed = true)),
        activeAgent = larp,
        models = mapOf(larp to listOf(AgentModelOption("opencode/muse", "Muse Ember 1.1 Free"), AgentModelOption("opencode/big-pickle", "Big Pickle"))),
        selectedModel = mapOf(larp to "opencode/muse"),
    )

    @Test fun `the row says once which model writes, and whether that is the chat's`() {
        assertNull("nothing can write", ModelChoices.commitLabel(AssistantSettings(), CodingAgentsState()))
        assertEquals("only an agent", "Same as chat · Muse Ember 1.1 Free · LarpCode", ModelChoices.commitLabel(AssistantSettings(), withAgent))
        assertEquals("Same as chat · sonnet · iCode", ModelChoices.commitLabel(withProvider, CodingAgentsState()))
        assertEquals("haiku · iCode", ModelChoices.commitLabel(withProvider.copy(commitChoice = AssistantChoice("anth", "haiku")), withAgent))
        assertEquals("Big Pickle · LarpCode", ModelChoices.commitLabel(withProvider.copy(commitChoice = AgentChoice(larp, "opencode/big-pickle")), withAgent))
        assertEquals("an agent without a model is named once", "Same as chat · LarpCode", ModelChoices.commitLabel(AssistantSettings(), CodingAgentsState(activeAgent = larp)))
    }

    @Test fun `a model that is gone leaves the chat's to write, and the row says so`() {
        val gone = withProvider.copy(commitChoice = AssistantChoice("anth", "opus"))
        assertEquals("Same as chat · sonnet · iCode", ModelChoices.commitLabel(gone, CodingAgentsState()))
        val agents = withProvider.copy(commitChoice = AgentChoice(larp, "opencode/removed"))
        assertEquals("Same as chat · sonnet · iCode", ModelChoices.commitLabel(agents, withAgent.copy(activeAgent = null)))
        val uninstalled = withAgent.copy(activeAgent = null, statuses = emptyMap(), models = emptyMap())
        assertEquals("Same as chat · sonnet · iCode", ModelChoices.commitLabel(agents, uninstalled))
    }

    /** At iCode's start no agent counts as installed yet: a commit message must not go to another model for that. */
    @Test fun `an agent's model stays chosen until the agents were asked`() {
        val chosen = withProvider.copy(commitChoice = AgentChoice(larp, "opencode/big-pickle"))
        assertEquals("big-pickle · LarpCode", ModelChoices.commitLabel(chosen, CodingAgentsState()))
        assertEquals(ModelInUse.Agent(larp, "opencode/big-pickle", "big-pickle"), ModelChoices.commitWriter(chosen, CodingAgentsState()))
    }
}
