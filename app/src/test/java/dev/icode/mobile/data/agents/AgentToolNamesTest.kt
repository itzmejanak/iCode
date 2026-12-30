package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantStepRules
import dev.icode.mobile.domain.AssistantStepStatus
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolKind.Change
import dev.icode.mobile.domain.AssistantToolKind.Command
import dev.icode.mobile.domain.AssistantToolKind.Read
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every coding agent names its tools in its own way: each still counts, and is told, as what it does. */
class AgentToolNamesTest {
    private data class Named(val agent: String, val tool: String, val kind: AssistantToolKind, val twice: String)

    private val names = listOf(
        Named("Codex", "commandExecution", Command, "Ran 2 commands"),
        Named("Codex", "fileChange", Change, "Edited 2 files"),
        Named("Codex", "webSearch", Read, "Searched the web 2 times"),
        Named("Codex", "collabAgentToolCall", Read, "Asked helper agents 2 times"),
        Named("Claude", "Bash", Command, "Ran 2 commands"),
        Named("Claude", "Read", Read, "Read 2 files"),
        Named("Claude", "MultiEdit", Change, "Edited 2 files"),
        Named("Claude", "NotebookEdit", Change, "Edited 2 files"),
        Named("Claude", "TodoWrite", Read, "Updated its plan 2 times"),
        Named("Claude", "Task", Read, "Asked helper agents 2 times"),
        Named("Claude", "WebFetch", Read, "Read 2 web pages"),
        Named("OpenCode, LarpCode", "shell", Command, "Ran 2 commands"),
        Named("OpenCode, LarpCode", "apply_patch", Change, "Edited 2 files"),
        Named("OpenCode, LarpCode", "todowrite", Read, "Updated its plan 2 times"),
        Named("OpenCode, LarpCode", "websearch", Read, "Searched the web 2 times"),
        Named("OpenCode, LarpCode", "question", Read, "Asked you 2 times"),
        Named("DeepSeek Harness", "bash", Command, "Ran 2 commands"),
        Named("DeepSeek Harness", "str_replace_editor", Change, "Edited 2 files"),
        Named("DeepSeek Harness", "read_image", Read, "Read 2 files"),
        Named("Antigravity", "run_command", Command, "Ran 2 commands"),
        Named("Antigravity", "view_file", Read, "Read 2 files"),
        Named("Antigravity", "write_to_file", Change, "Wrote 2 files"),
        Named("Antigravity", "replace_file_content", Change, "Edited 2 files"),
        Named("Antigravity", "multi_replace_file_content", Change, "Edited 2 files"),
        Named("Antigravity", "grep_search", Read, "Ran 2 searches"),
        Named("Antigravity", "search_web", Read, "Searched the web 2 times"),
    )

    @Test fun `each name counts as what it does, and is told in the same words`() {
        names.forEach { named ->
            val steps = listOf("a", "b").map { id -> AssistantEntry.Step(id, AgentEventParser.buildToolCall(id, named.tool, null, "/w"), AssistantStepStatus.Done) }
            assertEquals("${named.agent}: ${named.tool}", named.kind to named.twice, steps[0].call.kind to AssistantStepRules.summary(steps))
        }
    }

    @Test fun `an editor told what to do by a word named command runs none`() {
        val call = AgentEventParser.buildToolCall("c", "str_replace_editor", buildJsonObject { put("command", "create"); put("path", "/w/a.kt") }, "/w")
        assertEquals(Triple(Change, "Edit a.kt", null), Triple(call.kind, call.summary, call.command))
    }

    @Test fun `a notebook's path and Antigravity's own keys are read`() {
        fun call(tool: String, key: String, value: String) = AgentEventParser.buildToolCall("c", tool, buildJsonObject { put(key, value) }, "/w")
        assertEquals("a.ipynb", call("NotebookEdit", "notebook_path", "/w/a.ipynb").file)
        assertEquals("b.kt", call("replace_file_content", "TargetFile", "/w/b.kt").file)
        assertEquals("make", call("run_command", "CommandLine", "make").command)
    }
}
