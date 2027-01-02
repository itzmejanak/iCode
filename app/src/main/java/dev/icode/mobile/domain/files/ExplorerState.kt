package dev.icode.mobile.domain.files

/**
 * What every explorer shares (docs/workspaces-and-files.md): what is carried, the question an
 * operation waits on, and what Trash holds.
 */
data class ExplorerState(
    /** What the user carries to another place; kept until it is placed or put down, not over a restart. */
    val carried: Carried? = null,
    /** The oldest question waiting; one asked by another operation meanwhile waits behind it. */
    val question: FileConflict? = null,
    /** Both places' Trash, newest first; Shared's only with All Files Access. */
    val trash: List<TrashedItem> = emptyList(),
    /** An archive Extract waits on the password of. */
    val password: PasswordAsk? = null,
    /** Properties open, as far as they are known. */
    val facts: FileFacts? = null,
    /** Manage storage: its last scan, or the one running. */
    val storage: StorageOverview? = null,
    /** The explorers' settings, as kept: what each listing hides, and each look. */
    val settings: ExplorerSettings = ExplorerSettings(),
    /**
     * Recent: the files opened in iCode, in workspaces and on phone storage, newest first, each
     * dated when last opened or saved; a file gone left out.
     */
    val recent: List<BrowsedItem> = emptyList(),
    /** Folders pinned app-wide, in the order pinned; one gone is kept, not shown. */
    val favorites: List<FavoriteFolder> = emptyList(),
    /** The view the file explorer shows in place of a folder; none, it shows a folder. */
    val view: ExplorerView? = null,
    /** One of Manage storage's views, listed from its scan while it is shown. */
    val scanned: ScannedView? = null,
    /** The folder a page is choosing in: what comes from the phone, where a clone goes. */
    val chooser: FilesBrowserState? = null,
)

/** A folder pinned to Favorites (docs/workspaces-and-files.md): its name, where it is, and its path as the runtime names it. */
data class FavoriteFolder(val name: String, val location: String, val path: String)

/** What is to be unpacked waits on [archive]'s password, which is never kept; [tries] did not open it. */
data class PasswordAsk(val archive: String, val tries: Int = 0)
