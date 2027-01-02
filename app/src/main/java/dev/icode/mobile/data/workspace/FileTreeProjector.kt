package dev.icode.mobile.data.workspace

import dev.icode.mobile.domain.CompactFolders
import dev.icode.mobile.domain.FileEntry
import dev.icode.mobile.domain.FileKind

internal data class DocumentNode(
    val name: String,
    val location: String,
    val kind: FileKind,
)

internal fun projectVisibleFiles(
    rootLocation: String,
    childrenByParent: Map<String, List<DocumentNode>>,
    expandedLocations: Set<String>,
): List<FileEntry> {
    val visible = mutableListOf<FileEntry>()
    val visited = mutableSetOf<String>()

    fun appendChildren(parentLocation: String, depth: Int) {
        if (!visited.add(parentLocation)) return
        childrenByParent[parentLocation].orEmpty().forEach { node ->
            if (node.kind == FileKind.Folder) {
                val chain = CompactFolders.compact(
                    start = node,
                    nameOf = { it.name },
                    keyOf = { it.location },
                    singleChildFolderOf = { folder ->
                        val kids = childrenByParent[folder.location]
                        if (kids != null && kids.size == 1 && kids[0].kind == FileKind.Folder && kids[0].location !in visited) kids[0] else null
                    },
                )
                val leaf = chain.leaf
                val expanded = leaf.location in expandedLocations
                visible += FileEntry(
                    name = chain.name,
                    path = leaf.location,
                    kind = FileKind.Folder,
                    depth = depth,
                    expanded = expanded,
                )
                if (expanded) appendChildren(leaf.location, depth + 1)
            } else {
                visible += FileEntry(
                    name = node.name,
                    path = node.location,
                    kind = FileKind.File,
                    depth = depth,
                    expanded = false,
                )
            }
        }
    }

    appendChildren(rootLocation, depth = 0)
    return visible
}
