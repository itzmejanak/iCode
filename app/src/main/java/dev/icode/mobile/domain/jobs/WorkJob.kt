package dev.icode.mobile.domain.jobs

import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.files.SkippedItems
import dev.icode.mobile.domain.percentOf

/** What a job is about: its icon. */
enum class JobKind { Linux, Tools, Agent, Voice, Update, Git, Files }

/** [Ready] waits for the user's last step, as an update does for Install; [Done] is over, and says so once. */
enum class JobState { Running, Waiting, Ready, Done, Failed }

/** The one thing that helps, or finishes it: "Retry", "Install". */
data class JobStep(val label: String, val intent: ICodeIntent)

/**
 * One job (docs/runtime-and-terminal.md): work with an end that outlives its page — an install, a download, a clone,
 * a copy. Whoever does the work keeps its own state; this is how Downloads, the news line, the terminal sheet and the
 * phone's notifications all see it ([WorkJobs]).
 */
data class WorkJob(
    /** Stable while it lasts: `git`, `runtime`, `task:12`. */
    val id: String,
    val kind: JobKind,
    val state: JobState,
    /** "Cloning icode-web"; failed, "icode-web was not cloned". */
    val title: String,
    /** How far it is, "14 of 41 MB", or the step it is at; failed, why. */
    val words: String,
    /** What is in hand: a file, a package. */
    val item: String? = null,
    /** 0..1 where it is measured. */
    val fraction: Float? = null,
    /** "1207 / 11813" where the work counts. */
    val counts: String? = null,
    /** Its own words, for the terminal sheet. */
    val output: List<String> = emptyList(),
    val place: BackgroundPlace,
    /** Null where stopping leaves things worse than finishing. */
    val stop: ICodeIntent? = null,
    val next: JobStep? = null,
    /** Puts one away that failed or is done. */
    val putAway: ICodeIntent? = null,
    /** Named entries skipped during a completed copy or unpack, when any stayed out. */
    val skipped: SkippedItems? = null,
) {
    /** What is in hand, for its notification: a file by its path, else the step with its package. */
    val detail: String get() = if (kind == JobKind.Files) item ?: words else listOfNotNull(words, item).joinToString(", ")

    /** "52%", "5 / 9", "Ready": how it stands, in a word. */
    val readout: String get() = when (state) {
        JobState.Failed -> "Failed"
        JobState.Ready -> "Ready"
        JobState.Done -> "Done"
        JobState.Waiting -> "Waiting"
        JobState.Running -> fraction?.let(::percentOf) ?: counts ?: "…"
    }
}
