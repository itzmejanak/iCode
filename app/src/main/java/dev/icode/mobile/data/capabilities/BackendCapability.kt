package dev.icode.mobile.data.capabilities

import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.tools.AssistantWorkspace

/**
 * Shared backend capability contract (Issue #62): a backend domain owned once and operated by
 * both clients — the user (via intents on the same owner) and the AI assistant (via [toolsFor]
 * delegating to the same owner's operations).
 *
 * Operations intentionally kept user-only (such as security-boundary approvals, OS permission
 * sheets, OAuth sign-in, or third-party licence acceptance) are declared explicitly in
 * [userOnlyBoundaries] rather than drifting silently between clients.
 */
internal interface BackendCapability {
    /** Stable identifier for the capability (e.g. `"assistant_providers"`, `"speech_providers"`). */
    val id: String

    /** Human-readable name of this backend capability. */
    val label: String

    /** True when this capability only applies while a workspace is open. */
    val workspaceScoped: Boolean get() = false

    /** Security or OS-interactive operations intentionally restricted to the user UI. */
    val userOnlyBoundaries: Set<String> get() = emptySet()

    /** The assistant tools backed directly by this capability's single backend owner. */
    fun toolsFor(workspace: AssistantWorkspace, chat: String, step: AssistantStep): List<AssistantTool>
}

/**
 * Canonical registry of equal-client backend capabilities wired once in the backend and exposed
 * to every assistant turn without duplicating wiring across coordinators.
 */
internal class BackendCapabilities(val all: List<BackendCapability>) {
    /** The tools of every capability, those that set up iCode behind one ([SetupTool]). */
    fun toolsFor(workspace: AssistantWorkspace, chat: String, step: AssistantStep): List<AssistantTool> =
        SetupTool.joined(all.filter { !it.workspaceScoped || workspace.workspace != null }.flatMap { it.toolsFor(workspace, chat, step) })

    operator fun plus(extra: BackendCapability): BackendCapabilities = BackendCapabilities(all + extra)

    operator fun plus(extras: List<BackendCapability>): BackendCapabilities = BackendCapabilities(all + extras)

    companion object {
        val Empty = BackendCapabilities(emptyList())
    }
}

/** Convenience builder for declaring a [BackendCapability] from its owner's tool provider. */
internal fun capability(
    id: String,
    label: String,
    workspaceScoped: Boolean = false,
    userOnlyBoundaries: Set<String> = emptySet(),
    tools: (AssistantWorkspace, String, AssistantStep) -> List<AssistantTool>,
): BackendCapability = object : BackendCapability {
    override val id = id
    override val label = label
    override val workspaceScoped = workspaceScoped
    override val userOnlyBoundaries = userOnlyBoundaries
    override fun toolsFor(workspace: AssistantWorkspace, chat: String, step: AssistantStep) = tools(workspace, chat, step)
}
