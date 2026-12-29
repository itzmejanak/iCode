package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.domain.AssistantEffort
import dev.icode.mobile.domain.AssistantModel
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantProviderKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderCatalogueTest {
    @Test fun `every built-in provider has unique models and only OpenAICompatible is empty`() {
        assertTrue(ProviderCatalogue.catalogue.getValue(AssistantProviderKind.OpenAICompatible).isEmpty())
        AssistantProviderKind.entries.filter { it != AssistantProviderKind.OpenAICompatible }.forEach { kind ->
            val models = ProviderCatalogue.catalogue.getValue(kind)
            assertTrue("$kind should not be empty", models.isNotEmpty())
            assertEquals("$kind duplicate ids", models.size, models.map { it.id }.toSet().size)
            assertTrue("$kind models must be marked known", models.all { it.known })
        }
    }

    @Test fun `Google, DeepSeek, and OpenAI Responses-only flags reflect real provider capabilities`() {
        assertTrue(ProviderCatalogue.catalogue.getValue(AssistantProviderKind.Google).all { it.images && it.documents })
        assertTrue(ProviderCatalogue.catalogue.getValue(AssistantProviderKind.DeepSeek).any { it.id == "deepseek-chat" })
        assertTrue(ProviderCatalogue.catalogue.getValue(AssistantProviderKind.DeepSeek).any { it.id == "deepseek-reasoner" && it.reasons })
        assertTrue(ProviderCatalogue.isResponsesOnly(AssistantProviderKind.OpenAI, "gpt-5.3-codex"))
        assertTrue(ProviderCatalogue.isResponsesOnly(AssistantProviderKind.OpenAI, "gpt-5.4-pro"))
        assertFalse(ProviderCatalogue.isResponsesOnly(AssistantProviderKind.OpenAI, "gpt-5"))
        assertFalse(ProviderCatalogue.isResponsesOnly(AssistantProviderKind.OpenAICompatible, "gpt-5.3-codex"))
    }

    @Test fun `effort ladders match each provider kind`() {
        val three = listOf(AssistantEffort.Low, AssistantEffort.Medium, AssistantEffort.High)
        assertEquals(listOf(AssistantEffort.Minimal, AssistantEffort.Low, AssistantEffort.Medium, AssistantEffort.High), ProviderCatalogue.efforts(AssistantProviderKind.OpenAI, "gpt-5", reasons = true))
        assertEquals(listOf(AssistantEffort.Low, AssistantEffort.Medium, AssistantEffort.High, AssistantEffort.Max), ProviderCatalogue.efforts(AssistantProviderKind.Anthropic, "claude-opus-5", reasons = true))
        assertEquals(three, ProviderCatalogue.efforts(AssistantProviderKind.Google, "gemini-2.5-pro", reasons = true))
        assertEquals(listOf(AssistantEffort.Low, AssistantEffort.High), ProviderCatalogue.efforts(AssistantProviderKind.Google, "gemini-3.5-flash", reasons = true))
        assertEquals(three, ProviderCatalogue.efforts(AssistantProviderKind.DeepSeek, "deepseek-reasoner", reasons = true))
        assertEquals(three, ProviderCatalogue.efforts(AssistantProviderKind.OpenRouter, "some/reasoner", reasons = true))
        assertEquals(listOf(AssistantEffort.On), ProviderCatalogue.efforts(AssistantProviderKind.Ollama, "qwen3:0.6b", reasons = true))
        assertTrue(ProviderCatalogue.efforts(AssistantProviderKind.DeepSeek, "deepseek-chat", reasons = false).isEmpty())
    }

    @Test fun `listed strips Google prefix, filters non-chat and tool-less Ollama models, and preserves server metadata`() {
        val gemini = ProviderCatalogue.catalogue.getValue(AssistantProviderKind.Google).first()
        assertEquals(gemini, ProviderCatalogue.listed(AssistantProviderKind.Google, ListedModel("models/${gemini.id}")))
        assertNull(ProviderCatalogue.listed(AssistantProviderKind.Ollama, ListedModel("nomic-embed-text", supportsTools = false)))
        assertNull(ProviderCatalogue.listed(AssistantProviderKind.OpenAI, ListedModel("text-embedding-3-large")))
        assertNull(ProviderCatalogue.listed(AssistantProviderKind.OpenAI, ListedModel("whisper-1")))
        assertEquals(
            AssistantModel("llava:13b", contextWindow = 32_768L, images = true),
            ProviderCatalogue.listed(AssistantProviderKind.Ollama, ListedModel("llava:13b", contextWindow = 32_768L, images = true, supportsTools = true)),
        )
        assertEquals(
            AssistantModel("custom-long", contextWindow = 131_072L),
            ProviderCatalogue.listed(AssistantProviderKind.OpenAICompatible, ListedModel("custom-long", contextWindow = 131_072L)),
        )
        val typed = ProviderCatalogue.model(AssistantProviderKind.OpenAICompatible, AssistantModelSpec("my-r1", 64_000, 8_000, images = true, reasoning = true))
        assertEquals(threeLevels(), typed.efforts)
        assertTrue(typed.images && typed.reasons && !typed.known)
    }

    @Test fun `Claude up to 4_5 thinks to a budget, and every newer one to an effort`() {
        listOf("claude-3-7-sonnet-20250219", "claude-opus-4-0", "claude-sonnet-4-20250514", "claude-opus-4-1", "claude-opus-4-5-20251101", "claude-haiku-4-5", "us.anthropic.claude-sonnet-4-5-20250929-v1:0").forEach {
            assertTrue(it, ProviderCatalogue.claudeTakesBudget(it))
        }
        listOf("claude-opus-4-6", "claude-sonnet-4-6", "claude-opus-4-8", "claude-opus-4-10", "claude-sonnet-5", "claude-opus-5-20260401", "claude-fable-5-2", "claude-haiku-5-5", "claude-mythos-preview").forEach {
            assertFalse(it, ProviderCatalogue.claudeTakesBudget(it))
        }
        assertTrue("another model behind Claude's API", ProviderCatalogue.claudeTakesBudget("glm-5"))
        assertEquals(128_000L, ProviderCatalogue.listed(AssistantProviderKind.Anthropic, ListedModel("claude-opus-9", maxOutput = 128_000L))?.maxOutput)
    }

    @Test fun `OpenRouter GPT-5 specs and Google thinking budget prefix match provider capabilities`() {
        val openRouter = ProviderCatalogue.catalogue.getValue(AssistantProviderKind.OpenRouter).associateBy { it.id }
        listOf("openai/gpt-5", "openai/gpt-5-mini", "openai/gpt-5-nano", "openai/gpt-5.2", "openai/gpt-5.2-pro").forEach { id ->
            val model = openRouter.getValue(id)
            assertTrue("$id reasons", model.reasons)
            assertTrue("$id images", model.images)
            assertTrue("$id documents", model.documents)
            assertEquals("$id maxOutput", 128_000L, model.maxOutput)
        }
        assertTrue(ProviderCatalogue.usesThinkingBudget("models/gemini-2.5-pro"))
    }

    private fun threeLevels() = listOf(AssistantEffort.Low, AssistantEffort.Medium, AssistantEffort.High)
}
