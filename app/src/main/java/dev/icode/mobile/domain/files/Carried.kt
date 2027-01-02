package dev.icode.mobile.domain.files

import dev.icode.mobile.domain.isAtOrUnder

/** One item carried: [workspace] when it is a whole workspace, not something in one. */
data class HeldItem(val location: String, val name: String, val folder: Boolean, val workspace: Boolean)

/** What is done with what is carried once it has its place. */
sealed interface CarryWork {
    val verb: String

    data object Copy : CarryWork {
        override val verb = "Copy"
    }

    data object Move : CarryWork {
        override val verb = "Move"
    }

    /** All of it into one file of [format], called [name]. */
    data class Pack(val format: CompressFormat, val name: String) : CarryWork {
        override val verb = "Pack"
    }

    /** What is in each of the packed files. */
    data object Unpack : CarryWork {
        override val verb = "Unpack"
    }
}

/**
 * What the user carries to another place (docs/workspaces-and-files.md): one thing at a time, over both places and every
 * page that lists files, until it is placed or put down. Here stands where it may go, and what happens there: the line at
 * the foot says it before the tap, and the operation itself asks the same.
 */
data class Carried(val work: CarryWork, val items: List<HeldItem>) {
    /** "Copy README.md", "Move 3 items". */
    val title: String get() = "${work.verb} ${FileWords.subject(items.map { it.name })}"

    private val makesCopies get() = work == CarryWork.Copy

    private fun from(folder: String) = items.all { it.location.substringBeforeLast('/') == folder }

    /** What it gives where it is placed is a file: a file itself, a packed one, or the one file a `.gz` holds. */
    private val givesFiles get() = when (work) {
        is CarryWork.Pack -> true
        CarryWork.Unpack -> items.any { ArchiveFormats.of(it.name)?.single == true }
        CarryWork.Copy, CarryWork.Move -> items.any { !it.folder }
    }

    /** Why it cannot go into [folder], or null when it can. [top]: the folder of the workspaces, where every folder is one. */
    fun refusal(folder: String, top: Boolean): String? = when {
        top && givesFiles -> "Only folders go here"
        work == CarryWork.Move && from(folder) -> "It is here already"
        (work == CarryWork.Move || makesCopies) && items.any { folder.isAtOrUnder(it.location) } -> "Not into itself"
        else -> null
    }

    /** What happens in [folder], called [name]: "To docs", "Becomes a workspace". */
    fun there(folder: String, name: String, top: Boolean): String = when {
        makesCopies && from(folder) -> "A second one, right here"
        top && items.all { it.workspace } -> "To $name"
        top -> if (items.size == 1) "Becomes a workspace" else "Each becomes a workspace"
        else -> "To $name"
    }
}
