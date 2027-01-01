package dev.icode.mobile.domain

/** What can go on in a workspace, the most important first. */
enum class WorkspaceWork { Asks, Works, Git, Unsaved, Serves, Open }

/**
 * What goes on in a workspace, in the few words its row has room for (docs/workspaces-and-files.md): the one place
 * that looks at who works there, so no page looks for itself. [line] says the same where a whole line is free, in Files.
 */
data class WorkspaceNow(val work: WorkspaceWork, val words: String, val line: String = words.replaceFirstChar(Char::uppercase)) {
    /** It ends by itself: its row turns a spinner. */
    val busy: Boolean get() = work == WorkspaceWork.Works || work == WorkspaceWork.Git

    companion object {
        /** Null when nothing does, and it is not the one open. */
        fun of(location: String, snapshot: ICodeSnapshot): WorkspaceNow? {
            val open = location == snapshot.activeWorkspaceLocation
            val assistant = snapshot.assistant.takeIf { it.turn?.workspace == location }
            val pendingHere = snapshot.codingAgents.pendingActions.any { action ->
                val workspace = action.workspace ?: snapshot.assistant.turn?.takeIf { action.localSessionId == null || it.session == action.localSessionId }?.workspace
                workspace == location
            }
            val asks = (assistant != null && (assistant.asking || snapshot.mcp.question != null)) || pendingHere
            val git = (snapshot.gitOperation as? GitOperationState.Running)?.takeIf { snapshot.gitTransfer?.run { workspace == location && !automatic } == true }
            // Only the open workspace has files open.
            val unsaved = if (open) snapshot.openDocuments.count { it.dirty } else 0
            val serving = snapshot.processes.filter { it.running && it.workspace == location }
            return when {
                asks -> WorkspaceNow(WorkspaceWork.Asks, "asks you", "The assistant asks you something")
                assistant != null -> WorkspaceNow(WorkspaceWork.Works, "working", "The assistant is working")
                git != null -> WorkspaceNow(WorkspaceWork.Git, git.label.lowercase())
                unsaved > 0 -> WorkspaceNow(WorkspaceWork.Unsaved, "$unsaved unsaved", "${countOf(unsaved, "file")} ${if (unsaved == 1) "is" else "are"} not saved")
                serving.isNotEmpty() -> WorkspaceNow(WorkspaceWork.Serves, serving.flatMap { it.ports }.singleOrNull()?.let { "port $it" } ?: "${serving.size} running")
                open -> WorkspaceNow(WorkspaceWork.Open, "open")
                else -> null
            }
        }
    }
}
