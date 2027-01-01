package dev.icode.mobile.data.files

import dev.icode.mobile.data.storage.PhoneStorage
import dev.icode.mobile.data.storage.WorkspacePaths
import java.io.File

/**
 * iCode's two places (docs/workspaces-and-files.md): Private, its workspaces, and Shared, phone
 * storage — the files of each, and which one a location is in.
 */
internal class FilePlaces(val workspaces: File, val storage: PhoneStorage) {
    private val paths = WorkspacePaths(workspaces)

    /** [location] as the screens show it: a workspace's by its runtime path, the phone's as it is. */
    fun shown(location: String): String = paths.runtimePathOf(location)

    val privateFiles = PlaceFiles(workspaces, gitOwnsDotGit = true)
    val sharedFiles = PlaceFiles(storage.root, gitOwnsDotGit = false)

    /** The place [location] is in: Shared's when it is on phone storage, else Private's, which refuses what is outside it. */
    fun of(location: String): PlaceFiles = if (storage.contains(location)) sharedFiles else privateFiles

    /** Why [locations] cannot be changed now — on phone storage, without All Files Access — or null. */
    fun accessRefusal(locations: Collection<String>): String? = NO_ACCESS.takeIf { locations.any(storage::contains) && !storage.hasAccess() }

    companion object {
        const val NO_ACCESS = "Allow access to phone storage first"
    }
}
