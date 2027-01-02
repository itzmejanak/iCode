package dev.icode.mobile.data.git

import java.io.File

/**
 * Caches `git check-ignore` answers for the active repository work tree so scrolling or toggling folders
 * never spawns repeat Git calls for paths already checked. Any `.gitignore` or `.git/info/exclude`
 * change invalidates the cache.
 */
internal class GitIgnoreCache(
    private val git: GitWorkspaceOperations,
) {
    private val lock = Any()
    private var cachedWorkTree: String? = null
    private var cachedStamp: String = ""
    private val checked = mutableSetOf<String>()
    private val ignored = mutableSetOf<String>()

    suspend fun ignoredFor(workspacePath: String, workTree: String?, visiblePaths: List<String>): Set<String> {
        if (workTree == null || visiblePaths.isEmpty()) return emptySet()
        val canonicalTree = canonicalOf(workTree)
        val treePrefix = canonicalTree.trimEnd('/') + "/"
        val currentStamp = stamp(canonicalTree, visiblePaths)
        val candidates = visiblePaths.mapNotNull { host ->
            val canonical = canonicalOf(host)
            if (canonical.startsWith(treePrefix)) host to canonical.removePrefix(treePrefix) else null
        }
        if (candidates.isEmpty()) return emptySet()
        val unchecked = synchronized(lock) {
            if (cachedWorkTree != canonicalTree || cachedStamp != currentStamp) {
                cachedWorkTree = canonicalTree
                cachedStamp = currentStamp
                checked.clear()
                ignored.clear()
            }
            candidates.filter { it.second !in checked }.map { it.second }.distinct()
        }
        if (unchecked.isNotEmpty()) {
            val found = git.ignoredPaths(workspacePath, unchecked)
            synchronized(lock) {
                if (cachedWorkTree == canonicalTree && cachedStamp == currentStamp) {
                    checked += unchecked
                    ignored += found
                }
            }
        }
        return synchronized(lock) {
            if (cachedWorkTree != canonicalTree || cachedStamp != currentStamp) emptySet()
            else candidates.filter { it.second in ignored }.mapTo(mutableSetOf()) { it.first }
        }
    }

    fun clear() = synchronized(lock) {
        cachedWorkTree = null
        cachedStamp = ""
        checked.clear()
        ignored.clear()
    }

    private fun stamp(canonicalTree: String, visiblePaths: List<String>): String {
        val watch = linkedSetOf(
            File(canonicalTree, ".gitignore"),
            File(canonicalTree, ".git/info/exclude"),
        )
        val visitedDirs = mutableSetOf<String>()
        visiblePaths.forEach { path ->
            var dir = File(path).parentFile
            while (dir != null && dir.path.startsWith(canonicalTree) && visitedDirs.add(dir.path)) {
                watch += File(dir, ".gitignore")
                if (dir.path == canonicalTree) break
                dir = dir.parentFile
            }
        }
        return watch.joinToString("|") { file ->
            if (file.isFile) "${file.path}:${file.length()}:${file.lastModified()}" else "${file.path}:-"
        }
    }

    private fun canonicalOf(path: String): String =
        runCatching { File(path).canonicalPath }.getOrElse { File(path).absolutePath }
}
