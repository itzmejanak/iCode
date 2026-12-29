package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.assistant.mcp.McpServers
import dev.icode.mobile.data.assistant.mcp.mcpServerCapability
import dev.icode.mobile.data.assistant.tools.AssistantWorkspace
import dev.icode.mobile.data.capabilities.BackendCapabilities
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.McpRules

/**
 * What a turn's tools are made from (docs/assistant-and-mcp.md): iCode's core tools and shared
 * [BackendCapabilities] (each backed by the same owner as the UI, Issue #62), then MCP servers' tools.
 */
internal interface AssistantTools {
    /** The tools a chat in [place] is offered on [step] in [mode], and what their servers/phone tell the model. */
    suspend fun of(place: AssistantWorkspace, chat: String, step: AssistantStep, mode: AssistantMode, aloud: Boolean = false): Offered

    /** The turn that asked ended: a server's question still waiting goes, and its servers idle from now. */
    fun done()

    /** [leftOut]: the servers' tools the mode takes that did not fit under [McpRules.MAX_TOOLS]. */
    class Offered(val tools: List<AssistantTool>, val instructions: String = "", val leftOut: Int = 0)

    companion object {
        /** A reading mode is offered only what reads. */
        fun offered(mode: AssistantMode, tool: AssistantTool): AssistantTool? =
            if (mode == AssistantMode.Code || mode == AssistantMode.Orchestrator) tool else tool.reading

        /** [own] core tools + [capabilities] first; then [mcp]'s servers', in what room is left ([McpRules.MAX_TOOLS]). */
        fun of(
            own: (AssistantWorkspace, String, AssistantStep) -> List<AssistantTool>,
            mcp: McpServers?,
            phoneSnapshot: suspend () -> String = { "" },
            capabilities: BackendCapabilities = BackendCapabilities.Empty,
        ): AssistantTools = object : AssistantTools {
            private val allCapabilities = mcp?.let { capabilities + mcpServerCapability(it) } ?: capabilities

            override suspend fun of(place: AssistantWorkspace, chat: String, step: AssistantStep, mode: AssistantMode, aloud: Boolean): Offered {
                val mine = (own(place, chat, step) + allCapabilities.toolsFor(place, chat, step)).mapNotNull { offered(mode, it) }
                val theirs = mcp?.offer(place.place, step, mine.map { it.name }.toSet(), McpRules.MAX_TOOLS - mine.size) { offered(mode, it) != null }
                val liveScreen = if (aloud && mine.any { it.name in AssistantInstructions.SCREEN_TOOLS }) phoneSnapshot() else ""
                return Offered(mine + theirs?.tools.orEmpty(), theirs?.instructions.orEmpty() + liveScreen)
            }

            override fun done() {
                mcp?.idle()
            }
        }
    }
}
