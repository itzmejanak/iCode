package dev.icode.mobile.domain.files

import dev.icode.mobile.domain.countOf

/**
 * How an operation is said on Notifications (docs/workspaces-and-files.md). One item by its name,
 * more by how many.
 */
object FileWords {
    /** "README.md", or "3 items". */
    fun subject(names: List<String>): String = names.singleOrNull() ?: countOf(names.size, "item")

    fun trashed(names: List<String>): String = "Moved ${subject(names)} to Trash"

    fun restored(names: List<String>): String = "Restored ${subject(names)}"

    fun moved(names: List<String>, into: String): String = "Moved ${subject(names)} to $into"

    fun copied(names: List<String>, into: String): String = "Copied ${subject(names)} to $into"

    fun duplicated(names: List<String>): String = "Duplicated ${subject(names)}"

    fun renamed(from: String, to: String): String = "Renamed $from to $to"

    fun renamedMany(count: Int): String = "Renamed ${countOf(count, "item")}"

    fun made(name: String, folder: Boolean): String = "Made ${if (folder) "folder" else "file"} $name"

    fun compressed(names: List<String>, archive: String): String = "Compressed ${subject(names)} into $archive"

    fun extracted(archive: String): String = "Extracted $archive"
}

/** A file operation run as a task: its sheet's title; what it stopped short of is told as a notice (FileNotices.stopped). */
enum class FileTask(val title: String) {
    Move("Moving…"),
    Copy("Copying…"),
    Duplicate("Duplicating…"),
    Rename("Renaming…"),
    Trash("Moving to Trash…"),
    Restore("Restoring…"),
    Compress("Compressing…"),
    Extract("Extracting…"),
    DeleteForGood("Deleting…"),
}
