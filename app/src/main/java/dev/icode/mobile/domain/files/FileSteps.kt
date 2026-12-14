package dev.icode.mobile.domain.files

/**
 * What one file operation did, step by step, so Recent, Favorites and storage scans follow it
 * (docs/workspaces-and-files.md). Each step names what is where now.
 */
sealed interface FileStep {
    /** Renamed or moved, in one place or between the two. */
    data class Moved(val from: String, val to: String) : FileStep

    /** Made: a new folder or file, a copy, an archive, what was extracted. */
    data class Made(val location: String) : FileStep

    /** Moved to Trash, as [id]: by Delete, or by Replace. */
    data class Trashed(val id: String, val from: String) : FileStep

    /** Back from Trash, where it was. */
    data class Restored(val id: String, val to: String) : FileStep

    /** An empty folder removed after a merge moved everything out of it. */
    data class Removed(val location: String) : FileStep
}

/** The paths this step touched. */
val FileStep.paths: List<String>
    get() = when (this) {
        is FileStep.Moved -> listOf(from, to)
        is FileStep.Made -> listOf(location)
        is FileStep.Trashed -> listOf(from)
        is FileStep.Restored -> listOf(to)
        is FileStep.Removed -> listOf(location)
    }
