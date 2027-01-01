package dev.icode.mobile.domain

import dev.icode.mobile.domain.files.SkippedItems
import dev.icode.mobile.domain.jobs.JobStep

// Long operations (docs/runtime-and-terminal.md): one model for every operation a user starts
// and may send to the background — its sheet, its notification and its result.

/** A long operation the user started, while it runs, or after it failed until the user has seen why. */
data class WorkTask(
    val id: Long,
    /** "Deleting…" — what the sheet's title says it is doing. */
    val title: String,
    /** What it works on, by the name the user chose it by: "node_modules". */
    val subject: String,
    /** The item in hand, as a path from the folder [subject] is in, or the step between items; null while it counts. */
    val currentItem: String? = null,
    val done: Long = 0,
    /** Null while it counts. */
    val total: Long? = null,
    val cancellable: Boolean = false,
    /** Why it stopped short; null while it runs. */
    val failure: String? = null,
    /**
     * Just started: no line and no notification yet, so what ends at once — a rename, a move to
     * Trash — never flashes one.
     */
    val quiet: Boolean = false,
    /** As a row says it: "Copying RevPlayer", and failed, "RevPlayer was not copied". */
    val running: String = "${title.removeSuffix("…")} $subject",
    val stopped: String = "$running stopped",
    /** What it works on: nothing else changes these, nor what is in or above them, until it ends. */
    val paths: List<String> = emptyList(),
    /** Asks for the same again, where it stopped short. */
    val again: ICodeIntent? = null,
    /** How it ended well; kept for its line until that is put away, or other work starts. */
    val ended: TaskEnd? = null,
) {
    /** It runs, and holds [location], or a folder above or below it. */
    fun holds(location: String): Boolean = failure == null && ended == null && paths.any { location.isAtOrUnder(it) || it.isAtOrUnder(location) }

    val fraction: Float? get() = total?.takeIf { it > 0 }?.let { (done.toFloat() / it).coerceIn(0f, 1f) }

    /** "1207 / 11813" once counted: the sheet and the notification say the same. */
    val counts: String? get() = total?.let { "$done / $it" }
}

/** How a task ended well: "RevPlayer is there", "In docs", the step after it, and any entries left out. */
data class TaskEnd(val title: String, val words: String, val next: JobStep? = null, val skipped: SkippedItems? = null)

/** "45%" for a share of the work; the one way a share is said. */
fun percentOf(fraction: Float): String = "${(fraction.coerceIn(0f, 1f) * 100).toInt()}%"
