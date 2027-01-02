package dev.icode.mobile.domain

import dev.icode.mobile.domain.files.FilesRules

// The workspace list (docs/workspaces-and-files.md): the one list of workspaces, as the home screen
// and Storage settings show it; the Workspaces page orders and finds it as a file explorer (FilesRules).

object WorkspaceListRules {
    /** How many the home screen lists, as VS Code's welcome page lists its recent folders. */
    const val RECENT_ON_HOME = 5

    /** The home screen's window on the list: the most recently opened. */
    fun recent(workspaces: List<WorkspaceSummary>): List<WorkspaceSummary> =
        workspaces.sortedByDescending { it.lastOpenedAt }.take(RECENT_ON_HOME)

    /** Every workspace with [part] in its name, the one opened last first. */
    fun named(workspaces: List<WorkspaceSummary>, part: String): List<WorkspaceSummary> =
        workspaces.filter { it.name.contains(part.trim(), ignoreCase = true) }.sortedByDescending { it.lastOpenedAt }

    /**
     * "3 workspaces · 1.2 GB": the total only once every one is measured whole — a partial sum
     * would be a number nobody measured.
     */
    fun summary(workspaces: List<WorkspaceSummary>, sizes: Map<String, StorageMeasurement>): String {
        val count = countOf(workspaces.size, "workspace")
        val measured = workspaces.mapNotNull { sizes[it.location] }
        if (workspaces.isEmpty() || measured.size != workspaces.size || measured.any { it.bytes == null || it.truncated }) return count
        val bytes = measured.sumOf { it.bytes!! }
        return "$count · ${ByteSize.format(bytes)}"
    }
}

/** A measured size in the words every screen uses: the Storage and Runtime settings, the Workspaces page. */
fun storageSizeLabel(measurement: StorageMeasurement?): String = when {
    measurement == null -> "Measuring…"
    measurement.truncated -> "Size exceeds scan limit"
    measurement.bytes == null -> "Size unavailable"
    else -> ByteSize.format(measurement.bytes)
}
