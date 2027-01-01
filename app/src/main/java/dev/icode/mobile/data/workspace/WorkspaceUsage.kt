package dev.icode.mobile.data.workspace

import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.OpenDocument
import dev.icode.mobile.domain.files.ItemInUse
import java.io.File

/**
 * One answer to "may this change now?" (docs/workspaces-and-files.md), asked before anything renames, moves or deletes a
 * workspace or an item in one: the same [ItemInUse] its sheet greys by, and a file whose recovery question is still open.
 */
internal class WorkspaceUsage(private val stateHolder: ICodeStateHolder, private val blockingEdits: (location: String) -> OpenDocument?) {
    /** Why [location] cannot change now, or null; [whole] when it is a workspace itself. */
    fun holding(location: String, whole: Boolean): String? =
        ItemInUse.of(stateHolder.current, location, whole, where = "in ${File(location).name}")?.sentence ?: unanswered(location)

    /**
     * Why what is at or under [location] cannot be replaced or moved now — text not saved in an open file, or kept from
     * before — or null. An operation already running asks it of what it meets.
     */
    fun edited(location: String): String? = ItemInUse.notSaved(stateHolder.current, location)?.sentence ?: unanswered(location)

    private fun unanswered(location: String): String? =
        blockingEdits(location)?.let { ItemInUse.notSaved(listOf(it.name), ICodeIntent.OpenFile(it.location)).sentence }
}
