package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A run of steps as the chat draws it (docs/assistant-and-mcp.md). */
class AssistantStepRulesTest {
    private fun step(
        key: String,
        tool: AssistantToolName = AssistantToolName.ReadFile,
        status: AssistantStepStatus = AssistantStepStatus.Done,
        changes: LineChanges? = null,
        summary: String = "${tool.title} $key",
    ) = AssistantEntry.Step(key, AssistantCall(key, tool.id, "{}", summary, AssistantToolKind.Read), status, changes = changes)

    @Test fun `steps one after another are one row, broken by what is said between them`() {
        val said = AssistantEntry.Said("m0", "Fix it")
        val reasoning = AssistantEntry.Reasoning("m1r", "Thinking")
        val answer = AssistantEntry.Answer("m3", "Done.")
        val rows = AssistantStepRules.rows(listOf(said, step("a"), step("b"), reasoning, step("c"), answer))
        assertEquals(listOf("m0", "a", "m1r", "c", "m3"), rows.map { it.key })
        assertEquals(listOf("a", "b"), (rows[1] as AssistantEntry.Steps).steps.map { it.key })
        assertEquals(listOf("c"), (rows[3] as AssistantEntry.Steps).steps.map { it.key })
    }

    @Test fun `one step says its own summary, more say what each tool did, counted, in the order first used`() {
        assertEquals("Read README.md", AssistantStepRules.summary(listOf(step("a", summary = "Read README.md"))))
        val run = listOf(
            step("a"), step("b", AssistantToolName.ListFiles), step("c"),
            step("d", AssistantToolName.RunCommand), step("e", AssistantToolName.EditFile),
        )
        assertEquals("Read 2 files, listed a folder, ran a command, edited a file", AssistantStepRules.summary(run))
        assertEquals("Ran 2 commands", AssistantStepRules.summary(listOf(step("a", AssistantToolName.RunCommand), step("b", AssistantToolName.RunCommand))))
    }

    @Test fun `a tool this build does not have is said by its name`() {
        val unknown = AssistantEntry.Step("x", AssistantCall("x", "browse", "{}", "browse", AssistantToolKind.Read), AssistantStepStatus.Failed)
        assertEquals("Used browse, read a file", AssistantStepRules.summary(listOf(unknown, step("a"))))
        assertNull(AssistantToolName.of("browse"))
    }

    @Test fun `a run's status says what matters first`() {
        fun of(vararg statuses: AssistantStepStatus) = AssistantStepRules.status(statuses.mapIndexed { i, s -> step("$i", status = s) })
        assertEquals(AssistantStepStatus.Done, of(AssistantStepStatus.Done, AssistantStepStatus.Done))
        assertEquals(AssistantStepStatus.Failed, of(AssistantStepStatus.Done, AssistantStepStatus.Failed))
        assertEquals(AssistantStepStatus.Failed, of(AssistantStepStatus.Stopped, AssistantStepStatus.Failed))
        assertEquals(AssistantStepStatus.Stopped, of(AssistantStepStatus.Done, AssistantStepStatus.Stopped))
        assertEquals(AssistantStepStatus.Running, of(AssistantStepStatus.Failed, AssistantStepStatus.Running, AssistantStepStatus.Queued))
        assertEquals(AssistantStepStatus.Asking, of(AssistantStepStatus.Running, AssistantStepStatus.Asking))
    }

    @Test fun `a run's changes are its finished edits together`() {
        val run = listOf(
            step("a", AssistantToolName.EditFile, changes = LineChanges(12, 3)),
            step("b", AssistantToolName.WriteFile, changes = LineChanges(86, 0)),
            step("c", AssistantToolName.EditFile, AssistantStepStatus.Failed, changes = LineChanges(5, 5)),
            step("d"),
        )
        assertEquals(LineChanges(98, 3), AssistantStepRules.changes(run))
        assertNull(AssistantStepRules.changes(listOf(step("a"))))
    }

    @Test fun `each tool's name is its own, and its phrases count`() {
        assertEquals(AssistantToolName.entries.size, AssistantToolName.entries.map { it.id }.toSet().size)
        assertEquals("ran a search", AssistantToolName.SearchText.did(1))
        assertEquals("started 3 processes", AssistantToolName.StartProcess.did(3))
        assertEquals("Completed", AssistantStepStatus.Done.word)
    }

