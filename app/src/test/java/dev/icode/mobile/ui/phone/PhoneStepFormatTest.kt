package dev.icode.mobile.ui.phone

import dev.icode.mobile.domain.AssistantApproval
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantClarification
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantQuestion
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantStepStatus
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.phone.StepWords
import org.junit.Assert.assertEquals
import org.junit.Test

/** Human-readable formatting and filtering for floating assistant steps and labels. */
class PhoneStepFormatTest {
    @Test fun `plain words strip element indices and internal tool prefixes cleanly`() {
        assertEquals("Tap “YouTube”", StepWords.plain("Tap [20] “YouTube”"))
        assertEquals("Type “lofi beats” into “Search” and submit", StepWords.plain("Type “lofi beats” into [5] “Search” and submit"))
        assertEquals("Tap element", StepWords.plain("Tap [20]"))
        assertEquals("Type “hi” into field", StepWords.plain("Type “hi” into [5]"))
        assertEquals("open app", StepWords.plain("phone_open_app"))
        assertEquals("a command stays as it is written", "Run npm run my_task", StepWords.plain("Run npm run my_task"))
    }

    @Test fun `humanizeStepsSummary produces natural phrases for phone tools and filters phone_done`() {
        val steps = listOf(
            step("c1", "phone_open_app", "Open YouTube"),
            step("c2", "phone_tap", "Tap [12] “Search”"),
            step("c3", "phone_tap", "Tap [18] “First video”"),
            step("c4", "phone_done", "Finish on the phone"),
        )
        assertEquals("Opened an app, tapped 2 times", humanizeStepsSummary(steps))
        assertEquals("Opened an app or a page, worked on the phone 2 times", humanizeStepsSummary(listOf(step("o", "phone_open", "Open Calculator"), step("a", "phone_act", "Run 5 phone actions"), step("b", "phone_act", "Run 5 phone actions"))))
    }

    @Test fun `single visible step uses humanized step summary directly`() {
        val steps = listOf(
            step("c1", "phone_tap", "Tap [22] “Send”"),
            step("c2", "phone_done", "Finish on the phone"),
        )
        assertEquals("Tap “Send”", humanizeStepsSummary(steps))
    }

    @Test fun `visibleFloatingSteps hides phone_done and currently pending clarification or approval calls`() {
        val askCall = call("ask1", "ask_user", "Asked: Which app?")
        val appCall = call("app1", "phone_tap", "Tap [9] “Send”")
        val doneCall = call("done1", "phone_done", "Finish on the phone")
        val openCall = call("open1", "phone_open_app", "Open WhatsApp")
        val state = AssistantState(
            clarification = AssistantClarification(
                askCall,
                listOf(AssistantQuestion("App", "Which app?", listOf(AssistantQuestion.Option("WhatsApp", ""), AssistantQuestion.Option("Messages", "")), multiple = false)),
            ),
            approval = AssistantApproval(appCall, "Tap [9] “Send”"),
        )
        val visible = visibleFloatingSteps(
            listOf(
                AssistantEntry.Step("s1", openCall, AssistantStepStatus.Done),
                AssistantEntry.Step("s2", askCall, AssistantStepStatus.Asking),
                AssistantEntry.Step("s3", appCall, AssistantStepStatus.Asking),
                AssistantEntry.Step("s4", doneCall, AssistantStepStatus.Done),
            ),
            state,
        )
        assertEquals(listOf("s1"), visible.map { it.key })
    }

    @Test fun `floatingVisibleEntries drops reasoning and compaction while keeping chronological order for bottom-anchored reversal`() {
        val rows = listOf(
            AssistantEntry.Said("m0", "First question"),
            AssistantEntry.Reasoning("m1r", "Thinking"),
            AssistantEntry.Steps("m1c0", listOf(step("c1", "phone_screen", "Read the screen"), step("c2", "phone_done", "Finish on the phone"))),
            AssistantEntry.Answer("m1", "First answer"),
            AssistantEntry.Compacted("m2", "Summary"),
            AssistantEntry.Said("m3", "Second question"),
            AssistantEntry.Answer("m4", "Latest answer"),
        )
        val visible = floatingVisibleEntries(rows, AssistantState())
        assertEquals(listOf("m0", "m1c0", "m1", "m3", "m4"), visible.map { it.key })
        val reversed = visible.asReversed()
        // Index 0 in reverseLayout = true is the latest entry so long chats open directly at the end.
        assertEquals("m4", reversed.first().key)
        assertEquals("m0", reversed.last().key)
        // Reconstructed chronological index preserves original order and header grouping.
        assertEquals(visible.map { it.key }, reversed.indices.map { rev -> visible[visible.lastIndex - rev].key }.reversed())
    }

    private fun call(id: String, tool: String, summary: String) =
        AssistantCall(id = id, tool = tool, arguments = "{}", summary = summary, kind = AssistantToolKind.Change)

    private fun step(id: String, tool: String, summary: String) =
        AssistantEntry.Step(key = id, call = call(id, tool, summary), status = AssistantStepStatus.Done)
}
