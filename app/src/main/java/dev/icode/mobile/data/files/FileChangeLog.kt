package dev.icode.mobile.data.files

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.files.FileStep
import dev.icode.mobile.domain.notices.FileNotices

/**
 * Records completed file operations so Recent, Favorites and storage scans follow each step, and
 * keeps a silent Done notice on the Notifications page (docs/workspaces-and-files.md).
 */
internal class FileChangeLog(
    private val stateHolder: ICodeStateHolder,
    private val changed: (List<FileStep>) -> Unit = {},
) {
    /** [steps] completed, described as [line]: ignored when nothing changed. */
    suspend fun record(line: String, steps: List<FileStep>) {
        if (steps.isEmpty()) return
        changed(steps)
        val place = FileNotices.placeOf(stateHolder.current, steps)
        stateHolder.tell(FileNotices.changed(line, place, steps))
    }
}
