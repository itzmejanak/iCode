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

/** Tracks current editor location, jump-back stack, and one-shot target-matched pop suppression. */
data class EditorJumpTracker(
    val stack: EditorJumpStack = EditorJumpStack(),
    val currentLocation: String? = null,
    val suppressedTarget: EditorPlace? = null,
) {
    val hasJumpBack: Boolean get() = stack.isNotEmpty

    fun activeAt(location: String?): EditorJumpTracker = copy(currentLocation = location)

    fun push(place: EditorPlace): EditorJumpTracker = copy(stack = stack.push(place))

    fun pop(): Pair<EditorPlace, EditorJumpTracker>? = stack.pop()?.let { (place, next) ->
        place to copy(stack = next, suppressedTarget = place)
    }

    fun recordJumpTo(
        targetLocation: String,
        targetLineOneBased: Int?,
        fromLine: Int,
        fromColumn: Int,
    ): EditorJumpTracker {
        val toLine = targetLineOneBased?.let { (it - 1).coerceAtLeast(0) }
        val suppressed = suppressedTarget
        if (suppressed != null && suppressed.location == targetLocation && (toLine == null || toLine == suppressed.line)) {
            return copy(currentLocation = targetLocation, suppressedTarget = null)
        }
        val from = currentLocation
        val nextStack = if (from != null && (from != targetLocation || (toLine != null && toLine != fromLine))) {
            stack.push(EditorPlace(from, fromLine, fromColumn))
        } else {
            stack
        }
        return copy(stack = nextStack, currentLocation = targetLocation, suppressedTarget = null)
    }
}
