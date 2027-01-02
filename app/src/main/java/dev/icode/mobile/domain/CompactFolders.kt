package dev.icode.mobile.domain

/**
 * Shared folder-compaction rule used by both Source Control's change tree and the Explorer's file tree:
 * collapses any chain of folders where each holds only a single child folder into one `a/b/c` row.
 */
object CompactFolders {
    data class Chain<T>(val leaf: T, val name: String, val visited: List<T>)

    fun <T> compact(
        start: T,
        nameOf: (T) -> String,
        keyOf: (T) -> String,
        singleChildFolderOf: (T) -> T?,
        maxDepth: Int = 32,
    ): Chain<T> {
        val seen = mutableSetOf(keyOf(start))
        val visited = mutableListOf(start)
        var current = start
        val name = StringBuilder(nameOf(start))
        while (visited.size < maxDepth) {
            val next = singleChildFolderOf(current) ?: break
            if (!seen.add(keyOf(next))) break
            current = next
            visited += current
            name.append('/').append(nameOf(current))
        }
        return Chain(current, name.toString(), visited)
    }
}