    @Test fun `recordCall and recordResult preserve parallel, out-of-order, and interleaved tool executions`() {
        fun tc(id: String) = AssistantCall(id, "read", "{}", "Read $id", AssistantToolKind.Read)
        fun tr(id: String, out: String) = AssistantResult(id, "read", out, failed = false)

        // 4 parallel calls answered out-of-order (3, 1, 4, 2).
        var msgs: List<AssistantMessage> = listOf(AssistantMessage.User("deep dive"))
        msgs = AssistantStepRules.recordCall(msgs, "Checking.", "Think.", tc("c1"))
        msgs = AssistantStepRules.recordCall(msgs, "", "", tc("c2"))
        msgs = AssistantStepRules.recordCall(msgs, "", "", tc("c3"))
        msgs = AssistantStepRules.recordCall(msgs, "", "", tc("c4"))
        msgs = AssistantStepRules.recordResult(msgs, tr("c3", "out3"))
        msgs = AssistantStepRules.recordResult(msgs, tr("c1", "out1"))
        msgs = AssistantStepRules.recordResult(msgs, tr("c4", "out4"))
        msgs = AssistantStepRules.recordResult(msgs, tr("c2", "out2"))
        val stepsOut = AssistantRules.entries(AssistantState(messages = AssistantRules.closed(msgs))).filterIsInstance<AssistantEntry.Step>()
        assertEquals(listOf("out1", "out2", "out3", "out4"), stepsOut.map { it.output })
        assertEquals(List(4) { AssistantStepStatus.Done }, stepsOut.map { it.status })

        // Interleaved: c1, c2 -> r1 -> c3 -> r2, r3.
        var inter: List<AssistantMessage> = listOf(AssistantMessage.User("interleaved"))
        inter = AssistantStepRules.recordCall(inter, "", "", tc("c1"))
        inter = AssistantStepRules.recordCall(inter, "", "", tc("c2"))
        inter = AssistantStepRules.recordResult(inter, tr("c1", "one"))
        inter = AssistantStepRules.recordCall(inter, "", "", tc("c3"))
        inter = AssistantStepRules.recordResult(inter, tr("c2", "two"))
        inter = AssistantStepRules.recordResult(inter, tr("c3", "three"))
        val interSteps = AssistantRules.entries(AssistantState(messages = AssistantRules.closed(inter))).filterIsInstance<AssistantEntry.Step>()
        assertEquals(listOf("one", "two", "three"), interSteps.map { it.output })
        assertEquals(List(3) { AssistantStepStatus.Done }, interSteps.map { it.status })

        // Duplicate IDs across separate replies bind to the later unanswered reply.
        var dup: List<AssistantMessage> = listOf(AssistantMessage.User("dup"))
        dup = AssistantStepRules.recordCall(dup, "", "", tc("x"))
        dup = AssistantStepRules.recordResult(dup, tr("x", "first"))
        dup = AssistantStepRules.recordCall(dup, "Again.", "", tc("x"))
        dup = AssistantStepRules.recordResult(dup, tr("x", "second"))
        val dupSteps = AssistantRules.entries(AssistantState(messages = AssistantRules.closed(dup))).filterIsInstance<AssistantEntry.Step>()
        assertEquals(listOf("first", "second"), dupSteps.map { it.output })
    }

    @Test fun `canonical aliases summarize cleanly and a stopped step is told from a failed one`() {
        val shell = AssistantEntry.Step("s1", AssistantCall("s1", "shell", "{}", "Run ls", AssistantToolKind.Command), AssistantStepStatus.Done)
        val reads = (1..3).map { i ->
            AssistantEntry.Step("r$i", AssistantCall("r$i", "read", "{}", "Read f$i", AssistantToolKind.Read), AssistantStepStatus.Done)
        }
        assertEquals("Ran a command, read 3 files", AssistantStepRules.summary(listOf(shell) + reads))
        assertNull(AssistantToolName.of("shell"))
        assertEquals(AssistantToolName.RunCommand, AssistantToolName.canonical("shell"))

        val stoppedStep = shell.copy(status = AssistantStepStatus.Stopped, output = AssistantRules.CUT_SHORT)
        val interruptedStep = shell.copy(status = AssistantStepStatus.Stopped, output = "[USER_INTERRUPTED] Stopped by user (Internal)")
        val realFailedStep = shell.copy(status = AssistantStepStatus.Failed, output = "exit status 1")
        assertEquals("Stopped", stoppedStep.statusLabel())
        assertEquals("Failed", realFailedStep.statusLabel())
        assertEquals("Stopped", AssistantStepRules.statusLabel(listOf(reads[0], stoppedStep)))
        assertEquals("a real failure is what matters", "Failed", AssistantStepRules.statusLabel(listOf(stoppedStep, realFailedStep)))
        assertEquals("Interrupted", interruptedStep.statusLabel())
        assertEquals("Interrupted", AssistantStepRules.statusLabel(listOf(reads[0], interruptedStep)))
        assertEquals("Stopped", AssistantStepRules.statusLabel(listOf(stoppedStep, interruptedStep)))
        assertEquals("Completed", AssistantStepRules.statusLabel(reads))
    }
}
