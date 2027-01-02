package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AgentPolicyCoordinator
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.agentPolicyCapability
import dev.icode.mobile.data.capabilities.BackendCapabilities
import dev.icode.mobile.data.capabilities.capability
import dev.icode.mobile.data.files.AssistantFileTrash
import dev.icode.mobile.data.git.CliGitService
import dev.icode.mobile.data.language.LanguageServices
import dev.icode.mobile.data.language.languageServiceCapability
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.data.run.RunCoordinator
import dev.icode.mobile.data.runtime.RuntimeExecution
import dev.icode.mobile.data.runtime.RuntimeToolsCoordinator
import dev.icode.mobile.data.runtime.TerminalRuns
import dev.icode.mobile.data.runtime.TerminalSessions
import dev.icode.mobile.data.runtime.runtimeToolsCapability
import dev.icode.mobile.data.search.WorkspaceSearchEngine
import dev.icode.mobile.data.voice.VoiceCoordinator
import dev.icode.mobile.data.voice.speech.speechProviderCapability
import dev.icode.mobile.data.workspace.WorkspaceFileSource
import dev.icode.mobile.domain.phone.PhoneReading
import java.io.File

/**
 * Every native tool the assistant has, made for the workspace and chat a turn works in.
 * Configurable backend domains (Run commands, Language servers, Speech/Voice, Runtime tools)
 * register uniformly through [capabilities] over the exact same owners used by UI intents (#62).
 */
internal class AssistantToolbox(
    private val source: WorkspaceFileSource,
    private val search: WorkspaceSearchEngine,
    private val git: CliGitService,
    /** The runtime the tools run in: also where the assistant's local MCP servers start (docs/assistant-and-mcp.md). */
    val execution: RuntimeExecution,
    runs: RunCoordinator,
    val runtimeInstalled: () -> Boolean,
    /** An open tab holds unsaved edits at this location. */
    private val unsavedEdits: (String) -> Boolean,
    /** Files changed outside the editor: the tree, Git and the index refresh. */
    private val changed: () -> Unit,
    /** The phone, for every chat while phone control is on (docs/voice-and-phone-control.md). */
    private val phone: PhoneControl,
    /** The Terminal panel's own sessions, where the assistant's commands run (docs/assistant-and-mcp.md). */
    terminals: TerminalSessions,
    /** Voice & speech owner, shared with Settings › Assistant › Voice. */
    voice: VoiceCoordinator,
    /** The language servers, which the assistant sets up and asks as the user does (docs/editor-and-language-services.md). */
    languages: LanguageServices,
    /** Curated Linux runtime tools installer, shared with Settings › Runtime Environment › Runtime Tools. */
    runtimeTools: RuntimeToolsCoordinator,
    /** Shared assistant rules & policy owner, backing Settings › Assistant › Rules (#69, #70, #71). */
    val policy: AgentPolicyCoordinator,
    /** Shared Trash/Restore owner, backing Files' item sheet and the assistant's Trash tools. */
    trash: AssistantFileTrash? = null,
) {
    private val terminal = TerminalRuns(terminals)
    private val shell = AssistantShell(execution.environment, execution.processes, terminal)
    private val processes = execution.processes

    /** Gateway-owned backend capabilities exposed identically to UI and assistant (#62). */
    val capabilities = BackendCapabilities(
        listOfNotNull(
            runCommandsCapability(runs),
            languageServiceCapability(languages),
            speechProviderCapability(voice.providers, voice::spokenReplies, voice::setSpokenReplies, voice::fetchChoices),
            runtimeToolsCapability(runtimeTools),
            agentPolicyCapability(policy),
            trash?.let(::trashCapability),
            // With the old phone tools it is one of them.
            capability("phone_status", "What phone control can do") { _, _, step ->
                if (PhoneToolChoice.few) listOf(PhoneInternalTools(phone, step, policy::current).capabilities()) else emptyList()
            },
        ),
    )

    /** What a deleted chat leaves in the runtime goes: its terminal tabs, in the workspace at [location] or in none. */
    suspend fun forget(location: String?, chat: String) = terminal.close(chatOf(location, chat))

    /** [chat]'s own tab in the workspace at [location], or in none, opened if it has none. Throws [TerminalRuns.Refused]. */
    suspend fun openTab(location: String?, chat: String): String = terminal.tabOf(location, chatOf(location, chat), fresh = false)

    private fun chatOf(location: String?, chat: String) = AssistantShell.chatOf(AssistantWorkspace(location?.let(::File), execution.layout.paths), chat)

    /** Fast live foreground screen snapshot attached to Turn 1 of floating phone prompts (zero-turn cold start). */
    suspend fun initialPhoneContext(): String {
        if (!phone.on) return ""
        val screen = phone.peekScreen() ?: return ""
        return "\n\n## Current phone screen (live snapshot — element numbers are active now)\n${PhoneReading.text(screen)}"
    }

    /** Core workspace, terminal, process, phone, and user-question tools; configurable capabilities join via [capabilities]. */
    fun forWorkspace(workspace: AssistantWorkspace, chat: String, step: AssistantStep): List<AssistantTool> {
        val writer = WorkspaceWriter(workspace, source, unsavedEdits, changed)
        val core = listOf(
            ListFilesTool(workspace, search),
            ReadFileTool(workspace, source),
            SearchTextTool(workspace, search),
            GitReadTool(workspace, git, diff = false),
            GitReadTool(workspace, git, diff = true),
            WriteFileTool(writer),
            EditFileTool(writer),
            RunCommandTool(workspace, chat, shell, terminal, step, runtimeInstalled, changed),
            ListTerminalsTool(workspace, chat, terminal),
            ReadTerminalTool(workspace, chat, terminal),
            SendTerminalInputTool(workspace, chat, terminal),
            StartProcessTool(workspace, chat, shell, processes, runtimeInstalled),
            ProcessStatusTool(processes, execution.layout.paths),
            SendProcessInputTool(processes, execution.layout.paths),
            StopProcessTool(processes, execution.layout.paths),
        ) + phoneTools(step)
        return core + AskUserTool(step)
    }

    private fun phoneTools(step: AssistantStep): List<AssistantTool> = if (PhoneToolChoice.few) {
        PhoneToolSet(phone, step, policy.current.phoneBatch, policy::current).all(includeVision = step.seesPictures)
    } else {
        PhoneTools(phone, step, policy.current.phoneBatch, policy::current).run { if (phone.on) all(includeVision = step.seesPictures) else whileOff(includeVision = step.seesPictures) }
    }
}
