package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantToolKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Pure per-turn event accumulator shared by all four coding-agent drivers.
 *
 * Separates live streaming previews from authoritative finalized step content so trailing deltas
 * never double after `assistant/message`, resets buffers across tool boundaries so pre-tool prose
 * never concatenates onto post-tool replies, and deduplicates tool calls by ID.
 */
internal class AgentTurnAccumulator(
    private val cwd: String,
    private val listener: AgentTurnListener,
    private val toolLookup: (String) -> AssistantTool? = { null },
) {
    private val liveText = LinkedHashMap<String, StringBuilder>()
    private val liveReasoning = LinkedHashMap<String, StringBuilder>()
    private var finalText = ""
    private var finalReasoning = ""
    private var stepFinalized = false
    private val toolNames = HashMap<String, String>()
    private val toolInputs = HashMap<String, JsonObject?>()
    private val emittedTools = HashSet<String>()
    private val openTools = LinkedHashSet<String>()
    private val completedTools = HashSet<String>()

    fun hasOpenTools(): Boolean = openTools.isNotEmpty()
    fun openToolIds(): Set<String> = openTools.toSet()

    fun startStep() {
        clearStepBuffers()
        stepFinalized = false
    }

    fun appendText(delta: String, key: String = "") {
        if (stepFinalized || delta.isEmpty()) return
        liveText.getOrPut(key) { StringBuilder() }.append(delta)
        listener.onTextDelta(join(liveText))
    }

    fun setText(full: String, key: String = "") {
        liveText[key] = StringBuilder(full)
        listener.onTextDelta(join(liveText))
    }

    fun appendReasoning(delta: String, key: String = "") {
        if (stepFinalized || delta.isEmpty()) return
        liveReasoning.getOrPut(key) { StringBuilder() }.append(delta)
        listener.onReasoningDelta(join(liveReasoning))
    }

    fun setReasoning(full: String, key: String = "") {
        liveReasoning[key] = StringBuilder(full)
        listener.onReasoningDelta(join(liveReasoning))
    }

    fun finalizeStep(text: String, reasoning: String = "") {
        finalText = text
        finalReasoning = reasoning
        stepFinalized = true
        if (finalReasoning.isNotEmpty()) listener.onReasoningDelta(finalReasoning)
        if (finalText.isNotEmpty()) listener.onTextDelta(finalText)
    }

    fun rememberToolMeta(id: String, rawTool: String, input: JsonObject? = null) {
        toolNames[id] = AgentEventParser.normalizeToolName(rawTool, input)
        if (input != null) toolInputs[id] = AgentEventParser.unwrapToolInput(rawTool, input)
    }

    fun recordToolCall(
        id: String,
        rawTool: String,
        input: JsonObject?,
        explicitCommand: String? = null,
        reportStep: Boolean = true,
        saidKind: AssistantToolKind? = null,
    ): AssistantCall? {
        if (!emittedTools.add(id)) {
            if (input != null) rememberToolMeta(id, rawTool, input)
            return null
        }
        val call = AgentEventParser.buildToolCall(id, rawTool, input, cwd, explicitCommand, toolLookup, saidKind)
        toolNames[id] = call.tool
        toolInputs[id] = AgentEventParser.unwrapToolInput(rawTool, input)
        openTools.add(id)
        if (reportStep) listener.onStep(call.summary)
        listener.onToolCall(call)
        clearStepBuffers()
        stepFinalized = true
        return call
    }

    fun recordToolResult(
        id: String,
        fallbackTool: String,
        output: String,
        failed: Boolean,
        structuredPatch: JsonArray? = null,
        fallbackInput: JsonObject? = null,
        explicitCommand: String? = null,
        /** The agent's own word for how it ended. */
        status: String? = null,
    ) {
        if (fallbackInput != null) rememberToolMeta(id, fallbackTool, fallbackInput)
        if (id !in emittedTools) {
            recordToolCall(id, fallbackTool, toolInputs[id] ?: fallbackInput, explicitCommand, reportStep = false)
        }
        if (!completedTools.add(id)) return
        openTools.remove(id)
        val tool = toolNames[id] ?: AgentEventParser.normalizeToolName(fallbackTool, fallbackInput)
        val changes = if (failed) null else AgentEventParser.extractLineChanges(toolInputs[id], output, structuredPatch)
        val diff = if (failed) null else AgentEventDiff.extract(toolInputs[id], output, structuredPatch, cwd)
        listener.onToolResult(
            AssistantResult(id, tool, output, failed = failed, changes = changes, diff = diff, stopped = failed && AgentEventParser.isStoppedToolStatus(status)),
        )
        if (stepFinalized) {
            clearStepBuffers()
            stepFinalized = false
        }
    }

    fun toolName(id: String): String? = toolNames[id]

    fun toolInput(id: String): JsonObject? = toolInputs[id]

    fun currentText(): String = if (stepFinalized) finalText else finalText.ifEmpty { join(liveText) }

    fun currentReasoning(): String = if (stepFinalized) finalReasoning else finalReasoning.ifEmpty { join(liveReasoning) }

    private fun clearStepBuffers() {
        liveText.clear()
        liveReasoning.clear()
        finalText = ""
        finalReasoning = ""
    }

    private fun join(parts: Map<String, StringBuilder>): String =
        parts.values.joinToString("\n\n") { it.toString() }.trim()
}
