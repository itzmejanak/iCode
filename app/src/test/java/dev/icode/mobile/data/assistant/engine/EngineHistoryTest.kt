package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.phone.PhonePromptCompactor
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

    private fun screen(id: Int, said: String = "Tapped", rows: Int = 30, after: String = "", tool: String = "phone_tap") =
        EngineToolResult("c$id", tool, "$said\n\nScreen $id · App (com.app)\n" + (1..rows).joinToString("\n") { "[$it] button \"Row $it\" · tap" } + after, failed = false)

    private fun after(vararg results: EngineToolResult) = listOf(EngineMessage.ToolResults(results.toList()))

    @Test fun `a screen that is the same is said, with all that stands around it`() {
        val said = EngineHistory.unrepeated(after(screen(12)), listOf(screen(13, said = "Waited 2s", after = "\n\nA picture of the screen goes with this result"))).single()
        assertEquals("Waited 2s\n\nThe screen is the same as screen 12.\n\nA picture of the screen goes with this result", said.output)
        assertEquals("one more, in the same reply", listOf(12, 12), EngineHistory.unrepeated(after(screen(12)), listOf(screen(13), screen(14))).map { Regex("same as screen (\\d+)").find(it.output)!!.groupValues[1].toInt() })
    }

    @Test fun `a screen that changed, one of another tool, and the first are sent whole`() {
        fun whole(messages: List<EngineMessage>, result: EngineToolResult) = assertEquals(result, EngineHistory.unrepeated(messages, listOf(result)).single())
        whole(emptyList(), screen(1))
        whole(after(screen(12)), screen(13, rows = 31))
        whole(after(screen(12), screen(13, rows = 31)), screen(14))
        whole(after(screen(12).copy(tool = "read_file")), screen(13))
        whole(after(screen(12)), screen(13).copy(tool = "read_file"))
        whole(after(screen(12)), screen(13).let { it.copy(output = it.output.replace("[3] button", "[43] button")) })
    }

    @Test fun `a screen that was shortened is no screen to point at`() {
        val turn = after(screen(12)) + after(screen(13, rows = 31)) + after(screen(14, rows = 32))
        val light = EngineHistory.lightened(turn, spare = 0)
        assertTrue(PhonePromptCompactor.compactOutput(screen(12).output) in (light.first() as EngineMessage.ToolResults).results.single().output)
        assertEquals(screen(15), EngineHistory.unrepeated(light, listOf(screen(15))).single())
        assertEquals(screen(15), EngineHistory.unrepeated(after(light.filterIsInstance<EngineMessage.ToolResults>().first().results.single()), listOf(screen(15))).single())
    }

    @Test fun `the screen a line points at stays whole, however often it is said`() {
        var chat: List<EngineMessage> = after(screen(11, rows = 3)) + after(screen(12))
        for (id in 13..20) chat = EngineHistory.lightened(chat + EngineMessage.ToolResults(EngineHistory.unrepeated(chat, listOf(screen(id)))), spare = 0)
        val outputs = chat.filterIsInstance<EngineMessage.ToolResults>().map { it.results.single().output }
        assertEquals(screen(12).output, outputs[1])
        assertTrue(outputs.drop(2).all { it == "Tapped\n\nThe screen is the same as screen 12." })
    }

    @Test fun `asked for once more, the screen is sent whole`() {
        val told = after(screen(12)) + EngineMessage.ToolResults(EngineHistory.unrepeated(after(screen(12)), listOf(screen(13, tool = "phone_screen"))))
        assertEquals(screen(14, tool = "phone_screen"), EngineHistory.unrepeated(told, listOf(screen(14, tool = "phone_screen"))).single())
        assertEquals("by its new name as well", screen(14, tool = "phone_see"), EngineHistory.unrepeated(told, listOf(screen(14, tool = "phone_see"))).single())
        assertTrue("an act goes on saying so", "same as screen 12" in EngineHistory.unrepeated(told, listOf(screen(14))).single().output)
    }
}
