package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.assistant.tools.TestRuntime
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantDiff
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.LineChanges
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AssistantDiffWiringTest {
    @get:Rule val temp = TemporaryFolder()

    private val stateHolder = ICodeStateHolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val chats by lazy { AssistantChats(AssistantChatStore(temp.newFolder("chats"))) }
    private val page by lazy { AssistantPage(stateHolder, scope, chats) }
    private val questions by lazy { AssistantQuestions(page) }
    private val runtime by lazy { TestRuntime(temp.newFolder("runtime")) }
    private val call = AssistantCall("c1", "edit_file", "{}", "Edit a.kt", AssistantToolKind.Change, file = "a.kt")
    private val diff = AssistantDiff.between("old\n", "new\n")!!

    @After fun stop() = scope.cancel()

    private class ChangeTool(private val reported: AssistantDiff?) : AssistantTool, AssistantFileChanger {
        override val name = "edit_file"
        override val description = "Edit"
        override val parameters = emptyList<AssistantParameter>()
        override val kind = AssistantToolKind.Change
        override var lastChanges: LineChanges? = null
        override var lastDiff: AssistantDiff? = null
        override fun summary(arguments: JSONObject) = "Edit a.kt"
        override suspend fun run(arguments: JSONObject): String {
            lastChanges = LineChanges(1, 1)
            lastDiff = reported
            return "ok"
        }
    }

    @Test fun `the gate hands a tool's line counts and diff to the turn`() = runBlocking {
        val captured = mutableListOf<Pair<AssistantCall, AssistantFileChange>>()
        val gate = AssistantGate(
            ChangeTool(diff), runtime.workspace, chats, page, questions, runtime.root.path, "s1",
            { AssistantPermission.FullAccess }, { call }
        ) { changedCall, change -> captured += changedCall to change }
        assertEquals("ok", gate.run(JSONObject()))
        assertEquals(call, captured.single().first)
        assertEquals(LineChanges(1, 1), captured.single().second.changes)
        assertEquals(diff, captured.single().second.diff)
    }

    @Test fun `a changer without hunks still sends its counts`() = runBlocking {
        val captured = mutableListOf<AssistantFileChange>()
        val gate = AssistantGate(
            ChangeTool(null), runtime.workspace, chats, page, questions, runtime.root.path, "s2",
            { AssistantPermission.FullAccess }, { call }
        ) { _, change -> captured += change }
        gate.run(JSONObject())
        assertEquals(LineChanges(1, 1), captured.single().changes)
        assertNull(captured.single().diff)
    }

    @Test fun `a saved result's diff is put on its step`() {
        val result = AssistantResult(
            "c1", "edit_file", "Edited a.kt", failed = false,
            changes = LineChanges(1, 1), diff = diff,
        )
        val messages = AssistantRules.closed(
            listOf(
                AssistantMessage.User("Change it"),
                AssistantMessage.Reply("", listOf(call)),
                AssistantMessage.Results(listOf(result)),
            ),
        )
        val step = AssistantRules.entries(AssistantState(messages = messages))
            .filterIsInstance<AssistantEntry.Step>().single()
        assertEquals(LineChanges(1, 1), step.changes)
        assertEquals(diff, step.diff)

        val without = AssistantRules.entries(
            AssistantState(
                messages = AssistantRules.closed(
                    listOf(
                        AssistantMessage.User("Change it"),
                        AssistantMessage.Reply("", listOf(call)),
                        AssistantMessage.Results(listOf(result.copy(diff = null))),
                    ),
                ),
            ),
        ).filterIsInstance<AssistantEntry.Step>().single()
        assertNull(without.diff)
    }
}
