package dev.icode.mobile.domain.files

import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.WorkTask
import dev.icode.mobile.domain.countOf
import dev.icode.mobile.domain.isAtOrUnder
import dev.icode.mobile.domain.news.NewsStep
import dev.icode.mobile.domain.news.NewsWay
import dev.icode.mobile.domain.who

/**
 * Why an item cannot be renamed, moved or deleted now, and the one thing that helps (docs/workspaces-and-files.md): the one
 * rule by which its sheet greys these before a tap, and by which they are refused after one.
 */
data class ItemInUse(val title: String, val words: String, val helps: NewsStep? = null) {
    /** As a notice says it. */
    val sentence: String get() = "$title. $words"

    companion object {
        /**
         * What holds the item at [location]: a task, text not saved at or under it, and, when it is a workspace itself
         * ([whole]), the assistant, Git, a terminal or a program in it. In the order its row on Home says it. [where] is
         * "here" in its own sheet.
         */
        fun of(snapshot: ICodeSnapshot, location: String, whole: Boolean, where: String = "here"): ItemInUse? {
            if (whole && snapshot.assistant.turn?.workspace == location) {
                return ItemInUse("${snapshot.codingAgents.who} works $where", "Stop it $TO_CHANGE", stop(ICodeIntent.StopAssistant))
            }
            if (whole && gitWorks(snapshot, location)) {
                return ItemInUse("Git works $where", "Wait until it is done", stop(ICodeIntent.CancelGitTransfer).takeIf { snapshot.gitTransfer != null })
            }
            snapshot.tasks.firstOrNull { it.holds(location) }?.let { return of(it) }
            notSaved(snapshot, location, whole)?.let { return it }
            if (!whole) return null
            snapshot.terminal.sessions.firstOrNull { it.isRunning && it.workspace?.isAtOrUnder(location) == true }?.let {
                return ItemInUse("A terminal is open $where", "End it $TO_CHANGE", NewsStep("Show", NewsWay.Ask(ICodeIntent.ShowTerminalSession(it.id))))
            }
            return snapshot.processes.firstOrNull { it.running && it.workspace == location }?.let {
                ItemInUse("${it.name} runs $where", "Stop it $TO_CHANGE", stop(ICodeIntent.StopProcess(it.id)))
            }
        }

        /** [task] works on it. */
        fun of(task: WorkTask) =
            if (task.cancellable) ItemInUse(task.running, "Wait for it, or stop it", stop(ICodeIntent.CancelTask(task.id)))
            else ItemInUse(task.running, "It ends by itself")

        /** Text at or under [location] that is not saved: in an open file, or kept from before iCode was closed. */
        fun notSaved(snapshot: ICodeSnapshot, location: String, whole: Boolean = false): ItemInUse? {
            val open = snapshot.openDocuments.filter { it.dirty && it.location.isAtOrUnder(location) }
            if (open.isNotEmpty()) return notSaved(open.map { it.name }, if (whole) ICodeIntent.OpenWorkspace(location) else ICodeIntent.OpenFile(open.first().location))
            val lost = snapshot.recoverableDrafts.filter { it.location.isAtOrUnder(location) }
            if (lost.isEmpty()) return null
            return ItemInUse("${lost.singleOrNull()?.name ?: countOf(lost.size, "file")} ${if (lost.size == 1) "was" else "were"} not saved", "First say what to keep", NewsStep("Show", NewsWay.LostText))
        }

        /** The files [names] are open and not saved. */
        fun notSaved(names: List<String>, opens: ICodeIntent): ItemInUse {
            val one = names.singleOrNull()
            return if (one != null) ItemInUse("$one is not saved", "First save it, or close it", NewsStep("Open", NewsWay.Ask(opens)))
            else ItemInUse("${countOf(names.size, "file")} are not saved", "First save them, or close them", NewsStep("Open", NewsWay.Ask(opens)))
        }

        private fun gitWorks(snapshot: ICodeSnapshot, location: String): Boolean {
            if (snapshot.gitOperation !is GitOperationState.Running) return false
            val transfer = snapshot.gitTransfer ?: return location == snapshot.activeWorkspaceLocation
            return transfer.workspace == location
        }

        private fun stop(intent: ICodeIntent) = NewsStep("Stop", NewsWay.Ask(intent))

        private const val TO_CHANGE = "to rename, move or delete"
    }
}
