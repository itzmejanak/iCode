package dev.icode.mobile.domain

/** What a Git transfer is called while it runs: its state's label, its notice's and its notification's. */
object GitTransferLabel {
    const val CLONING = "Cloning"
    const val FETCHING = "Fetching"
    const val PULLING = "Pulling"
    const val PUSHING = "Pushing"
    /** Commit & Push's first step: local, so not in [ALL]; it moves on to [PUSHING]. */
    const val COMMITTING = "Committing"

    /** What moves data to or from a remote: background work of its own. */
    val ALL = setOf(CLONING, FETCHING, PULLING, PUSHING)

    /** That it did not work, as a row and a notification say it: a clone by its name, the rest by what they are. */
    fun stopped(label: String, name: String): String = when (label) {
        CLONING -> "$name was not cloned"
        FETCHING -> "Fetch did not work"
        PULLING -> "Pull did not work"
        PUSHING -> "Push did not work"
        COMMITTING -> "Commit did not work"
        else -> "$label did not work"
    }
}

/** Why a transfer did not work, where iCode knows Git's words for it: the one list for its notice and its row. */
enum class GitTrouble(val words: String, private vararg val said: String) {
    Behind("The remote is ahead", "[rejected]", "fetch first", "non-fast-forward"),
    Apart("Both sides moved on", "Not possible to fast-forward"),
    InTheWay("Your changes are in the way", "would be overwritten by"),
    Account("It needs an account", "Authentication failed", "could not read Username", "returned error: 401", "returned error: 403", "Permission denied (publickey"),
    Missing("No such repository", "Repository not found", "returned error: 404", "/' not found", "does not appear to be a git repository"),
    Unreachable("Server not reached", "Could not resolve host", "Failed to connect", "unable to access"),
    ;

    companion object {
        /** From what Git [printed]. */
        fun of(printed: String): GitTrouble? = entries.firstOrNull { it.said.any { words -> words in printed } }
    }
}

/** What the transfer of [ICodeSnapshot.gitOperation] works on, kept as it began: the workspace may be another by now. */
data class GitTransfer(
    /** The workspace's name, or the one a clone makes. */
    val name: String,
    /** Its location; null for a clone. */
    val workspace: String?,
    val asked: ICodeIntent.TransferIntent,
    val pushUpstream: Boolean? = null,
    val pushBranch: String? = null,
) {
    /** iCode fetched by itself. */
    val automatic: Boolean get() = (asked as? ICodeIntent.FetchRemote)?.automatic == true

    /** Asks for the same again. Commit & Push that stopped at its push ([label]) has committed already. */
    fun again(label: String): ICodeIntent = when {
        automatic -> ICodeIntent.FetchRemote(workspace = workspace)
        label == GitTransferLabel.PUSHING -> ICodeIntent.PushRemote(workspace, pushUpstream, pushBranch)
        else -> when (asked) {
            is ICodeIntent.FetchRemote -> asked.copy(workspace = workspace)
            is ICodeIntent.PullRemote -> asked.copy(workspace = workspace)
            is ICodeIntent.PushRemote -> asked.copy(workspace = workspace, setUpstream = pushUpstream ?: asked.setUpstream, branch = pushBranch ?: asked.branch)
            else -> asked
        }
    }
}
