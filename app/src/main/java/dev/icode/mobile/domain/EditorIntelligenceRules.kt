package dev.icode.mobile.domain

/** Outcome of resolving a language server place list. */
sealed interface LanguagePlaceDecision {
    data class Failed(val message: String) : LanguagePlaceDecision
    data class Jump(val place: LanguagePlace) : LanguagePlaceDecision
    data class ListPlaces(val places: List<LanguagePlace>) : LanguagePlaceDecision
}

/** Target line returned by `:N` go-to-line parsing. */
data class LineJumpTarget(val line: Int, val clampedToEnd: Boolean)

/** Pure editor word, line, symbol, and Assistant prefill rules (design/v2/workspace/Editor Redesign.html). */
object EditorIntelligenceRules {
    /** Empty shows failure; one navigable place opens immediately when [autoOpenSingle] is true; otherwise lists them. */
    fun decidePlaces(
        places: List<LanguagePlace>,
        emptyMessage: String,
        autoOpenSingle: Boolean = true,
    ): LanguagePlaceDecision = when {
        places.isEmpty() -> LanguagePlaceDecision.Failed(emptyMessage)
        autoOpenSingle && places.size == 1 && places[0].location.isNotEmpty() -> LanguagePlaceDecision.Jump(places[0])
        else -> LanguagePlaceDecision.ListPlaces(places)
    }

    /** The identifier around [offset] in [text]. */
    fun wordAt(text: String, offset: Int): String {
        fun part(char: Char) = char.isLetterOrDigit() || char == '_' || char == '$'
        var start = offset.coerceIn(0, text.length)
        var end = start
        while (start > 0 && part(text[start - 1])) start--
        while (end < text.length && part(text[end])) end++
        return text.substring(start, end)
    }

    /** Parses `:12` (or `12`) against [lineCount], clamping values beyond the end of the file. */
    fun parseGoToLine(query: String, lineCount: Int): LineJumpTarget? {
        val raw = query.trim().removePrefix(":").trim()
        val parsed = raw.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val max = lineCount.coerceAtLeast(1)
        return LineJumpTarget(line = parsed.coerceAtMost(max), clampedToEnd = parsed > max)
    }

    /** True for a valid identifier rename target (letters, digits, `_`, `$`; never starting with a digit). */
    fun isValidRenameIdentifier(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed[0].isDigit()) return false
        return trimmed.all { it.isLetterOrDigit() || it == '_' || it == '$' }
    }

    /** Draft message prefilled into the Assistant composer for a diagnostic on [lineNumber] (1-based). */
    fun assistantPromptForProblem(
        relativePath: String,
        lineNumber: Int,
        diagnostic: Diagnostic,
        codeLine: String = "",
    ): String = buildString {
        val where = if (relativePath.isNotBlank()) "$relativePath:$lineNumber" else "line $lineNumber"
        val source = diagnostic.source.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        append("Help fix this problem at $where: ${diagnostic.message}$source")
        val trimmed = codeLine.trim()
        if (trimmed.isNotEmpty()) append("\n\n$trimmed")
    }

    /** Draft message prefilled into the Assistant composer for [word] on [lineNumber] (1-based). */
    fun assistantPromptForWord(
        relativePath: String,
        lineNumber: Int,
        word: String,
        codeLine: String = "",
    ): String = buildString {
        val where = if (relativePath.isNotBlank()) "$relativePath:$lineNumber" else "line $lineNumber"
        append("Explain `$word` at $where")
        val trimmed = codeLine.trim()
        if (trimmed.isNotEmpty()) append("\n\n$trimmed")
    }
}
