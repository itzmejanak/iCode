package dev.icode.mobile.data.files

import dev.icode.mobile.data.tasks.TaskRunner
import dev.icode.mobile.data.workspace.WorkspaceUsage
import dev.icode.mobile.domain.WorkspaceNameRules
import dev.icode.mobile.domain.files.ArchiveFormats
import dev.icode.mobile.domain.files.Carried
import dev.icode.mobile.domain.files.CarryWork
import dev.icode.mobile.domain.files.Coming
import dev.icode.mobile.domain.files.Comings
import dev.icode.mobile.domain.files.FileWords
import dev.icode.mobile.domain.files.HeldItem
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.domain.files.TrashedItem
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Why an operation cannot start now (docs/workspaces-and-files.md), each of its items checked
 * before any is touched: phone storage needs All Files Access, an item gone is said gone, nothing
 * goes inside itself, a file is never a workspace, an item in use is not moved, a running task holds
 * its paths, and Trash's own folders stay where they are. Null when it can start.
 */
internal class FileRefusals(
    private val places: FilePlaces,
    private val trash: FileTrash,
    private val tasks: TaskRunner,
    private val usage: WorkspaceUsage,
    private val follower: FileFollower,
    /** Private's top: a folder put there is a workspace. */
    private val workspaces: File,
) {
    /** [items] moved ([move]) or copied into the folder [into]. */
    fun transfer(items: List<HeldItem>, into: String, move: Boolean): String? {
        places.accessRefusal(items.map { it.location } + into)?.let { return it }
        places.of(into).folderRefusal(into)?.let { return it }
        if (trash.holds(into)) return "Only what is deleted goes in Trash"
        val asWorkspaces = into == workspaces.path
        Carried(if (move) CarryWork.Move else CarryWork.Copy, items).let { carried ->
            carried.refusal(into, asWorkspaces)?.let { return notPlaced(carried, it) }
        }
        for (item in items) {
            gone(item.location)?.let { return it }
            places.of(into).refusal(File(into, item.name).path)?.let { return it }
            if (asWorkspaces) WorkspaceNameRules.workspaceNameError(item.name)?.let { return it }
            (if (move) moving(item.location) else tasks.waitReason(item.location))?.let { return it }
            tasks.waitReason(File(into, item.name).path)?.let { return it }
        }
        return null
    }

    /** Each of [items] copied or unpacked as the workspace it is called. */
    fun import(items: List<Coming>): String? {
        places.accessRefusal(items.map { it.location })?.let { return it }
        val taken = workspaces.list().orEmpty().toMutableSet()
        for ((location, name) in items) {
            gone(location)?.let { return it }
            val source = File(location).name
            val folder = Files.isDirectory(File(location).toPath(), LinkOption.NOFOLLOW_LINKS)
            if (!Comings.fits(source, folder)) return "$source: only folders go here"
            if (!folder) ArchiveFormats.of(source)?.unreadable?.let { return it }
            Comings.problem(name, taken)?.let { return it }
            (tasks.waitReason(location) ?: tasks.waitReason(File(workspaces, name).path))?.let { return it }
            taken += name
        }
        return null
    }

    /** Each of [locations] copied beside itself. */
    fun copies(locations: List<String>): String? {
        places.accessRefusal(locations)?.let { return it }
        return locations.firstNotNullOfOrNull { location ->
            gone(location) ?: tasks.waitReason(location) ?: tasks.waitReason(File(location).parent.orEmpty())
        }
    }

    /** [items] packed into the folder [into], which the workspaces' own is not: every item there is a workspace. */
    fun packing(carried: Carried, into: String): String? {
        places.accessRefusal(carried.items.map { it.location } + into)?.let { return it }
        places.of(into).folderRefusal(into)?.let { return it }
        if (trash.holds(into)) return "Only what is deleted goes in Trash"
        carried.refusal(into, top = into == workspaces.path)?.let { return notPlaced(carried, it) }
        return copies(carried.items.map { it.location })
    }

    private fun notPlaced(carried: Carried, why: String) = "${FileWords.subject(carried.items.map { it.name })}: ${why.replaceFirstChar(Char::lowercaseChar)}"

    /** Each of [locations] renamed, moved or put in Trash where it is. */
    fun changes(locations: List<String>): String? {
        places.accessRefusal(locations)?.let { return it }
        for (location in locations) (gone(location) ?: moving(location))?.let { return it }
        return null
    }

    /** What [archive] holds, into the folder [into]. */
    fun extraction(archive: String, into: String): String? {
        places.accessRefusal(listOf(archive, into))?.let { return it }
        gone(archive)?.let { return it }
        val name = File(archive).name
        val format = ArchiveFormats.of(name) ?: return "$name is not an archive iCode opens"
        format.unreadable?.let { return it }
        places.of(into).folderRefusal(into)?.let { return it }
        if (trash.holds(into)) return "Only what is deleted goes in Trash"
        val carried = Carried(CarryWork.Unpack, listOf(HeldItem(archive, name, folder = false, workspace = false)))
        carried.refusal(into, top = into == workspaces.path)?.let { return notPlaced(carried, it) }
        return tasks.waitReason(archive) ?: tasks.waitReason(File(into, ArchiveFormats.stem(name)).path)
    }

    /** Each of [items] back where it was. */
    fun restore(items: List<TrashedItem>): String? =
        places.accessRefusal(items.map { it.from }) ?: items.firstNotNullOfOrNull { tasks.waitReason(it.from) }

    /** The [names] given in [folder] — at Private's top, workspaces' names. */
    fun workspaceNames(folder: String, names: List<String>): String? =
        if (folder == workspaces.path) names.firstNotNullOfOrNull(WorkspaceNameRules::workspaceNameError) else null

    /** Where a change says things went: "Workspaces", "This phone", or the folder's name. */
    fun nameOf(folder: String): String = when (folder) {
        workspaces.path -> StoragePlace.Private.label
        places.storage.root.path -> StoragePlace.Shared.label
        else -> File(folder).name
    }

    /** [folder] is a place's top: Private's workspaces, or phone storage's own. */
    fun isPlaceTop(folder: String): Boolean = folder == workspaces.path || folder == places.storage.root.path

    /** [location] is gone, or is no item its place lets change. */
    private fun gone(location: String): String? =
        if (!fileExists(location)) "${File(location).name} no longer exists" else places.of(location).refusal(location)

    /** Why [location] cannot move or go now: Trash's own, in use, or a whole workspace something works in. */
    private fun moving(location: String): String? =
        if (trash.holds(location)) "${File(location).name} holds iCode's Trash" else usage.holding(location, whole = follower.isWorkspace(location))
}
