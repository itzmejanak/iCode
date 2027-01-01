package dev.icode.mobile.data.files

import dev.icode.mobile.domain.files.TrashedItem

/**
 * Shared Trash/Restore entry point for the assistant and coding agents (Behind the Pages, 2.8):
 * calls the exact same refusals, operator, change log, and refresh path as the item sheet.
 */
internal interface AssistantFileTrash {
    suspend fun trashDirect(locations: List<String>): List<TrashedItem>
    suspend fun listTrash(): List<TrashedItem>

    /** What Trash holds as [id]: where it was says what bringing it back reaches. */
    fun inTrash(id: String): TrashedItem?
    suspend fun restoreDirect(ids: List<String>): List<TrashedItem>
}
