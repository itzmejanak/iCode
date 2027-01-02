package dev.icode.mobile.domain.files

import dev.icode.mobile.domain.WorkspaceNameRules

/** A folder or a packed file of the phone that becomes a workspace, called [name] (docs/workspaces-and-files.md). */
data class Coming(val location: String, val name: String)

/** What may become a workspace, and under which name: the page "From this phone" and the job itself ask the same. */
object Comings {
    /** It stands among what can be chosen: a folder, or a packed one. An app or one compressed file is neither. */
    fun fits(name: String, folder: Boolean): Boolean =
        folder || ArchiveFormats.of(name)?.let { !it.single && FileCategories.of(name) == FileCategory.Archives } == true

    /** Why [chosen] cannot come: a packed one iCode does not open. */
    fun refusal(chosen: List<BrowsedItem>): String? = chosen.firstNotNullOfOrNull { item -> if (item.folder) null else ArchiveFormats.of(item.name)?.unreadable }

    /** The name [name] gives its workspace: a folder's own, a packed one's without its ending. */
    fun nameOf(name: String, folder: Boolean): String = if (folder) name else ArchiveFormats.stem(name)

    /** Why a workspace cannot be called [name], beside those [taken]; null when it can. */
    fun problem(name: String, taken: Set<String>): String? = WorkspaceNameRules.newWorkspaceError(name) { it in taken }

    /** Why each of [names] cannot be, given together; null for those that can. */
    fun problems(names: List<String>, taken: Set<String>): List<String?> =
        names.map { name -> problem(name, taken) ?: "Two of them are called $name".takeIf { names.count { it == name } > 1 } }

    /** [wanted] as they can be, given together: each as it is, or the free name proposed for it — "notes-2" beside "notes", "config" for ".config". */
    fun proposed(wanted: List<String>, taken: Set<String>): List<String> {
        val used = taken.toMutableSet()
        return wanted.map { name ->
            val plain = name.trim().trimStart('.').ifEmpty { "workspace" }
            val free = if (plain !in used) plain else generateSequence(2) { it + 1 }.map { "$plain-$it" }.first { it !in used }
            free.also { used += it }
        }
    }
}

/** What stands at the foot of "From this phone": what its button does now, and [go], what it says; off where [can] is false. */
data class ComingFoot(val words: String, val go: String, val can: Boolean, val refused: Boolean = false) {
    companion object {
        /** In the folder [name], at the phone's [top] or below, with [chosen] ticked; null while nothing is being chosen. */
        fun of(name: String, top: Boolean, chosen: List<BrowsedItem>?): ComingFoot {
            val refusal = chosen?.let(Comings::refusal)
            return when {
                chosen == null && top -> ComingFoot("Open the folder you want", COPY, can = false)
                chosen == null -> ComingFoot("$name becomes a workspace", COPY, can = true)
                refusal != null -> ComingFoot(refusal, COPY, can = false, refused = true)
                chosen.isEmpty() -> ComingFoot("Choose what becomes a workspace", COPY, can = false)
                chosen.size > 1 -> ComingFoot("Each becomes a workspace", "$COPY ${chosen.size}", can = true)
                chosen.single().folder -> ComingFoot("${chosen.single().name} becomes a workspace", COPY, can = true)
                else -> ComingFoot("It is unpacked", "Unpack In", can = true)
            }
        }

        private const val COPY = "Copy In"
    }
}
