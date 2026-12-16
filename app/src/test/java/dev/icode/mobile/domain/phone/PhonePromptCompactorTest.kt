package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantToolKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhonePromptCompactorTest {
    private fun fakeScreen(id: Int): String = buildString {
        appendLine("Tapped")
        appendLine()
        appendLine("Screen $id · Chrome: Form (com.android.chrome)")
        repeat(25) { idx ->
            appendLine("[${idx + 1}] button \"Item $idx on screen $id\" · tap")
        }
    }.trimEnd()

    @Test fun `keeps newest two screens verbatim and compacts older phone screens`() {
        val messages = buildList {
            add(AssistantMessage.User("Fill the form"))
            for (i in 1..6) {
                add(AssistantMessage.Reply("", listOf(AssistantCall("c$i", "phone_tap", "{}", "Tap", AssistantToolKind.Change))))
                add(AssistantMessage.Results(listOf(AssistantResult("c$i", "phone_tap", fakeScreen(i), failed = false))))
            }
            // Non-phone tool result must stay untouched even if old.
            add(AssistantMessage.Results(listOf(AssistantResult("f1", "read_file", "Screen 99 · fake file\n[1] text", failed = false))))
        }

        val compacted = PhonePromptCompactor.compactHistory(messages, keepRecent = 2)
        val phoneOutputs = compacted.filterIsInstance<AssistantMessage.Results>()
            .flatMap { it.results }
            .filter { it.tool == "phone_tap" }
            .map { it.output }

        assertEquals(6, phoneOutputs.size)
        // Screens 1..4 compacted to header + count, keeping "Tapped" prefix.
        for (idx in 0..3) {
            assertTrue("Expected compacted prefix for screen ${idx + 1}", phoneOutputs[idx].startsWith("Tapped\n\nScreen ${idx + 1} · Chrome: Form (com.android.chrome) (25 elements — older screen omitted)"))
            assertFalse("Stale element list should be stripped", phoneOutputs[idx].contains("[1] button"))
        }
        // Screens 5 and 6 remain verbatim.
        assertEquals(fakeScreen(5), phoneOutputs[4])
        assertEquals(fakeScreen(6), phoneOutputs[5])

        // Non-phone tool untouched.
        val nonPhone = compacted.filterIsInstance<AssistantMessage.Results>().last().results.single()
        assertTrue(nonPhone.output.contains("[1] text"))

        // Verify major context reduction.
        val rawChars = messages.filterIsInstance<AssistantMessage.Results>().sumOf { r -> r.results.sumOf { it.output.length } }
        val compactedChars = compacted.filterIsInstance<AssistantMessage.Results>().sumOf { r -> r.results.sumOf { it.output.length } }
        assertTrue("Expected >= 50% reduction: raw=$rawChars compacted=$compactedChars", compactedChars * 2 < rawChars)
    }

    @Test fun `batch report format includes trace and early stop reason`() {
        val report = PhoneBatchReport(
            completed = 2,
            total = 4,
            steps = listOf("[1] Name: ok", "[2] Email: ok"),
            stoppedReason = "after step 2: unexpected modal dialog appeared",
        )
        assertTrue(report.aborted)
        val text = report.format()
        assertTrue(text.contains("Completed 2/4 steps (stopped early: after step 2: unexpected modal dialog appeared)"))
        assertTrue(text.contains("- [1] Name: ok"))
        assertTrue(text.contains("- [2] Email: ok"))
    }
}
