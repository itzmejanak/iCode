package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.GitDiffLineKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AgentEventDiffTest {
    private class Listener : AgentTurnListener {
        val results = mutableListOf<AssistantResult>()
        override fun onReasoningDelta(full: String) = Unit
        override fun onTextDelta(full: String) = Unit
        override fun onStep(summary: String) = Unit
        override fun onToolCall(call: AssistantCall) = Unit
        override fun onToolResult(result: AssistantResult) { results += result }
        override fun onApprovalNeeded(action: AgentPendingAction) = Unit
        override fun onRunningCommands(commands: List<AgentRunningCommand>) = Unit
        override fun onComplete(finalText: String, reasoning: String) = Unit
        override fun onError(message: String) = Unit
    }

    private fun structured(entry: JsonObject): JsonArray = buildJsonArray { add(entry) }

    private val structuredPatch = structured(
        buildJsonObject {
            put("oldStart", 4)
            put("oldLines", 2)
            put("newStart", 4)
            put("newLines", 2)
            put(
                "lines",
                buildJsonArray {
                    add(JsonPrimitive(" same"))
                    add(JsonPrimitive("-old"))
                    add(JsonPrimitive("+new"))
                },
            )
        },
    )

    private val patch = "@@ -1 +1 @@\n-old\n+new"

    @Test fun `structured patches, edit arguments and patch input all produce bounded diffs`() {
        val fromPatch = AgentEventDiff.extract(null, structuredPatch = structuredPatch)!!
        assertEquals("@@ -4,2 +4,2 @@", fromPatch.hunks.single().header)
        assertEquals(listOf(GitDiffLineKind.Context, GitDiffLineKind.Removed, GitDiffLineKind.Added), fromPatch.hunks.single().lines.map { it.kind })
        assertEquals(listOf("same", "old", "new"), fromPatch.hunks.single().lines.map { it.text })

        val fromEdit = AgentEventDiff.extract(
            buildJsonObject {
                put("old_string", "a\nb")
                put("new_string", "a\nc\nd")
            },
        )!!
        assertEquals(listOf("b", "c", "d"), fromEdit.hunks.single().lines.map { it.text })
        assertNull(
            AgentEventDiff.extract(
                buildJsonObject {
                    put("old_string", "same")
                    put("new_string", "same")
                },
            ),
        )

        val headed = AgentEventDiff.extract(
            buildJsonObject { put("patch", "--- a/a.kt\n+++ b/a.kt\n$patch") },
        )!!
        val headerless = AgentEventDiff.extract(
            buildJsonObject { put("patch", patch) },
        )!!
        assertEquals(headed, headerless)
        assertEquals(listOf("old", "new"), headerless.hunks.single().lines.map { it.text })
    }

    @Test fun `patch text in a tool result is extracted, ordinary results are not`() {
        val fromResult = AgentEventDiff.extract(
            null,
            result = "diff --git a/a.kt b/a.kt\n--- a/a.kt\n+++ b/a.kt\n$patch",
        )!!
        assertEquals(listOf("old", "new"), fromResult.hunks.single().lines.map { it.text })
        assertNull(AgentEventDiff.extract(null, result = "Edited a.kt: +1 −1 lines"))
        assertNull(AgentEventDiff.extract(null, structuredPatch = emptyList<JsonObject>().toJsonArray()))
    }

    private fun List<JsonObject>.toJsonArray(): JsonArray = buildJsonArray { forEach { add(it) } }

    @Test fun `the accumulator carries changes and diff on success, and neither on failure`() {
        val listener = Listener()
        val acc = AgentTurnAccumulator("/ws", listener)
        val input = buildJsonObject {
            put("file_path", "/ws/a.kt")
            put("old_string", "old")
            put("new_string", "new")
        }
        acc.recordToolCall("c1", "Edit", input)
        acc.recordToolResult("c1", "Edit", "Edited a.kt", failed = false)

        acc.recordToolCall("c2", "Edit", input)
        acc.recordToolResult("c2", "Edit", "failed", failed = true)

        val (success, failure) = listener.results
        assertEquals(1, success.changes?.added)
        assertEquals(1, success.changes?.removed)
        assertNotNull(success.diff)
        assertEquals(listOf("old", "new"), success.diff!!.hunks.single().lines.map { it.text })
        assertNull(failure.changes)
        assertNull(failure.diff)
    }
}
