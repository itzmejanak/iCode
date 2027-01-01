package dev.icode.mobile.domain.notices

/**
 * Something iCode tells the user (docs/engineering-rules.md): what happened, to what, and
 * where — on the bell, the Notifications page and Android's shade. Its words are written only by the
 * builders of this package, one per area; [id] and [at] are given by whoever tells it, unless the
 * notice brings its own (the website's, what the previous process left).
 */
data class Notice(
    val tone: NoticeTone,
    val source: NoticeSource,
    /** What happened, to what: one line. */
    val title: String,
    /** Where it happened, captured when the work began. */
    val place: NoticePlace? = null,
    /** Why, and what to do next: sentences. */
    val detail: String? = null,
    /** The tool's own words, as printed: Git's lines, a server's message, an error's. */
    val output: String? = null,
    /** At most two; the first is the main one. */
    val actions: List<NoticeAction> = emptyList(),
    val keep: NoticeKeep = NoticeKeep.of(tone),
    /** Work worth Android's shade when it ends while iCode is out of view. */
    val tellAway: Boolean = false,
    /** The same event told again soon after folds into this one. */
    val repeatKey: String? = null,
    val id: String = "",
    val at: Long = 0L,
    val read: Boolean = false,
    /** How many times it was told, folded. */
    val repeats: Int = 1,
    /** It came while iCode was out of view, and is posted to Finished. */
    val away: Boolean = false,
    /** Swiped from Android's shade: never posted again, still unread here. */
    val dismissed: Boolean = false,
) {
    /** Said by the iCode website (Admin › Notices), not by this phone. */
    val fromWebsite: Boolean get() = source == NoticeSource.Website

    companion object {
        /** A website notice's id here: `web:` and the website's id, so it is stored once and never twice. */
        const val WEBSITE_PREFIX = "web:"
    }
}

/** How serious it is, in order, the most serious first: its colour and icon (docs/engineering-rules.md). */
enum class NoticeTone {
    /** Something failed. */
    Problem,

    /** What to do first, or what was refused. */
    HeadsUp,

    /** Something happened. */
    Info,

    /** Something the user did, done. */
    Done,
}

/** What a notice is kept as. */
enum class NoticeKeep {
    /** Problems and heads-ups: they ring the bell, count, and are posted. */
    NeedsYou,

    /** What happened and what was done: kept apart, never counted, and it never rings the bell. */
    Done,

    /** A confirmation of a tap only: it rings, and is not kept. */
    Moment;

    companion object {
        fun of(tone: NoticeTone): NoticeKeep = when (tone) {
            NoticeTone.Problem, NoticeTone.HeadsUp -> NeedsYou
            NoticeTone.Info, NoticeTone.Done -> Done
        }
    }
}

/** The part of iCode it is from, as the sheet names it. */
enum class NoticeSource(val label: String) {
    Files("Files"),
    Editor("Editor"),
    Git("Git"),
    Terminal("Terminal"),
    Run("Run"),
    Languages("Language servers"),
    Search("Search"),
    Assistant("Assistant"),
    Mcp("MCP servers"),
    Phone("Phone control"),
    Voice("Voice"),
    Runtime("Linux runtime"),
    Workspaces("Workspaces"),
    Storage("Storage"),
    Settings("Settings"),
    Website("iCode website"),
    ICode("iCode"),
}

/**
 * Where it happened: the workspace — or, outside one, the place: Phone storage, the Linux
 * runtime — the repository when the workspace holds several, the branch and where it goes, and what
 * it was about: a folder or file in the workspace, a terminal tab, a chat, a server, a model.
 */
data class NoticePlace(
    val workspace: String? = null,
    /** The workspace's location, when [workspace] is one. */
    val workspaceLocation: String? = null,
    val repository: String? = null,
    val branch: String? = null,
    /** Where the branch goes: `origin/main`. */
    val remote: String? = null,
    val subject: String? = null,
) {
    /** "phone · src", "phone · main to origin/main": the place in one line. */
    val line: String get() = parts.joinToString(" · ")

    /** From the workspace inwards, each that is known. */
    val parts: List<String> get() = listOfNotNull(workspace, repository, git, subject)

    private val git: String? get() = when {
        branch != null && remote != null -> "$branch to $remote"
        else -> branch ?: remote
    }
}

/** What a notice offers to do: a closed set, stored by name, done by the screens. */
sealed interface NoticeAction {
    val label: String

    data class OpenFile(val location: String, override val label: String = "Open") : NoticeAction

    data class Show(val target: NoticeTarget) : NoticeAction {
        override val label: String get() = target.label
    }

    data class OpenSession(val id: String, override val label: String = "Open") : NoticeAction

    data class OpenUrl(val url: String, override val label: String = "Open Link") : NoticeAction

    data class Run(val command: NoticeCommand, override val label: String) : NoticeAction

    /** Brings back what was deleted: these items of Trash, by their ids, while it still has one of them. */
    data class Undo(val trashed: List<String>) : NoticeAction {
        override val label: String get() = "Undo"
    }
}

/** A page a notice leads to, by its name: it stands on a third of the width. */
enum class NoticeTarget(val label: String) {
    SourceControl("Source Control"),
    Terminal("Terminal"),
    Output("Output"),
    RuntimeTools("Runtime Tools"),
    Languages("Language Servers"),
    McpServers("MCP Servers"),
    Voice("Voice"),
    Assistant("Assistant"),
    /** The Assistant outside the workspace, where a chat in no workspace is (docs/design-and-navigation.md). */
    AssistantOutside("Assistant"),
}

/** Something a notice can do again, with nothing more to say. */
enum class NoticeCommand { Pull, Push, Fetch, InstallRuntime }
