package dev.icode.mobile.domain

import dev.icode.mobile.domain.files.BrowsedItem
import dev.icode.mobile.domain.files.FileFolders

/** The best [entries], of [total] that matched. */
data class RankedFiles(val entries: List<IndexedFile>, val total: Int) {
    val truncated: Boolean get() = total > entries.size
}

/** Ranking, recent-file selection, and relative folder labels shared by Quick Open surfaces. */
object QuickOpenRules {
    /** Result cap keeps the list responsive on large workspaces. */
    const val MAX_FILE_RESULTS = 50

    /**
     * Match on file name first, then on its path in the workspace ([root]) — never the phone's folders
     * iCode keeps it in, which every file shares — keeping the index's order among equals.
     */
    fun rankFiles(files: List<IndexedFile>, query: String, root: String? = null): RankedFiles {
        val trimmed = query.trim()
        val ranked = if (trimmed.isEmpty()) {
            files
        } else {
            val needle = trimmed.lowercase()
            files.asSequence()
                .mapIndexed { index, file -> Triple(file, score(file, needle, root), index) }
                .filter { (_, score, _) -> score > 0 }
                .sortedWith(compareByDescending<Triple<IndexedFile, Int, Int>> { it.second }.thenBy { it.third })
                .map { it.first }
                .toList()
        }
        return RankedFiles(ranked.take(MAX_FILE_RESULTS), ranked.size)
    }

    /** Recent files in [root], then open documents in [root], falling back to the head of [fileIndex]. */
    fun recentWorkspaceFiles(
        recent: List<BrowsedItem>,
        openDocuments: List<OpenDocument>,
        fileIndex: List<IndexedFile>,
        root: String?,
        limit: Int = 8,
    ): List<IndexedFile> {
        val seen = mutableSetOf<String>()
        val collected = mutableListOf<IndexedFile>()
        recent.forEach { item ->
            if (FileFolders.relative(item.location, root) != null && seen.add(item.location)) {
                collected += IndexedFile(item.name, item.location)
            }
        }
        openDocuments.forEach { doc ->
            if (FileFolders.relative(doc.location, root) != null && seen.add(doc.location)) {
                collected += IndexedFile(doc.name, doc.location)
            }
        }
        if (collected.isEmpty()) return fileIndex.take(limit)
        return collected.take(limit)
    }

    /** Parent folder of [path] relative to [root], keeping up to [maxSegments] trailing segments. */
    fun relativeFolder(path: String, root: String?, maxSegments: Int = 2): String {
        val rel = FileFolders.relative(path, root) ?: return ""
        val slash = rel.lastIndexOf('/')
        if (slash <= 0) return ""
        val segments = rel.substring(0, slash).split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return ""
        return if (segments.size <= maxSegments) segments.joinToString("/")
        else "…/" + segments.takeLast(maxSegments).joinToString("/")
    }

    private fun score(file: IndexedFile, needle: String, root: String?): Int {
        val name = file.name.lowercase()
        val path = (FileFolders.relative(file.path, root) ?: file.path).lowercase()
        return when {
            name == needle -> 100
            name.startsWith(needle) -> 80
            name.contains(needle) -> 60
            path.contains(needle) -> 30
            else -> 0
        }
    }
}
