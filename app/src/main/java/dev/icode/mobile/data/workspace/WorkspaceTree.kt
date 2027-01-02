package dev.icode.mobile.data.workspace

import dev.icode.mobile.data.git.GitWorkspaceSnapshot
import dev.icode.mobile.domain.isAtOrUnder
import dev.icode.mobile.domain.relocated
import dev.icode.mobile.domain.FileEntry
import dev.icode.mobile.domain.FileKind
import dev.icode.mobile.domain.GitTreeStatus
import dev.icode.mobile.domain.notices.WorkspaceNotices
import java.io.File

/**
 * The Explorer's tree of the open workspace: folders read so far, which
 * are expanded, and the rows that makes — each marked with its Git status;
 * hidden files listed as the setting says.
 *
 * Its own lock keeps taps responsive outside the gateway's slow Git mutation
 * queue while still serializing two folder reads and a concurrent refresh.
 */
internal class WorkspaceTree(
    private val stateHolder: ICodeStateHolder,
    source: WorkspaceFileSource,
    private val store: WorkspaceStore? = null,
    private val ignoredFor: suspend (root: String, workTree: String?, paths: List<String>) -> Set<String> = { _, _, _ -> emptySet() },
    private val listChildren: (String) -> List<DocumentNode> = { source.listChildren(it, stateHolder.current.explorer.settings.showHidden) },
) {
    private val treeLock = Any()
    private val childrenByParent = mutableMapOf<String, List<DocumentNode>>()
    private val expanded = mutableSetOf<String>()
    private var currentRoot: String? = null

    /** No workspace is open. */
    fun clear() = synchronized(treeLock) {
        currentRoot = null
        childrenByParent.clear()
        expanded.clear()
    }

    /** A newly opened workspace: its top level, single-child folder chains, and any saved expanded folders. */
    fun reset(root: String, children: List<DocumentNode>) = synchronized(treeLock) {
        currentRoot = root
        childrenByParent.clear()
        expanded.clear()
        childrenByParent[root] = children
        peekChains(children)
        val saved = store?.loadExpandedFolders(root).orEmpty()
        if (saved.isNotEmpty()) {
            val valid = saved.filter { it != root && it.isAtOrUnder(root) && File(it).isDirectory }.distinct().take(MAX_EXPANDED)
            valid.forEach { folder ->
                var ancestor = File(folder).parent
                val missing = mutableListOf<String>()
                while (ancestor != null && ancestor != root && ancestor.isAtOrUnder(root)) {
                    missing += ancestor
                    ancestor = File(ancestor).parent
                }
                missing.asReversed().forEach { dir ->
                    if (dir !in childrenByParent) {
                        runCatching { listChildren(dir) }.getOrNull()?.let { kids ->
                            childrenByParent[dir] = kids
                            peekChains(kids)
                        }
                    }
                }
                runCatching { listChildren(folder) }.getOrNull()?.let { kids ->
                    childrenByParent[folder] = kids
                    peekChains(kids)
                    expanded += folder
                }
            }
            if (expanded.size != saved.size) persistLocked(root)
        }
    }

    /** Paths currently visible in the projected tree, for batched `git check-ignore`. */
    fun visiblePaths(root: String): List<String> = synchronized(treeLock) {
        projectVisibleFiles(root, childrenByParent, expanded).map { it.path }
    }

    /** The visible rows, ignored state and Git status included. */
    fun rows(root: String, gitState: GitWorkspaceSnapshot, ignored: Set<String> = emptySet()): List<FileEntry> {
        val visible = synchronized(treeLock) {
            projectVisibleFiles(root, childrenByParent, expanded)
        }
        return decorate(visible, gitState, ignored)
    }

    suspend fun toggle(root: String, location: String) {
        val error = synchronized(treeLock) {
            if (root != currentRoot) return@synchronized null
            if (expanded.remove(location)) {
                persistLocked(root)
                return@synchronized null
            }
            runCatching {
                if (location !in childrenByParent) readWithChains(location)
                else peekChains(childrenByParent[location].orEmpty())
                expanded.remove(location)
                expanded += location
                persistLocked(root)
            }.exceptionOrNull()
        }
        if (error != null) stateHolder.tell(WorkspaceNotices.folderUnread(stateHolder.current, location), "workspace", error)
        publishRows(root)
    }

    suspend fun collapseAll(root: String) {
        val changed = synchronized(treeLock) {
            if (root != currentRoot) return@synchronized false
            expanded.clear()
            persistLocked(root)
            true
        }
        if (changed) publishRows(root)
    }

    /**
     * Reads again the top level and every expanded folder. A folder deleted
     * meanwhile — by an agent, say — is simply no longer shown open, rather
     * than failing the refresh. Throws when one that exists cannot be read.
     */
    fun reload(root: String) = synchronized(treeLock) {
        if (root != currentRoot) return@synchronized
        val pruned = expanded.removeAll { !File(it).isDirectory }
        childrenByParent.keys.retainAll { it == root || it in expanded }
        readWithChains(root)
        expanded.toList().forEach(::readWithChains)
        if (pruned) persistLocked(root)
    }

    /** Reads [parent] again after something was created in it, and shows it expanded. */
    fun reloadFolder(root: String, parent: String) = synchronized(treeLock) {
        if (root != currentRoot) return@synchronized
        readWithChains(parent)
        if (parent != root) {
            expanded.remove(parent)
            expanded += parent
            persistLocked(root)
        }
    }

    /** Open folders stay open when they, or a folder above them, are renamed or moved. */
    fun relocate(from: String, to: String) = synchronized(treeLock) {
        val moved = expanded.filter { it.isAtOrUnder(from) }
        expanded.removeAll(moved.toSet())
        moved.forEach { expanded += it.relocated(from, to) }
        currentRoot?.let(::persistLocked)
    }

    private suspend fun publishRows(root: String) {
        if (!synchronized(treeLock) { root == currentRoot }) return
        val ignored = ignoredFor(root, stateHolder.current.gitRepository?.workTreePath, visiblePaths(root))
        stateHolder.update { snapshot ->
            if (snapshot.activeWorkspaceLocation != root) snapshot
            else snapshot.copy(
                files = rows(root, GitWorkspaceSnapshot(snapshot.gitRepository, snapshot.gitChanges), ignored),
            )
        }
    }

    private fun readWithChains(location: String) {
        val kids = listChildren(location)
        childrenByParent[location] = kids
        peekChains(kids)
    }

    private fun peekChains(nodes: List<DocumentNode>) {
        nodes.filter { it.kind == FileKind.Folder }.forEach { folder ->
            var current = folder.location
            var depth = 0
            while (depth < MAX_COMPACT_DEPTH) {
                val kids = runCatching { listChildren(current) }.getOrNull() ?: break
                childrenByParent[current] = kids
                if (kids.size != 1 || kids[0].kind != FileKind.Folder) break
                current = kids[0].location
                depth++
            }
        }
    }

    private fun persistLocked(root: String) {
        runCatching { store?.saveExpandedFolders(root, expanded.toList().takeLast(MAX_EXPANDED)) }
    }

    private fun decorate(files: List<FileEntry>, gitState: GitWorkspaceSnapshot, ignored: Set<String>): List<FileEntry> {
        val marked = if (ignored.isEmpty()) files else files.map { if (it.path in ignored) it.copy(ignored = true) else it }
        val repository = gitState.repository ?: return marked
        val statuses = gitState.changes.associate { change ->
            val target = File(repository.workTreePath, change.path)
            val key = runCatching { target.canonicalPath }.getOrElse { target.absolutePath }
            key to change.status
        }
        return GitTreeStatus.decorate(marked, statuses).map { if (it.ignored) it.copy(gitStatus = null) else it }
    }

    private companion object {
        const val MAX_EXPANDED = 200
        const val MAX_COMPACT_DEPTH = 32
    }
}
