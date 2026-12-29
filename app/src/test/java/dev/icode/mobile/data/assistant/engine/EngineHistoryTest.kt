package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.domain.AssistantProviderKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a turn's next step carries on from the ones before. */
class EngineHistoryTest {
    private fun step(n: Int, pictured: Boolean = false) = listOf(
        EngineMessage.Assistant("", calls = listOf(EngineToolCall("c$n", "phone_tap", "{}"))),
        EngineMessage.ToolResults(
            listOf(EngineToolResult("c$n", "phone_tap", "Tapped\n\nScreen $n · App (com.app)\n" + "[1] button \"Send\" · tap\n".repeat(40), failed = false)),
            EnginePart.Image(byteArrayOf(n.toByte()), "image/jpeg", "s.jpg").takeIf { pictured },
        ),
    )

    private fun outputs(messages: List<EngineMessage>) = messages.filterIsInstance<EngineMessage.ToolResults>().map { it.results.single().output }

    @Test fun `older screens are left as they were until they weigh as much as can be spared`() {
        val turn = (1..5).flatMap { step(it) }
        assertSame(turn, EngineHistory.lightened(turn, spare = 10_000))

        val light = EngineHistory.lightened(turn, spare = 500)
        assertEquals(listOf(true, true, true, false, false), outputs(light).map { "older screen omitted" in it })
        assertTrue("what was done stays", outputs(light).all { it.startsWith("Tapped") })
        assertTrue("reasoning no longer follows what it did", light.filterIsInstance<EngineMessage.Assistant>().all { it.outdated })
        assertSame("shortened once, nothing is left to shorten", light, EngineHistory.lightened(light, spare = 500))
    }

    @Test fun `older pictures weigh too, and the newest stays`() {
        val turn = step(1, pictured = true) + step(2, pictured = true) + step(3)
        assertSame(turn, EngineHistory.lightened(turn, spare = 10_000))
        val light = EngineHistory.lightened(turn, spare = 1_500).filterIsInstance<EngineMessage.ToolResults>()
        assertNull(light[0].screen)
        assertTrue(light[1].screen != null)
    }

    @Test fun `only providers known to reuse a chat's start carry older screens`() {
        assertEquals(24_000L, EngineHistory.spare(AssistantProviderKind.Anthropic, 1_000_000))
        assertEquals(16_000L, EngineHistory.spare(AssistantProviderKind.DeepSeek, 64_000))
        assertEquals(24_000L, EngineHistory.spare(AssistantProviderKind.OpenAI, null))
        listOf(AssistantProviderKind.Ollama, AssistantProviderKind.OpenAICompatible, AssistantProviderKind.OpenRouter).forEach { kind ->
            assertEquals("$kind", 0L, EngineHistory.spare(kind, 1_000_000))
        }
        val eachStep = EngineHistory.lightened(step(1, pictured = true) + step(2, pictured = true), spare = 0).filterIsInstance<EngineMessage.ToolResults>()
        assertNull(eachStep[0].screen)
        assertTrue(eachStep[1].screen != null)
    }

    @Test fun `a model that sees no pictures gets none, and is told once`() {
        val first = EngineHistory.withoutPictures(step(1) + step(2, pictured = true), "(No picture)")
        assertTrue(first.filterIsInstance<EngineMessage.ToolResults>().all { it.screen == null })
        assertEquals(listOf(false, true), outputs(first).map { it.endsWith("(No picture)") })
        assertFalse("nothing before the last message changed", first.filterIsInstance<EngineMessage.Assistant>().any { it.outdated })
        val later = EngineHistory.withoutPictures(step(1, pictured = true) + step(2, pictured = true), "(No picture)")
        assertTrue(later.filterIsInstance<EngineMessage.Assistant>().all { it.outdated })
    }
}
