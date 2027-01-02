package dev.icode.mobile.domain

/** One place jumped from in the editor: file location, 0-based line, and 0-based column. */
data class EditorPlace(val location: String, val line: Int, val column: Int = 0)

/** Immutable workspace-scoped stack of up to [MAX_PLACES] jump-back places. */
data class EditorJumpStack(val places: List<EditorPlace> = emptyList()) {
    val isNotEmpty: Boolean get() = places.isNotEmpty()

    fun push(place: EditorPlace): EditorJumpStack {
        if (places.lastOrNull() == place) return this
        val next = places + place
        return copy(places = if (next.size > MAX_PLACES) next.takeLast(MAX_PLACES) else next)
    }

    fun pop(): Pair<EditorPlace, EditorJumpStack>? =
        places.lastOrNull()?.let { it to copy(places = places.dropLast(1)) }

    companion object {
        const val MAX_PLACES = 50
    }
}
