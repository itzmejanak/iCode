package dev.icode.mobile.domain

import dev.icode.mobile.domain.files.CarryWork
import dev.icode.mobile.domain.files.Coming
import dev.icode.mobile.domain.files.CompressFormat
import dev.icode.mobile.domain.files.ConflictAnswer
import dev.icode.mobile.domain.files.ExplorerView
import dev.icode.mobile.domain.files.RenameRule
import dev.icode.mobile.domain.files.ScanScope

/**
 * What the explorers ask of their files (docs/workspaces-and-files.md), each on as many
 * items as are chosen. A change runs as a task, off the mutation lock. An answer to the question
 * never waits behind the lock: the operation asking holds what it works on.
 */
sealed interface FilesIntent : ICodeIntent {
    /** [locations] are carried to where [work] is done with them; nothing moves yet, and what was carried before is put down. */
    data class Carry(val work: CarryWork, val locations: List<String>) : FilesIntent

    /** What is carried has its place: [folder]. Among the workspaces, each folder becomes one. */
    data class PlaceHere(val folder: String) : FilesIntent

    /** Nothing is carried any more. */
    data object PutDown : FilesIntent

    /** [locations] into [folder], moved ([move]) or copied: what Place Here does, and its Retry. */
    data class Transfer(val locations: List<String>, val folder: String, val move: Boolean) : FilesIntent

    /** Folders and packed files of the phone become workspaces, each called as it is said: one job, whatever it is made of. */
    data class Import(val items: List<Coming>) : FilesIntent

    /** Each beside itself, under a free name: "name copy". */
    data class Duplicate(val locations: List<String>) : FilesIntent

    /** One [rule] renaming [locations], all in one folder, in the order shown. */
    data class RenameMany(val locations: List<String>, val rule: RenameRule) : FilesIntent

    /**
     * [locations] into one archive of [format] in the folder [into] — the one they are in when none is said — under a free
     * name: [name], or as [dev.icode.mobile.domain.files.ArchiveFormats.archiveName] says.
     */
    data class Compress(val locations: List<String>, val format: CompressFormat, val name: String? = null, val into: String? = null) : FilesIntent

    /**
     * What each archive at [locations] holds, into [folder] — the folder it is in by default — as one
     * folder or file, a name already there asked about. A 7z that is locked asks for its password first.
     */
    data class Extract(val locations: List<String>, val folder: String? = null) : FilesIntent

    /** The password of the archive asked about; once every one opens, what was asked for goes on. */
    data class Password(val text: String) : FilesIntent {
        override fun toString() = "Password"
    }

    /** What waits on a password is not unpacked after all. */
    data object DismissPassword : FilesIntent

    /** Delete: to Trash, where deleted items remain for 30 days to be restored. */
    data class Trash(val locations: List<String>) : FilesIntent

    /** Trash's items back where they were. */
    data class Restore(val ids: List<String>) : FilesIntent

    /** Confirmed first: Trash's items gone for good. */
    data class DeleteForGood(val ids: List<String>) : FilesIntent

    /** Confirmed first: all of Trash gone for good. */
    data object EmptyTrash : FilesIntent

    /** Trash opened: read again, what has been there 30 days removed. */
    data object ReadTrash : FilesIntent

    /** The question [id] answered; a null [answer] stops the operation, which keeps what it did. [forAll] answers the rest alike. */
    data class Answer(val id: Long, val answer: ConflictAnswer?, val forAll: Boolean = false) : FilesIntent

    /** What the explorers learn of their files: each on its own job, never behind the lock. */
    sealed interface Insight : FilesIntent

    /** Properties of [locations]: one item, or many; a folder's size measured while it is open. */
    data class Properties(val locations: List<String>) : Insight

    data object CloseProperties : Insight

    /** Manage storage's scan of [scope], again; one already running is replaced. */
    data class Scan(val scope: ScanScope) : Insight

    data object StopScan : Insight

    /** One of Manage storage's views listed from its scan while it is shown, following iCode's own changes. */
    data class ListView(val view: ExplorerView) : Insight

    data object CloseView : Insight

    /** The explorer's ways back: Recent and Favorites. */
    sealed interface Shortcut : FilesIntent

    /** A file opened outside the editor — a viewer, Open with — kept in Recent as the editor's are. */
    data class Opened(val location: String) : Shortcut

    /** The folder at [location] pinned to Favorites, or let go. */
    data class Favorite(val location: String, val pinned: Boolean) : Shortcut
}
