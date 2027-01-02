package dev.icode.mobile.domain

/** Commands exposed by the palette. IDs, rather than displayed titles, select behavior. */
enum class PaletteCommandId {
    PushBranch,
    PullBranch,
    CommitStaged,
    CheckoutBranch,
    SaveCurrent,
    NewFile,
    QuickOpen,
    SearchWorkspace,
    OpenTerminal,
    RunTask,
    OpenSourceControl,
    OpenAssistant,
    LanguageDefinition,
    LanguageReferences,
    LanguageSymbols,
    LanguageHover,
    LanguageSignature,
    LanguageCodeActions,
    LanguageFormat,
    LanguageRename,
    ;

    /** The language servers' question this command asks; null for the rest. */
    val language: LanguageQuery? get() = if (name.startsWith(PREFIX)) LanguageQuery.valueOf(name.removePrefix(PREFIX)) else null

    private companion object {
        const val PREFIX = "Language"
    }
}

data class PaletteCommand(
    val id: PaletteCommandId,
    val group: String,
    val title: String,
    val keywords: String,
    /** A disabled command stays discoverable and explains its missing prerequisite. */
    val unavailableReason: String? = null,
) {
    val available: Boolean get() = unavailableReason == null
}

/** Pure query and capability policy; no navigation or platform work belongs here. */
object PaletteCommands {
    fun search(snapshot: ICodeSnapshot, query: String): List<PaletteCommand> {
        val workspace = snapshot.activeWorkspaceLocation != null
        val gitReason = GitActionRules.repositoryBlocked(snapshot)
        val commands = listOf(
            PaletteCommand(
                PaletteCommandId.PushBranch, "Git commands", "Git: Push Branch", "upload remote sync",
                GitActionRules.syncBlocked(GitSyncAction.Push, snapshot),
            ),
            PaletteCommand(
                PaletteCommandId.PullBranch, "Git commands", "Git: Pull (from remote)", "download remote sync",
                GitActionRules.syncBlocked(GitSyncAction.Pull, snapshot),
            ),
            PaletteCommand(
                PaletteCommandId.CommitStaged,
                "Git commands",
                "Git: Commit Staged…",
                "commit message changes",
                gitReason ?: if (snapshot.gitChanges.any { it.staged }) null else "Stage changes first",
            ),
            PaletteCommand(
                PaletteCommandId.CheckoutBranch,
                "Git commands",
                "Git: Checkout to…",
                "switch branch checkout",
                gitReason,
            ),
            PaletteCommand(
                PaletteCommandId.SaveCurrent,
                "File commands",
                "File: Save Current",
                "save document",
                when {
                    snapshot.activeDocument == null -> "Open a file first"
                    snapshot.activeDocument.readOnly -> "This file is read-only"
                    !snapshot.activeDocument.dirty -> "No unsaved changes"
                    else -> null
                },
            ),
            PaletteCommand(PaletteCommandId.NewFile, "File commands", "File: New File", "create add file", if (workspace) null else "Open a workspace first"),
            PaletteCommand(PaletteCommandId.QuickOpen, "File commands", "File: Quick Open", "find open file", if (workspace) null else "Open a workspace first"),
            PaletteCommand(PaletteCommandId.SearchWorkspace, "File commands", "Search: Workspace", "find text content", if (workspace) null else "Open a workspace first"),
            PaletteCommand(PaletteCommandId.OpenTerminal, "Tools", "Terminal: Open", "shell command line"),
            PaletteCommand(PaletteCommandId.RunTask, "Tools", "Tasks: Run Task", "run build script task", if (workspace) null else "Open a workspace first"),
            PaletteCommand(PaletteCommandId.OpenSourceControl, "Tools", "Git: Source Control", "status changes", if (workspace) null else "Open a workspace first"),
            PaletteCommand(PaletteCommandId.OpenAssistant, "Tools", "Assistant: Ask", "ai agent chat model", if (workspace) null else "Open a workspace first"),
        )
        // Only what the active file's running servers said they offer (PR-LANG-03).
        val offered = LanguageFeatureRules.offered(snapshot, snapshot.activeDocument?.location)
        val language = PaletteCommandId.entries.mapNotNull { id ->
            id.language?.takeIf { it.capability in offered }?.let { PaletteCommand(id, "Language", it.title, "lsp code " + it.capability.lowercase()) }
        }
        val all = commands + language
        val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return all
        return all.filter { command ->
            val searchable = "${command.title} ${command.keywords} ${command.group}"
            terms.all { searchable.contains(it, ignoreCase = true) }
        }
    }
}
