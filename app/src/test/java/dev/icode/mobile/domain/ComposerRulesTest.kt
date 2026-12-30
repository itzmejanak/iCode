package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who answers the next message, and what that message may carry, in every composer (#95). */
class ComposerRulesTest {
    private val image = listOf(AssistantAttachmentKind.Image)
    private val deepSeek = AssistantProvider("p", AssistantProviderKind.OpenAICompatible, "DeepSeek", null, hasKey = true, models = listOf(AssistantModel("deepseek-v4.1-flash")))
    private val blind = AssistantState(settings = AssistantSettings(listOf(deepSeek), AssistantChoice("p", "deepseek-v4.1-flash")))
    private val muse = AgentModelOption("opencode/muse-ember", "Muse Ember 1.1 Free", images = true)

    private fun agent(model: AgentModelOption? = muse) = CodingAgentsState(
        activeAgent = CodingAgentKind.OpenCode,
        models = mapOf(CodingAgentKind.OpenCode to listOfNotNull(model)),
        selectedModel = mapOf(CodingAgentKind.OpenCode to "opencode/muse-ember"),
    )

    @Test fun `a picture goes to an agent whose model reads it, whatever the built-in model does`() {
        assertNull(ComposerRules.problem(blind, agent(), image))
        assertTrue(ComposerRules.sendable(blind, agent(), "", image))
    }

    @Test fun `the warning names the model that will answer`() {
        assertEquals("deepseek-v4.1-flash does not read images — choose a model that does", ComposerRules.problem(blind, CodingAgentsState(), image))
        assertFalse(ComposerRules.sendable(blind, CodingAgentsState(), "look", image))
        val unseeing = agent(muse.copy(images = false))
        assertEquals("Muse Ember 1.1 Free does not read images — choose a model that does", ComposerRules.problem(blind, unseeing, image))
        assertFalse("a warning and a lit Send never go together", ComposerRules.sendable(blind, unseeing, "look", image))
    }

    @Test fun `a model that is not known yet is not warned about`() {
        assertNull(ComposerRules.problem(blind, agent(model = null), image))
        assertNull(ComposerRules.problem(AssistantState(), CodingAgentsState(), image))
    }

    @Test fun `a message can wait in line for an agent at work, not for the built-in assistant`() {
        val working = blind.copy(turn = AssistantTurn(null, "Home", "s", "Thinking…"))
        assertTrue(ComposerRules.sendable(working, agent(), "and then this", emptyList()))
        assertFalse(ComposerRules.sendable(working, CodingAgentsState(), "and then this", emptyList()))
        assertFalse("nothing to send", ComposerRules.sendable(blind, agent(), " ", emptyList()))
    }
}
