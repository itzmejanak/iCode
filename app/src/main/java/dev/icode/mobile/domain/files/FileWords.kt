package dev.icode.mobile.domain.files

import dev.icode.mobile.domain.countOf

/**
 * How an operation is said on Notifications (docs/workspaces-and-files.md). One item by its name,
 * more by how many.
 */
object FileWords {
    /** "README.md", or "3 items". */
    fun subject(names: List<String>, each: String = "item"): String = names.singleOrNull() ?: countOf(names.size, each)

    fun trashed(names: List<String>): String = "Moved ${subject(names)} to Trash"

    /** What was placed, in its line: "RevPlayer is there", "3 workspaces are there" for what [each] is. */
    fun there(names: List<String>, each: String = "item"): String = "${subject(names, each)} ${if (names.size == 1) "is" else "are"} there"

    /** The same, as it stands now: "legacy-plugin is in Trash". */
    fun inTrash(names: List<String>, each: String = "item"): String = "${subject(names, each)} ${if (names.size == 1) "is" else "are"} in Trash"

    fun restored(names: List<String>): String = "Restored ${subject(names)}"

    fun moved(names: List<String>, into: String): String = "Moved ${subject(names)} to $into"

    fun copied(names: List<String>, into: String): String = "Copied ${subject(names)} to $into"

    fun duplicated(names: List<String>): String = "Duplicated ${subject(names)}"

    fun renamed(from: String, to: String): String = "Renamed $from to $to"

    fun renamedMany(count: Int): String = "Renamed ${countOf(count, "item")}"

    fun made(name: String, folder: Boolean): String = "Made ${if (folder) "folder" else "file"} $name"

    fun madeWorkspace(name: String): String = "Made workspace $name"

    fun compressed(names: List<String>, archive: String): String = "Packed ${subject(names)} into $archive"

    fun extracted(archive: String): String = "Unpacked $archive"
}

/** A file operation run as a task: its sheet's title; what it stopped short of is told as a notice (FileNotices.stopped). */
enum class FileTask(val title: String, private val done: String) {
    Move("Moving…", "moved"),
    Copy("Copying…", "copied"),
    Duplicate("Duplicating…", "duplicated"),
    Rename("Renaming…", "renamed"),
    Trash("Moving to Trash…", "moved to Trash"),
    Restore("Restoring…", "restored"),
    Compress("Packing…", "packed"),
    Extract("Unpacking…", "unpacked"),
    DeleteForGood("Deleting…", "deleted");

    /** "Copying RevPlayer", "Moving 3 items to Trash". */
    fun running(subject: String): String = if (this == Trash) "Moving $subject to Trash" else "${title.removeSuffix("…")} $subject"

    /** "RevPlayer was not copied", "3 items were not copied". */
    fun stopped(subject: String): String = "$subject ${if (SEVERAL.matches(subject)) "were" else "was"} not $done"

    private companion object {
        val SEVERAL = Regex("\\d+ items")
    }
}
